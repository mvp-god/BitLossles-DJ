package com.music.bitchord.playback

import android.content.Context

internal object SmartRadioAudioPreferences {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("smart_radio_audio", Context.MODE_PRIVATE)
    fun read(context: Context): SmartRadioAudioPolicy = prefs(context).let {
        SmartRadioAudioPolicy(
            preferStudio = it.getBoolean("preferStudio", true),
            allowVideos = it.getBoolean("allowVideos", false),
            allowLive = it.getBoolean("allowLive", false),
            allowRemixes = it.getBoolean("allowRemixes", false),
        )
    }
    fun save(context: Context, value: SmartRadioAudioPolicy) {
        prefs(context).edit().putBoolean("preferStudio", value.preferStudio)
            .putBoolean("allowVideos", value.allowVideos).putBoolean("allowLive", value.allowLive)
            .putBoolean("allowRemixes", value.allowRemixes).apply()
    }
}
