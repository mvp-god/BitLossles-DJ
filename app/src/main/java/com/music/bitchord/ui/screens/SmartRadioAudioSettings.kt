package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.music.bitchord.playback.SmartRadioAudioPolicy
import com.music.bitchord.playback.RadioCoherence
import com.music.bitchord.playback.SmartRadioAudioPreferences

@Composable
internal fun SmartRadioAudioSettings() {
    val context = LocalContext.current
    var policy by remember(context) { mutableStateOf(SmartRadioAudioPreferences.read(context)) }
    fun update(value: SmartRadioAudioPolicy) {
        policy = value
        SmartRadioAudioPreferences.save(context, value)
    }
    SettingsGroup(header = "Motor de recomendaciones",
        footer = "Las categorías y el orden provienen directamente de YouTube Music. No se requiere una clave API adicional.") {
        Text("YouTube Music · Dynamic Radio 4.3", modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurface)
    }
    SettingsGroup(header = "Coherencia musical",
        footer = "Equilibrado y Estricto consultan nombres de artistas y canciones en MusicBrainz, sin enviar tu historial ni necesitar una cuenta. Los géneros pueden faltar o ser imprecisos. Las categorías nativas no cambian; vuelve a elegir el filtro para aplicar las preferencias.") {
        listOf(
            Triple(RadioCoherence.ORIGINAL, "Original", "Conserva el orden y la selección de YouTube Music, con las preferencias de audio."),
            Triple(RadioCoherence.BALANCED, "Equilibrado", "Descarta incompatibilidades respaldadas por metadatos; conserva canciones sin género verificable."),
            Triple(RadioCoherence.STRICT, "Estricto", "Exige coincidencia de género verificable. Puede ofrecer menos canciones.")
        ).forEach { (mode,title,detail) ->
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp, vertical=8.dp), verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected=policy.coherence==mode,onClick={update(policy.copy(coherence=mode))})
                Column(Modifier.weight(1f)) {
                    Text(title,color=MaterialTheme.colorScheme.onSurface)
                    Text(detail,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    SettingsGroup(header = "Preferencias de audio",
        footer = "La preferencia general de música sin video se configura en las preferencias de contenido de BitChord. Aquí solo quedan los filtros de recomendaciones. No cambia la canción actual ni la cola manual.") {
        RadioAudioToggle("Permitir videos en recomendaciones",
            "Permite versiones de video si no hay una grabación de audio equivalente.",
            policy.allowVideos) { update(policy.copy(allowVideos = it)) }
        RadioAudioToggle("Permitir versiones en vivo",
            "Incluye grabaciones identificadas como conciertos o directos.",
            policy.allowLive) { update(policy.copy(allowLive = it)) }
        RadioAudioToggle("Permitir remixes",
            "Incluye remixes, mezclas extendidas y versiones alternativas identificadas en el título.",
            policy.allowRemixes) { update(policy.copy(allowRemixes = it)) }
    }
    SettingsGroup(header = "Configuración recomendada") {
        Text("Las categorías nativas aparecen tal como las entrega YouTube Music para la estación activa. Si el servidor no ofrece filtros, solo aparece Todo. Las preferencias de audio pueden reducir los resultados.",
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { update(SmartRadioAudioPolicy()) }, modifier = Modifier.fillMaxWidth()) {
            Text("Restablecer preferencias", color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
@Composable
private fun RadioAudioToggle(title: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = change)
    }
}
