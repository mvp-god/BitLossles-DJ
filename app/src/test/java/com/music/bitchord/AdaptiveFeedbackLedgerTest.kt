package com.music.bitchord

import com.music.bitchord.playback.AdaptiveCacheStamp
import com.music.bitchord.playback.AdaptiveFeedbackLedger
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class AdaptiveFeedbackLedgerTest {
    @Test fun positiveOnlyTrainingDoesNotBoostUnseenArtists() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(100) { ledger.listen(101,501) }
        val s=ledger.snapshot()
        assertEquals(0.0,s.adjustment(101,999,9999),0.0)
        assertTrue(s.adjustment(101,101,501)>0.0)
        assertTrue(abs(s.adjustment(101,101,501))<=AdaptiveFeedbackLedger.MAX_ADJUSTMENT)
    }
    @Test fun explicitFeedbackIsReplacedAndRemoved() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(30) { ledger.listen(200,600) }
        assertTrue(ledger.feedback(101,501,1.0))
        assertTrue(ledger.snapshot().adjustment(200,101,501)>0)
        assertTrue(ledger.feedback(101,501,0.0))
        assertTrue(ledger.snapshot().adjustment(200,101,501)<0)
        assertEquals(1,ledger.events().count { it.explicit })
        assertTrue(ledger.feedback(101,501,null))
        assertEquals(0,ledger.events().count { it.explicit })
        assertEquals(0.0,ledger.snapshot().adjustment(200,101,501),0.0)
        assertFalse(ledger.feedback(101,501,null))
    }
    @Test fun confidenceWarmsUpAndSaturates() {
        val ledger=AdaptiveFeedbackLedger()
        assertEquals(0.0,ledger.snapshot().confidence,0.0)
        repeat(2) { ledger.listen(101,501) }
        assertEquals(0.0,ledger.snapshot().adjustment(101,101,501),0.0)
        repeat(13) { ledger.listen(101,501) }
        assertEquals(0.5,ledger.snapshot().confidence,1e-12)
        val warm=ledger.snapshot().adjustment(101,101,501)
        repeat(15) { ledger.listen(101,501) }
        assertEquals(1.0,ledger.snapshot().confidence,0.0)
        assertTrue(ledger.snapshot().adjustment(101,101,501)>warm)
    }
    @Test fun restorationReproducesContextAndRanking() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(20) {
            ledger.listen(101,501)
            ledger.listen(102,502)
            ledger.feedback(103,503,0.0)
        }
        val restored=AdaptiveFeedbackLedger()
        restored.restore(ledger.events(),ledger.recent,ledger.previous)
        assertEquals(ledger.count,restored.count)
        assertEquals(ledger.recent,restored.recent)
        assertEquals(ledger.previous,restored.previous)
        for(seed in listOf(101,102,103)) {
            assertEquals(ledger.snapshot().adjustment(seed,101,501),
                restored.snapshot().adjustment(seed,101,501),1e-12)
        }
        assertEquals(0.0,AdaptiveFeedbackLedger().snapshot().adjustment(101,101,501),0.0)
    }
    @Test fun contextIsRetainedAndInfluencesRanking() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(20) {
            ledger.listen(200,600)
            ledger.listen(101,501)
        }
        assertTrue(ledger.events().any { it.artist==101 && it.context==200 })
        val s=ledger.snapshot()
        assertNotEquals(s.adjustment(200,101,501),s.adjustment(300,101,501),1e-12)
    }
    @Test fun storageIsBoundedAndRepeatedRatingIsIdempotent() {
        val ledger=AdaptiveFeedbackLedger()
        repeat(600) { i ->
            ledger.listen(i+1,i+1000)
            ledger.feedback(i+1,i+1000,1.0)
        }
        assertEquals(AdaptiveFeedbackLedger.MAX_LISTENS+AdaptiveFeedbackLedger.MAX_RATINGS,ledger.count)
        assertFalse(ledger.feedback(600,1599,1.0))
        assertFalse(ledger.feedback(600,1599,Double.NaN))
        assertTrue(ledger.events().none { it.track==1000 })
    }
    @Test fun cacheSeparatesProfilesRatingsAndNeuralRevisions() {
        val stamp=AdaptiveCacheStamp("guest",1L,mapOf("a" to "like"))
        assertEquals(stamp,AdaptiveCacheStamp("guest",1L,mapOf("a" to "like")))
        assertNotEquals(stamp,stamp.copy(profile="other"))
        assertNotEquals(stamp,stamp.copy(revision=2L))
        assertNotEquals(stamp,stamp.copy(ratings=mapOf("a" to "dislike")))
    }
}
