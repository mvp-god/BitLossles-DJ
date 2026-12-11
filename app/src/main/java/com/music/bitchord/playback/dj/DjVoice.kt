package com.music.bitchord.playback.dj

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.music.bitchord.auth.AuthStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object DjVoice {
    val providers = listOf("android", "fish", "eleven", "openai")
    fun prefs(context: Context) = context.getSharedPreferences("radio_dj", Context.MODE_PRIVATE)
    fun key(context: Context, provider: String): String = AuthStore(context).settingSecret("dj_" + provider).orEmpty()
    fun setKey(context: Context, provider: String, key: String?) = AuthStore(context).setSettingSecret("dj_" + provider, key)
    fun musicGain(percent: Int): Float = percent.coerceIn(0, 100) / 100f
    fun musicPercent(context: Context): Int = prefs(context).let {
        it.getInt("musicPercent", 100 - it.getInt("duck", 90)).coerceIn(0, 100)
    }
    fun provider(context: Context): String = prefs(context).getString("provider", "android").orEmpty().takeIf { it in providers } ?: "android"
    fun speed(context: Context): Float = prefs(context).getFloat("speed", 1f).coerceIn(0.7f, 1.4f)
    fun gain(context: Context): Int = prefs(context).getInt("gainDb", 0).coerceIn(0, 12)

    /** Generate an independent file, so music is not ducked while waiting on synthesis. */
    suspend fun local(context: Context, message: String): File = withContext(Dispatchers.Main) {
        val file = File.createTempFile("dj-local-", ".wav", context.cacheDir)
        var engine: TextToSpeech? = null
        val handler = Handler(Looper.getMainLooper())
        try {
            withTimeout(20_000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    engine = TextToSpeech(context.applicationContext) { status ->
                        handler.post {
                            if (!continuation.isActive) return@post
                            val tts = engine
                            if (status != TextToSpeech.SUCCESS || tts == null) {
                                continuation.resumeWithException(IllegalStateException("Motor Android no disponible"))
                                return@post
                            }
                            val voices = tts.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "es" }
                            val name = prefs(context).getString("voice", "")
                            val chosen = voices.firstOrNull { it.name == name }
                                ?: voices.firstOrNull { it.locale.country == "PE" } ?: voices.firstOrNull()
                            if (chosen == null) {
                                continuation.resumeWithException(IllegalStateException("Instala una voz española sin conexión"))
                                return@post
                            }
                            tts.voice = chosen
                            // Speed is set on the clip player for all providers.
                            tts.setSpeechRate(1f)
                            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {}
                                override fun onDone(utteranceId: String?) {
                                    handler.post { if (continuation.isActive) continuation.resume(Unit) }
                                }
                                @Deprecated("Deprecated in Android SDK")
                                override fun onError(utteranceId: String?) {
                                    handler.post { if (continuation.isActive) continuation.resumeWithException(IllegalStateException("No se pudo generar la voz")) }
                                }
                            })
                            if (tts.synthesizeToFile(message, null, file, UUID.randomUUID().toString()) != TextToSpeech.SUCCESS && continuation.isActive)
                                continuation.resumeWithException(IllegalStateException("No se pudo iniciar la síntesis"))
                        }
                    }
                }
            }
            check(file.length() > 44) { "Audio local vacío" }
            file
        } catch (e: Throwable) {
            file.delete()
            throw e
        } finally {
            engine?.stop()
            engine?.shutdown()
        }
    }

    /** Only official HTTPS endpoints; never send a credential to redirects. */
    suspend fun cloud(context: Context, provider: String, message: String, cache: Boolean = false): File = withContext(Dispatchers.IO) {
        val pref = prefs(context)
        val voice = pref.getString(provider + "_voice", "").orEmpty().trim()
        require(voice.isNotBlank()) { "Falta el ID de voz" }
        val model = when (provider) {
            "fish" -> "s3-pro-free"
            "eleven" -> pref.getString("eleven_model", "eleven_multilingual_v2").orEmpty()
            "openai" -> pref.getString("openai_model", "tts-1").orEmpty()
            else -> error("Proveedor no válido")
        }
        val cacheDir = File(context.cacheDir, "dj-fish").apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-256").digest((provider + "|" + model + "|" + voice + "|" + message).toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        val saved = File(cacheDir, digest + ".mp3")
        if (cache && saved.isFile && saved.length() > 0) {
            saved.setLastModified(System.currentTimeMillis())
            return@withContext saved
        }
        val secret = key(context, provider)
        require(secret.isNotBlank()) { "Falta la clave API" }
        val endpoint = when (provider) {
            "fish" -> "https://api.fish.audio/v1/tts"
            "eleven" -> {
                require(voice.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "ID de voz no válido" }
                "https://api.elevenlabs.io/v1/text-to-speech/" + voice
            }
            else -> "https://api.openai.com/v1/audio/speech"
        }
        val payload = when (provider) {
            "fish" -> JSONObject().put("text", message).put("reference_id", voice).put("format", "mp3")
            "eleven" -> JSONObject().put("text", message).put("model_id", model)
            else -> JSONObject().put("input", message).put("model", model).put("voice", voice).put("response_format", "mp3")
        }
        val output = File.createTempFile("dj-api-", ".mp3", context.cacheDir)
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "audio/mpeg")
            if (provider == "eleven") conn.setRequestProperty("xi-api-key", secret)
            else conn.setRequestProperty("Authorization", "Bearer " + secret)
            if (provider == "fish") conn.setRequestProperty("model", model)
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            check(status in 200..299) { "Error de voz API (HTTP " + status + ")" }
            conn.inputStream.use { input ->
                output.outputStream().use { out ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        check(total <= 8L * 1024 * 1024) { "Clip demasiado grande" }
                        out.write(buffer, 0, count)
                    }
                }
            }
            check(output.length() > 0) { "Audio API vacío" }
            if (cache) {
                output.copyTo(saved, overwrite = true)
                output.delete()
                saved.setLastModified(System.currentTimeMillis())
                val files = cacheDir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
                var size = files.sumOf { it.length() }
                for (file in files) {
                    if (size <= 32L * 1024 * 1024) break
                    if (file == saved) continue
                    val length = file.length()
                    if (file.delete()) size -= length
                }
                saved
            } else output
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun removeTemporary(context: Context, file: File) {
        if (file.parentFile == context.cacheDir) file.delete()
    }

    /** The effect belongs exclusively to the speech player's audio session. */
    suspend fun play(context: Context, file: File, onStart: () -> Unit = {}) = withContext(Dispatchers.Main) {
        val player = MediaPlayer()
        var enhancer: LoudnessEnhancer? = null
        try {
            withTimeout(45_000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    player.setDataSource(file.absolutePath)
                    player.setOnPreparedListener { mp ->
                        if (!continuation.isActive) return@setOnPreparedListener
                        try {
                            val boost = gain(context)
                            if (boost > 0) {
                                enhancer = runCatching { LoudnessEnhancer(mp.audioSessionId).apply {
                                    setTargetGain(boost * 100)
                                    enabled = true
                                } }.getOrNull()
                            }
                            mp.setVolume(1f, 1f)
                            mp.playbackParams = PlaybackParams().setSpeed(speed(context)).setPitch(1f)
                            mp.start()
                            onStart()
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                    player.setOnCompletionListener { if (continuation.isActive) continuation.resume(Unit) }
                    player.setOnErrorListener { _, _, _ ->
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("No se pudo reproducir la voz"))
                        true
                    }
                    player.prepareAsync()
                }
            }
        } finally {
            runCatching { enhancer?.release() }
            player.release()
        }
    }

    suspend fun sample(context: Context, provider: String) {
        val message = "Bienvenidos a BitChord DJ. Disfruta de tu música favorita."
        val file = if (provider == "android") local(context, message) else cloud(context, provider, message)
        try { play(context, file) } finally { removeTemporary(context, file) }
    }
}
