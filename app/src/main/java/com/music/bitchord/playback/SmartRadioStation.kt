package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

/** Raw first pages only; cache is scoped to a station family and exact endpoint. */
internal class NativeRadioPageCache(private val maxEntries: Int = 12, private val ttlMs: Long = 120_000L) {
    internal data class Key(val seedId: String, val filter: InnertubeParser.RadioFilter?, val video: Boolean, val audio: Boolean)
    private data class Entry(val page: InnertubeParser.RadioPage, val at: Long)
    private val entries = LinkedHashMap<Key, Entry>(16, .75f, true)
    @Synchronized fun get(key: Key, now: Long): InnertubeParser.RadioPage? {
        val entry = entries[key] ?: return null
        if (now - entry.at !in 0L until ttlMs) { entries.remove(key); return null }
        return entry.page
    }
    @Synchronized fun put(key: Key, page: InnertubeParser.RadioPage, now: Long) {
        if (page.songs.isEmpty() && page.filters.isEmpty()) return
        entries[key] = Entry(page, now)
        while (entries.size > maxEntries.coerceAtLeast(1)) entries.remove(entries.keys.first())
    }
}

/** A station has an immutable seed. Cache and continuation belong to this one filter only. */
internal class SmartRadioStation(val seed: Song, val mode: SmartRadioMode,
    val categoryId: String = "all",
    private val nativeFilter: InnertubeParser.RadioFilter? = null,
    private val filterSeedId: String? = null,
    inheritedFilters: List<InnertubeParser.RadioFilter> = emptyList(),
    internal val pageCache: NativeRadioPageCache = NativeRadioPageCache(),
) {
    var nativeFilters = inheritedFilters
        private set
    var nativeSeedId: String? = filterSeedId
        private set
    val categoryLabel: String get() = nativeFilter?.label ?: if(mode == SmartRadioMode.ALL) "Todo" else mode.label
    private val loadLock = Mutex()
    var batchStatus: String = ""
        private set
    val hasLoadedCategories: Boolean get() = initialized
    private val candidates = LinkedHashMap<String, Song>()
    private val visited = HashSet<String>()
    private var continuation: String? = null
    private var bufferedPage: Pair<String, InnertubeParser.RadioPage>? = null
    private var activeEndpoint: InnertubeParser.RadioFilter? = nativeFilter
    private var nextRefreshAt = 0L
    private var refreshesWithoutProgress = 0
    var hasMoreWork = true
        private set
    private var initialized = false
    private var video = false
    private var relatedFallback = false
    fun sourceLabel() = if (relatedFallback) "YouTube Music · radio relacionada" else "YouTube Music"
    private val used = LinkedHashMap<String, Song>()
    private val rejectedNative = HashSet<String>()

    fun markQueued(songs: List<Song>) {
        songs.forEach { used[it.videoId] = it }
        // Keep a bounded recent record in addition to the live queue.
        while (used.size > 2000) used.remove(used.keys.first())
    }

    /** Warm only the next page of this category; do not consume its cursor. */
    suspend fun prefetchNextPage(policy: SmartRadioAudioPolicy) = loadLock.withLock {
        val token = continuation ?: return@withLock
        if (token in visited || bufferedPage?.first == token) return@withLock
        if (candidates.values.count { it.videoId !in used && it.videoId !in rejectedNative } > 24) return@withLock
        val page = withTimeoutOrNull(5500L) {
            YtMusicRepository.radioMore(token, video, policy.preferStudio || !policy.allowVideos).getOrNull()
        } ?: return@withLock
        bufferedPage = token to page
    }

    private fun add(songs: List<Song>) {
        songs.forEach { candidates[it.videoId] = it }
        while (candidates.size > 1000) candidates.remove(candidates.keys.first())
    }

    suspend fun tracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy): List<Song> =
        loadLock.withLock { loadTracks(existing, limit, audioPolicy) }

    private suspend fun loadTracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy): List<Song> {
        if (limit <= 0) return emptyList()
        batchStatus = ""
        val deadline = SystemClock.elapsedRealtime() + 30_000L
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
            suspend fun firstPage(filter: InnertubeParser.RadioFilter?): InnertubeParser.RadioPage {
                val cacheKey = NativeRadioPageCache.Key(id, filter, video, preferAudio)
                pageCache.get(cacheKey, SystemClock.elapsedRealtime())?.let { return it }
                val response = request(10000L) {
                    if (filter == null) YtMusicRepository.classicRadioPage(id, video, preferAudio).getOrThrow()
                    else YtMusicRepository.radioFilteredPage(id, filter, video, preferAudio).getOrThrow()
                } ?: throw NativeRadioException("YouTube Music tardó demasiado en cargar la categoría.")
                pageCache.put(cacheKey, response, SystemClock.elapsedRealtime())
                return response
            }
            val initial = if (nativeFilter != null) {
                firstPage(nativeFilter)
            } else {
                val page = firstPage(null)
                nativeFilters = page.filters
                val chip = page.filters.firstOrNull { SmartRadioRanker.matches(mode, it.label) }
                when {
                    mode == SmartRadioMode.ALL -> page
                    chip != null -> { activeEndpoint = chip; firstPage(chip) }
                    mode == SmartRadioMode.SIMILAR -> { relatedFallback = true; page }
                    else -> throw NativeRadioException("YouTube Music no ofrece el filtro ${mode.label} para esta canción.")
                }
            }
            // The provider selects the candidates. Do not intersect mood playlists or import history.
            add(initial.songs)
            continuation = initial.continuation
            initialized = true
            nextRefreshAt = SystemClock.elapsedRealtime() + 120_000L
        }
        val ratings = LikeState.overrides.value
        val disliked = ratings.filterValues { it == LikeStatus.DISLIKE }.keys
        val protected = existing + used.values + seed
        val selected = ArrayList<Song>()
        var conversions = 0
        var pages = 0
        var deferredVideos = 0
        var continuationFailed = false
        var unknown = 0
        var incompatible = 0
        var artistBudget = 3
        var recordingBudget = 2
        var refreshAttempted = false
        val examined = HashSet<String>()
        while (selected.size < limit && remaining() > 0) {
            val snapshot = candidates.values.filter { it.videoId !in examined && it.videoId !in rejectedNative }
            val eligible = withContext(Dispatchers.Default) {
                NativeRadioRules.ordered(snapshot, protected + selected, disliked, audioPolicy)
            }
            if (audioPolicy.coherence != RadioCoherence.ORIGINAL && eligible.isNotEmpty()) {
                val batch = listOf(seed) + eligible.take(30)
                // At most three artist and two recording batches per load. Keep the playback deadline.
                repeat(minOf(artistBudget, (batch.size + 9) / 10)) {
                    if (remaining() > 6000L) {
                        artistBudget--
                        request(4500L) { NativeRadioMetadata.artists(batch) }
                    }
                }
                if (recordingBudget > 0 && remaining() > 9000L) {
                    recordingBudget--
                    request(4500L) { NativeRadioMetadata.recordings(batch) }
                }
            }
            for (original in eligible) {
                if (selected.size >= limit || remaining() <= 0) break
                examined.add(original.videoId)
                val decision = NativeRadioMetadata.decision(seed, original, categoryLabel, audioPolicy.coherence)
                if (!decision.accept) { incompatible++; continue }
                var song = original
                if (audioPolicy.isVideo(song) && (audioPolicy.preferStudio || !audioPolicy.allowVideos)) {
                    val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                    val audio = cached ?: if (conversions < 6) {
                        conversions++
                        request(1600L) { YtMusicRepository.resolveAudio(if (song.isVideo) song else song.copy(isVideo = true)) }
                    } else null
                    if (audio != null && !audioPolicy.isVideo(audio) && audioPolicy.acceptsEdition(audio) &&
                        QueueBuilder.isSameRecording(song, audio)) song = audio
                    else if (!audioPolicy.allowVideos) {
                        // Do not permanently reject a row solely because this batch exhausted its lookup budget.
                        if (audio != null) rejectedNative.add(original.videoId)
                        else deferredVideos++
                        continue
                    }
                }
                if (song.videoId in disliked || !audioPolicy.acceptsEdition(song)) continue
                val duplicate = withContext(Dispatchers.Default) {
                    (protected + selected).any { QueueBuilder.isSameRecording(it, song) }
                }
                if (!duplicate) {
                    if (decision.unknown) unknown++
                    selected.add(song)
                }
            }
            if (selected.size >= limit || remaining() <= 0) break
            val token = continuation
            if (token == null) {
                // An exhausted server cursor is not infinite. Refresh only this exact filter,
                // with a cooldown and at most two consecutive refreshes without progress.
                val now = SystemClock.elapsedRealtime()
                val id = nativeSeedId
                if (refreshAttempted || selected.isNotEmpty() || used.isEmpty() || id == null ||
                    now < nextRefreshAt || refreshesWithoutProgress >= 2 || remaining() < 7000L) break
                refreshAttempted = true
                refreshesWithoutProgress++
                nextRefreshAt = now + 120_000L
                val endpoint = activeEndpoint
                val renewed = request(6500L) {
                    val audio = audioPolicy.preferStudio || !audioPolicy.allowVideos
                    if (endpoint == null) YtMusicRepository.classicRadioPage(id, video, audio).getOrNull()
                    else YtMusicRepository.radioFilteredPage(id, endpoint, video, audio).getOrNull()
                } ?: break
                visited.clear()
                bufferedPage = null
                continuation = renewed.continuation
                add(renewed.songs)
                continue
            }
            if (token in visited || pages++ >= 7) break
            val page = bufferedPage?.takeIf { it.first == token }?.second ?: request(6000L) {
                YtMusicRepository.radioMore(token, video, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrNull()
            }
            bufferedPage = null
            if (page == null) { continuationFailed = true; break }
            visited.add(token)
            add(page.songs)
            continuation = page.continuation?.takeIf { it !in visited }
        }
        if (selected.isNotEmpty()) refreshesWithoutProgress = 0
        hasMoreWork = continuation != null || deferredVideos > 0 || continuationFailed || remaining() <= 0
        batchStatus = when {
            selected.size >= limit -> ""
            continuationFailed -> "No se pudo cargar otra página del servidor; puedes reintentar."
            remaining() <= 0 -> "Límite de espera alcanzado; puedes cargar más."
            deferredVideos > 0 -> "Algunos videos requieren una versión de audio equivalente; puedes cargar más."
            continuation == null -> "Sin más resultados nativos que cumplan las preferencias."
            else -> "Resultados parciales; puedes cargar más."
        }
        val qualityStatus = buildList {
            if (incompatible > 0) add("$incompatible descartadas por coherencia")
            if (unknown > 0) add("$unknown sin género confirmado")
        }.joinToString(" · ")
        if (qualityStatus.isNotBlank()) batchStatus = listOf(batchStatus,qualityStatus).filter { it.isNotBlank() }.joinToString(" · ")
        return selected
    }
}
