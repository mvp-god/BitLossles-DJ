package com.music.bitchord.playback

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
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
    private val moodVisited = HashSet<String>()
    private val artistIds = HashSet<String>()
    private val used = LinkedHashMap<String, Song>()
    private val popularGenreTracks = LinkedHashMap<String, Song>()
    private val popularPlaylists = ArrayDeque<Pair<String, String>>()
    private val originalRadio = LinkedHashMap<String, Song>()
    private var popularSearchRound = 0
    private var popularGenre: String? = null
    private var popularSeedReady = false
    private var popularListsReady = false
    private var popularMore: String? = null
    private val popularTokens = HashSet<String>()
    private val popularTriedVideos = HashSet<String>()

    fun markQueued(songs: List<Song>) {
        songs.forEach { used[it.videoId] = it }
        // Keep a bounded recent record in addition to the live queue.
        while (used.size > 2000) used.remove(used.keys.first())
    }

    private fun add(songs: List<Song>) {
        songs.forEach { candidates[it.videoId] = it }
        while (candidates.size > 1000) candidates.remove(candidates.keys.first())
    }

    /** A separate bounded path; fetch the seed's catalogue and curated genre hits
     * rather than relying on a tiny intersection of three unrelated artist shelves. */
    private suspend fun popularTracks(existing: List<Song>, limit: Int, policy: SmartRadioAudioPolicy): List<Song> {
        val deadline = SystemClock.elapsedRealtime() + 27_000L
        fun remaining() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        suspend fun <T> request(maxMs: Long = 3500L, block: suspend () -> T): T? {
            val budget = minOf(maxMs, remaining())
            return if (budget > 0) withTimeoutOrNull(budget) { block() } else null
        }
        val preferAudio = policy.preferStudio || !policy.allowVideos
        if (!initialized) {
            val id = request { youtubeSeedFor(seed) } ?: return emptyList()
            val page = request(5000L) { YtMusicRepository.radioPage(id, preferAudio = preferAudio).getOrNull() }
                ?: return emptyList()
            add(page.songs)
            page.songs.forEach { originalRadio[it.videoId] = it }
            continuation = page.continuation
            initialized = true
        }
        if (!popularSeedReady) {
            val artistId = seed.artistId ?: request {
                YtMusicRepository.findArtistPageId(seed.artist).getOrNull()
            }
            if (artistId != null) {
                val artist = request { YtMusicRepository.artistLanding(artistId).getOrNull() }
                if (artist != null) {
                    popularGenre = SmartRadioPopularRules.genre(artist.description)
                    evidence = artist.songs.filter { SmartRadioPopularRules.sameArtist(seed,it) }.take(40)
                    add(evidence)
                    popularSeedReady = true
                }
            } else popularSeedReady = true
        }
        val genre = popularGenre
        if (!popularListsReady && remaining() > 6000L && popularPlaylists.isEmpty() && popularMore == null) {
            val query = when {
                genre != null && popularSearchRound == 0 -> "$genre éxitos"
                genre != null -> "$genre hits"
                popularSearchRound == 0 -> "${seed.artist} ${seed.title}"
                else -> "${seed.artist} éxitos"
            }
            val rows = request { YtMusicRepository.search(query, SearchFilter.PLAYLISTS).getOrNull() }
            if (rows != null) {
                val lists = rows.filterIsInstance<SearchResult.Browse>().map { it.item }
                    .filter { it.type == BrowseType.PLAYLIST }
                    .sortedByDescending { it.subtitle.contains("YouTube Music", ignoreCase = true) }
                    .mapNotNull { item ->
                        val g = genre ?: SmartRadioPopularRules.genreFromHitsTitle(item.title)
                        if (g != null && SmartRadioPopularRules.isHitsTitle(item.title,g) && "list:${item.browseId}" !in popularTokens)
                            item.browseId to g else null
                    }.distinctBy { it.first }.take(8)
                popularPlaylists.addAll(lists)
                popularSearchRound++
                popularListsReady = popularSearchRound >= 2
            }
        }
        val ratings = LikeState.overrides.value
        val selected = mutableListOf<Song>()
        val protected = existing + used.values + seed
        suspend fun pick(): List<Song> {
            val available = candidates.values.toList()
            val genreEvidence = popularGenreTracks.values.toList()
            val tops = evidence
            val already = protected + selected
            val dislikes = ratings.filterValues { it == LikeStatus.DISLIKE }.keys
            val ranked = withContext(Dispatchers.Default) {
                val eligible = SmartRadioPopularRules.eligible(seed, available, genreEvidence)
                // Genre-hit playlists supply both popularity and style evidence;
                // artist top songs remain a conservative fallback without genre metadata.
                SmartRadioRanker.select(SmartRadioMode.POPULAR, seed, already, eligible,
                    emptyList(), emptySet(), dislikes, genreEvidence + tops,
                    (limit - selected.size + 16).coerceAtLeast(0), audioPolicy = policy)
            }
            val fresh = ranked.filterNot { !policy.allowVideos && policy.isVideo(it) && it.videoId in popularTriedVideos }
            return policy.prepare(already, fresh, limit - selected.size) { song ->
                val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                if (cached != null) {
                    popularTriedVideos.add(song.videoId)
                    cached
                } else if (remaining() > 400L) {
                    // Do not repeatedly spend the batch on the same unavailable video.
                    val converted = request(1800L) { YtMusicRepository.resolveAudio(song) }
                    if (converted != null) popularTriedVideos.add(song.videoId)
                    converted
                } else null
            }
        }
        // Preserve enough time for video resolution; use audio pairs up front.
        repeat(5) {
            if (remaining() <= 0L || selected.size >= limit) return selected
            val id = popularPlaylists.firstOrNull()
            val token = popularMore
            if (remaining() > 5000L && (id != null || token != null)) {
                val page = request {
                    if (token != null) YtMusicRepository.moreSongs(token).getOrNull()
                    else YtMusicRepository.browseSongs(id!!.first).getOrNull()
                }
                if (page != null) {
                    if (token != null) popularTokens.add(token) else {
                        popularPlaylists.removeFirst()
                        popularTokens.add("list:${id!!.first}")
                    }
                    val radioSnapshot = originalRadio.values.toList()
                    val lockedGenre = popularGenre
                    val fits = token != null || (id != null && (lockedGenre == null || lockedGenre == id.second) && withContext(Dispatchers.Default) {
                        SmartRadioPopularRules.playlistFits(seed,radioSnapshot,page.songs)
                    })
                    if (fits) {
                        if (popularGenre == null && id != null) popularGenre = id.second
                        page.songs.forEach { popularGenreTracks[it.videoId] = it }
                        // If genre evidence arrived after the conservative artist fallback,
                        // remove provisional candidates not backed by that genre.
                        val approved = popularGenreTracks.values.toList()
                        val kept = withContext(Dispatchers.Default) {
                            SmartRadioPopularRules.eligible(seed, selected.toList(), approved)
                        }
                        selected.clear(); selected.addAll(kept)
                        while (popularGenreTracks.size > 1500) popularGenreTracks.remove(popularGenreTracks.keys.first())
                        add(page.songs)
                        popularMore = page.continuation?.takeIf { it !in popularTokens }
                    } else popularMore = null
                }
            }
            selected += pick()
            if (selected.size >= limit || remaining() < 1200L) return selected
            val next = continuation
            if (next != null && next !in visited && remaining() > 5000L) {
                val page = request(4000L) { YtMusicRepository.radioMore(next, false, preferAudio).getOrNull() }
                if (page != null) {
                    visited.add(next); add(page.songs)
                    page.songs.forEach { originalRadio[it.videoId] = it }
                    while (originalRadio.size > 500) originalRadio.remove(originalRadio.keys.first())
                    continuation = page.continuation?.takeIf { it !in visited }
                }
            } else if (popularMore == null && popularPlaylists.isEmpty()) return selected
        }
        return selected
    }

    suspend fun tracks(existing: List<Song>, limit: Int, audioPolicy: SmartRadioAudioPolicy): List<Song> {
        if (limit <= 0) return emptyList()
        if (mode == SmartRadioMode.POPULAR) return popularTracks(existing, limit, audioPolicy)
        val deadline = SystemClock.elapsedRealtime() + if (mode.isMood) 12_000L else 35_000L
        fun remaining() = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        suspend fun <T> request(maxMs: Long = 4000L, block: suspend () -> T): T? {
            val budget = minOf(maxMs, remaining())
            return if (budget > 0) withTimeoutOrNull(budget) { block() } else null
        }
        if (!initialized) {
            val id = request { youtubeSeedFor(seed) } ?: return emptyList()
            video = seed.isVideo && id == seed.videoId && !MusicOnlyPlayback.isActive() && !audioPolicy.preferStudio && audioPolicy.allowVideos
            val page = request(6000L) { YtMusicRepository.radioPage(id, video).getOrThrow() } ?: return emptyList()
            val chip = page.filters.firstOrNull { SmartRadioRanker.matches(mode, it.label) }
            val chosen = if (chip != null && mode != SmartRadioMode.ALL) {
                request { YtMusicRepository.radioFilteredPage(id, chip, video).getOrNull() }?.takeIf { it.songs.isNotEmpty() }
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
            if (mode == SmartRadioMode.POPULAR) {
                val ids = (listOfNotNull(seed.artistId) + candidates.values.mapNotNull { it.artistId })
                    .distinct().filterNot { it in artistIds }.take(3)
                for (id in ids) {
                    val result = request { YtMusicRepository.artistLanding(id).getOrNull() } ?: continue
                    artistIds.add(id)
                    evidence = (evidence + result.songs.take(10)).distinctBy { it.videoId }.takeLast(2000)
                }
            } else if (mode.isMood) {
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
                    liked, disliked, evidenceSnapshot, limit + 8, preferVideo,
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
                val page = request(6000L) { YtMusicRepository.radioMore(token, video).getOrNull() }
                if (page != null) {
                    visited.add(token)
                    add(page.songs)
                    continuation = page.continuation?.takeIf { it !in visited }
                } else return finish(result)
            } else if (filtered || (!mode.isMood && mode != SmartRadioMode.POPULAR)) return finish(result)
            result = pick()
        }
        return finish(result)
    }
}
