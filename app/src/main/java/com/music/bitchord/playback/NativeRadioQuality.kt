package com.music.bitchord.playback

import android.os.SystemClock
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale

/** Metadata evidence is deliberately separate from candidate generation. */
internal enum class RadioCoherence { ORIGINAL, BALANCED, STRICT }

internal object RadioQualityRules {
    fun key(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private val families = mapOf(
        "bachata" to "bachata", "bachata moderna" to "bachata", "bachata romantica" to "bachata",
        "salsa" to "salsa", "salsa romantica" to "salsa", "salsa dura" to "salsa",
        "merengue" to "merengue", "cumbia" to "cumbia", "cumbia peruana" to "cumbia",
        "cumbia sonidera" to "cumbia", "chicha" to "cumbia", "vallenato" to "vallenato",
        "reggaeton" to "reggaeton", "regueton" to "reggaeton", "latin trap" to "hip hop",
        "trap" to "hip hop", "hip hop" to "hip hop", "rap" to "hip hop",
        "bolero" to "bolero", "balada" to "ballad", "latin ballad" to "ballad",
        "rock" to "rock", "rock en espanol" to "rock", "rock en tu idioma" to "rock",
        "latin rock" to "rock", "pop rock" to "rock", "rock and roll" to "rock",
        "classic rock" to "rock", "hard rock" to "rock", "alternative rock" to "rock",
        "indie rock" to "rock", "progressive rock" to "rock", "gothic rock" to "rock",
        "punk" to "rock", "punk rock" to "rock", "post punk" to "rock", "grunge" to "rock",
        "metal" to "metal", "heavy metal" to "metal", "power metal" to "metal",
        "symphonic metal" to "metal", "progressive metal" to "metal", "thrash metal" to "metal",
        "death metal" to "metal", "black metal" to "metal", "alternative metal" to "metal",
        "folk metal" to "metal", "nu metal" to "metal", "metalcore" to "metal",
        "pop" to "pop", "latin pop" to "pop", "pop latino" to "pop", "dance pop" to "pop",
        "indie pop" to "pop", "k pop" to "pop", "j pop" to "pop", "synthpop" to "new wave",
        "synth pop" to "new wave", "new wave" to "new wave", "new romantic" to "new wave",
        "electronic" to "electronic", "electronica" to "electronic", "house" to "electronic",
        "techno" to "electronic", "trance" to "electronic", "edm" to "electronic",
        "drum and bass" to "electronic", "dubstep" to "electronic", "ambient" to "ambient",
        "downtempo" to "ambient", "disco" to "disco", "funk" to "funk", "soul" to "soul",
        "r b" to "soul", "r and b" to "soul", "rhythm and blues" to "soul",
        "jazz" to "jazz", "blues" to "blues", "country" to "country", "folk" to "folk",
        "reggae" to "reggae", "dancehall" to "reggae", "ska" to "reggae",
        "regional mexicano" to "regional", "mariachi" to "regional", "banda" to "regional",
        "norteno" to "regional", "ranchera" to "regional", "tango" to "tango",
        "classical" to "classical", "clasica" to "classical", "flamenco" to "flamenco",
        "gospel" to "gospel", "afrobeat" to "afrobeat", "afrobeats" to "afrobeat",
        "bossa nova" to "bossa nova", "samba" to "samba"
    )
    private val broad = setOf("pop","rock","metal","electronic","hip hop")
    private val close = setOf(setOf("rock","metal"), setOf("rock","new wave"),
        setOf("new wave","pop"), setOf("soul","funk"), setOf("funk","disco"),
        setOf("soul","blues"), setOf("jazz","blues"))
    fun explicitGenre(label: String): Set<String> = key(label).takeIf { it in families }?.let(::setOf).orEmpty()
    fun genres(tags: List<Pair<String, Int>>): Set<String> {
        val ordered = tags.map { key(it.first) to it.second }
            .filter { it.first in families && it.second > 0 }.sortedByDescending { it.second }
        if (ordered.isEmpty()) return emptySet()
        val cutoff = ordered.first().second / 2.0
        val strong = ordered.filter { it.second >= cutoff }.map { it.first }.distinct().take(4)
        val specific = strong.filterNot { it in broad }
        return (specific.ifEmpty { strong }).toSet()
    }
    enum class Verdict { MATCH, UNKNOWN, MISMATCH }
    fun compare(target: Set<String>, candidate: Set<String>, mode: RadioCoherence): Verdict {
        if (mode == RadioCoherence.ORIGINAL) return Verdict.MATCH
        if (target.isEmpty() || candidate.isEmpty()) return Verdict.UNKNOWN
        if (target.any { it in candidate }) return Verdict.MATCH
        for (a in target) for (b in candidate) {
            val fa = families[a] ?: continue
            val fb = families[b] ?: continue
            if (fa == fb && (mode == RadioCoherence.BALANCED || a in broad || b in broad)) return Verdict.MATCH
            if (mode == RadioCoherence.BALANCED && setOf(fa,fb) in close) return Verdict.MATCH
        }
        return Verdict.MISMATCH
    }
    fun accepts(verdict: Verdict, mode: RadioCoherence) =
        verdict == Verdict.MATCH || (verdict == Verdict.UNKNOWN && mode != RadioCoherence.STRICT)
    fun coverTags(tags: List<Pair<String, Int>>) = tags.any {
        it.second > 0 && key(it.first) in setOf("cover","covers","cover version","karaoke","tribute","tribute band")
    }
    fun repeatedSeedTitle(seed: Song, song: Song): Boolean =
        key(seed.title).isNotBlank() && key(seed.title) == key(song.title) &&
            key(seed.artist).isNotBlank() && key(seed.artist) != key(song.artist)
}

internal data class RadioQualityEvidence(val genres: Set<String> = emptySet(), val cover: Boolean = false)
internal data class RadioQualityDecision(val accept: Boolean, val unknown: Boolean = false)

/**
 * Public MusicBrainz metadata, batched search (not a recommendation engine).
 * No history, account information, credentials or audio is submitted. Successful
 * lookups, including missing/ambiguous records, are cached with bounded memory.
 */
internal object NativeRadioMetadata {
    private data class Timed(val evidence: RadioQualityEvidence, val at: Long)
    private val gate = Mutex()
    private val cache = LinkedHashMap<String, Timed>(128,.75f,true)
    private var nextRequest = 0L
    private var blockedUntil = 0L
    private const val TTL = 6 * 60 * 60 * 1000L
    private fun artistKey(song: Song) = "a:" + RadioQualityRules.key(song.artist)
    private fun recordingKey(song: Song) = "r:" + RadioQualityRules.key(song.artist) + "|" + RadioQualityRules.key(song.title)
    @Synchronized private fun get(key: String): RadioQualityEvidence? {
        val v = cache[key] ?: return null
        if (SystemClock.elapsedRealtime() - v.at >= TTL) { cache.remove(key); return null }
        return v.evidence
    }
    @Synchronized private fun put(key: String, evidence: RadioQualityEvidence) {
        cache[key] = Timed(evidence,SystemClock.elapsedRealtime())
        while (cache.size > 600) cache.remove(cache.keys.first())
    }
    private fun quote(s: String) = "\"" + s.take(180).replace("\\","\\\\").replace("\"","\\\"") + "\""
    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.tags() = (optJSONArray("tags").objects() + optJSONArray("genres").objects())
        .map { it.optString("name") to it.optInt("count") }
    private fun JSONObject.credit() = optJSONArray("artist-credit").objects().joinToString("") {
        it.optString("name",it.optJSONObject("artist")?.optString("name").orEmpty()) + it.optString("joinphrase")
    }
    private fun request(entity: String, query: String): JSONObject? {
        val url = URL("https://musicbrainz.org/ws/2/$entity/?fmt=json&limit=100&query=" +
            URLEncoder.encode(query,"UTF-8"))
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 2500
            connection.readTimeout = 3000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent","BitChord-DJ/6.0 (https://github.com/mvp-god/BitLossles-DJ)")
            connection.setRequestProperty("Accept","application/json")
            if (connection.responseCode != 200) return null
            val body = connection.inputStream.bufferedReader().use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    if (result.length + n > 2_000_000) return null
                    result.append(buffer,0,n)
                }
                result.toString()
            }
            return JSONObject(body)
        } finally { connection.disconnect() }
    }
    private suspend fun query(entity: String, text: String): JSONObject? = gate.withLock {
        val now = SystemClock.elapsedRealtime()
        if (now < blockedUntil) return@withLock null
        delay((nextRequest - now).coerceAtLeast(0))
        nextRequest = SystemClock.elapsedRealtime() + 1150L
        val response = try { withContext(Dispatchers.IO) { request(entity,text) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        if (response == null) blockedUntil = SystemClock.elapsedRealtime() + 30_000L
        response
    }
    /** One bounded query per invocation; unknown records are never assumed incompatible. */
    suspend fun artists(songs: List<Song>) {
        val missing = songs.distinctBy(::artistKey).filter { it.artist.isNotBlank() && get(artistKey(it)) == null }.take(10)
        if (missing.isEmpty()) return
        val response = query("artist",missing.joinToString(" OR ") { "artist:" + quote(it.artist) }) ?: return
        val rows = response.optJSONArray("artists").objects()
        for (song in missing) {
            val matches = rows.filter { RadioQualityRules.key(it.optString("name")) == RadioQualityRules.key(song.artist) }
                .distinctBy { it.optString("id") }
            // Homonymous artists cannot be reliably resolved by name alone.
            val tags = matches.singleOrNull()?.tags().orEmpty()
            put(artistKey(song),RadioQualityEvidence(RadioQualityRules.genres(tags),RadioQualityRules.coverTags(tags)))
        }
    }
    suspend fun recordings(songs: List<Song>) {
        val missing = songs.distinctBy(::recordingKey)
            .filter { it.artist.isNotBlank() && it.title.isNotBlank() && get(recordingKey(it)) == null }.take(6)
        if (missing.isEmpty()) return
        val response = query("recording",missing.joinToString(" OR ") {
            "(recording:" + quote(it.title) + " AND artist:" + quote(it.artist) + ")"
        }) ?: return
        val rows = response.optJSONArray("recordings").objects()
        for (song in missing) {
            val matches = rows.filter { RadioQualityRules.key(it.optString("title")) == RadioQualityRules.key(song.title) &&
                RadioQualityRules.key(it.credit()) == RadioQualityRules.key(song.artist) }
            val tagged = matches.map { it.tags() }.filter { it.isNotEmpty() }
            val genres = tagged.map { RadioQualityRules.genres(it) }.filter { it.isNotEmpty() }
            // Conflicting editions are not proof of a cover; only unanimous tagged matches.
            val common = genres.firstOrNull()?.let { first -> genres.fold(first) { a,b -> a.intersect(b) } }.orEmpty()
            put(recordingKey(song),RadioQualityEvidence(common,
                matches.isNotEmpty() && matches.all { RadioQualityRules.coverTags(it.tags()) }))
        }
    }
    fun evidence(song: Song): RadioQualityEvidence {
        val track = get(recordingKey(song)) ?: RadioQualityEvidence()
        val artist = get(artistKey(song)) ?: RadioQualityEvidence()
        return RadioQualityEvidence(track.genres.ifEmpty { artist.genres }, track.cover || artist.cover)
    }
    fun decision(seed: Song, song: Song, label: String, mode: RadioCoherence): RadioQualityDecision {
        if (mode == RadioCoherence.ORIGINAL) return RadioQualityDecision(true)
        val candidate = evidence(song)
        if (candidate.cover || RadioQualityRules.repeatedSeedTitle(seed,song)) return RadioQualityDecision(false)
        val target = RadioQualityRules.explicitGenre(label).ifEmpty { evidence(seed).genres }
        val verdict = RadioQualityRules.compare(target,candidate.genres,mode)
        return RadioQualityDecision(RadioQualityRules.accepts(verdict,mode),verdict == RadioQualityRules.Verdict.UNKNOWN)
    }
}
