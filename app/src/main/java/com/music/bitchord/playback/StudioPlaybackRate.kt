package com.music.bitchord.playback
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
internal fun studioBaseSpeed() = AudioStudioConfig.speed(AppSettings.playbackSpeed.value, AppSettings.bitPerfectMode.value != BitPerfectMode.OFF)
internal fun studioPlaybackParameters(rate:Float = studioBaseSpeed()): PlaybackParameters {
    if (AppSettings.bitPerfectMode.value != BitPerfectMode.OFF) return PlaybackParameters.DEFAULT
    return PlaybackParameters(rate.coerceIn(.25f,4f),AppSettings.audioStudio.value.pitch(studioBaseSpeed()))
}
internal fun ExoPlayer.applyStudioRate(rate:Float = studioBaseSpeed()) {
    val params=studioPlaybackParameters(rate)
    if (playbackParameters != params) setPlaybackParameters(params)
}
