package com.music.bitchord.playback.dj

import org.junit.Assert.*
import org.junit.Test

class DjAnnouncementGateTest {
    @Test fun interruptedBeforeVoiceRetries() {
        val gate = DjAnnouncementGate()
        gate.observe("entry1")
        assertTrue(gate.canStart(1000,0))
        gate.interrupted(1000)
        assertFalse(gate.canStart(1200,0))
        assertTrue(gate.canStart(1600,0))
        gate.started(1600)
        assertFalse(gate.canStart(5000,0))
    }
    @Test fun queueEntryChangesAndIntervalIsRespected() {
        val gate = DjAnnouncementGate()
        gate.observe("entry1")
        gate.started(1000)
        gate.observe("entry2")
        assertFalse(gate.canStart(2000,60000))
        assertTrue(gate.canStart(61000,60000))
    }
    @Test fun retriesAreBoundedAndResetOnNewEntry() {
        val gate = DjAnnouncementGate()
        gate.observe("entry1")
        gate.failed(1000); gate.failed(5000); gate.failed(12000)
        assertTrue(gate.exhausted())
        assertFalse(gate.canStart(50000,0))
        gate.observe("entry2")
        assertTrue(gate.canStart(50000,0))
    }
}
