package com.music.bitchord

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SmartRadioMode
import com.music.bitchord.playback.SmartRadioRanker
import org.junit.Test
import org.junit.Assert.*

class SmartRadioTest {
    private fun s(id: String, artist: String = id, title: String = id) = Song(id, title, artist, null)
    private val seed = s("seed")
    private val a = s("a")
    private val b = s("b")
    private val rock = s("rock")
    private fun pick(mode: SmartRadioMode, evidence: List<Song>, existing: List<Song> = emptyList(), known: List<Song> = emptyList()) =
        SmartRadioRanker.select(mode, seed, existing, listOf(a,b), known, emptySet(), emptySet(), evidence, 20, moodEvidence=evidence)
    @Test fun removesKnownCategory() { assertFalse(SmartRadioMode.entries.any { it.name == "KNOWN" }) }
    @Test fun discoveryNeverImportsHistory() { assertEquals(listOf(b), pick(SmartRadioMode.DISCOVER, emptyList(), known=listOf(a,rock))) }
    @Test fun popularityRequiresRadioMembership() { assertEquals(listOf(b), pick(SmartRadioMode.POPULAR,listOf(rock,b))) }
    @Test fun moodRequiresBothSources() {
        for (mode in listOf(SmartRadioMode.PARTY,SmartRadioMode.RELAX,SmartRadioMode.SAD)) {
            assertEquals(listOf(b), pick(mode,listOf(rock,b)))
            assertTrue(pick(mode,listOf(rock)).isEmpty())
        }
    }
    @Test fun respectsProtectedQueue() { assertEquals(listOf(b), pick(SmartRadioMode.ALL,emptyList(),listOf(a))) }
    @Test fun labelsAreMatchedExactly() {
        assertTrue(SmartRadioRanker.matches(SmartRadioMode.SAD,"Melancólicas"))
        assertFalse(SmartRadioRanker.matches(SmartRadioMode.PARTY,"Rock Party"))
    }
    @Test fun matchesAudioVideoAndArtistCredits() {
        val audio = s("audio", "A & B", "Tema")
        val video = s("video", "B, A", "Tema (Official Video)")
        val other = s("other", "C", "Tema")
        val result = SmartRadioRanker.select(SmartRadioMode.SAD, seed, emptyList(),
            listOf(video, other), emptyList(), emptySet(), emptySet(), emptyList(), 20,
            moodEvidence = listOf(audio))
        assertEquals(listOf(video), result)
    }
    @Test fun largeMoodIndexRetainsOnlyMatchingCandidates() {
        val candidates = (0 until 1000).map { s("candidate$it", "artist$it", "song$it") }
        val mood = (0 until 4000).map { s("mood$it", "artist$it", "song$it") }
        val result = SmartRadioRanker.select(SmartRadioMode.SAD, seed, candidates.take(10),
            candidates, emptyList(), emptySet(), emptySet(), emptyList(), 20, moodEvidence = mood)
        assertEquals(candidates.drop(10).take(20), result)
    }
    @Test fun pendingTargetIsBounded() {
        assertEquals(20,SmartRadioRanker.target(4,false))
        assertEquals(40,SmartRadioRanker.target(20,true))
        assertEquals(60,SmartRadioRanker.target(55,true))
    }
}
