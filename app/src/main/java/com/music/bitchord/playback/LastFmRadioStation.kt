package com.music.bitchord.playback

import android.os.SystemClock
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal class LastFmRadioException(val userMessage: String): IOException(userMessage)

internal object LastFmRadioClient {
    private val gate = Mutex()
    private var nextRequest = 0L
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
    suspend fun read(key: String, method: String, args: Map<String,String>): JSONObject = gate.withLock {
        delay((nextRequest-SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        nextRequest=SystemClock.elapsedRealtime()+350L
        withContext(Dispatchers.IO) {
            val query=(args+mapOf("method" to method,"api_key" to key,"format" to "json","autocorrect" to "1"))
                .entries.joinToString("&") { encode(it.key)+"="+encode(it.value) }
            val connection=URL("https://ws.audioscrobbler.com/2.0/?"+query).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout=4000
                connection.readTimeout=5000
                connection.instanceFollowRedirects=false
                connection.setRequestProperty("User-Agent","BitChord-DJ/2.0")
                connection.setRequestProperty("Accept","application/json")
                val status=connection.responseCode
                val stream=if(status in 200..299) connection.inputStream else connection.errorStream
                val raw=stream?.bufferedReader()?.use { reader ->
                    val out=StringBuilder(); val buffer=CharArray(4096)
                    while(true) {
                        val n=reader.read(buffer)
                        if(n<0)break
                        if(out.length+n>2_000_000)throw LastFmRadioException("Respuesta de Last.fm demasiado grande.")
                        out.append(buffer,0,n)
                    }
                    out.toString()
                }.orEmpty()
                if(status==429)throw LastFmRadioException("Last.fm limitó las consultas; inténtalo más tarde.")
                val json=try { JSONObject(raw) } catch (_:Exception) {
                    throw LastFmRadioException("Last.fm no respondió con datos válidos (HTTP $status).")
                }
                val error=json.optInt("error",0)
                if(error!=0)throw LastFmRadioException(when(error) {
                    10,26 -> "Clave API de Last.fm inválida o suspendida."
                    6 -> "Last.fm no reconoció la canción o artista."
                    29 -> "Last.fm limitó las consultas; inténtalo más tarde."
                    else -> "Last.fm devolvió el error $error."
                })
                if(status !in 200..299)throw LastFmRadioException("Last.fm no disponible (HTTP $status).")
                json
            } catch(e:LastFmRadioException) { throw e }
            catch(e:IOException) { throw LastFmRadioException("No se pudo conectar con Last.fm.") }
            finally { connection.disconnect() }
        }
    }
    suspend fun probe(key:String):Int {
        if(key.isBlank())throw LastFmRadioException("Introduce una clave API de Last.fm.")
        return read(key,"track.getSimilar",mapOf("artist" to "Romeo Santos","track" to "Eres Mía","limit" to "5"))
            .optJSONObject("similartracks").rows("track").size
    }
}
private fun JSONObject?.rows(name:String):List<JSONObject> {
    val rows=this?.optJSONArray(name) ?: return emptyList()
    return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
}
private fun JSONObject.artistName()=optJSONObject("artist")?.optString("name").orEmpty()
internal object LastFmRadioRules {
    private val genres=setOf("bachata","salsa","merengue","cumbia","reggaeton","vallenato","bolero",
        "regional mexicano","banda","norteno","mariachi","rock","hard rock","alternative rock","indie rock",
        "metal","heavy metal","death metal","black metal","punk","pop","latin pop","k pop","j pop","hip hop","rap",
        "reggae","dancehall","jazz","blues","soul","r b","funk","disco","house","techno","trance",
        "electronic","edm","dubstep","drum and bass","country","folk","flamenco","classical","clasica",
        "gospel","afrobeats","afrobeat","samba","bossa nova","tango","synthpop","indie pop","trip hop",
        "ambient","downtempo","shoegaze","grunge","punk rock","progressive rock","progressive metal",
        "alternative metal","nu metal","metalcore","hardcore","ska","new wave","latin","tropical")
    private val broad=setOf("latin","tropical","pop","rock","electronic")
    fun key(s:String)=ExternalRadioRules.key(s)
    fun genreTags(tags:List<String>):Set<String> {
        val found=tags.map(::key).filter { it in genres }.distinct()
        val specific=found.filterNot { it in broad }
        // Prefer the strongest specific tag; generic Latin/pop/rock alone must not
        // admit every unrelated artist. Use other specific tags only when no stronger one is present.
        return (if(specific.isNotEmpty()) specific.take(1) else found.take(1)).toSet()
    }
    fun compatible(seed:Set<String>,track:Set<String>,artist:Set<String>,sameArtist:Boolean):Boolean {
        val candidate=track.ifEmpty { artist }
        if(seed.isEmpty() || candidate.isEmpty())return sameArtist
        return seed.any { it in candidate }
    }
    fun matches(title:String,artist:String,album:String?,song:Song):Boolean {
        if(key(title)!=key(song.title)||key(artist)!=key(song.artist)||song.isVideo||
            song.artistId.isNullOrBlank()||song.albumId.isNullOrBlank()||song.albumName.isNullOrBlank())return false
        return album.isNullOrBlank()||key(album)==key(song.albumName.orEmpty())
    }
    /** Reciprocal-rank fusion, with consensus rewarded rather than a raw-score sum. */
    fun consensus(fmRank:Int?, nativeRank:Int?):Double =
        (fmRank?.let { 1.0/(20+it) } ?: 0.0) + (nativeRank?.let { .8/(20+it) } ?: 0.0)
    fun recognized(mode:SmartRadioMode,listeners:Long,plays:Long):Boolean =
        mode!=SmartRadioMode.SIMILAR || listeners>=1000L || plays>=10000L
}
private data class FmCandidate(val title:String,val artist:String,val score:Double,val plays:Long, val nativeRank:Int?=null, val fmRank:Int?=null) {
    val id get()=LastFmRadioRules.key(artist)+"|"+LastFmRadioRules.key(title)
}
private data class FmInfo(val tags:List<String>,val album:String?,val listeners:Long,val plays:Long)
internal class LastFmRadioStation(private val seed:Song,private val mode:SmartRadioMode) {
    private val pending=LinkedHashMap<String,FmCandidate>()
    private val accepted=LinkedHashMap<String,Song>()
    private val rejected=HashSet<String>()
    private val artistTags=HashMap<String,List<String>>()
    private val expanded=HashSet<String>()
    private var seedGenres:Set<String>?=null
    private var originalArtists:Set<String> = emptySet()
    private var rootLoaded=false
    private var nativeToken:String?=null
    private val nativeVisited=HashSet<String>()
    private var nativeLoaded=false
    private var nativeRankOffset=0
    private var activeKey=""
    private fun tagNames(rows:List<JSONObject>)=rows.map { it.optString("name") }.filter { it.isNotBlank() }
    private suspend fun info(key:String,title:String,artist:String):FmInfo {
        val row=LastFmRadioClient.read(key,"track.getInfo",mapOf("track" to title,"artist" to artist))
            .optJSONObject("track") ?: throw LastFmRadioException("Last.fm no devolvió información de la canción.")
        if(LastFmRadioRules.key(row.optString("name"))!=LastFmRadioRules.key(title) ||
            LastFmRadioRules.key(row.artistName())!=LastFmRadioRules.key(artist))
            throw LastFmRadioException("Last.fm devolvió una canción distinta.")
        return FmInfo(tagNames(row.optJSONObject("toptags").rows("tag")),
            row.optJSONObject("album")?.optString("title")?.takeIf { it.isNotBlank() },
            row.optLong("listeners"),row.optLong("playcount"))
    }
    private suspend fun tags(key:String,artist:String):List<String> {
        val id=LastFmRadioRules.key(artist)
        artistTags[id]?.let { return it }
        return tagNames(LastFmRadioClient.read(key,"artist.getTopTags",mapOf("artist" to artist))
            .optJSONObject("toptags").rows("tag")).also { artistTags[id]=it }
    }
    private suspend fun similar(key:String,title:String,artist:String):List<FmCandidate> =
        LastFmRadioClient.read(key,"track.getSimilar",mapOf("track" to title,"artist" to artist,"limit" to "100"))
            .optJSONObject("similartracks").rows("track").mapNotNull {
                val t=it.optString("name"); val a=it.artistName()
                if(t.isBlank()||a.isBlank())null else FmCandidate(t,a,it.optDouble("match",0.0).takeIf { n -> n.isFinite() }?:0.0,it.optLong("playcount"))
            }
    private fun add(rows:List<FmCandidate>,root:Boolean) {
        val ordered=if(mode==SmartRadioMode.SIMILAR) rows.sortedByDescending {
            it.score*(1.0+kotlin.math.log10(1.0+it.plays.coerceAtLeast(0L))*0.15)
        } else rows.sortedByDescending { it.score }
        for(row in ordered) {
            if(!root && LastFmRadioRules.key(row.artist) !in originalArtists)continue
            if(pending.size>=500)break
            val old=pending[row.id]
            if(old==null) pending[row.id]=row
            else pending[row.id]=old.copy(score=maxOf(old.score,row.score),plays=maxOf(old.plays,row.plays),
                nativeRank=old.nativeRank ?: row.nativeRank,fmRank=old.fmRank ?: row.fmRank)
        }
    }
    suspend fun tracks(key:String,existing:List<Song>,limit:Int,policy:SmartRadioAudioPolicy,known:List<Song>,liked:Set<String>,disliked:Set<String>):List<Song> {
        if(limit<=0)return emptyList()
        if(activeKey!=key) {
            activeKey=key;pending.clear();accepted.clear();rejected.clear();artistTags.clear();expanded.clear()
            seedGenres=null;originalArtists=emptySet();rootLoaded=false
            nativeToken=null;nativeVisited.clear();nativeLoaded=false;nativeRankOffset=0
        }
        val deadline=SystemClock.elapsedRealtime()+30_000L
        val blocked=withContext(Dispatchers.Default) {
            (existing+seed+(if(mode==SmartRadioMode.DISCOVER)known else emptyList()))
                .mapTo(HashSet()) { LastFmRadioRules.key(it.artist)+"|"+LastFmRadioRules.key(it.title) }
        }
        val selected=ArrayList<Song>()
        fun addSong(song:Song) {
            val id=LastFmRadioRules.key(song.artist)+"|"+LastFmRadioRules.key(song.title)
            if(selected.size>=limit||id in blocked||song.videoId in disliked||
                (mode==SmartRadioMode.DISCOVER&&song.videoId in liked)||
                selected.any { it.videoId==song.videoId || QueueBuilder.isSameRecording(it,song) })return
            selected.add(song);blocked.add(id)
        }
        suspend fun <T> timed(block:suspend ()->T):T? {
            val left=deadline-SystemClock.elapsedRealtime()
            return if(left>300L)withTimeoutOrNull(minOf(6500L,left)) { block() } else null
        }
        // Independent candidate retrieval from the original station. It is an
        // extra ranking signal, never permission to skip genre/catalogue checks.
        suspend fun nativePage() {
            if (nativeLoaded && (nativeToken==null || nativeToken in nativeVisited)) return
            try {
                val token=nativeToken
                val page=timed {
                    if (!nativeLoaded) {
                        val id=youtubeSeedFor(seed) ?: return@timed null
                        YtMusicRepository.radioPage(id,preferAudio=true).getOrNull()
                    } else YtMusicRepository.radioMore(token!!,false,true).getOrNull()
                } ?: return
                if(token!=null)nativeVisited.add(token)
                nativeToken=page.continuation
                nativeLoaded=true
                val rows=page.songs.filter { policy.acceptsEdition(it) }.mapIndexed { index,song ->
                    FmCandidate(song.title,song.artist,0.0,0L,nativeRank=nativeRankOffset+index+1)
                }
                nativeRankOffset+=rows.size
                add(rows,true)
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { /* Last.fm remains usable without this source. */ }
        }
        if(!rootLoaded) {
            val rows=timed { similar(key,seed.title,seed.artist) } ?: throw LastFmRadioException("Last.fm tardó demasiado en responder.")
            originalArtists=rows.map { LastFmRadioRules.key(it.artist) }.toSet()+LastFmRadioRules.key(seed.artist)
            add(rows.mapIndexed { i,row -> row.copy(fmRank=i+1) },true);rootLoaded=true
        }
        nativePage()
        if(pending.isEmpty())throw LastFmRadioException("Los proveedores no encontraron canciones relacionadas.")
        if(seedGenres==null) {
            val track=try { timed { info(key,seed.title,seed.artist) } } catch(e:LastFmRadioException) { null }
            val g=LastFmRadioRules.genreTags(track?.tags.orEmpty())
            seedGenres=if(g.isNotEmpty())g else LastFmRadioRules.genreTags(timed { tags(key,seed.artist) }.orEmpty())
        }
        accepted.values.forEach(::addSong)
        var attempts=0
        var expansions=0
        while(selected.size<limit&&SystemClock.elapsedRealtime()<deadline&&attempts<35) {
            val candidate=pending.values.asSequence().filter { it.id !in blocked && it.id !in accepted && it.id !in rejected }
                .maxByOrNull { LastFmRadioRules.consensus(it.fmRank,it.nativeRank) + it.score * .01 + if(mode==SmartRadioMode.SIMILAR) kotlin.math.log10(1.0+it.plays.coerceAtLeast(0L))*.001 else 0.0 }
            if(candidate==null) {
                if(expansions++>=2)break
                val before=pending.size
                nativePage()
                if(pending.size>before)continue
                val anchor=accepted.entries.firstOrNull { it.key !in expanded }?:break
                val extra=timed { similar(key,anchor.value.title,anchor.value.artist) }?:break
                expanded.add(anchor.key);add(extra.mapIndexed { i,row -> row.copy(fmRank=i+21) },false);continue
            }
            attempts++
            try {
                val details=timed { info(key,candidate.title,candidate.artist) }?:break
                val trackGenres=LastFmRadioRules.genreTags(details.tags)
                val sameArtist=LastFmRadioRules.key(seed.artist)==LastFmRadioRules.key(candidate.artist)
                val artistGenres=if(trackGenres.isEmpty())LastFmRadioRules.genreTags(timed { tags(key,candidate.artist) }.orEmpty()) else emptySet()
                val normalizedTags=details.tags.map(LastFmRadioRules::key).toSet()
                if(!LastFmRadioRules.compatible(seedGenres.orEmpty(),trackGenres,artistGenres,sameArtist)||
                    !LastFmRadioRules.recognized(mode,details.listeners,maxOf(details.plays,candidate.plays))||
                    !ExternalRadioRules.moodMatch(mode,normalizedTags)||
                    "cover" in normalizedTags||"covers" in normalizedTags||
                    (!policy.allowLive&&("live" in normalizedTags||"live recording" in normalizedTags))||
                    (!policy.allowRemixes&&"remix" in normalizedTags)) {
                    rejected.add(candidate.id);continue
                }
                val rows=timed { YtMusicRepository.search(candidate.title+" "+candidate.artist,SearchFilter.SONGS).getOrThrow() }?:break
                val match=rows.filterIsInstance<SearchResult.Track>().map { it.song }.firstOrNull {
                    LastFmRadioRules.matches(candidate.title,candidate.artist,details.album,it)&&policy.acceptsEdition(it)
                }
                if(match==null)rejected.add(candidate.id)
                else { accepted[candidate.id]=match;addSong(match) }
            } catch(e:CancellationException) { throw e }
            catch(e:LastFmRadioException) {
                if(e.userMessage.contains("distinta")||e.userMessage.contains("no reconoció")) { rejected.add(candidate.id);continue }
                if(selected.isEmpty())throw e else break
            } catch(e:Exception) { if(selected.isEmpty())throw LastFmRadioException("No se pudo verificar el catálogo musical.") else break }
        }
        return selected
    }
}
