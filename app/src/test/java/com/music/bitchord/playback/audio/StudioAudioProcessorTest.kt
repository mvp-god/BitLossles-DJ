package com.music.bitchord.playback.audio
import com.music.bitchord.playback.AudioStudioConfig
import com.music.bitchord.playback.LoudnessProcessor
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
class StudioAudioProcessorTest {
    private fun block(frames:Int,sample:Float)=AudioBlock(2,frames).apply { reset(frames); samples.fill(sample) }
    @Test fun offIsBitExact() {
        val p=StudioAudioProcessor(); p.configure(48000,2)
        val b=block(64,.1234567f); val before=b.samples.copyOf()
        p.process(b); assertArrayEquals(before,b.samples,0f); assertFalse(p.active)
    }
    @Test fun bitPerfectBypassesWithoutErasing() {
        val c=AudioStudioConfig(true,4f,30,false,3,25)
        assertEquals(AudioStudioConfig.OFF,c.effective(true))
        assertEquals(c,c.effective(false))
        assertEquals(1f,AudioStudioConfig.speed(.85f,true),0f)
    }
    @Test fun pitchSemitonesAndRate() {
        assertEquals(2f,AudioStudioConfig(semitones=12).pitch(.8f),.0001f)
        assertEquals(.8f,AudioStudioConfig(preservePitch=false).pitch(.8f),.0001f)
        assertEquals(1f,AudioStudioConfig().pitch(.8f),.0001f)
    }
    @Test fun boostAndLimiter() {
        val p=StudioAudioProcessor { AudioStudioConfig(true,12f,0) }
        val limiter=LoudnessProcessor()
        p.configure(48000,2); limiter.configure(48000,2)
        val b=block(8192,.6f); p.process(b)
        assertTrue(b.samples.last()>1f)
        limiter.holdLimiter=p.active; limiter.process(b)
        assertTrue(b.samples.all { abs(it)<=.986f })
    }
    @Test fun compressionReducesRelativeDynamics() {
        fun end(sample:Float):Float {
            val p=StudioAudioProcessor { AudioStudioConfig(true,0f,100) }
            p.configure(48000,2)
            val b=block(24000,sample); p.process(b); return b.samples.last()
        }
        assertTrue(end(.8f)/end(.08f)<10f)
    }
    @Test fun roomTailAndFlush() {
        val p=StudioAudioProcessor { AudioStudioConfig(reverb=50) }
        p.configure(48000,2)
        val b=block(4800,0f); b.samples[0]=1f; b.samples[1]=1f
        p.process(b); assertTrue(b.samples.drop(2).any { abs(it)>.001f })
        p.flush(); val silence=block(4800,0f); p.process(silence)
        assertTrue(silence.samples.all { it==0f })
    }
}
