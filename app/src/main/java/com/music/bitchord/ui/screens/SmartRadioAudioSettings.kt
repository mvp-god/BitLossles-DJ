package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.LastFmRadioClient
import com.music.bitchord.playback.LastFmRadioException
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.music.bitchord.playback.SmartRadioAudioPolicy
import com.music.bitchord.playback.SmartRadioAudioPreferences

@Composable
internal fun SmartRadioAudioSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedKey by AppSettings.lastfmApiKey.collectAsState()
    var apiKey by remember(savedKey) { mutableStateOf(savedKey) }
    var checking by remember { mutableStateOf(false) }
    var connectionStatus by remember { mutableStateOf("") }
    var policy by remember(context) { mutableStateOf(SmartRadioAudioPreferences.read(context)) }
    fun update(value: SmartRadioAudioPolicy) {
        policy = value
        SmartRadioAudioPreferences.save(context, value)
    }
    SettingsGroup(header = "Motor de recomendaciones",
        footer = "Last.fm recibe títulos y artistas para buscar recomendaciones. No necesita contraseña, sesión ni enviar tu historial. Si no hay clave configurada se usa el motor original; si Last.fm falla, no se sustituye silenciosamente su resultado.") {
        RadioAudioToggle("Motor híbrido Last.fm + YouTube Music (experimental)",
            "Combina candidatos de ambas fuentes; prioriza coincidencias y verifica género y catálogo. Desactívalo para usar el motor original.",
            policy.externalEngine) { update(policy.copy(externalEngine = it)) }
        Text(if (!policy.externalEngine) "Fuente: motor original" else if (savedKey.isBlank()) "Sin clave API · motor original provisional" else "Fuente: Last.fm + radio de YouTube Music · catálogo de BitChord",
            modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(value = apiKey, onValueChange = { apiKey = it; connectionStatus = "" },
            label = { Text("Clave API de Last.fm") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), enabled = !checking,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        TextButton(onClick = {
            AppSettings.setLastfmApiKey(apiKey.trim())
            connectionStatus = "Clave guardada. Prueba la conexión."
        }, enabled = !checking && apiKey.trim() != savedKey, modifier = Modifier.fillMaxWidth()) { Text("Guardar clave API") }
        TextButton(onClick = {
            checking = true
            scope.launch {
                try {
                    val count = LastFmRadioClient.probe(savedKey)
                    connectionStatus = if (count > 0) "Conexión correcta · $count recomendaciones de prueba" else "Conexión correcta, pero no llegaron recomendaciones."
                } catch(e:CancellationException) { throw e }
                catch(e:LastFmRadioException) { connectionStatus = e.userMessage }
                catch(e:Exception) { connectionStatus = "No se pudo comprobar Last.fm." }
                finally { checking = false }
            }
        }, enabled = savedKey.isNotBlank() && !checking, modifier = Modifier.fillMaxWidth()) {
            Text(if (checking) "Comprobando…" else "Comprobar Last.fm")
        }
        if (connectionStatus.isNotBlank()) Text(connectionStatus, modifier = Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurface)
    }
    SettingsGroup(header = "Preferencias de audio",
        footer = "La preferencia general de música sin video se configura en las preferencias de contenido de BitChord. Aquí solo quedan los filtros de recomendaciones. No cambia la canción actual ni la cola manual.") {
        if (!policy.externalEngine || savedKey.isBlank()) RadioAudioToggle("Permitir videos en recomendaciones",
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
        Text("Se verifica título, artista y datos de álbum del catálogo; si Last.fm informa un álbum, se exige coincidencia. No es una prueba de autoría o de audio lossless.",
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
