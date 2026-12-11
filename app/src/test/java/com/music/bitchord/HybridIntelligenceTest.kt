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
