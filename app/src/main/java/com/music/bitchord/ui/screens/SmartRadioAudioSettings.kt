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
        footer = "ListenBrainz y MusicBrainz reciben el título y artista de la canción inicial para buscar música. El historial permanece en el teléfono salvo las consultas habituales del motor original. Cambiar de motor y volver a elegir un filtro reconstruye solo la cola automática.") {
        RadioAudioToggle("Motor híbrido externo (experimental)",
            "ListenBrainz recomienda; MusicBrainz valida género y lanzamientos oficiales. Sin clave API. Si faltan metadatos, no rellena con otros estilos.",
            policy.externalEngine) { update(policy.copy(externalEngine = it)) }
        Text(if (policy.externalEngine) "Fuente: ListenBrainz + MusicBrainz · búsqueda de audio de BitChord" else "Fuente: motor anterior de BitChord / YouTube Music",
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup(header = "Preferencias de audio",
        footer = "La preferencia general de música sin video se configura en las preferencias de contenido de BitChord. Aquí solo quedan los filtros de recomendaciones. No cambia la canción actual ni la cola manual.") {
        if (!policy.externalEngine) RadioAudioToggle("Permitir videos en recomendaciones",
            "El motor original puede incluir videos; el nuevo motor requiere una pista de catálogo con álbum y artista identificados.",
            policy.allowVideos) { update(policy.copy(allowVideos = it)) }
        RadioAudioToggle("Permitir versiones en vivo",
            "Incluye grabaciones identificadas como conciertos o directos.",
            policy.allowLive) { update(policy.copy(allowLive = it)) }
        RadioAudioToggle("Permitir remixes",
            "Incluye mezclas alternativas identificadas en el título.",
            policy.allowRemixes) { update(policy.copy(allowRemixes = it)) }
    }
    SettingsGroup(header = "Configuración recomendada") {
        Text("La identificación depende de los metadatos disponibles. Coincidir en canción, artista y álbum oficial reduce covers, pero no garantiza la identidad del audio ni que sea lossless.",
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
