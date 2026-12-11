package com.music.bitchord.ui.screens

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.music.bitchord.playback.dj.DjVoice
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

@Composable
internal fun RadioDjSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { DjVoice.prefs(context) }
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    var interval by remember { mutableStateOf(prefs.getInt("interval", 0).toFloat()) }
    var music by remember { mutableStateOf(DjVoice.musicPercent(context).toFloat()) }
    var speed by remember { mutableStateOf(DjVoice.speed(context)) }
    var gain by remember { mutableStateOf(DjVoice.gain(context).toFloat()) }
    var time by remember { mutableStateOf(prefs.getBoolean("time", false)) }
    var phrases by remember { mutableStateOf(prefs.getBoolean("phrasesEnabled", true)) }
    var cache by remember { mutableStateOf(prefs.getBoolean("fishCache", false)) }
    var provider by remember { mutableStateOf(DjVoice.provider(context)) }
    var voiceId by remember { mutableStateOf(prefs.getString("voice", "").orEmpty()) }
    var open by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf(prefs.getString("lastStatus", "Sin prueba todavía").orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var automaticStatus by remember { mutableStateOf(prefs.getString("automaticStatus", "Esperando reproducción").orEmpty()) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "automaticStatus") automaticStatus = prefs.getString(key, "").orEmpty()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var apiVoice by remember(provider) { mutableStateOf(prefs.getString(provider + "_voice", if (provider == "openai") "alloy" else "").orEmpty()) }
    var model by remember(provider) { mutableStateOf(prefs.getString(provider + "_model", if (provider == "openai") "tts-1" else "eleven_multilingual_v2").orEmpty()) }
    var apiKey by remember(provider) { mutableStateOf("") }
    DisposableEffect(context, open) {
        var active = true
        var tts: TextToSpeech? = null
        if (open) tts = TextToSpeech(context.applicationContext) { result ->
            if (active && result == TextToSpeech.SUCCESS) {
                voices = tts?.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "es" }.map { it.name }.sorted()
            }
        }
        onDispose { active = false; tts?.shutdown() }
    }
    fun saveApi() {
        prefs.edit().putString(provider + "_voice", apiVoice.trim()).putString(provider + "_model", model.trim()).apply()
        if (apiKey.isNotBlank()) { DjVoice.setKey(context, provider, apiKey.trim()); apiKey = "" }
    }
    fun sample() {
        if (busy) return
        if (provider != "android") saveApi()
        busy = true
        status = "Generando muestra…"
        scope.launch {
            try { DjVoice.sample(context, provider); status = "Muestra reproducida correctamente" }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message?.take(140) ?: "Error de voz" }
            finally { busy = false }
        }
    }
    SettingsGroup(header = "Locutor FM", footer = "Anuncia las canciones en español. La mezcla requiere Bit-perfect desactivado y reproducción local; durante una transición audible espera a que termine.") {
        DjToggle("Habilitar", "Activar el locutor", enabled) { enabled = it; prefs.edit().putBoolean("enabled", it).apply() }
        DjInfo("Información del módulo", "Integrado en BitChord · versión experimental 1.3")
        DjInfo("Estado", if (enabled) "Activado" else "Desactivado")
        DjInfo("Prueba de voz / servidor", status)
        DjInfo("Locución automática", automaticStatus)
        TextButton(onClick = { sample() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Comprobar voz / servidor", color = MaterialTheme.colorScheme.onSurface) }
    }
    SettingsGroup(header = "Opciones") {
        DjToggle("Anunciar la hora local", "Incluye la hora del teléfono", time) { time = it; prefs.edit().putBoolean("time", it).apply() }
        DjSlider("Velocidad de voz (×)", String.format(java.util.Locale.US, "%.2f", speed), speed, 0.7f..1.4f, { speed = it }) { prefs.edit().putFloat("speed", speed).apply() }
        DjSlider("Volumen del locutor (dB)", "+" + gain.roundToInt(), gain, 0f..12f, { gain = it }) { prefs.edit().putInt("gainDb", gain.roundToInt()).apply() }
        DjInfo("Ganancia de voz", "0 = original. El refuerzo depende del soporte de audio del dispositivo.")
        DjSlider("Música durante el anuncio", music.roundToInt().toString(), music, 0f..100f, { music = it }) { prefs.edit().putInt("musicPercent", music.roundToInt()).apply() }
        DjInfo("Volumen musical", "0 = silencio; 100 = volumen normal.")
        DjSlider("Intervalo entre locuciones (min)", interval.roundToInt().toString(), interval, 0f..60f, { interval = it }) { prefs.edit().putInt("interval", interval.roundToInt()).apply() }
        DjInfo("Intervalo", "0 anuncia cada canción; los demás valores esperan la siguiente pista.")
        DjToggle("Guardar frases de Fish Audio", "Hasta 32 MiB. El título y la hora usan una voz local española.", cache) { cache = it; prefs.edit().putBoolean("fishCache", it).apply() }
        DjToggle("Frases de DJ", "200 frases barajadas sin repetir hasta completar el ciclo.", phrases) { phrases = it; prefs.edit().putBoolean("phrasesEnabled", it).apply() }
    }
    SettingsGroup(header = "Preferencias de voz", footer = "Las API reciben el texto del anuncio. Los fallos automáticos se muestran en el diagnóstico; no compartas tus claves.") {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("android" to "Motor de Android", "fish" to "Fish Audio · Español expresivo", "eleven" to "ElevenLabs", "openai" to "OpenAI").forEach { (id, label) ->
                if (provider == id) Button(onClick = {}, modifier = Modifier.fillMaxWidth()) { Text(label, color = MaterialTheme.colorScheme.onPrimary) }
                else OutlinedButton(onClick = { if (!busy) { provider = id; prefs.edit().putString("provider", id).apply() } }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(label, color = MaterialTheme.colorScheme.onSurface) }
            }
            if (provider == "android") {
                OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(voiceId.ifBlank { "Elegir voz local" }, color = MaterialTheme.colorScheme.onSurface) }
            } else {
                Text(if (provider == "fish") "Modelo s3-pro-free (sujeto a límites de uso)." else "La API puede consumir créditos de tu cuenta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value = apiVoice, onValueChange = { apiVoice = it }, label = { Text("ID / nombre de voz") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                if (provider != "fish") OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Modelo") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = apiKey, onValueChange = { apiKey = it }, label = { Text("Nueva clave API (opcional)") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedButton(onClick = { DjVoice.setKey(context, provider, null); apiKey = ""; status = "Clave eliminada" }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Quitar clave guardada", color = MaterialTheme.colorScheme.onSurface) }
                Button(onClick = { saveApi(); status = "Configuración guardada" }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Guardar y usar API", color = MaterialTheme.colorScheme.onPrimary) }
            }
            OutlinedButton(onClick = { sample() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Generando…" else "Probar voz", color = MaterialTheme.colorScheme.onSurface) }
            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Voces instaladas", color = MaterialTheme.colorScheme.onSurface) },
        text = { Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            if (voices.isEmpty()) Text("Instala una voz en español desde los ajustes de Android.", color = MaterialTheme.colorScheme.onSurface)
            voices.forEach { name -> TextButton(onClick = { voiceId = name; prefs.edit().putString("voice", name).apply(); open = false }) { Text(name, color = MaterialTheme.colorScheme.onSurface) } }
        } }, confirmButton = { TextButton(onClick = { open = false }) { Text("Cerrar", color = MaterialTheme.colorScheme.onSurface) } })
}

@Composable private fun DjInfo(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyLarge)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}
@Composable private fun DjToggle(title: String, detail: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyLarge)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = value, onCheckedChange = change)
    }
}
@Composable private fun DjSlider(title: String, display: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit, done: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodyLarge)
            Text(display, color = MaterialTheme.colorScheme.onBackground)
        }
        Slider(value = value, onValueChange = change, onValueChangeFinished = done, valueRange = range)
    }
}
