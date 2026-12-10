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

    /** Category evidence is an intersection, never an unrelated fallback. */
    fun select(mode: SmartRadioMode, seed: Song, existing: List<Song>, related: List<Song>,
               known: List<Song>, likedIds: Set<String>, dislikedIds: Set<String>,
               popular: List<Song>, limit: Int, preferVideos: Boolean = false,
               moodEvidence: List<Song> = emptyList(), serverFiltered: Boolean = false): List<Song> {
        val allowed = related.filterNot { it.videoId in dislikedIds }
        fun familiar(song: Song) = song.videoId in likedIds || known.any { QueueBuilder.isSameRecording(it, song) }
        val chosen = when {
            serverFiltered -> allowed
            mode == SmartRadioMode.POPULAR -> allowed.filter { a -> popular.any { QueueBuilder.isSameRecording(a, it) } }
                .sortedBy { a -> popular.indexOfFirst { QueueBuilder.isSameRecording(a, it) } }
            mode.isMood -> allowed.filter { a -> moodEvidence.any { QueueBuilder.isSameRecording(a, it) } }
            mode == SmartRadioMode.DISCOVER -> allowed.filterNot(::familiar)
            mode == SmartRadioMode.SIMILAR -> allowed.sortedByDescending {
                (seed.artistId != null && seed.artistId == it.artistId) || seed.artist.equals(it.artist, ignoreCase = true)
            }
            else -> allowed
        }
        return QueueBuilder.extend(existing + seed, chosen, limit.coerceAtLeast(0), preferVideos)
    }
}
