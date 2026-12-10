package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** A station has an immutable seed. Cache and continuation belong to this one filter only. */
internal class SmartRadioStation(val seed: Song, val mode: SmartRadioMode) {
    private val candidates = LinkedHashMap<String, Song>()
    private val visited = HashSet<String>()
    private var continuation: String? = null
    private var initialized = false
    private var filtered = false
    private var video = false
    private var evidence: List<Song> = emptyList()
    private var known: List<Song> = emptyList()
    private var evidenceReady = false
    private val moodPages = ArrayDeque<String>()
    private var moodContinuation: String? = null
    private val artistIds = HashSet<String>()
    private val used = LinkedHashMap<String, Song>()

    fun markQueued(songs: List<Song>) {
        songs.forEach { used[it.videoId] = it }
        // Keep a bounded recent record in addition to the live queue.
        while (used.size > 2000) used.remove(used.keys.first())
    }

    private fun add(songs: List<Song>) {
        songs.forEach { candidates[it.videoId] = it }
        while (candidates.size > 1000) candidates.remove(candidates.keys.first())
    }

    suspend fun tracks(existing: List<Song>, limit: Int): List<Song> {
        if (limit <= 0) return emptyList()
        if (!initialized) {
            val id = youtubeSeedFor(seed) ?: return emptyList()
            video = seed.isVideo && id == seed.videoId && !MusicOnlyPlayback.isActive()
            val page = YtMusicRepository.radioPage(id, video).getOrThrow()
            val chip = page.filters.firstOrNull { SmartRadioRanker.matches(mode, it.label) }
            val chosen = if (chip != null && mode != SmartRadioMode.ALL) {
                YtMusicRepository.radioFilteredPage(id, chip, video).getOrNull()?.takeIf { it.songs.isNotEmpty() }
            } else null
            filtered = chosen != null
            val initial = chosen ?: page
            add(initial.songs)
            continuation = initial.continuation
            initialized = true
        }
        val ratings = LikeState.overrides.value
        if (!filtered && mode == SmartRadioMode.DISCOVER && !evidenceReady) {
            // History only excludes tracks; it never supplies candidates.
            known = ListeningStats.summary(ReplayPeriod.ALL_TIME).songs.map { it.song }
            if (com.music.bitchord.data.innertube.Innertube.cookie != null) {
                known += withTimeoutOrNull(4000L) { YtMusicRepository.recentHistory().getOrNull() }.orEmpty()
            }
            evidenceReady = true
        }
        if (!filtered && mode.isMood && !evidenceReady) {
            val categories = YtMusicRepository.moodAndGenres().getOrThrow().flatMap { it.items }
                .filter { SmartRadioRanker.matches(mode, it.title) }
            val playlists = categories.take(2).flatMap { category ->
                YtMusicRepository.moodGenreShelves(category.browseId, category.params).getOrThrow()
                    .flatMap { it.items }.mapNotNull { it.browseId }.filter { it.startsWith("VL") }
            }.distinct().take(12)
            moodPages.addAll(playlists)
            evidenceReady = true
        }
        suspend fun addEvidence() {
            if (filtered) return
            if (mode == SmartRadioMode.POPULAR) {
                val ids = (listOfNotNull(seed.artistId) + candidates.values.mapNotNull { it.artistId })
                    .distinct().filterNot { it in artistIds }.take(3)
                for (id in ids) {
                    val result = withTimeoutOrNull(4000L) { YtMusicRepository.artistLanding(id).getOrNull() } ?: continue
                    artistIds.add(id)
                    evidence = (evidence + result.songs.take(10)).distinctBy { it.videoId }.takeLast(2000)
                }
            } else if (mode.isMood) {
                repeat(3) {
                    val token = moodContinuation
                    val browse = if (token == null) moodPages.firstOrNull() else null
                    if (token == null && browse == null) return
                    val page = withTimeoutOrNull(4000L) {
                        if (token != null) YtMusicRepository.moreSongs(token).getOrNull()
                        else YtMusicRepository.browseSongs(browse!!).getOrNull()
                    } ?: return
                    if (browse != null) moodPages.removeFirst()
                    evidence = (evidence + page.songs).distinctBy { it.videoId }.takeLast(4000)
                    moodContinuation = page.continuation?.takeIf { it != token }
                }
            }
        }
        fun pick() = SmartRadioRanker.select(mode, seed, existing + used.values, candidates.values.toList(), known,
            ratings.filterValues { it == LikeStatus.LIKE }.keys, ratings.filterValues { it == LikeStatus.DISLIKE }.keys,
            evidence, limit, video, moodEvidence = evidence, serverFiltered = filtered)
        var result = pick()
        repeat(4) {
            if (result.size >= limit) return result
            addEvidence()
            result = pick()
            if (result.size >= limit) return result
            val token = continuation
            if (token != null && token !in visited) {
                val page = withTimeoutOrNull(6000L) { YtMusicRepository.radioMore(token, video).getOrNull() }
                if (page != null) {
                    visited.add(token)
                    add(page.songs)
                    continuation = page.continuation?.takeIf { it !in visited }
                } else return result
            } else if (filtered || (!mode.isMood && mode != SmartRadioMode.POPULAR)) return result
            result = pick()
        }
        return result
    }
}
