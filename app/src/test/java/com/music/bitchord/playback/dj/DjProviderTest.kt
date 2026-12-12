package com.music.bitchord.playback.dj

import org.junit.Assert.*
import org.junit.Test

class DjProviderTest {
    @Test fun removedProvidersMigrateSafely() {
        assertEquals(listOf("android","fish"),DjVoice.providers)
        assertEquals("fish",DjVoice.supportedProvider("openai",true))
        assertEquals("android",DjVoice.supportedProvider("eleven",false))
        assertEquals("android",DjVoice.supportedProvider("android",true))
        assertEquals("fish",DjVoice.supportedProvider("fish",true))
    }
}
