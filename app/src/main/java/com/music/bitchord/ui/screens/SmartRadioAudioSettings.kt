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
    val memory = com.music.bitchord.data.RadioPreferenceMemory
    val preferences by memory.state.collectAsState()
    val syncMessage by memory.message.collectAsState()
    SettingsGroup(header = "Motor de recomendaciones",
        footer = "Motor unificado experimental. Al activarlo, se envían título y artista a Soundalike y MusicBrainz para recomendaciones y metadatos, sin credenciales ni valoraciones. Desactivado conserva la radio nativa. Selecciona Todo para aplicar.") {
        RadioAudioToggle("Native First 9.0 (experimental)",
            "YouTube Music primero; Soundalike como respaldo. Modo estricto conserva la validación de géneros.",
            policy.externalEngine) { update(policy.copy(externalEngine = it)) }
        Text(if (policy.externalEngine) "Fuentes: YouTube Music + Soundalike · BitChord Intelligence" else "Radio nativa · servicio externo no autorizado",
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup(header = "Coherencia musical") {
        RadioAudioToggle("Género estricto","Solo admite género compatible identificado por metadatos. Puede reducir mucho la cola.",
            policy.strictGenre) { update(policy.copy(strictGenre=it)) }
        Text("Género compatible primero. Sin modo estricto se permiten coincidencias no verificadas con evidencia de afinidad; si se conoce el género de origen, una posición alta en una sola lista no basta. El modelo neuronal experimental permanece inactivo.",
            modifier=Modifier.padding(16.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup(header = "Memoria musical") {
        Text(if(preferences.profile=="guest") "Invitado · preferencias guardadas en este teléfono" else "Perfil conectado · preferencias aisladas",
            modifier=Modifier.padding(16.dp))
        Text("Likes: "+preferences.entries.values.count { it.status==com.music.bitchord.data.model.LikeStatus.LIKE }+
            " · Dislikes: "+preferences.entries.values.count { it.status==com.music.bitchord.data.model.LikeStatus.DISLIKE },
            modifier=Modifier.padding(16.dp))
        if(preferences.profile!="guest" && preferences.guestCount>0) {
            TextButton(onClick={ memory.importGuest() }) { Text("Importar preferencias del invitado ("+preferences.guestCount+")") }
        }
        if(preferences.eligible) {
            RadioAudioToggle("Sincronizar preferencias con Google Drive",
                "Solo el mismo perfil y cuenta autorizada en Copia de seguridad. No sube historial ni credenciales.",
                preferences.cloud) { memory.setCloud(it) }
            if(preferences.cloud) TextButton(onClick={ memory.requestSync() }) { Text("Sincronizar ahora") }
        }
        if(syncMessage.isNotBlank()) Text(syncMessage,modifier=Modifier.padding(16.dp))
    }
    SettingsGroup(header = "Preferencias de audio",
        footer = "Los filtros solo se aplican a recomendaciones automáticas; no modifican la canción actual ni la cola manual.") {
        RadioAudioToggle("Permitir videos en recomendaciones",
            "Permite versiones de video si no hay audio equivalente.", policy.allowVideos) { update(policy.copy(allowVideos = it)) }
        RadioAudioToggle("Permitir versiones en vivo", "Incluye grabaciones identificadas como directos.",
            policy.allowLive) { update(policy.copy(allowLive = it)) }
        RadioAudioToggle("Permitir remixes", "Incluye mezclas alternativas identificadas en el título.",
            policy.allowRemixes) { update(policy.copy(allowRemixes = it)) }
    }
    SettingsGroup(header = "Configuración recomendada") {
        Text("Todo fusiona ambos motores; Similares prioriza afinidad; Conocidas combina relevancia nativa y oyentes; Por descubrir excluye el historial local. Cada categoría conserva su cola pendiente y la recupera al regresar. Conocidas prioriza historial y likes; Similares exige evidencia específica de similitud. Por descubrir excluye historial y likes. La diversidad no desplaza géneros compatibles. Las categorías filtradas pueden ampliar la radio desde referencias compatibles de la estación. Se reutilizan resultados locales para responder más rápido. Los filtros de ambiente aparecen solo si YouTube Music los ofrece. Populares está retirada. AutoPlay repone la cola mientras existan coincidencias válidas.",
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
