package com.music.bitchord

import com.music.bitchord.data.RadioPreferenceMemory
import com.music.bitchord.data.RadioPreferenceMerge
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.playback.HybridRadioIntelligence
import com.music.bitchord.playback.RadioQualityRules
import com.music.bitchord.playback.RadioCoherence
import org.junit.Assert.*
import org.junit.Test

class HybridIntelligenceTest {
    @Test fun incompatibleGenresNeverPassEvenWithConsensus() {
        val verdict=RadioQualityRules.compare(setOf("bachata"),setOf("salsa"),RadioCoherence.STRICT)
        assertFalse(HybridRadioIntelligence.admits(verdict,false,true,true))
        assertFalse(HybridRadioIntelligence.admits(verdict,true,true,true))
    }
    @Test fun unknownRequiresEvidenceAndStrictNeverAcceptsUnknown() {
        val u=RadioQualityRules.Verdict.UNKNOWN
        assertFalse(HybridRadioIntelligence.admits(u,false,false,false))
        assertTrue(HybridRadioIntelligence.admits(u,false,true,false))
        assertFalse(HybridRadioIntelligence.admits(u,true,true,true))
    }
    @Test fun rootedNativeEvidenceRecoversMissingMetadataButNeverOverridesConflict() {
        val unknown=RadioQualityRules.Verdict.UNKNOWN
        val conflict=RadioQualityRules.Verdict.MISMATCH
        assertTrue(HybridRadioIntelligence.admits(unknown,false,false,false,rootedNative=true))
        assertTrue(HybridRadioIntelligence.admits(unknown,false,false,false,sharedArtist=true))
        assertFalse(HybridRadioIntelligence.admits(unknown,true,false,false,rootedNative=true))
        assertFalse(HybridRadioIntelligence.admits(conflict,false,true,true,rootedNative=true,sharedArtist=true))
    }
    @Test fun knownCannotSilentlyReuseGeneralRadio() {
        assertFalse(HybridRadioIntelligence.categoryEligible("sa-known",false,false,true,false))
        assertTrue(HybridRadioIntelligence.categoryEligible("sa-known",false,false,true,true))
        assertTrue(HybridRadioIntelligence.categoryEligible("sa-known",false,true,true,false))
        assertFalse(HybridRadioIntelligence.categoryEligible("native-1-0",true,false,true,true))
        assertTrue(HybridRadioIntelligence.categoryEligible("native-1-0",true,true,true,false))
    }
    @Test fun similarAndDiscoveryCannotSilentlyReuseGeneralRadio() {
        for(category in listOf("sa-similar","sa-discover")) {
            assertFalse(HybridRadioIntelligence.categoryEligible(category,false,false,true,false))
            assertTrue(HybridRadioIntelligence.categoryEligible(category,false,false,false,true))
            assertTrue(HybridRadioIntelligence.categoryEligible(category,false,true,true,false))
        }
        assertTrue(HybridRadioIntelligence.categoryEligible("all",false,false,true,false))
    }
    @Test fun nativeExpansionDoesNotCrossKnownGenreConflicts() {
        val u=RadioQualityRules.Verdict.UNKNOWN
        val m=RadioQualityRules.Verdict.MATCH
        val x=RadioQualityRules.Verdict.MISMATCH
        assertTrue(HybridRadioIntelligence.expansionAllowed(m,false,true))
        assertTrue(HybridRadioIntelligence.expansionAllowed(u,true,false))
        assertFalse(HybridRadioIntelligence.expansionAllowed(u,false,false))
        assertFalse(HybridRadioIntelligence.expansionAllowed(u,true,true))
        assertFalse(HybridRadioIntelligence.expansionAllowed(x,true,false))
    }
    @Test fun restoresPendingInOriginalOrderExcludingPlayedAndDisliked() {
        val a=com.music.bitchord.data.model.Song("a","A","Artist",null)
        val b=a.copy(videoId="b",title="B")
        val c=a.copy(videoId="c",title="C")
        val d=a.copy(videoId="d",title="D")
        val rows=com.music.bitchord.playback.RadioCategoryQueue.restore(listOf(a,b,c,d,c),listOf(b),10) { it.videoId!="d" }
        assertEquals(listOf(a,c),rows)
    }
    @Test fun neutralTombstoneWinsOverStaleDislike() {
        val old=RadioPreferenceMemory.Entry("k","v",LikeStatus.DISLIKE,1,"a")
        val newer=old.copy(status=LikeStatus.INDIFFERENT,time=2,origin="b")
        assertEquals(newer,RadioPreferenceMerge.merge(mapOf("k" to old),mapOf("k" to newer))["k"])
        assertEquals(newer,RadioPreferenceMerge.merge(mapOf("k" to newer),mapOf("k" to old))["k"])
    }
    @Test fun equalTimeConflictIsDeterministicAndIndependentRatingsSurvive() {
        val a=RadioPreferenceMemory.Entry("k","v",LikeStatus.DISLIKE,5,"a")
        val b=a.copy(status=LikeStatus.LIKE,origin="b")
        val other=a.copy(key="other",videoId="other")
        val left=mapOf("k" to a,"other" to other)
        val right=mapOf("k" to b)
        assertEquals(mapOf("k" to b,"other" to other),RadioPreferenceMerge.merge(left,right))
        assertEquals(RadioPreferenceMerge.merge(left,right),RadioPreferenceMerge.merge(right,left))
    }

}
