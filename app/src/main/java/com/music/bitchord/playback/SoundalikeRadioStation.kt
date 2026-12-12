package com.music.bitchord.playback

import android.os.SystemClock
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

internal object SoundalikeCategories {
    val labels = linkedMapOf("all" to "Todo", "sa-similar" to "Similares",
        "sa-known" to "Conocidas", "sa-discover" to "Por descubrir")
    fun isLocal(id: String) = id != "all" && id in labels
}
internal data class SoundalikeTrack(val title:String, val artist:String, val isrc:String = "", val match:Int? = null) {
    val identity = SoundalikeRules.key(artist) + "|" + SoundalikeRules.key(title)
    val id = isrc.uppercase(Locale.ROOT).replace("-", "").takeIf { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) } ?: identity
}
internal object SoundalikeRules {
    private val combiningMarks=Regex("\\p{M}+")
    private val nonAlphanumeric=Regex("[^\\p{L}\\p{N}]+")
    fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).replace(combiningMarks, "")
        .replace(nonAlphanumeric, " ").trim()
    private fun stem(title:String) = key(title).replace(Regex("^(?:i just )?(?=died? in your arms)"), "")
        .replace(Regex(" (?:tonight|remastered(?: [0-9]{4})?|album version|radio edit)$"), "")
    fun equivalent(title:String,other:String) = key(title) == key(other)
    private val featureSuffix=Regex("""(?i)\s*[\(\[]\s*(?:feat\.?|ft\.?|con|with|featuring)\s+([^\)\]]+)[\)\]]\s*$""")
    fun titleForQuery(title:String)=title.replace(featureSuffix,"").trim()
    fun sameSeed(title:String,artist:String,matchedTitle:String,matchedArtist:String):Boolean {
        if(key(titleForQuery(title))!=key(titleForQuery(matchedTitle))) return false
        val expected=QueueBuilder.artistSet(artist).map(::key).toSet()
        val actual=QueueBuilder.artistSet(matchedArtist).map(::key).toSet()
        val extra=featureSuffix.find(title)?.groupValues?.get(1)?.let { QueueBuilder.artistSet(it).map(::key).toSet() }.orEmpty()
        return expected.isNotEmpty() && (expected==actual || (extra.isNotEmpty() &&
            expected.all { it in actual } && actual.all { it in expected+extra }))
    }
    private val remix = Regex("(?i)\\b(remix|rework|mashup|sped up|slowed|nightcore|turreo|tiktok version|extended mix|dance mix|reggaeton mix|radio edit|club mix)\\b")
    private val cover = Regex("(?i)\\b(cover|karaoke|tribute|instrumental cover|re recorded|re-recorded|re recording|rerecorded|demo|early version)\\b")
    private val live = Regex("(?i)\\b(live at|live from|live in|en vivo|en directo)\\b|\\(live\\)|- live$")
    private val generic = Regex("(?i)\\b(karaoke|tribute|greatest hits|the big 80s guys|reggaetones)\\b")
    fun allowed(seed:Song,t:SoundalikeTrack,p:SmartRadioAudioPolicy):Boolean {
        if(t.title.isBlank() || t.artist.isBlank() || generic.containsMatchIn(t.artist) || cover.containsMatchIn(t.title)) return false
        if(!p.allowRemixes && remix.containsMatchIn(t.title)) return false
        if(!p.allowLive && live.containsMatchIn(t.title)) return false
        val a=stem(seed.title); val b=stem(t.title)
        if(a.isNotBlank() && (a==b || (a.length>=12 && b.startsWith(a+" ")))) return false
        return true
    }
    /** Reciprocal rank fusion: rankings, not the incompatible raw match scores. */
    fun bestEligible(main:List<SoundalikeTrack>,listeners:List<SoundalikeTrack>,best:List<SoundalikeTrack>):List<SoundalikeTrack> {
        val baseline=main+listeners
        val ids=baseline.map { it.id }.toSet()
        val artists=baseline.map { key(it.artist) }.filter { it.isNotBlank() }.toSet()
        return best.filter { it.id in ids || ((it.match?:0)>=80 && key(it.artist) in artists) }
    }
    fun rank(main:List<SoundalikeTrack>,listeners:List<SoundalikeTrack>,category:String,
        best:List<SoundalikeTrack> = emptyList()):List<SoundalikeTrack> {
        // Listeners indicates collective affinity, not measured popularity.
        // Discovery must have either cross-list support or a strong Main signal.
        val listenerIds = listeners.map { it.id }.toSet()
        val eligibleMain = main.filter { it.id in listenerIds || (it.match ?: 0) >= 70 }
        val mainIds = main.map { it.id }.toSet()
        val sources = when(category) {
            "sa-known" -> main.filter { it.id in listenerIds } to listeners
            "sa-discover" -> eligibleMain to listeners.filter { it.id in mainIds }
            "sa-similar" -> eligibleMain to listeners.filter { it.id in mainIds }
            else -> eligibleMain to listeners
        }
        val weights=when(category) { "sa-similar" -> 0.85 to 0.15; "sa-known" -> 0.10 to 0.90; "sa-discover" -> 0.65 to 0.35; else -> 0.35 to 0.65 }
        val scores=linkedMapOf<String,Double>()
        val rows=linkedMapOf<String,SoundalikeTrack>()
        val extra=if(category=="sa-known") emptyList() else bestEligible(main,listeners,best)
        for((list,weight) in listOf(sources.first to weights.first,sources.second to weights.second,extra to 0.20)) {
            list.distinctBy { it.id }.forEachIndexed { index,t ->
                rows.putIfAbsent(t.id,t)
                scores[t.id]=(scores[t.id]?:0.0)+weight/(12.0+index)
            }
        }
        val seen=hashSetOf<String>()
        return rows.values.sortedByDescending { scores[it.id] ?: 0.0 }.filter { seen.add(it.identity) }
    }
    /** Expansion evidence never leaks from Listeners to Main or vice versa. */
    fun expansionKinds(category:String):Set<String> = when(category) {
        "sa-known" -> setOf("listeners")
        "sa-similar","sa-discover" -> setOf("main")
        else -> setOf("main","listeners")
    }
    /** A fresh neighbor must stay in the root artist circle, or be supported
     * by two distinct root-circle artists. Never treat the API match as popularity. */
    fun expansionAllowed(candidate:SoundalikeTrack,rootArtists:Set<String>,supportingArtists:Set<String>):Boolean =
        key(candidate.artist) in rootArtists || supportingArtists.count { it in rootArtists } >= 2

    fun matches(t:SoundalikeTrack,s:Song):Boolean =
        !s.isVideo && !s.albumId.isNullOrBlank() && !s.artistId.isNullOrBlank() &&
        equivalent(t.title,s.title) && key(t.artist)==key(s.artist)
}

internal object SoundalikeClient {
    private val gate=Mutex()
    private var nextRequest=0L
    private var blockedUntil=0L
    private data class Cache(val at:Long,val tracks:List<SoundalikeTrack>)
    private val cache=LinkedHashMap<String,Cache>(32,0.75f,true)
    private val missing=LinkedHashMap<String,Long>()
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    suspend fun list(seed:Song,kind:String):List<SoundalikeTrack> = gate.withLock {
        val cacheKey=SoundalikeRules.key(seed.artist)+"|"+SoundalikeRules.key(seed.title)+"|"+kind
        val now=SystemClock.elapsedRealtime()
        cache[cacheKey]?.takeIf { now-it.at < 600_000L }?.let { return@withLock it.tracks }
        if((missing[cacheKey]?:0L)>now) return@withLock emptyList()
        if(now<blockedUntil) throw NativeRadioException("Soundalike limitó las consultas. Inténtalo más tarde.")
        if(seed.title.isBlank() || seed.artist.isBlank()) throw NativeRadioException("La canción no tiene título y artista.")
        delay((nextRequest-now).coerceAtLeast(0))
        nextRequest=SystemClock.elapsedRealtime()+6000L
        val result=withContext(Dispatchers.IO) {
            val url="https://soundalike.yassin.app/api/mobile/similar?title="+enc(SoundalikeRules.titleForQuery(seed.title).take(300))+
                "&artist="+enc(seed.artist.take(300))+"&k=50&lang=same&list="+enc(kind)+"&platform=spotify"
            val c=URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout=5000
                c.readTimeout=8000
                c.instanceFollowRedirects=false
                c.setRequestProperty("Accept","application/json")
                c.setRequestProperty("User-Agent","BitChord-DJ/5.0-experimental (+https://github.com/mvp-god/BitLossles-DJ)")
                val status=c.responseCode
                if(status==429) {
                    val seconds=c.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(60L,3600L)?:120L
                    blockedUntil=SystemClock.elapsedRealtime()+seconds*1000L
                    throw NativeRadioException("Soundalike limitó las consultas. Inténtalo más tarde.")
                }
                if(status==404) {
                    missing[cacheKey]=SystemClock.elapsedRealtime()+120_000L
                    while(missing.size>80) missing.remove(missing.keys.first())
                    return@withContext emptyList<SoundalikeTrack>()
                }
                if(status !in 200..299) throw NativeRadioException("Soundalike no disponible (HTTP $status).")
                val raw=c.inputStream.bufferedReader().use { reader ->
                    val out=StringBuilder(); val buffer=CharArray(4096)
                    while(true) {
                        val n=reader.read(buffer)
                        if(n<0) break
                        if(out.length+n>2_000_000) throw NativeRadioException("Respuesta Soundalike demasiado grande.")
                        out.append(buffer,0,n)
                    }
                    out.toString()
                }
                val obj=JSONObject(raw)
                val engine=obj.optJSONObject("engine")
                val query=obj.optJSONObject("query")
                val title=engine?.optString("matched_title").orEmpty().ifBlank { query?.optString("title").orEmpty() }
                val artist=engine?.optString("matched_artist").orEmpty().ifBlank { query?.optString("artist").orEmpty() }
                if(!obj.optBoolean("ok") || !SoundalikeRules.sameSeed(seed.title,seed.artist,title,artist))
                    throw NativeRadioException("Soundalike no pudo confirmar la canción original.")
                if(engine?.optString("list")!=kind) emptyList() else {
                    val arr=obj.optJSONArray("results")
                    (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                        val row=arr?.optJSONObject(i) ?: return@mapNotNull null
                        val t=SoundalikeTrack(row.optString("title"),row.optString("artist"),
                            row.optString("isrc").takeUnless { it=="null" }.orEmpty(),
                            row.optInt("match", -1).takeIf { it in 0..100 })
                        t.takeIf { it.title.isNotBlank() && it.artist.isNotBlank() }
                    }
                }
            } finally { c.disconnect() }
        }
        if(result.isNotEmpty()) cache[cacheKey]=Cache(SystemClock.elapsedRealtime(),result)
        while(cache.size>40) cache.remove(cache.keys.first())
        result
    }
}

internal class SoundalikeRadioStation(private val seed:Song) {
    private val lock=Mutex()
    private var main:List<SoundalikeTrack>?=null
    private var listeners:List<SoundalikeTrack>?=null
    private var best:List<SoundalikeTrack>?=null
    private var bestAttemptedAt:Long=0L
    private val resolved=mutableMapOf<String,Song>()
    private val queuedAnchors=LinkedHashMap<String,Song>()
    private val expandedAnchors=LinkedHashSet<String>()
    private val neighbors=LinkedHashMap<String,SoundalikeTrack>()
    private val evidence=HashMap<String,MutableSet<String>>()
    private fun neighborKey(kind:String,track:SoundalikeTrack)="$kind|${track.id}"
    private fun neighborRows(category:String,rootArtists:Set<String>) =
        neighbors.entries.filter { (k,t) ->
            k.substringBefore('|') in SoundalikeRules.expansionKinds(category) &&
                SoundalikeRules.expansionAllowed(t,rootArtists,evidence[k].orEmpty())
        }.map { it.value }.distinctBy { it.id }
    private fun identity(song:Song)=SoundalikeRules.key(song.artist)+"|"+SoundalikeRules.key(song.title)

    fun cachedTracks(category:String,existing:List<Song>,disliked:Set<String>,
        policy:SmartRadioAudioPolicy,limit:Int,catalogRows:List<Song> = emptyList()):List<Song> {
        val ranked=SoundalikeRules.rank(main.orEmpty(),listeners.orEmpty(),category,best.orEmpty())
        val catalog=catalogRows.groupBy(::identity)
        val out=mutableListOf<Song>()
        for(track in ranked) {
            val song=resolved[track.id] ?: catalog[track.identity]?.firstOrNull { SoundalikeRules.matches(track,it) } ?: continue
            if(song.videoId in disliked || com.music.bitchord.data.RadioPreferenceMemory.blocked(song) ||
                !policy.acceptsEdition(song) || !SoundalikeRules.allowed(seed,track,policy) ||
                (existing+seed).any { QueueBuilder.isSameRecording(it,song) } ||
                out.any { QueueBuilder.isSameRecording(it,song) }) continue
            out.add(song)
            if(out.size>=limit) break
        }
        return out
    }

    fun noteQueued(songs:List<Song>) {
        // Only songs actually accepted by the player become expansion anchors.
        for(song in songs) queuedAnchors[identity(song)]=song
        while(queuedAnchors.size>512) queuedAnchors.remove(queuedAnchors.keys.first())
    }

    private fun trimCaches() {
        while(neighbors.size>512) {
            val oldest=neighbors.keys.first()
            neighbors.remove(oldest); evidence.remove(oldest)
        }
        while(evidence.size>1024) evidence.remove(evidence.keys.first())
        while(resolved.size>512) resolved.remove(resolved.keys.first())
        while(expandedAnchors.size>2000) expandedAnchors.remove(expandedAnchors.first())
    }
    suspend fun tracks(category:String,mode:SmartRadioMode,existing:List<Song>,disliked:Set<String>,limit:Int,
        policy:SmartRadioAudioPolicy, quickStart:Boolean = false, current:Song = seed,
        catalogRows:List<Song> = emptyList()):List<Song> = lock.withLock {
        if(limit<=0) return@withLock emptyList()
        val id=if(category=="all" && mode==SmartRadioMode.DISCOVER) "sa-discover" else
            if(category=="all" && mode==SmartRadioMode.SIMILAR) "sa-similar" else category
        if(mode.isMood && category=="all") throw NativeRadioException("Soundalike no ofrece un filtro de ambiente verificado.")
        // Keep a rooted station, replenished from accepted tracks in bounded waves.
        suspend fun fetch(kind:String,anchor:Song=seed):List<SoundalikeTrack> = try {
            SoundalikeClient.list(anchor,kind)
        } catch(e:CancellationException) { throw e }
        catch(e:NativeRadioException) { throw e }
        catch(_:Exception) { throw NativeRadioException("No se pudo conectar con Soundalike.") }
        val deadline=SystemClock.elapsedRealtime()+if(quickStart) 8500L else 19000L
        suspend fun boundedFetch(kind:String):List<SoundalikeTrack>? {
            val left=deadline-SystemClock.elapsedRealtime()
            return if(left>2200L) withTimeoutOrNull(minOf(if(quickStart) 5500L else 10000L,left-1500L)) { fetch(kind) } else null
        }
        // Reuse resolved catalogue tracks across categories. Main gets the
        // first request in similarity/discovery, not the Listeners-only fast path.
        if((id=="sa-similar" || id=="sa-discover") && main.orEmpty().isEmpty()) {
            try { main=boundedFetch("main") }
            catch(e:CancellationException) { throw e }
            catch(_:NativeRadioException) { }
        }
        if(listeners.orEmpty().isEmpty()) {
            try { listeners=boundedFetch("listeners") }
            catch(e:CancellationException) { throw e }
            catch(e:NativeRadioException) { if(id=="sa-known") throw e }
        }
        if((!quickStart || listeners.orEmpty().isEmpty() || id=="sa-similar" || id=="sa-discover") && main.orEmpty().isEmpty()) {
            try { main=boundedFetch("main") }
            catch(e:CancellationException) { throw e }
            catch(e:NativeRadioException) { if(listeners.orEmpty().isEmpty() || id=="sa-discover" || id=="sa-similar") throw e }
        }
        if(id=="sa-known" && listeners.orEmpty().isEmpty())
            throw NativeRadioException("Soundalike no ofrece Listeners para esta canción.")
        // Best is a third, bounded source only after base evidence is available.
        // Never delay the first queue with a third cold request.
        if(!quickStart && id!="sa-known" && best.orEmpty().isEmpty() &&
            (main.orEmpty().isNotEmpty() || listeners.orEmpty().isNotEmpty()) &&
            (bestAttemptedAt==0L || SystemClock.elapsedRealtime()-bestAttemptedAt>120_000L) &&
            deadline-SystemClock.elapsedRealtime()>8500L) {
            bestAttemptedAt=SystemClock.elapsedRealtime()
            try { best=boundedFetch("best") }
            catch(e:CancellationException) { throw e }
            catch(_:NativeRadioException) { }
        }
        val ranked=SoundalikeRules.rank(if(quickStart && id=="all" && listeners.orEmpty().isNotEmpty()) emptyList() else main.orEmpty(),listeners.orEmpty(),id,best.orEmpty())
        val rootArtists=SoundalikeRules.rank(main.orEmpty(),listeners.orEmpty(),"all")
            .filter { SoundalikeRules.allowed(seed,it,policy) }.map { SoundalikeRules.key(it.artist) }.toSet() +
            SoundalikeRules.key(seed.artist)
        val blocked=existing+seed
        // Native catalogue rows already in the station are exact-match evidence:
        // reuse them rather than issuing one additional search per track.
        val catalog=catalogRows.filter { !it.isVideo && !it.albumId.isNullOrBlank() && !it.artistId.isNullOrBlank() }
            .groupBy(::identity)
        val selected=ArrayList<Song>()
        val usedArtist=HashMap<String,Int>()
        fun add(t:SoundalikeTrack,s:Song) {
            val artist=SoundalikeRules.key(s.artist)
            if(selected.size>=limit || s.videoId in disliked || (usedArtist[artist]?:0)>=4 ||
                !policy.acceptsEdition(s) || blocked.any { QueueBuilder.isSameRecording(it,s) } ||
                selected.any { QueueBuilder.isSameRecording(it,s) }) return
            if(!SoundalikeRules.allowed(seed,t,policy)) return
            selected.add(s);usedArtist[artist]=(usedArtist[artist]?:0)+1
        }
        val examined=hashSetOf<String>()
        suspend fun resolveRows(rows:List<SoundalikeTrack>) {
        val candidates=rows.filter { t -> SoundalikeRules.allowed(seed,t,policy) &&
            blocked.none { SoundalikeRules.key(it.artist)==SoundalikeRules.key(t.artist) &&
                SoundalikeRules.equivalent(it.title,t.title) } }
            .filter { examined.add(it.id) }
        for(batch in candidates.chunked(4)) {
            if(selected.size>=limit || SystemClock.elapsedRealtime()>=deadline) break
            val answers=coroutineScope {
                batch.map { t -> async {
                    t to (resolved[t.id] ?: run {
                        val left=deadline-SystemClock.elapsedRealtime()
                        catalog[t.identity]?.firstOrNull { SoundalikeRules.matches(t,it) && policy.acceptsEdition(it) }
                            ?: if(left<=0) null else withTimeoutOrNull(minOf(4500L,left)) {
                            try {
                                YtMusicRepository.search(t.title+" "+t.artist,SearchFilter.SONGS).getOrThrow()
                                    .filterIsInstance<SearchResult.Track>().map { it.song }
                                    .firstOrNull { SoundalikeRules.matches(t,it) && policy.acceptsEdition(it) }
                            } catch(e:CancellationException) { throw e }
                            catch(_:Exception) { null }
                        }
                    })
                } }.awaitAll()
            }
            for((t,s) in answers) {
                if(s!=null) { resolved[t.id]=s; add(t,s) }
                // A timeout or temporary search failure remains retryable on the next refill.
            }
        }
        }
        // Keep some time for a fresh anchor when root rows are nearly exhausted.
        // Reuse already-resolved tracks first, then resolve new rows.
        val warm=ranked.filter { resolved[it.id]!=null || catalog.containsKey(it.identity) }
        resolveRows(warm)
        if(!quickStart && selected.size<limit) {
            resolveRows(neighborRows(id,rootArtists))
        }
        resolveRows(if(quickStart) ranked else ranked.take(24))
        // At most one additional API seed per wave. Prioritize the track the
        // listener actually chose, then other already queued root-circle tracks.
        if(!quickStart && selected.size<limit && deadline-SystemClock.elapsedRealtime()>6500L) {
            val kind=if(id=="sa-similar" || id=="sa-discover") "main" else "listeners"
            val preferred=queuedAnchors[identity(current)]
            val anchors=(listOfNotNull(preferred)+queuedAnchors.values.toList().asReversed())
                .distinctBy(::identity)
            val anchor=anchors.firstOrNull { a ->
                SoundalikeRules.key(a.artist) in rootArtists &&
                    identity(a)!=identity(seed) && identity(a)+"|"+kind !in expandedAnchors
            }
            if(anchor!=null) {
                val rows=try {
                    withTimeoutOrNull(minOf(12000L,deadline-SystemClock.elapsedRealtime())) { fetch(kind,anchor) }
                } catch(e:CancellationException) { throw e }
                catch(e:NativeRadioException) {
                    if(selected.isEmpty()) throw e
                    null
                }
                if(rows!=null) {
                    expandedAnchors.add(identity(anchor)+"|"+kind)
                    for(t in rows) {
                        if(!SoundalikeRules.allowed(seed,t,policy) || !SoundalikeRules.allowed(anchor,t,policy) ||
                            (kind=="main" && (t.match ?: 0)<70)) continue
                        val nk=neighborKey(kind,t)
                        evidence.getOrPut(nk) { linkedSetOf() }.add(SoundalikeRules.key(anchor.artist))
                        neighbors.putIfAbsent(nk,t)
                    }
                    resolveRows(neighborRows(id,rootArtists))
                }
            }
        }
        if(!quickStart && selected.size<limit) resolveRows(ranked)
        trimCaches()
        selected
    }
}
