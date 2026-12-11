package com.music.bitchord.playback

import android.content.Context

internal object SmartRadioAudioPreferences {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("smart_radio_audio", Context.MODE_PRIVATE)
    fun read(context: Context): SmartRadioAudioPolicy = prefs(context).let {
        SmartRadioAudioPolicy(
            preferStudio = com.music.bitchord.data.settings.AppSettings.preferMusicOnly.value || !it.getBoolean("allowVideos", false),
            allowVideos = it.getBoolean("allowVideos", false),
            allowLive = it.getBoolean("allowLive", false),
            allowRemixes = it.getBoolean("allowRemixes", false),
            externalEngine = it.getBoolean("radio_v5_soundalike_opt_in", false),
            strictGenre = it.getBoolean("strictGenre", false),
            adaptiveLearning = it.getBoolean("adaptiveLearning", false),
        )
    }
    fun save(context: Context, value: SmartRadioAudioPolicy) {
        prefs(context).edit().remove("preferStudio").putBoolean("radio_v5_soundalike_opt_in", value.externalEngine)
            .putBoolean("allowVideos", value.allowVideos).putBoolean("allowLive", value.allowLive)
            .putBoolean("allowRemixes", value.allowRemixes).putBoolean("strictGenre", value.strictGenre)
            .putBoolean("adaptiveLearning",value.adaptiveLearning).apply()
    }
}
