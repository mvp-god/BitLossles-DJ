package com.music.bitchord.playback.dj

import org.junit.Assert.assertEquals
import org.junit.Test

class DjMusicGainTest {
    @Test fun zeroMutesMusic() { assertEquals(0f, DjVoice.musicGain(0), 0.0001f) }
    @Test fun tenPercentLeavesTenPercent() { assertEquals(0.1f, DjVoice.musicGain(10), 0.0001f) }
    @Test fun fullVolumeIsUnchanged() { assertEquals(1f, DjVoice.musicGain(100), 0.0001f) }
    @Test fun rangeIsClamped() {
        assertEquals(0f, DjVoice.musicGain(-1), 0.0001f)
        assertEquals(1f, DjVoice.musicGain(101), 0.0001f)
    }
}
