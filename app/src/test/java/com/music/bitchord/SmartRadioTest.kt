package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.playback.SmartRadioRanker
import org.junit.Test
import org.junit.Assert.assertEquals

class SmartRadioTest {
    private fun s(id: String, artist: String = id, title: String = id) = Song(id, title, artist, null)
    private val seed = s("seed")
    private val a = s("a")
    private val b = s("b")
    private val c = s("c")
    private fun select(mode: SmartRadioMode, existing: List<Song> = emptyList()) =
        SmartRadioRanker.select(mode, seed, existing, listOf(a,b,c), listOf(a), setOf("b"), setOf("c"), listOf(c,b), 10)
    @Test fun knownOnly() { assertEquals(listOf(a,b), select(SmartRadioMode.KNOWN)) }
    @Test fun discoveryExcludesKnownAndDislikes() {
        assertEquals(emptyList<Song>(), select(SmartRadioMode.DISCOVER))
        assertEquals(listOf(b), SmartRadioRanker.select(SmartRadioMode.DISCOVER, seed, emptyList(), listOf(a,b), listOf(a), emptySet(), emptySet(), emptyList(), 10))
    }
    @Test fun popularUsesSourceShelf() { assertEquals(listOf(b), select(SmartRadioMode.POPULAR)) }
    @Test fun respectsProtectedQueue() { assertEquals(listOf(b), select(SmartRadioMode.ALL, listOf(a))) }
}
