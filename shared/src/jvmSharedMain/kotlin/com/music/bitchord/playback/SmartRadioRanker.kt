package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode

object SmartRadioRanker {
    fun select(mode: SmartRadioMode, seed: Song, existing: List<Song>, related: List<Song>,
               known: List<Song>, likedIds: Set<String>, dislikedIds: Set<String>,
               popular: List<Song>, limit: Int, preferVideos: Boolean = false): List<Song> {
        val allowed = (if (mode == SmartRadioMode.POPULAR) popular else related)
            .filterNot { it.videoId in dislikedIds }
        fun familiar(song: Song) = song.videoId in likedIds ||
            known.any { QueueBuilder.isSameRecording(it, song) }
        val chosen = when (mode) {
            SmartRadioMode.ALL, SmartRadioMode.POPULAR -> allowed
            SmartRadioMode.KNOWN -> allowed.filter(::familiar)
            SmartRadioMode.DISCOVER -> allowed.filterNot(::familiar)
            SmartRadioMode.SIMILAR -> allowed.sortedByDescending {
                (seed.artistId != null && seed.artistId == it.artistId) ||
                    seed.artist.equals(it.artist, ignoreCase = true)
            }
        }
        return QueueBuilder.extend(existing + seed, chosen, limit, preferVideos)
    }
}
