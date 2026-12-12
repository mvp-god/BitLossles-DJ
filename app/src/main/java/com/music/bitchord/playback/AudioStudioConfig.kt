package com.music.bitchord.playback
import kotlin.math.pow
data class AudioStudioConfig(
    val loudness: Boolean = false, val gainDb: Float = 0f,
    val compression: Int = 0, val preservePitch: Boolean = true,
    val semitones: Int = 0, val reverb: Int = 0,
) {
    fun normalized() = copy(gainDb = if (gainDb.isFinite()) gainDb.coerceIn(0f,12f) else 0f,
        compression = compression.coerceIn(0,100), semitones = semitones.coerceIn(-12,12), reverb = reverb.coerceIn(0,100))
    val dspActive get() = (loudness && (gainDb != 0f || compression != 0)) || reverb != 0
    fun pitch(base: Float): Float = ((if (preservePitch) 1f else base) * 2.0.pow(semitones/12.0).toFloat()).coerceIn(.25f,4f)
    fun effective(bypassed:Boolean) = if (bypassed) OFF else this
    companion object {
        val OFF = AudioStudioConfig()
        fun speed(saved:Float,bypassed:Boolean) = if (bypassed || !saved.isFinite() || saved<=0f) 1f else saved
    }
}
