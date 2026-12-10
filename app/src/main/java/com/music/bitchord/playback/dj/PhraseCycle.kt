package com.music.bitchord.playback.dj

internal class PhraseCycle(private val phrases: List<String>, private val draw: (Int) -> Int = { kotlin.random.Random.nextInt(it) }) {
    init { require(phrases.isNotEmpty() && phrases.distinct().size == phrases.size) }
    fun next(previous: Set<Int>, last: Int): Pair<Int, Set<Int>> {
        var available = phrases.indices.filter { it !in previous }
        val used = if (available.isEmpty()) emptySet() else previous
        if (available.isEmpty()) available = phrases.indices.toList()
        if (available.size > 1) available = available.filter { it != last }
        val id = available[draw(available.size)]
        return id to (used + id)
    }
    fun message(index: Int, title: String, artist: String, time: String?): String =
        listOfNotNull(time?.let { "Son las " + it + "." }, phrases[index].trimEnd(':', '.', '…') + ": " + title + if (artist.isBlank()) "." else ", de " + artist + ".").joinToString(" ")
}
