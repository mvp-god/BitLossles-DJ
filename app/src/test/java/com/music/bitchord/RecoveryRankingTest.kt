package com.music.bitchord

import com.music.bitchord.playback.RecoveryRanking
import com.music.bitchord.playback.RadioQualityRules
import org.junit.Assert.*
import org.junit.Test

class RecoveryRankingTest {
    private val match=RadioQualityRules.Verdict.MATCH
    private val unknown=RadioQualityRules.Verdict.UNKNOWN
    private val mismatch=RadioQualityRules.Verdict.MISMATCH

    @Test fun verifiedGenreBeatsUnverifiedEvenWithRepeatedExposure() {
        val rows=mapOf("verified" to RecoveryRanking.Evidence(3,0.163478,exposures=100),
            "unverified" to RecoveryRanking.Evidence(2,0.20,categoryPriority=1,liked=true))
        assertEquals(listOf("verified","unverified"),RecoveryRanking.rank(rows.keys.toList()) { rows.getValue(it) })
    }
    @Test fun incompatibleGenreCannotBeRescuedByAnyOtherSignal() {
        val tier=RecoveryRanking.quality(mismatch,false,true,true,true,true,true)
        assertEquals(0,tier)
        val rows=mapOf("incompatible" to RecoveryRanking.Evidence(tier,1.0,1,0,true),
            "compatible" to RecoveryRanking.Evidence(RecoveryRanking.quality(match,false,true,false,false,false,false),0.01))
        assertEquals(listOf("compatible"),RecoveryRanking.rank(rows.keys.toList()) { rows.getValue(it) })
    }
    @Test fun nativePositionAloneCannotVerifyKnownSeedGenre() {
        assertEquals(0,RecoveryRanking.quality(unknown,false,true,false,false,true,false))
        assertEquals(1,RecoveryRanking.quality(unknown,false,false,false,false,true,false))
        assertEquals(2,RecoveryRanking.quality(unknown,false,true,true,false,false,false))
        assertEquals(0,RecoveryRanking.quality(unknown,true,true,true,true,true,true))
    }
    @Test fun diversityOnlyBreaksComparableAffinityTies() {
        val rows=mapOf("strong" to RecoveryRanking.Evidence(3,0.18,exposures=100),
            "weak" to RecoveryRanking.Evidence(3,0.075),
            "repeat" to RecoveryRanking.Evidence(3,0.108,exposures=2),
            "fresh" to RecoveryRanking.Evidence(3,0.105))
        assertEquals(listOf("strong","fresh","repeat","weak"),RecoveryRanking.rank(rows.keys.toList()) { rows.getValue(it) })
    }
    @Test fun discoveryRejectsHistoryAndLikesAndFavorsUnheardArtists() {
        assertFalse(RecoveryRanking.allowsDiscovery(true,false))
        assertFalse(RecoveryRanking.allowsDiscovery(false,true))
        assertTrue(RecoveryRanking.allowsDiscovery(false,false))
        assertTrue(RecoveryRanking.categoryPriority("sa-discover",false,false,false)>
            RecoveryRanking.categoryPriority("sa-discover",false,false,true))
        assertTrue(RecoveryRanking.categoryPriority("sa-known",true,false,true)>
            RecoveryRanking.categoryPriority("sa-known",false,false,false))
    }
    @Test fun fourAndFiveValidCachedRowsAreImmediatelyUsable() {
        for(n in 4..6) assertTrue(RecoveryRanking.cacheReady(n,12))
        assertFalse(RecoveryRanking.cacheReady(3,12))
        assertTrue(RecoveryRanking.cacheReady(2,2))
        assertFalse(RecoveryRanking.cacheReady(0,0))
    }
    @Test fun rankEvaluatesEvidenceExactlyOncePerCandidate() {
        var calls=0
        val rows=(0 until 1000).toList()
        val result=RecoveryRanking.rank(rows) {
            calls++; RecoveryRanking.Evidence(3,(it%10)/100.0)
        }
        assertEquals(1000,calls)
        assertEquals(1000,result.distinct().size)
        assertEquals(listOf(9,19,29),result.take(3))
    }
    @Test fun groupedRemovalPreservesNonAutomaticQueueEntries() {
        val queue=(0..9).toMutableList()
        for(range in RecoveryRanking.removalRanges(listOf(3,4,6,7,8)))
            queue.subList(range.first,range.last+1).clear()
        assertEquals(listOf(0,1,2,5,9),queue)
    }
    @Test fun removesPopularityButPreservesMoodLabels() {
        for(label in listOf("popular","populares","hits","canciones populares")) assertTrue(RecoveryRanking.isPopular(label))
        for(label in listOf("fiesta","relax","chill","melancolicas")) assertFalse(RecoveryRanking.isPopular(label))
    }
}
