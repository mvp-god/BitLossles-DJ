package com.music.bitchord.playback.dj

import android.content.Context
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class RadioDj(context: Context) {
    private val app = context.applicationContext
    private val prefs = DjVoice.prefs(app)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var lastTrack: String? = null
    private var lastAt: Long? = null
    private var active: Job? = null
    private var target: ExoPlayer? = null
    private var ducked: ExoPlayer? = null
    private var originalVolume = 1f
    private var duckVolume = 1f
    private var generation = 0L
    private val phrases by lazy { app.assets.open("radio_dj_phrases.txt").bufferedReader().use { it.readLines().map(String::trim).filter(String::isNotBlank) } }
    private val cycle by lazy { PhraseCycle(phrases) }

    fun onTrackChanged() {
        generation++
        lastTrack = null
        cancel()
    }

    fun tick(player: ExoPlayer?, allowed: Boolean) {
        val item = player?.currentMediaItem
        val id = item?.mediaId
        if (!prefs.getBoolean("enabled", false)) {
            cancel()
            lastTrack = null
            return
        }
        if (!allowed || player == null || !player.isPlaying || id.isNullOrBlank()) {
            cancel()
            return
        }
        if (target != null && target !== player) cancel()
        if (ducked === player && active?.isActive == true && player.volume != duckVolume) player.volume = duckVolume
        if (active?.isActive == true || lastTrack == id) return
        val interval = prefs.getInt("interval", 0).coerceIn(0, 60) * 60_000L
        val now = SystemClock.elapsedRealtime()
        if (lastAt?.let { now - it < interval } == true) {
            lastTrack = id
            return
        }
        val title = item.mediaMetadata.title?.toString()?.trim().orEmpty()
        if (title.isBlank()) return
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val used = prefs.getString("used", "").orEmpty().split(",").mapNotNull(String::toIntOrNull).toSet()
        val (index, next) = cycle.next(used, prefs.getInt("last", -1))
        val phrasesEnabled = prefs.getBoolean("phrasesEnabled", true)
        val time = if (prefs.getBoolean("time", false)) SimpleDateFormat("HH:mm", Locale("es", "PE")).format(Date()) else null
        val metadata = title + if (artist.isBlank()) "." else ", de " + artist + "."
        val prefix = if (phrasesEnabled) phrases[index].trimEnd(':', '.', '…') + "." else ""
        val detail = listOfNotNull(time?.let { "Son las " + it + "." }, "Suena " + metadata).joinToString(" ")
        val message = if (phrasesEnabled) cycle.message(index, title, artist, time) else detail
        val provider = DjVoice.provider(app)
        val currentGeneration = generation
        lastTrack = id
        target = player
        active = scope.launch {
            val clips = mutableListOf<File>()
            var started = false
            try {
                if (provider == "android") clips += DjVoice.local(app, message)
                else if (provider == "fish" && prefs.getBoolean("fishCache", false) && phrasesEnabled) {
                    clips += DjVoice.cloud(app, provider, prefix, cache = true)
                    clips += DjVoice.local(app, detail)
                } else clips += DjVoice.cloud(app, provider, message)
                ensureActive()
                if (generation != currentGeneration || player.currentMediaItem?.mediaId != id || !player.isPlaying) return@launch
                for (clip in clips) {
                    DjVoice.play(app, clip) {
                        if (!started) {
                            originalVolume = player.volume
                            duckVolume = originalVolume * DjVoice.musicGain(DjVoice.musicPercent(app))
                            ducked = player
                            player.volume = duckVolume
                            started = true
                            lastAt = SystemClock.elapsedRealtime()
                            if (phrasesEnabled) prefs.edit().putString("used", next.joinToString(",")).putInt("last", index).apply()
                        }
                    }
                }
                prefs.edit().putString("lastStatus", "Última locución reproducida").apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                prefs.edit().putString("lastStatus", e.message?.take(140) ?: "Error de locución").apply()
            } finally {
                clips.forEach { DjVoice.removeTemporary(app, it) }
                restore()
                target = null
            }
        }
    }
    private fun restore() {
        val p = ducked ?: return
        ducked = null
        runCatching { if (kotlin.math.abs(p.volume - duckVolume) < 0.001f) p.volume = originalVolume }
    }
    private fun cancel() {
        active?.cancel()
        // Keep the job until its finally block runs; avoid overlapping announcements.
        restore()
    }
    fun close() {
        cancel()
        scope.cancel()
    }
}
