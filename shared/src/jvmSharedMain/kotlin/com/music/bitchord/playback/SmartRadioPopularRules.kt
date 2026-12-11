package com.music.bitchord.playback

import com.music.bitchord.data.model.Song

/** Conservative editorial genre hints, not a claim of audio-based classification. */
object SmartRadioPopularRules {
    private val genres = listOf("bachata", "salsa", "merengue", "cumbia", "reggaeton", "vallenato",
        "bolero", "regional mexicano", "banda", "norteno", "mariachi", "rock", "metal", "jazz",
        "blues", "hip hop", "rap", "reggae", "house", "techno", "trance", "country", "flamenco",
        "k pop", "pop", "folk", "soul", "funk", "disco", "classical", "clasica")
    private fun words(value: String): String = " " + SmartRadioRanker.normalize(value)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
    private fun has(text: String, term: String) = words(text).contains(" $term ")
    /** Only unambiguous genre descriptions. A broad pop/rock tag is not used
     * to override a more specific Latin style. Multiple specific genres are unknown. */
    fun genre(description: String?): String? {
        val text = description.orEmpty()
        val introduction = text.substringBefore(". ").take(500)
        val primary = genres.filter { genre ->
            listOf("$genre group", "$genre band", "$genre singer", "$genre artist", "$genre musician",
                "grupo de $genre", "cantante de $genre", "artista de $genre", "genero $genre")
                .any { has(introduction, it) }
        }
        if (primary.size == 1) return primary.single()
        val specific = genres.filter { it !in setOf("pop", "rock") && has(text, it) }
        if (specific.size == 1) return specific.single()
        if (specific.size > 1) return null
        return listOf("rock", "pop").singleOrNull { has(text, it) }
    }
    fun isHitsTitle(title: String, genre: String): Boolean {
        if (!has(title, genre)) return false
        if (genres.any { it != genre && has(title, it) }) return false
        return listOf("exitos","hits","best","mejores","clasicos","classics","top","essentials","imprescindibles")
            .any { has(title,it) }
    }
    fun genreFromHitsTitle(title: String): String? = genres.singleOrNull { isHitsTitle(title,it) }
    fun sameArtist(a: Song, b: Song): Boolean =
        (a.artistId != null && a.artistId == b.artistId) ||
            QueueBuilder.artistSet(a.artist).intersect(QueueBuilder.artistSet(b.artist)).isNotEmpty()
    /** An editorial list must be connected to this seed and not just the genre name. */
    fun playlistFits(seed: Song, radio: List<Song>, songs: List<Song>): Boolean {
        val seedPresent = songs.any { QueueBuilder.isSameRecording(seed, it) }
        val sameArtist = songs.any { sameArtist(seed,it) }
        val index = SmartRadioRanker.RecordingIndex(radio)
        val matches = songs.count { index.contains(it) && !QueueBuilder.isSameRecording(seed,it) }
        return (seedPresent && matches >= 1) || (sameArtist && matches >= 2)
    }
    /** Native popular and artist shelves are broad. Restrict them to validated genre
     * playlist membership or the original artist if no genre evidence exists. */
    fun eligible(seed: Song, candidates: List<Song>, genreTracks: List<Song>): List<Song> {
        val index = SmartRadioRanker.RecordingIndex(genreTracks)
        return candidates.filter { song ->
            index.contains(song) || (genreTracks.isEmpty() && sameArtist(seed,song))
        }
    }
}
