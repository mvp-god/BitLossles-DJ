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
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Independent catalogue-based radio. Never uses YouTube related results as candidates. */
internal object ExternalRadioRules {
    fun key(s:String):String = Normalizer.normalize(s,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private val broad = setOf("latin","latin music","pop","rock","music","electronic","world music")
    fun genreMatch(seed:Set<String>, candidate:Set<String>):Boolean {
        val specific=seed-broad
        return (if(specific.isNotEmpty()) specific else seed).any { it in candidate }
    }
    fun sameIdentity(title:String, artist:String, albums:Set<String>, song:Song):Boolean =
        key(title)==key(song.title) && key(artist)==key(song.artist) &&
            !song.isVideo && !song.artistId.isNullOrBlank() && !song.albumId.isNullOrBlank() &&
            !song.albumName.isNullOrBlank() && key(song.albumName.orEmpty()) in albums
    fun moodMatch(mode:SmartRadioMode,tags:Set<String>):Boolean = when(mode) {
        SmartRadioMode.PARTY -> tags.any { it in setOf("party","dance","danceable","fiesta","upbeat","energetic") }
        SmartRadioMode.RELAX -> tags.any { it in setOf("relax","relaxing","chill","chillout","calm","ambient","downtempo") }
        SmartRadioMode.SAD -> tags.any { it in setOf("sad","sad music","melancholy","melancholic","melancolia","desamor","heartbreak","nostalgic","nostalgia") }
        else -> true
    }
}
private object ExternalRadioHttp {
    private val mbLock=Mutex()
    private var nextMb=0L
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    private suspend fun request(url:String):JSONObject=withContext(Dispatchers.IO) {
        val connection=URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout=3500; connection.readTimeout=4000
            connection.instanceFollowRedirects=false
            connection.setRequestProperty("User-Agent","BitChord-DJ/1.0 (https://github.com/mvp-god/BitLossles-DJ)")
            connection.setRequestProperty("Accept","application/json")
            if(connection.responseCode!=200) throw java.io.IOException("Music metadata HTTP ${connection.responseCode}")
            val text=connection.inputStream.bufferedReader().use { reader ->
                val result=StringBuilder(); val buf=CharArray(4096)
                while(true) {
                    val n=reader.read(buf); if(n<0) break
                    if(result.length+n>3_000_000) throw java.io.IOException("Metadata response too large")
                    result.append(buf,0,n)
                }; result.toString()
            }
            JSONObject(text)
        } finally { connection.disconnect() }
    }
    suspend fun mb(query:String,limit:Int):JSONObject=mbLock.withLock {
        delay((nextMb-SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        nextMb=SystemClock.elapsedRealtime()+1100L
        request("https://musicbrainz.org/ws/2/recording/?query=${enc(query)}&fmt=json&limit=$limit")
    }
    suspend fun lb(path:String,params:Map<String,String>):JSONObject =
        request("https://api.listenbrainz.org/1/$path?"+params.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)})
}
private fun JSONArray?.objects():List<JSONObject> = if(this==null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONObject?.items(key:String)=this?.optJSONArray(key).objects()
private val uuid=Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
private fun JSONObject.id()=optString("id").takeIf { uuid.matches(it) }
private fun JSONObject.credit()=items("artist-credit").joinToString("") { it.optString("name",it.optJSONObject("artist")?.optString("name").orEmpty())+it.optString("joinphrase") }
private fun JSONObject.officialAlbums()=items("releases").filter { it.optString("status").equals("Official",true) }
    .map { ExternalRadioRules.key(it.optString("title")) }.filter { it.isNotEmpty() }.toSet()
private fun quoted(s:String)="\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\""
private data class RadioId(val id:String,val listens:Long)
private data class RadioRecord(val id:String,val title:String,val artist:String,val albums:Set<String>,val tags:Set<String>)
private fun JSONObject.radioIds():List<RadioId> {
    val result=ArrayList<RadioId>()
    fun visit(value:Any?,depth:Int) {
        if(depth>5 || result.size>=500) return
        when(value) {
            is JSONObject -> {
                val id=value.optString("recording_mbid")
                if(uuid.matches(id)) result.add(RadioId(id,value.optLong("total_listen_count")))
                else value.keys().forEach { visit(value.opt(it),depth+1) }
            }
            is JSONArray -> for(i in 0 until value.length()) visit(value.opt(i),depth+1)
        }
    }
    visit(this,0)
    return result.distinctBy { it.id }.sortedByDescending { it.listens }
}
private data class RadioTags(val genres:Set<String>,val all:Set<String>)
private fun JSONObject?.radioTags():RadioTags {
    val root=this?.optJSONObject("tag")
    val track=root.items("recording")+root.items("release_group")
    val artist=root.items("artist")
    fun names(rows:List<JSONObject>)=rows.filter { it.optInt("count")>0 }
        .map { ExternalRadioRules.key(it.optString("tag")) }.filter { it.isNotBlank() }.toSet()
    fun genres(rows:List<JSONObject>)=names(rows.filter { uuid.matches(it.optString("genre_mbid")) })
    val g=genres(track).ifEmpty { genres(artist) }
    return RadioTags(g,names(track))
}

/** One original seed, one category, bounded cursor and cache. */
internal class ExternalRadioStation(private val seed:Song,private val mode:SmartRadioMode) {
    private var seedGenres=emptySet<String>()
    private var ids:List<RadioId>?=null
    private var cursor=0
    private val ready=ArrayList<RadioRecord>()
    private val resolved=LinkedHashMap<String,Song>()
    private val rejected=HashSet<String>()
    private suspend fun initialize() {
        if(ids!=null)return
        val q="recording:${quoted(seed.title)} AND artist:${quoted(seed.artist)}"
        val record=ExternalRadioHttp.mb(q,10).items("recordings").firstOrNull {
            ExternalRadioRules.key(it.optString("title"))==ExternalRadioRules.key(seed.title) &&
                ExternalRadioRules.key(it.credit())==ExternalRadioRules.key(seed.artist) && it.id()!=null
        } ?: throw java.io.IOException("No se identificó la canción en MusicBrainz")
        val seedId=record.id()!!
        val artistId=record.items("artist-credit").firstOrNull()?.optJSONObject("artist")?.id()
            ?: throw java.io.IOException("Artista sin identificador")
        val tags=ExternalRadioHttp.lb("metadata/recording/",mapOf("recording_mbids" to seedId,"inc" to "artist tag"))
        seedGenres=tags.optJSONObject(seedId).radioTags().genres
        if(seedGenres.isEmpty()) throw java.io.IOException("Sin género verificable para la canción")
        val data=ExternalRadioHttp.lb("lb-radio/artist/$artistId",mapOf(
            "mode" to if(mode==SmartRadioMode.DISCOVER) "medium" else "easy",
            "max_similar_artists" to "20","max_recordings_per_artist" to "15",
            "pop_begin" to if(mode==SmartRadioMode.DISCOVER) "25" else "65","pop_end" to "100"))
        ids=data.radioIds().filterNot { it.id==seedId }
    }
    private suspend fun fetchBatch():Boolean {
        val batch=ids.orEmpty().drop(cursor).take(20)
        if(batch.isEmpty())return false
        val idQuery=batch.joinToString(" OR ") { "rid:${it.id}" }
        val mb=ExternalRadioHttp.mb("($idQuery) AND status:official AND video:false",20)
        val tags=ExternalRadioHttp.lb("metadata/recording/",mapOf("recording_mbids" to batch.joinToString(","){it.id},"inc" to "artist tag"))
        val rows=mb.items("recordings").associateBy { it.id() }
        for(entry in batch) {
            val rec=rows[entry.id] ?: continue
            val tag=tags.optJSONObject(entry.id).radioTags()
            val albums=rec.officialAlbums()
            if(albums.isEmpty() || !ExternalRadioRules.genreMatch(seedGenres,tag.genres) ||
                !ExternalRadioRules.moodMatch(mode,tag.all))continue
            val title=rec.optString("title"); val artist=rec.credit()
            if(title.isNotBlank()&&artist.isNotBlank())ready.add(RadioRecord(entry.id,title,artist,albums,tag.all))
        }
        cursor+=batch.size
        return true
    }
    suspend fun tracks(existing:List<Song>,limit:Int,policy:SmartRadioAudioPolicy,known:List<Song>,liked:Set<String>,disliked:Set<String>):List<Song> {
        if(limit<=0)return emptyList()
        val deadline=SystemClock.elapsedRealtime()+30_000L
        val protected=existing+seed+(if(mode==SmartRadioMode.DISCOVER)known else emptyList())
        val blockedIds=withContext(Dispatchers.Default) { protected.mapTo(HashSet()) { it.videoId } }
        val blockedKeys=withContext(Dispatchers.Default) { protected.mapTo(HashSet()) { ExternalRadioRules.key(it.title) to ExternalRadioRules.key(it.artist) } }
        val selected=ArrayList<Song>()
        fun add(song:Song) {
            if(selected.size>=limit || song.videoId in disliked || (mode==SmartRadioMode.DISCOVER&&song.videoId in liked) ||
                !policy.acceptsEdition(song) || song.videoId in blockedIds ||
                (ExternalRadioRules.key(song.title) to ExternalRadioRules.key(song.artist)) in blockedKeys ||
                selected.any { QueueBuilder.isSameRecording(it,song) })return
            selected.add(song)
        }
        initialize()
        resolved.values.forEach(::add)
        var batches=0
        var lookups=0
        while(selected.size<limit && SystemClock.elapsedRealtime()<deadline && lookups<28) {
            val candidate=ready.firstOrNull { it.id !in resolved && it.id !in rejected }
            if(candidate==null) {
                if(batches++>=3 || deadline-SystemClock.elapsedRealtime()<5000L)break
                val fetched=try { fetchBatch() } catch(e:CancellationException) { throw e }
                    catch(e:Exception) { if(selected.isEmpty()) throw e else false }
                if(!fetched)break
                continue
            }
            if(!policy.allowLive && candidate.tags.any { it=="live" || it=="live recording" } ||
                !policy.allowRemixes && "remix" in candidate.tags || "cover" in candidate.tags) {
                rejected.add(candidate.id); continue
            }
            lookups++
            val remaining=(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(1L)
            val results=withTimeoutOrNull(minOf(3500L,remaining)) {
                YtMusicRepository.search("${candidate.title} ${candidate.artist}",SearchFilter.SONGS).getOrThrow()
            } ?: break
            val match=results.filterIsInstance<SearchResult.Track>().map { it.song }.firstOrNull {
                ExternalRadioRules.sameIdentity(candidate.title,candidate.artist,candidate.albums,it) && policy.acceptsEdition(it)
            }
            if(match==null) rejected.add(candidate.id) else { resolved[candidate.id]=match; add(match) }
        }
        return selected
    }
}
