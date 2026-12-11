package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.CancellationException
import com.music.bitchord.data.RadioPreferenceMemory
import kotlinx.coroutines.withContext
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull

internal class NativeRadioException(val userMessage:String):java.io.IOException(userMessage)

internal object NativeRadioRules {
    fun newAnchor(seed: Song, current: Song): Boolean =
        current.queueTier != com.music.bitchord.data.model.QueueTier.AUTOPLAY &&
            (seed.videoId != current.videoId ||
                (seed.queueEntryId != null && current.queueEntryId != null && seed.queueEntryId != current.queueEntryId))

    fun ordered(rows: List<Song>, protected: List<Song>, disliked: Set<String>, policy: SmartRadioAudioPolicy): List<Song> {
        val taken = protected.toMutableList()
        val out = ArrayList<Song>()
        for (row in rows) {
            if (row.videoId in disliked || !policy.acceptsEdition(row) ||
                taken.any { QueueBuilder.isSameRecording(it, row) }) continue
            out.add(row)
            taken.add(row)
        }
        return out
    }
}

/** A station has an immutable seed. Cache and continuation belong to this one filter only. */
internal class SmartRadioStation(val seed: Song, val mode: SmartRadioMode,
    val categoryId: String = "all",
    private val nativeFilter: InnertubeParser.RadioFilter? = null,
    private val filterSeedId: String? = null,
    inheritedFilters: List<InnertubeParser.RadioFilter> = emptyList(),
) {
    var nativeFilters = inheritedFilters
        private set
    var nativeSeedId: String? = filterSeedId
        private set
    val categoryLabel: String get() = SoundalikeCategories.labels[categoryId] ?: nativeFilter?.label ?: if(mode == SmartRadioMode.ALL) "Todo" else mode.label
    private val soundalike = SoundalikeRadioStation(seed)
    var soundalikeActive = false
        private set
    private val candidates = LinkedHashMap<String, Song>()
    private val visited = HashSet<String>()
    private var continuation: String? = null
    private var initialized = false
    private var video = false
    private var relatedFallback = false
    private var hybridLabel = "BitChord Intelligence"
    fun sourceLabel() = if (soundalikeActive) hybridLabel else if (relatedFallback) "YouTube Music · radio relacionada" else "YouTube Music"
    private val used = LinkedHashMap<String, Song>()
    private val rejectedNative = HashSet<String>()

    fun markQueued(songs: List<Song>) {
        songs.forEach { used[it.videoId] = it }
        if(soundalikeActive) soundalike.noteQueued(songs)
        // Keep a bounded recent record in addition to the live queue.
        while (used.size > 2000) used.remove(used.keys.first())
    }

    private fun add(songs: List<Song>) {
        songs.forEach { candidates[it.videoId] = it }
        while (candidates.size > 1000) candidates.remove(candidates.keys.first())
    }

    fun ownsSuggestion(song: Song): Boolean = song.queueEntryId != null &&
        used.values.any { it.queueEntryId == song.queueEntryId }

    suspend fun tracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy,
        quickStart: Boolean = false, current: Song = seed): List<Song> {
        if (limit <= 0) return emptyList()
        soundalikeActive = audioPolicy.externalEngine
        if (!soundalikeActive) {
            if (SoundalikeCategories.isLocal(categoryId)) throw NativeRadioException("Cambia a Todo para usar la radio nativa.")
            return nativeTracks(existing,limit,audioPolicy).filterNot(RadioPreferenceMemory::blocked)
        }
        val discovery = categoryId == "sa-discover" || mode == SmartRadioMode.DISCOVER
        val known = if(discovery) ListeningStats.summary(ReplayPeriod.ALL_TIME).songs.map { it.song } else emptyList()
        val protected = existing + used.values + known
        val disliked = LikeState.overrides.value.filterValues { it == LikeStatus.DISLIKE }.keys
        suspend fun safe(block:suspend ()->List<Song>):List<Song> = try { block() }
            catch(e:CancellationException) { throw e } catch(_:Exception) { emptyList() }
        val (native,similar) = supervisorScope {
            // Deadlines live INSIDE the generators so an incomplete batch can
            // still return its accepted rows rather than being cancelled wholesale.
            val n=async { safe { nativeTracks(protected, if(quickStart) 18 else maxOf(32,limit),audioPolicy,
                if(quickStart) 9000L else 16000L) } }
            val a=async { safe { soundalike.tracks(
                if(nativeFilter!=null) "all" else categoryId, if(nativeFilter!=null) SmartRadioMode.ALL else mode,
                protected,disliked,if(quickStart) 10 else maxOf(20,limit),audioPolicy,quickStart,current) } }
            n.await() to a.await()
        }
        hybridLabel = when {
            native.isNotEmpty() && similar.isNotEmpty() -> "BitChord · YouTube Music + Soundalike"
            native.isNotEmpty() -> "BitChord · YouTube Music (respaldo)"
            similar.isNotEmpty() -> "BitChord · Soundalike (respaldo)"
            else -> "BitChord · sin coincidencias"
        }
        val selected=HybridRadioIntelligence.select(seed, native, similar, protected, disliked, categoryId,
            audioPolicy,limit,nativeFilter!=null,quickStart,appliedNativeCategory)
        android.util.Log.i("SmartRadio","category=$categoryId native=${native.size} soundalike=${similar.size} accepted=${selected.size} strict=${audioPolicy.strictGenre}")
        return selected
    }

    private var appliedNativeCategory=false
    private fun categoryMatches(label:String):Boolean {
        val key=SmartRadioRanker.normalize(label)
        return when(categoryId) {
            "sa-known" -> key in setOf("familiar","known","conocidas","canciones conocidas","familiar music","familiar songs","popular","populares")
            "sa-similar" -> key in setOf("similar","similares","related","relacionadas","canciones similares")
            "sa-discover" -> key in setOf("discover","discovery","por descubrir","descubrir","discover new music","unfamiliar","new music")
            else -> false
        }
    }
    private suspend fun nativeTracks(existing: List<Song>,limit:Int,audioPolicy:SmartRadioAudioPolicy,budgetMs:Long=30000L):List<Song> {
        val deadline = SystemClock.elapsedRealtime() + budgetMs
        fun remaining() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        suspend fun <T> request(maxMs: Long = 4000L, block: suspend () -> T): T? {
            val budget = minOf(maxMs, remaining())
            return if (budget > 0) withTimeoutOrNull(budget) { block() } else null
        }
        if (!initialized) {
            val id = filterSeedId ?: request { youtubeSeedFor(seed) } ?: return emptyList()
            nativeSeedId = id
            video = seed.isVideo && id == seed.videoId && !MusicOnlyPlayback.isActive() && !audioPolicy.preferStudio && audioPolicy.allowVideos
            val preferAudio = audioPolicy.preferStudio || !audioPolicy.allowVideos
            val initial = if (nativeFilter != null) {
                request(9000L) { YtMusicRepository.radioFilteredPage(id, nativeFilter, video, preferAudio).getOrThrow() }
                    ?.also { appliedNativeCategory=true }
                    ?: throw NativeRadioException("YouTube Music tardó demasiado en aplicar el filtro.")
            } else {
                val page = request(10000L) { YtMusicRepository.classicRadioPage(id, video, preferAudio).getOrThrow() }
                    ?: throw NativeRadioException("YouTube Music tardó demasiado en iniciar la radio.")
                nativeFilters = page.filters
                val chip = page.filters.firstOrNull { categoryMatches(it.label) || SmartRadioRanker.matches(mode, it.label) }
                when {
                    chip != null -> request(6000L) { YtMusicRepository.radioFilteredPage(id, chip, video, preferAudio).getOrThrow() }
                        ?.also { appliedNativeCategory=true }
                        ?: if(mode == SmartRadioMode.ALL) page else throw NativeRadioException("YouTube Music tardó demasiado en aplicar el filtro.")
                    mode == SmartRadioMode.ALL -> page
                    mode == SmartRadioMode.SIMILAR -> { relatedFallback = true; page }
                    else -> throw NativeRadioException("YouTube Music no ofrece el filtro ${mode.label} para esta canción.")
                }
            }
            // The provider selects the candidates. Do not intersect mood playlists or import history.
            add(initial.songs)
            continuation = initial.continuation
            initialized = true
        }
        val ratings = LikeState.overrides.value
        val disliked = ratings.filterValues { it == LikeStatus.DISLIKE }.keys
        val protected = existing + used.values + seed
        val selected = ArrayList<Song>()
        var conversions = 0
        var pages = 0
        val examined = HashSet<String>()
        while (selected.size < limit && remaining() > 0) {
            val snapshot = candidates.values.filter { it.videoId !in examined && it.videoId !in rejectedNative }
            val eligible = withContext(Dispatchers.Default) {
                NativeRadioRules.ordered(snapshot, protected + selected, disliked, audioPolicy)
            }
            for (original in eligible) {
                if (selected.size >= limit || remaining() <= 0) break
                examined.add(original.videoId)
                var song = original
                if (audioPolicy.isVideo(song) && (audioPolicy.preferStudio || !audioPolicy.allowVideos)) {
                    val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                    val audio = cached ?: if (conversions < 4) {
                        conversions++
                        request(1600L) { YtMusicRepository.resolveAudio(song) }
                    } else null
                    if (audio != null && !audioPolicy.isVideo(audio) && audioPolicy.acceptsEdition(audio) &&
                        QueueBuilder.isSameRecording(song, audio)) song = audio
                    else if (!audioPolicy.allowVideos) {
                        // Do not permanently reject a row solely because this batch exhausted its lookup budget.
                        if (audio != null) rejectedNative.add(original.videoId)
                        continue
                    }
                }
                if (song.videoId in disliked || RadioPreferenceMemory.blocked(song) || !audioPolicy.acceptsEdition(song)) continue
                val duplicate = withContext(Dispatchers.Default) {
                    (protected + selected).any { QueueBuilder.isSameRecording(it, song) }
                }
                if (!duplicate) selected.add(song)
            }
            if (selected.size >= limit || remaining() <= 0) break
            val token = continuation ?: break
            if (token in visited || pages++ >= 5) break
            val page = try {
                request(6000L) {
                    YtMusicRepository.radioMore(token, video, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrNull()
                }
            } catch(e:CancellationException) { throw e } catch(_:Exception) { null }
                ?: break
            visited.add(token)
            add(page.songs)
            continuation = page.continuation?.takeIf { it !in visited }
        }
        return selected
    }
}
