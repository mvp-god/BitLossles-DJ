package com.music.bitchord.playback

import com.music.bitchord.playback.dj.DjVoice
import org.junit.Assert.*
import org.junit.Test

class HybridRadioAndDjTest {
    @Test fun bothSourcesBeatSingleSourceAtSameRank() {
        assertTrue(LastFmRadioRules.consensus(3,3)>LastFmRadioRules.consensus(3,null))
        assertTrue(LastFmRadioRules.consensus(3,3)>LastFmRadioRules.consensus(null,3))
        assertTrue(LastFmRadioRules.consensus(1,null)>LastFmRadioRules.consensus(40,null))
    }
    @Test fun removedProvidersMigrateSafely() {
        assertEquals(listOf("android","fish"),DjVoice.providers)
        assertEquals("fish",DjVoice.supportedProvider("openai",true))
        assertEquals("android",DjVoice.supportedProvider("eleven",false))
        assertEquals("android",DjVoice.supportedProvider("android",true))
        assertEquals("fish",DjVoice.supportedProvider("fish",true))
    }
}
