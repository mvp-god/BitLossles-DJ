package com.music.bitchord.playback.dj

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.exoplayer.ExoPlayer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Local-first FM announcer. Called only from the playback service main thread. */
internal class RadioDj(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("radio_dj", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var closed = false
    private var lastTrack: String? = null
    private var lastAt: Long? = null
    private var token: String? = null
    private var serial = 0L
    private var ducked: ExoPlayer? = null
    private var previousVolume = 1f
    private var reducedVolume = 1f
    private val cycle by lazy {
        val phrases = app.assets.open("radio_dj_phrases.txt").bufferedReader().use { reader ->
            reader.readLines().map(String::trim).filter(String::isNotBlank)
        }
        PhraseCycle(phrases)
    }

    private fun initVoice() {
        if (tts != null || closed) return
        tts = TextToSpeech(app) { status ->
            handler.post {
                if (closed) return@post
                val voice = tts ?: return@post
                if (status != TextToSpeech.SUCCESS) return@post
                val offline = voice.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "es" }
                val chosen = offline.firstOrNull { it.name == prefs.getString("voice", "") }
                    ?: offline.firstOrNull { it.locale.country == "PE" }
                    ?: offline.firstOrNull()
                if (chosen != null) voice.voice = chosen else return@post
                voice.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { handler.post { finish(utteranceId) } }
                    @Deprecated("Deprecated in Android SDK")
                    override fun onError(utteranceId: String?) { handler.post { finish(utteranceId) } }
                })
                ready = true
            }
        }
    }

    fun tick(player: ExoPlayer?, allowed: Boolean) {
        if (closed) return
        val item = player?.currentMediaItem
        val id = item?.mediaId
        if (!prefs.getBoolean("enabled", false) || !allowed || player == null || !player.isPlaying || id.isNullOrBlank()) {
            cancel()
            return
        }
        if (token != null && (ducked !== player || lastTrack != id)) cancel()
        if (lastTrack == id) return
        val interval = prefs.getInt("interval", 0).coerceIn(0, 60) * 60_000L
        val now = SystemClock.elapsedRealtime()
        if (lastAt?.let { now - it < interval } == true) {
            lastTrack = id
            return
        }
        initVoice()
        if (!ready || token != null) return
        val title = item.mediaMetadata.title?.toString()?.trim().orEmpty()
        if (title.isBlank()) return
        val voice = tts ?: return
        val selected = prefs.getString("voice", "").orEmpty()
        voice.voices.orEmpty().firstOrNull {
            it.name == selected && !it.isNetworkConnectionRequired && it.locale.language == "es"
        }?.let { voice.voice = it }
        val used = prefs.getString("used", "").orEmpty().split(",").mapNotNull(String::toIntOrNull).toSet()
        val (index, next) = cycle.next(used, prefs.getInt("last", -1))
        val time = if (prefs.getBoolean("time", false)) SimpleDateFormat("HH:mm", Locale("es", "PE")).format(Date()) else null
        val message = cycle.message(index, title, item.mediaMetadata.artist?.toString().orEmpty(), time)
        val newToken = "dj-" + (++serial)
        lastTrack = id
        token = newToken
        ducked = player
        previousVolume = player.volume
        reducedVolume = previousVolume * (1f - prefs.getInt("duck", 45).coerceIn(0, 85) / 100f)
        player.volume = reducedVolume
        voice.setSpeechRate(prefs.getFloat("speed", 1f).coerceIn(0.7f, 1.4f))
        val result = voice.speak(message, TextToSpeech.QUEUE_FLUSH, Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.getFloat("voiceVolume", 1f).coerceIn(0.2f, 1f))
        }, newToken)
        if (result == TextToSpeech.SUCCESS) {
            lastAt = now
            prefs.edit().putString("used", next.joinToString(",")).putInt("last", index).apply()
            handler.postDelayed({ if (token == newToken) cancel() }, 25_000L)
        } else finish(newToken)
    }

    private fun finish(id: String?) {
        if (id == null || token != id) return
        token = null
        ducked?.let { p ->
            // Do not overwrite a gain that AutoMix or a player handoff has since changed.
            runCatching { if (kotlin.math.abs(p.volume - reducedVolume) < 0.001f) p.volume = previousVolume }
        }
        ducked = null
    }
    private fun cancel() {
        val id = token ?: return
        tts?.stop()
        finish(id)
    }
    fun close() {
        closed = true
        cancel()
        tts?.shutdown()
        tts = null
        handler.removeCallbacksAndMessages(null)
    }
}
