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
    private val gate = DjAnnouncementGate()
    private var currentKey: String? = null
    private var active: Job? = null
    private var target: ExoPlayer? = null
    private var ducked: ExoPlayer? = null
    private var originalVolume = 1f
    private var duckVolume = 1f
    private var generation = 0L
    private var status = ""
    private val phrases by lazy { app.assets.open("radio_dj_phrases.txt").bufferedReader().use { it.readLines().map(String::trim).filter(String::isNotBlank) } }
    private val cycle by lazy { PhraseCycle(phrases) }

    private fun updateStatus(value: String) {
        if (status == value) return
        status = value
        prefs.edit().putString("automaticStatus", value).apply()
    }

    fun reportFailure(reason: String) { updateStatus("Error del disparador: " + reason.take(80)) }

    fun tick(player: ExoPlayer?, entryId: String?, blocked: String?) {
        val item = player?.currentMediaItem
        val id = item?.mediaId
        val key = id?.takeIf { it.isNotBlank() }?.let { entryId?.takeIf(String::isNotBlank) ?: it }
        val now = SystemClock.elapsedRealtime()
        if (!prefs.getBoolean("enabled", false)) {
            if (currentKey != null) { generation++; currentKey = null; gate.reset() }
            cancel()
            updateStatus("Locutor desactivado")
            return
        }
        if (currentKey != key) {
            generation++
            currentKey = key
            gate.observe(key)
            cancel()
        }
        if (blocked != null || player == null || !player.isPlaying || item == null || key == null) {
            if (active?.isActive == true) { gate.interrupted(now); cancel() }
            updateStatus(blocked ?: "Esperando reproducción")
            return
        }
        if (target != null && target !== player) {
            generation++
            gate.interrupted(now)
            cancel()
        }
        if (ducked === player && active?.isActive == true && player.volume != duckVolume) player.volume = duckVolume
        if (active?.isCompleted == false) return
        if (gate.wasAnnounced()) { updateStatus("Canción anunciada"); return }
        if (gate.exhausted()) return
        val interval = prefs.getInt("interval", 0).coerceIn(0, 60) * 60_000L
        if (!gate.canStart(now, interval)) return
        val title = item.mediaMetadata.title?.toString()?.trim().orEmpty()
        if (title.isBlank()) { updateStatus("Esperando título de la canción"); return }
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
        target = player
        updateStatus("Generando locución…")
        active = scope.launch {
            val clips = mutableListOf<File>()
            var started = false
            try {
                if (provider == "android") clips += DjVoice.local(app, message)
                else if (provider == "fish" && prefs.getBoolean("fishCache", false) && phrasesEnabled) {
                    // If Android has no offline Spanish voice, the full cloud
                    // announcement still works, just as the voice test does.
                    try {
                        clips += DjVoice.cloud(app, provider, prefix, cache = true)
                        clips += DjVoice.local(app, detail)
                    } catch (e: CancellationException) {
                        if (e !is TimeoutCancellationException) throw e
                        clips.forEach { DjVoice.removeTemporary(app,it) }; clips.clear()
                        clips += DjVoice.cloud(app, provider, message)
                    } catch (e: Exception) {
                        clips.forEach { DjVoice.removeTemporary(app,it) }; clips.clear()
                        clips += DjVoice.cloud(app, provider, message)
                    }
                } else clips += DjVoice.cloud(app, provider, message)
                ensureActive()
                if (generation != currentGeneration || player.currentMediaItem?.mediaId != id || !player.isPlaying) {
                    if (generation == currentGeneration) gate.interrupted(SystemClock.elapsedRealtime())
                    return@launch
                }
                for (clip in clips) {
                    DjVoice.play(app, clip) {
                        if (!started) {
                            originalVolume = player.volume
                            duckVolume = originalVolume * DjVoice.musicGain(DjVoice.musicPercent(app))
                            ducked = player
                            player.volume = duckVolume
                            started = true
                            gate.started(SystemClock.elapsedRealtime())
                            updateStatus("Reproduciendo locución")
                            if (phrasesEnabled) prefs.edit().putString("used", next.joinToString(",")).putInt("last", index).apply()
                        }
                    }
                }
                updateStatus("Canción anunciada")
                prefs.edit().putString("lastStatus", "Última locución reproducida").apply()
            } catch (e: TimeoutCancellationException) {
                if (generation == currentGeneration) {
                    gate.failed(SystemClock.elapsedRealtime())
                    updateStatus("Tiempo de espera de locución agotado")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == currentGeneration) {
                    gate.failed(SystemClock.elapsedRealtime())
                    updateStatus("Error de locución: " + e.javaClass.simpleName)
                }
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
        restore()
    }
    fun close() { cancel(); scope.cancel() }
}
