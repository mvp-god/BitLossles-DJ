package com.music.bitchord.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.BitPerfectMode
import com.music.bitchord.playback.AudioStudioConfig
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.Locale

@Composable
internal fun AudioStudioSettings() {
    val config by AppSettings.audioStudio.collectAsStateWithLifecycle()
    val speed by AppSettings.playbackSpeed.collectAsStateWithLifecycle()
    val bitMode by AppSettings.bitPerfectMode.collectAsStateWithLifecycle()
    val normalization by AppSettings.loudnessNormalization.collectAsStateWithLifecycle()
    val enabled = bitMode == BitPerfectMode.OFF
    fun update(transform: (AudioStudioConfig) -> AudioStudioConfig) = AppSettings.setAudioStudio(transform(AppSettings.audioStudio.value))
    SettingsGroup(header = "Audio Studio", footer = "Los efectos cambian el sonido original. Usa un nivel de escucha cómodo. Los ajustes se conservan al activar Bit-perfect.") {
        Text(if (enabled) "Procesamiento local Float32 · disponible" else "Bit-perfect activo · efectos suspendidos",
            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(16.dp))
    }
    SettingsGroup(header = "Sonoridad (Loudness)", footer = "La compresión reduce las diferencias entre pasajes suaves y fuertes. El limitador protege la señal digital, no garantiza ausencia de distorsión ni un nivel de escucha seguro.") {
        StudioGraphic(false, config.compression / 100f)
        StudioToggle("Sonoridad", config.loudness, enabled) { value -> update { it.copy(loudness = value) } }
        val presets = listOf("Suave" to (2f to 15), "Impactante" to (4f to 30), "Modo nocturno" to (0f to 65))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (label, values) ->
                FilterChip(selected = config.loudness && config.gainDb == values.first && config.compression == values.second,
                    onClick = { update { it.copy(loudness = true, gainDb = values.first, compression = values.second) } },
                    label = { Text(label) }, enabled = enabled)
            }
        }
        StudioSlider("Realce", { String.format(Locale.US, "+%.1f dB",it) }, config.gainDb, 0f..12f, enabled && config.loudness, 23) { value -> update { it.copy(gainDb = (value*2).roundToInt()/2f) } }
        StudioSlider("Compresión", { "${it.roundToInt()}%" }, config.compression.toFloat(), 0f..100f, enabled && config.loudness, 0) { value -> update { it.copy(compression = value.roundToInt()) } }
        StudioToggle("Normalización del audio", normalization, enabled, AppSettings::setLoudnessNormalization)
        TextButton(onClick = { update { it.copy(loudness = false, gainDb = 0f, compression = 0) } }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Restablecer sonoridad") }
    }
    SettingsGroup(header = "Velocidad y tono", footer = "La velocidad y el tono usan Media3. LoopMix no se usa con tono o velocidad personalizados. La reverberación añade un ambiente digital ligero.") {
        StudioGraphic(true, speed)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Velocidad de reproducción", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = { AppSettings.setPlaybackSpeed((speed - .05f).coerceIn(.5f,1.5f)) }, enabled = enabled) { Text("−") }
            Text(String.format(Locale.US,"%.2f×",speed),color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = { AppSettings.setPlaybackSpeed((speed + .05f).coerceIn(.5f,1.5f)) }, enabled = enabled) { Text("+") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Normal","Lento","Lento + reverberación","Nightcore").forEachIndexed { i,label ->
                val rate = listOf(1f,.85f,.85f,1.2f)[i]
                val tone = if (i == 3) 3 else 0
                val room = if (i == 2) 25 else 0
                FilterChip(selected = abs(speed-rate)<.005f && config.semitones == tone && config.reverb == room && config.preservePitch,
                    onClick = { update { it.copy(preservePitch = true, semitones = tone, reverb = room) }; AppSettings.setPlaybackSpeed(rate) },
                    label = { Text(label) }, enabled = enabled)
            }
        }
        StudioSlider("Velocidad", { String.format(Locale.US,"%.2f×",it) }, speed.coerceIn(.5f,1.5f), .5f..1.5f, enabled, 19) { AppSettings.setPlaybackSpeed(it) }
        StudioToggle("Preservar tono al cambiar velocidad", config.preservePitch, enabled) { value -> update { it.copy(preservePitch = value) } }
        StudioSlider("Tono", { val n = it.roundToInt(); "${if (n > 0) "+" else ""}$n semitonos" }, config.semitones.toFloat(), -12f..12f, enabled,23) { value -> update { it.copy(semitones = value.roundToInt()) } }
        StudioSlider("Reverberación de sala", { "${it.roundToInt()}%" }, config.reverb.toFloat(), 0f..100f, enabled, 0) { value -> update { it.copy(reverb = value.roundToInt()) } }
        TextButton(onClick = { update { it.copy(preservePitch = true, semitones = 0, reverb = 0) }; AppSettings.setPlaybackSpeed(1f) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Restablecer velocidad y tono") }
    }
}
@Composable private fun StudioGraphic(wave: Boolean, value: Float) {
    val color = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxWidth().height(100.dp).padding(16.dp)) {
        if (wave) {
            var last = Offset(0f,size.height/2)
            for (i in 1..100) {
                val next = Offset(size.width*i/100f, size.height/2 + sin(i*.16f*value)*size.height*.32f)
                drawLine(color,last,next,strokeWidth=2.dp.toPx(),cap=StrokeCap.Round)
                last=next
            }
        } else for (i in 0..47) {
            val h = size.height * (.20f + .6f*abs(sin(i*.23f))) * (1f-value*.25f)
            val x = size.width*(i+.5f)/48f
            drawLine(color,Offset(x,(size.height-h)/2),Offset(x,(size.height+h)/2),strokeWidth=3.dp.toPx(),cap=StrokeCap.Round)
        }
    }
}
@Composable private fun StudioToggle(title: String, checked: Boolean, enabled: Boolean, change: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f).padding(end=8.dp),color=MaterialTheme.colorScheme.onSurface)
        Switch(checked=checked,onCheckedChange=change,enabled=enabled)
    }
}
@Composable private fun StudioSlider(title:String, display:(Float)->String, value:Float, range:ClosedFloatingPointRange<Float>, enabled:Boolean, steps:Int, change:(Float)->Unit) {
    // Preview in Compose; apply to the player only once after the gesture.
    var preview by remember(value, enabled) { mutableStateOf(value.coerceIn(range.start, range.endInclusive)) }
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(title,Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface)
            Text(display(preview),color=MaterialTheme.colorScheme.onSurface)
        }
        Slider(value=preview,onValueChange={ preview = it }, onValueChangeFinished={
            if (enabled && preview != value) change(preview)
        },valueRange=range,enabled=enabled,steps=steps)
    }
}
