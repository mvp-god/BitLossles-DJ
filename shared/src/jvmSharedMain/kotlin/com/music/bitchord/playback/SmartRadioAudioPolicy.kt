package com.music.bitchord.playback

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class RadioCoherence { ORIGINAL, BALANCED, STRICT }

/** Applies only to automatic recommendations, never to user-selected tracks. */
data class SmartRadioAudioPolicy(
    val preferStudio: Boolean = true,
    val allowVideos: Boolean = false,
    val allowLive: Boolean = false,
    val allowRemixes: Boolean = false,
    val externalEngine: Boolean = false,
    val coherence: RadioCoherence = RadioCoherence.BALANCED,
) {
    fun isVideo(song: Song): Boolean = song.isVideo || VIDEO.containsMatchIn(song.title) ||
        (song.albumId.isNullOrBlank() && BROADCASTER.containsMatchIn(song.artist) && song.title.contains(" | "))
    fun acceptsEdition(song: Song): Boolean =
        (allowLive || !LIVE.containsMatchIn(song.title)) &&
            (allowRemixes || !REMIX.containsMatchIn(song.title)) &&
            !COVER.containsMatchIn(song.title) && !COVER_CREDIT.containsMatchIn(song.artist) &&
            !COVER.containsMatchIn(song.albumName.orEmpty())

    /** Candidates are already category-approved. Never search for unrelated songs.
     * The resolver may return the original on failure; strictly recheck its result.
     * Bound expensive video lookups and retain already available catalogue tracks.
     */
    suspend fun prepare(
        existing: List<Song>, ranked: List<Song>, limit: Int,
        resolveAudio: suspend (Song) -> Song?,
    ): List<Song> {
        if (limit <= 0) return emptyList()
        val selected = ArrayList<Song>()
        val videos = ArrayList<Song>()
        val candidates = ranked.filter(::acceptsEdition)
        val ordered = if (preferStudio) candidates.sortedBy(::isVideo) else candidates
        var attempts = 0
        suspend fun add(song: Song): Boolean {
            if (selected.size >= limit || !acceptsEdition(song)) return false
            val duplicate = withContext(Dispatchers.Default) {
                existing.any { QueueBuilder.isSameRecording(it, song) } ||
                    selected.any { QueueBuilder.isSameRecording(it, song) }
            }
            if (!duplicate) selected.add(song)
            return !duplicate
        }
        for (song in ordered) {
            if (selected.size >= limit) break
            if (!isVideo(song)) { add(song); continue }
            if (preferStudio || !allowVideos) {
                val audio = if (attempts++ < MAX_LOOKUPS) resolveAudio(song) else null
                if (audio != null && !isVideo(audio) && acceptsEdition(audio) &&
                    QueueBuilder.isSameRecording(song, audio)) {
                    add(audio)
                } else if (allowVideos) videos.add(song)
            } else if (allowVideos) add(song)
        }
        if (allowVideos) for (song in videos) {
            if (selected.size >= limit) break
            add(song)
        }
        return selected
    }

    companion object {
        const val MAX_LOOKUPS = 4
        private val VIDEO = Regex("""(?i)(?:\(|\[|\|| - )\s*(?:official (?:music )?video|video oficial|videoclip)\b""")
        private val LIVE = Regex("""(?i)(?:\(|\[|\|| - )\s*(?:live\b|en vivo\b|en directo\b|acoustic live\b)|\b(?:live at|live from|en vivo desde)\b""")
        private val REMIX = Regex("""(?i)(?:\(|\[|\|| - )[^)\]|]*\b(?:remix|rework|mashup|extended mix|video mix|club mix|dance mix|radio mix|new mix|nueva mezcla|mezcla extendida)\b|\b(?:remix|rework|mashup|extended mix|video mix|club mix|dance mix|radio mix|new mix|nueva mezcla|mezcla extendida)\s*$""")
        private val BROADCASTER = Regex("""(?i)\b(?:BBC Music|radio station|television|TV channel)\b""")
        private val COVER_CREDIT = Regex("""(?i)\b(?:tribute band|tribute to|karaoke|musical cast|cover band|cover version|(?:[0-9]{2}['’]?s\s+)?greatest hits)\b""")
        private val COVER = Regex("""(?i)(?:\(|\[|\|| - )[^)\]|]*\b(?:cover|karaoke|tribute|tributo)\b|\b(?:cover|karaoke|tribute|tributo)\s*$""")
    }
}
