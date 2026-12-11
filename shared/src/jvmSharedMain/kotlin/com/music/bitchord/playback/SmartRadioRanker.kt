package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import java.text.Normalizer
import java.util.Locale

object SmartRadioRanker {
    const val TARGET = 20
    const val MAX_PENDING = 60
    fun target(ahead: Int, more: Boolean) =
        if (more) (ahead.coerceAtLeast(0) + TARGET).coerceAtMost(MAX_PENDING) else TARGET
    fun normalize(label: String): String = Normalizer.normalize(label, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").trim().lowercase(Locale.ROOT)
    fun matches(mode: SmartRadioMode, label: String): Boolean = normalize(label) in mode.sourceLabels

    /**
     * Same matching semantics as QueueBuilder.isSameRecording, without
     * repeatedly normalizing every reference for every candidate.
     */
    internal class RecordingIndex(songs: Collection<Song>) {
        private val ids = HashMap<String, Int>()
        private val titles = HashMap<String, Int>()
        private val unknownArtist = HashMap<String, Int>()
        private val credits = HashMap<Pair<String, String>, Int>()
        init {
            songs.forEachIndexed { rank, song ->
                ids.putIfAbsent(song.videoId, rank)
                val title = QueueBuilder.normalisedTitle(song.title)
                if (title.isNotEmpty()) {
                    titles.putIfAbsent(title, rank)
                    val artists = QueueBuilder.artistSet(song.artist)
                    if (artists.isEmpty()) unknownArtist.putIfAbsent(title, rank)
                    else artists.forEach { credits.putIfAbsent(title to it, rank) }
                }
            }
        }
        fun rank(song: Song): Int {
            var best = ids[song.videoId] ?: Int.MAX_VALUE
            val title = QueueBuilder.normalisedTitle(song.title)
            if (title.isEmpty()) return best
            val artists = QueueBuilder.artistSet(song.artist)
            if (artists.isEmpty()) return minOf(best, titles[title] ?: Int.MAX_VALUE)
            best = minOf(best, unknownArtist[title] ?: Int.MAX_VALUE)
            for (artist in artists) best = minOf(best, credits[title to artist] ?: Int.MAX_VALUE)
            return best
        }
        fun contains(song: Song) = rank(song) != Int.MAX_VALUE
    }

    /** Category evidence is an intersection, never an unrelated fallback. */
    fun select(mode: SmartRadioMode, seed: Song, existing: List<Song>, related: List<Song>,
               known: List<Song>, likedIds: Set<String>, dislikedIds: Set<String>,
               popular: List<Song>, limit: Int, preferVideos: Boolean = false,
               moodEvidence: List<Song> = emptyList(), serverFiltered: Boolean = false,
               audioPolicy: SmartRadioAudioPolicy? = null): List<Song> {
        val protected = RecordingIndex(existing + seed)
        val allowed = related.filterNot { it.videoId in dislikedIds || protected.contains(it) || audioPolicy?.acceptsEdition(it) == false }
        val chosen = when {
            serverFiltered -> allowed
            mode == SmartRadioMode.POPULAR -> {
                val index = RecordingIndex(popular)
                allowed.map { it to index.rank(it) }.filter { it.second != Int.MAX_VALUE }
                    .sortedBy { it.second }.map { it.first }
            }
            mode.isMood -> {
                val index = RecordingIndex(moodEvidence)
                allowed.filter(index::contains)
            }
            mode == SmartRadioMode.DISCOVER -> {
                val index = RecordingIndex(known)
                allowed.filterNot { it.videoId in likedIds || index.contains(it) }
            }
            mode == SmartRadioMode.SIMILAR -> allowed.sortedByDescending {
                (seed.artistId != null && seed.artistId == it.artistId) || seed.artist.equals(it.artist, ignoreCase = true)
            }
            else -> allowed
        }
        val ordered = if (audioPolicy?.preferStudio == true) chosen.sortedBy { audioPolicy.isVideo(it) } else chosen
        return QueueBuilder.extend(listOf(seed), ordered, limit.coerceAtLeast(0), preferVideos, keepMixed = audioPolicy != null)
    }
}
