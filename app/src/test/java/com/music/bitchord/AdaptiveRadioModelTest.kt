package com.music.bitchord

import com.music.bitchord.playback.AdaptiveRadioModel
import org.junit.Assert.*
import org.junit.Test

class AdaptiveRadioModelTest {
    @Test fun learnsOppositeFeedbackAndRestoresExactly() {
        val positive=AdaptiveRadioModel.features(101,501,301,201)
        val negative=AdaptiveRadioModel.features(102,502,301,201)
        val model=AdaptiveRadioModel()
        repeat(120) {
            model.train(positive,1.0)
            model.train(negative,0.0)
        }
        assertTrue(model.score(positive)>model.score(negative)+0.35)
        assertEquals(240,model.observations)
        val restored=AdaptiveRadioModel(model.exportWeights(),model.observations)
        assertEquals(model.score(positive),restored.score(positive),1e-10)
        assertEquals(model.score(negative),restored.score(negative),1e-10)
        assertEquals(240,restored.observations)
    }
    @Test fun invalidFeedbackIsNotLearned() {
        val model=AdaptiveRadioModel()
        model.train(DoubleArray(2),1.0)
        model.train(DoubleArray(AdaptiveRadioModel.INPUTS){Double.NaN},1.0)
        assertEquals(0,model.observations)
    }
    @Test fun contextChangesFeatures() {
        val first=AdaptiveRadioModel.features(1,2,3,4)
        val second=AdaptiveRadioModel.features(1,2,9,4)
        assertFalse(first.contentEquals(second))
    }
    @Test fun independentModelDoesNotShareWeights() {
        val x=AdaptiveRadioModel.features(101,501,301,201)
        val guest=AdaptiveRadioModel()
        val signedIn=AdaptiveRadioModel()
        val before=signedIn.score(x)
        repeat(40) { guest.train(x,1.0) }
        assertEquals(before,signedIn.score(x),1e-10)
        assertTrue(guest.score(x)>before)
    }
}
