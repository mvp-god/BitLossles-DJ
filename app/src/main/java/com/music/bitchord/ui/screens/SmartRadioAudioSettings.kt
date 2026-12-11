package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.music.bitchord.playback.SmartRadioAudioPolicy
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
        footer = "Soundalike es experimental. Envía título y artista de la canción semilla al servicio externo, sin credenciales ni historial. Desactívalo para volver a YouTube Music y selecciona Todo para regenerar la cola.") {
        RadioAudioToggle("Soundalike Fusion 5.2 (experimental)",
            "Combina similitud musical y afinidad entre oyentes. No requiere clave API. Selecciona Todo para aplicar el cambio.",
            policy.externalEngine) { update(policy.copy(externalEngine = it)) }
        Text(if (policy.externalEngine) "Fuente: Soundalike · catálogo de BitChord" else "Fuente: YouTube Music · radio nativa",
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup(header = "Preferencias de audio",
        footer = "Los filtros solo se aplican a recomendaciones automáticas; no modifican la canción actual ni la cola manual.") {
        if (!policy.externalEngine) RadioAudioToggle("Permitir videos en recomendaciones",
            "Permite versiones de video si no hay audio equivalente.", policy.allowVideos) { update(policy.copy(allowVideos = it)) }
        RadioAudioToggle("Permitir versiones en vivo", "Incluye grabaciones identificadas como directos.",
            policy.allowLive) { update(policy.copy(allowLive = it)) }
        RadioAudioToggle("Permitir remixes", "Incluye mezclas alternativas identificadas en el título.",
            policy.allowRemixes) { update(policy.copy(allowRemixes = it)) }
    }
    SettingsGroup(header = "Configuración recomendada") {
        Text("Todo carga primero recomendaciones de oyentes y después combina ambos rankings. Similares y Por descubrir exigen afinidad adicional; Conocidas usa solo Listeners (no mide popularidad real). Por descubrir excluye el historial local. La radio repone recomendaciones mientras AutoPlay esté activo. La continuidad depende de la conexión y de las coincidencias válidas del catálogo.",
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
