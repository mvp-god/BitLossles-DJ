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
    val identity get() = SoundalikeRules.key(artist) + "|" + SoundalikeRules.key(title)
    val id get() = isrc.uppercase(Locale.ROOT).replace("-", "").takeIf { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) } ?: identity
}
internal object SoundalikeRules {
    fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun stem(title:String) = key(title).replace(Regex("^(?:i just )?(?=died? in your arms)"), "")
        .replace(Regex(" (?:tonight|remastered(?: [0-9]{4})?|album version|radio edit)$"), "")
    fun equivalent(title:String,other:String) = key(title) == key(other)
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
    fun rank(main:List<SoundalikeTrack>,listeners:List<SoundalikeTrack>,category:String):List<SoundalikeTrack> {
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
        val weights=when(category) { "sa-similar" -> 0.85 to 0.15; "sa-known" -> 0.10 to 0.90; "sa-discover" -> 0.80 to 0.20; else -> 0.35 to 0.65 }
        val scores=linkedMapOf<String,Double>()
        val rows=linkedMapOf<String,SoundalikeTrack>()
        for((list,weight) in listOf(sources.first to weights.first,sources.second to weights.second)) {
            list.distinctBy { it.id }.forEachIndexed { index,t ->
                rows.putIfAbsent(t.id,t)
                scores[t.id]=(scores[t.id]?:0.0)+weight/(12.0+index)
            }
        }
        val seen=hashSetOf<String>()
        return rows.values.sortedByDescending { scores[it.id] ?: 0.0 }.filter { seen.add(it.identity) }
    }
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
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    suspend fun list(seed:Song,kind:String):List<SoundalikeTrack> = gate.withLock {
        val cacheKey=SoundalikeRules.key(seed.artist)+"|"+SoundalikeRules.key(seed.title)+"|"+kind
        val now=SystemClock.elapsedRealtime()
        cache[cacheKey]?.takeIf { now-it.at < 600_000L }?.let { return@withLock it.tracks }
        if(now<blockedUntil) throw NativeRadioException("Soundalike limitó las consultas. Inténtalo más tarde.")
        if(seed.title.isBlank() || seed.artist.isBlank()) throw NativeRadioException("La canción no tiene título y artista.")
        delay((nextRequest-now).coerceAtLeast(0))
        nextRequest=SystemClock.elapsedRealtime()+6000L
        val result=withContext(Dispatchers.IO) {
            val url="https://soundalike.yassin.app/api/mobile/similar?title="+enc(seed.title.take(300))+
                "&artist="+enc(seed.artist.take(300))+"&k=20&lang=same&list="+enc(kind)+"&platform=spotify"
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
                if(!obj.optBoolean("ok") || !SoundalikeRules.equivalent(seed.title,title) ||
                    SoundalikeRules.key(seed.artist)!=SoundalikeRules.key(artist))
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
        cache[cacheKey]=Cache(SystemClock.elapsedRealtime(),result)
        while(cache.size>40) cache.remove(cache.keys.first())
        result
    }
}

internal class SoundalikeRadioStation(private val seed:Song) {
    private val lock=Mutex()
    private var main:List<SoundalikeTrack>?=null
    private var listeners:List<SoundalikeTrack>?=null
    private val resolved=mutableMapOf<String,Song>()
    private val unresolved=hashSetOf<String>()
    suspend fun tracks(category:String,mode:SmartRadioMode,existing:List<Song>,disliked:Set<String>,limit:Int,
        policy:SmartRadioAudioPolicy, quickStart:Boolean = false):List<Song> = lock.withLock {
        if(limit<=0) return@withLock emptyList()
        val id=if(category=="all" && mode==SmartRadioMode.DISCOVER) "sa-discover" else
            if(category=="all" && mode==SmartRadioMode.SIMILAR) "sa-similar" else category
        if(mode.isMood && category=="all") throw NativeRadioException("Soundalike no ofrece un filtro de ambiente verificado.")
        // One finite station pool. No unbounded neighbor expansion or silent fallback.
        suspend fun fetch(kind:String):List<SoundalikeTrack> = try {
            SoundalikeClient.list(seed,kind)
        } catch(e:CancellationException) { throw e }
        catch(e:NativeRadioException) { throw e }
        catch(_:Exception) { throw NativeRadioException("No se pudo conectar con Soundalike.") }
        if(listeners==null) {
            try { listeners=fetch("listeners") }
            catch(e:CancellationException) { throw e }
            catch(e:NativeRadioException) { if(id=="sa-known") throw e }
        }
        if((!quickStart || listeners.orEmpty().isEmpty()) && main==null) {
            try { main=fetch("main") }
            catch(e:CancellationException) { throw e }
            catch(e:NativeRadioException) { if(listeners.orEmpty().isEmpty() || id=="sa-discover" || id=="sa-similar") throw e }
        }
        if(id=="sa-known" && listeners.orEmpty().isEmpty())
            throw NativeRadioException("Soundalike no ofrece Listeners para esta canción.")
        val ranked=SoundalikeRules.rank(if(quickStart && listeners.orEmpty().isNotEmpty()) emptyList() else main.orEmpty(),listeners.orEmpty(),id)
        val blocked=existing+seed
        val selected=ArrayList<Song>()
        val usedArtist=HashMap<String,Int>()
        val deadline=SystemClock.elapsedRealtime()+24_000L
        fun add(t:SoundalikeTrack,s:Song) {
            val artist=SoundalikeRules.key(s.artist)
            if(selected.size>=limit || s.videoId in disliked || (usedArtist[artist]?:0)>=2 ||
                !policy.acceptsEdition(s) || blocked.any { QueueBuilder.isSameRecording(it,s) } ||
                selected.any { QueueBuilder.isSameRecording(it,s) }) return
            if(!SoundalikeRules.allowed(seed,t,policy)) return
            selected.add(s);usedArtist[artist]=(usedArtist[artist]?:0)+1
        }
        val candidates=ranked.filter { t -> SoundalikeRules.allowed(seed,t,policy) &&
            blocked.none { SoundalikeRules.key(it.artist)==SoundalikeRules.key(t.artist) &&
                SoundalikeRules.equivalent(it.title,t.title) } }
        for(batch in candidates.chunked(4)) {
            if(selected.size>=limit || SystemClock.elapsedRealtime()>=deadline) break
            val answers=coroutineScope {
                batch.map { t -> async {
                    t to (resolved[t.id] ?: if(t.id in unresolved) null else {
                        val left=deadline-SystemClock.elapsedRealtime()
                        if(left<=0) null else withTimeoutOrNull(minOf(4500L,left)) {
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
        selected
    }
}
