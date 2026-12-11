package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull

/** A station has an immutable seed. Cache and continuation belong to this one filter only. */
internal class SmartRadioStation(val seed: Song, val mode: SmartRadioMode) {
    private val external = LastFmRadioStation(seed,mode)
    private var localDiscoveryKnown: List<Song>? = null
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
    private val moodVisited = HashSet<String>()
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

    suspend fun tracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy): List<Song> {
        if (limit <= 0) return emptyList()
        val lastFmKey = com.music.bitchord.data.settings.AppSettings.lastfmApiKey.value.trim()
        if (audioPolicy.externalEngine && lastFmKey.isNotBlank()) {
            val ratings = LikeState.overrides.value
            val known = if (mode == SmartRadioMode.DISCOVER) {
                localDiscoveryKnown ?: ListeningStats.summary(ReplayPeriod.ALL_TIME).songs.map { it.song }
                    .also { localDiscoveryKnown = it }
            } else emptyList()
            return external.tracks(lastFmKey,existing + used.values,limit,audioPolicy,known,
                ratings.filterValues { it == LikeStatus.LIKE }.keys,
                ratings.filterValues { it == LikeStatus.DISLIKE }.keys)
        }
        val deadline = SystemClock.elapsedRealtime() + if (mode.isMood) 12_000L else 35_000L
        fun remaining() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        suspend fun <T> request(maxMs: Long = 4000L, block: suspend () -> T): T? {
            val budget = minOf(maxMs, remaining())
            return if (budget > 0) withTimeoutOrNull(budget) { block() } else null
        }
        if (!initialized) {
            val id = request { youtubeSeedFor(seed) } ?: return emptyList()
            video = seed.isVideo && id == seed.videoId && !MusicOnlyPlayback.isActive() && !audioPolicy.preferStudio && audioPolicy.allowVideos
            val page = request(6000L) { YtMusicRepository.radioPage(id, video, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrThrow() } ?: return emptyList()
            val chip = page.filters.firstOrNull { SmartRadioRanker.matches(mode, it.label) }
            val chosen = if (chip != null && mode != SmartRadioMode.ALL) {
                request { YtMusicRepository.radioFilteredPage(id, chip, video, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrNull() }?.takeIf { it.songs.isNotEmpty() }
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
            val categories = request { YtMusicRepository.moodAndGenres().getOrThrow() }
                ?.flatMap { it.items }?.filter { SmartRadioRanker.matches(mode, it.title) }
                ?: return emptyList()
            var complete = true
            val playlists = mutableListOf<String>()
            for (category in categories.take(2)) {
                val shelves = request { YtMusicRepository.moodGenreShelves(category.browseId, category.params).getOrThrow() }
                if (shelves == null) { complete = false; break }
                playlists += shelves.flatMap { it.items }.mapNotNull { it.browseId }.filter { it.startsWith("VL") }
            }
            moodPages.addAll(playlists.distinct().filterNot { it in moodPages || "browse:$it" in moodVisited }.take(12))
            evidenceReady = complete
        }
        suspend fun addEvidence() {
            if (filtered) return
            if (mode.isMood) {
                repeat(2) {
                    if (remaining() <= 0L) return
                    val token = moodContinuation
                    val browse = if (token == null) moodPages.firstOrNull() else null
                    if (token == null && browse == null) return
                    val key = if (token != null) "token:$token" else "browse:$browse"
                    if (key in moodVisited) {
                        if (browse != null) moodPages.removeFirst()
                        else moodContinuation = null
                        return@repeat
                    }
                    val page = request {
                        if (token != null) YtMusicRepository.moreSongs(token).getOrNull()
                        else YtMusicRepository.browseSongs(browse!!).getOrNull()
                    } ?: return
                    moodVisited.add(key)
                    if (browse != null) moodPages.removeFirst()
                    evidence = (evidence + page.songs).distinctBy { it.videoId }.takeLast(4000)
                    moodContinuation = page.continuation?.takeIf { "token:$it" !in moodVisited }
                }
            }
        }
        suspend fun pick(): List<Song> {
            // Capture immutable inputs on the service thread. Only pure ranking
            // runs on Default; no player or mutable station state is accessed there.
            val protectedSnapshot = existing + used.values
            val candidateSnapshot = candidates.values.toList()
            val knownSnapshot = known
            val evidenceSnapshot = evidence
            val preferVideo = video
            val serverFiltered = filtered
            val liked = ratings.filterValues { it == LikeStatus.LIKE }.keys
            val disliked = ratings.filterValues { it == LikeStatus.DISLIKE }.keys
            return withContext(Dispatchers.Default) {
                SmartRadioRanker.select(mode, seed, protectedSnapshot, candidateSnapshot, knownSnapshot,
                    liked, disliked, limit + 8, preferVideo,
                    moodEvidence = evidenceSnapshot, serverFiltered = serverFiltered, audioPolicy = audioPolicy)
            }
        }
        suspend fun finish(ranked: List<Song>): List<Song> = audioPolicy.prepare(existing + used.values + seed, ranked, limit) { song ->
            YtMusicRepository.cachedAudioVersion(song.videoId) ?: request(1800L) { YtMusicRepository.resolveAudio(song) }
        }
        var result = pick()
        repeat(if (mode.isMood) 2 else 4) {
            if (result.size >= limit || remaining() <= 0L) return finish(result)
            addEvidence()
            result = pick()
            if (result.size >= limit) return finish(result)
            val token = continuation
            if (token != null && token !in visited) {
                val page = request(6000L) { YtMusicRepository.radioMore(token, video, audioPolicy.preferStudio || !audioPolicy.allowVideos).getOrNull() }
                if (page != null) {
                    visited.add(token)
                    add(page.songs)
                    continuation = page.continuation?.takeIf { it !in visited }
                } else return finish(result)
            } else if (filtered || !mode.isMood) return finish(result)
            result = pick()
        }
        return finish(result)
    }
}
