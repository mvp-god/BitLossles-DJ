package com.music.bitchord.ui.screens

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun RadioDjSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("radio_dj", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    var interval by remember { mutableStateOf(prefs.getInt("interval", 0).toFloat()) }
    var duck by remember { mutableStateOf(prefs.getInt("duck", 45).toFloat()) }
    var speed by remember { mutableStateOf(prefs.getFloat("speed", 1f)) }
    var volume by remember { mutableStateOf(prefs.getFloat("voiceVolume", 1f)) }
    var time by remember { mutableStateOf(prefs.getBoolean("time", false)) }
    var voiceId by remember { mutableStateOf(prefs.getString("voice", "").orEmpty()) }
    var open by remember { mutableStateOf(false) }
    var voices by remember { mutableStateOf<List<String>>(emptyList()) }
    DisposableEffect(context, open) {
        var active = true
        var tts: TextToSpeech? = null
        if (open) tts = TextToSpeech(context.applicationContext) { status ->
            if (active && status == TextToSpeech.SUCCESS) {
                voices = tts?.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "es" }
                    .map { it.name }.sorted()
            }
        }
        onDispose { active = false; tts?.shutdown() }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Locutor FM", style = MaterialTheme.typography.titleMedium)
            Switch(checked = enabled, onCheckedChange = { enabled = it; prefs.edit().putBoolean("enabled", it).apply() })
        }
        if (enabled) {
            Text("Voz local en español. No requiere una clave API.")
            TextButton(onClick = { open = true }) { Text(if (voiceId.isBlank()) "Elegir voz local" else voiceId) }
            if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Voces instaladas") },
                text = { Column { if (voices.isEmpty()) Text("Instala una voz en español desde los ajustes de Android.")
                    voices.take(12).forEach { name -> TextButton(onClick = { voiceId = name; prefs.edit().putString("voice", name).apply(); open = false }) { Text(name) } }
                } }, confirmButton = { TextButton(onClick = { open = false }) { Text("Cerrar") } })
            Text(if (interval.roundToInt() == 0) "Anunciar cada canción" else "Intervalo: " + interval.roundToInt() + " min")
            Slider(value = interval, onValueChange = { interval = it }, onValueChangeFinished = { prefs.edit().putInt("interval", interval.roundToInt()).apply() }, valueRange = 0f..60f)
            Text("Atenuación musical: " + duck.roundToInt() + "%")
            Slider(value = duck, onValueChange = { duck = it }, onValueChangeFinished = { prefs.edit().putInt("duck", duck.roundToInt()).apply() }, valueRange = 0f..85f)
            Text("Velocidad: " + String.format(java.util.Locale.US, "%.2f", speed) + "x")
            Slider(value = speed, onValueChange = { speed = it }, onValueChangeFinished = { prefs.edit().putFloat("speed", speed).apply() }, valueRange = 0.7f..1.4f)
            Text("Volumen de voz: " + (volume * 100).roundToInt() + "%")
            Slider(value = volume, onValueChange = { volume = it }, onValueChangeFinished = { prefs.edit().putFloat("voiceVolume", volume).apply() }, valueRange = 0.2f..1f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Anunciar la hora")
                Switch(checked = time, onCheckedChange = { time = it; prefs.edit().putBoolean("time", it).apply() })
            }
            Text("Se omite en Cast, bit-perfect y durante transiciones AutoMix.")
        }
    }
}
