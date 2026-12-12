package com.music.bitchord

import com.music.bitchord.playback.RadioDiversity
import com.music.bitchord.playback.AdaptiveFeedbackLedger
import org.junit.Assert.*
import org.junit.Test

class RadioDiversityTest {
    @Test fun scoringRunsExactlyOncePerCandidateAndPreservesTies() {
        val rows=(0 until 1000).toList()
        var calls=0
        val ranked=RadioDiversity.rank(rows) { calls++; (it%10).toDouble() }
        assertEquals(rows.size,calls)
        assertEquals(rows.size,ranked.distinct().size)
        assertEquals(listOf(9,19,29),ranked.take(3))
    }
    @Test fun favorsFreshTracksWithoutDroppingValidFallbacks() {
        val exposure=mapOf("old" to 2,"repeat" to 1)
        val rows=listOf("old","new","repeat","fresh")
        assertEquals(listOf("new","fresh","repeat","old"),
            RadioDiversity.preferUnexposed(rows) { exposure[it]?:0 })
        val ranked=RadioDiversity.rank(rows) { 0.15-RadioDiversity.penalty(exposure[it]?:0) }
        assertEquals(listOf("new","fresh","repeat","old"),ranked)
        assertEquals(0.0,RadioDiversity.penalty(0),0.0)
        assertTrue(RadioDiversity.penalty(100)<0.25)
    }
    @Test fun familiarityDistinguishesKnownFromDiscovery() {
        assertTrue(RadioDiversity.familiarity("sa-known",true,true,true)>
            RadioDiversity.familiarity("sa-known",false,false,false))
        assertTrue(RadioDiversity.familiarity("sa-discover",false,false,false)>
            RadioDiversity.familiarity("sa-discover",false,true,false))
        assertTrue(RadioDiversity.familiarity("sa-discover",true,true,true)<0)
        assertEquals(0.0,RadioDiversity.familiarity("sa-similar",true,true,true),0.0)
    }
    @Test fun recordingKeysIgnoreAccentsAndCase() {
        assertEquals(RadioDiversity.recordingKey("PEDRO CONGA","Mi canción"),
            RadioDiversity.recordingKey("Pedro Conga","Mi cancion"))
        assertNotEquals(RadioDiversity.recordingKey("Pedro Conga","Mi canción"),
            RadioDiversity.recordingKey("Otro artista","Mi canción"))
    }
    @Test fun removesOnlyAutomaticRangesInDescendingOrder() {
        val tracks=(0..9).toMutableList()
        val ranges=RadioDiversity.removalRanges(listOf(3,4,6,7,8))
        assertEquals(listOf(6..8,3..4),ranges)
        for(range in ranges) tracks.subList(range.first,range.last+1).clear()
        assertEquals(listOf(0,1,2,5,9),tracks)
        assertTrue(RadioDiversity.removalRanges(emptyList()).isEmpty())
    }
    @Test fun excludesUnsupportedPopularityWithoutRemovingMoodFilters() {
        for(label in listOf("popular","populares","hits","canciones populares","trending"))
            assertTrue(RadioDiversity.isPopular(label))
        for(label in listOf("fiesta","relax","chill","melancolicas","similares"))
            assertFalse(RadioDiversity.isPopular(label))
    }
    @Test fun detachedNeuralSnapshotSurvivesConcurrentLedgerChanges() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(30) { ledger.listen(101,501) }
        val detached=ledger.detachedCopy()
        val before=detached.snapshot().adjustment(101,101,501)
        ledger.feedback(101,501,0.0)
        ledger.listen(202,502)
        assertEquals(30,detached.count)
        assertEquals(before,detached.snapshot().adjustment(101,101,501),1e-12)
        assertTrue(ledger.count>detached.count)
    }
}
