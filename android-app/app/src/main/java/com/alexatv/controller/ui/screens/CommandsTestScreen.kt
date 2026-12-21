package com.alexatv.controller.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.TvCommand
import com.alexatv.controller.ui.MainUiState
import com.alexatv.controller.ui.components.StatusPill
import com.alexatv.controller.ui.components.TvFocusButton
import com.alexatv.controller.ui.theme.AlexaCyan
import com.alexatv.controller.ui.theme.StatusAmber
import com.alexatv.controller.ui.theme.StatusGreen
import com.alexatv.controller.ui.theme.StatusRed
import com.alexatv.controller.ui.theme.TvOutline
import com.alexatv.controller.ui.theme.TvSurface

/**
 * Consola local para probar todos los controladores reales en el TV Box
 * (Apps, búsqueda/reproducción, Remote v2 D-pad, volumen y multimedia).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommandsTestScreen(
    state: MainUiState,
    onRunCommand: (TvCommand, Map<String, String>) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("música relajante") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Prueba Local de Comandos (v2.0)",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Ejecuta cada controlador real en este dispositivo y observa el resultado exacto.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(
                    text = if (state.remoteControlStatus.isConnected) "REMOTE V2 ON" else "REMOTE V2 OFF",
                    color = if (state.remoteControlStatus.isConnected) StatusGreen else StatusAmber
                )
                StatusPill(
                    text = if (state.accessibilityConnected) "A11Y ON" else "A11Y OFF",
                    color = if (state.accessibilityConnected) StatusGreen else StatusAmber
                )
                StatusPill(
                    text = if (state.mediaListenerConnected) "MEDIA ON" else "MEDIA OFF",
                    color = if (state.mediaListenerConnected) StatusGreen else StatusAmber
                )
            }
        }

        state.lastCommandResult?.let { last ->
            LastResultCard(result = last)
        }

        // Búsqueda y reproducción directa
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = TvSurface),
            border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "0. Buscar y reproducir contenido",
                    style = MaterialTheme.typography.titleMedium,
                    color = AlexaCyan
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Título, serie o video") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusButton(
                        text = "Reproducir en YouTube",
                        primary = true,
                        onClick = {
                            onRunCommand(
                                TvCommand.SEARCH_AND_PLAY,
                                mapOf("query" to searchQuery, "app" to "youtube")
                            )
                        }
                    )
                    TvFocusButton(
                        text = "Buscar en YouTube",
                        primary = false,
                        onClick = {
                            onRunCommand(
                                TvCommand.SEARCH_CONTENT,
                                mapOf("query" to searchQuery, "app" to "youtube")
                            )
                        }
                    )
                    TvFocusButton(
                        text = "Buscar en Netflix",
                        primary = false,
                        onClick = {
                            onRunCommand(
                                TvCommand.SEARCH_CONTENT,
                                mapOf("query" to searchQuery, "app" to "netflix")
                            )
                        }
                    )
                    TvFocusButton(
                        text = "Buscar en Disney+",
                        primary = false,
                        onClick = {
                            onRunCommand(
                                TvCommand.SEARCH_CONTENT,
                                mapOf("query" to searchQuery, "app" to "disney")
                            )
                        }
                    )
                }
            }
        }

        CommandGroupCard(
            title = "1. Apertura y cierre de aplicaciones",
            commands = listOf(
                TvCommand.OPEN_YOUTUBE,
                TvCommand.OPEN_NETFLIX,
                TvCommand.OPEN_DISNEY,
                TvCommand.OPEN_PRIME_VIDEO,
                TvCommand.OPEN_SPOTIFY,
                TvCommand.CLOSE_CURRENT_APP,
                TvCommand.CLOSE_ALL_APPS
            ),
            onRunCommand = { cmd -> onRunCommand(cmd, emptyMap()) }
        )

        CommandGroupCard(
            title = "2. Volumen y Multimedia (AudioManager + MediaSession + Remote v2)",
            commands = listOf(
                TvCommand.VOLUME_UP,
                TvCommand.VOLUME_DOWN,
                TvCommand.MUTE,
                TvCommand.PLAY_PAUSE,
                TvCommand.REWIND,
                TvCommand.FAST_FORWARD
            ),
            onRunCommand = { cmd -> onRunCommand(cmd, emptyMap()) }
        )

        CommandGroupCard(
            title = "3. Navegación D-pad (Android TV Remote v2 Nativo)",
            commands = listOf(
                TvCommand.NAVIGATE_UP,
                TvCommand.NAVIGATE_DOWN,
                TvCommand.NAVIGATE_LEFT,
                TvCommand.NAVIGATE_RIGHT,
                TvCommand.SELECT
            ),
            onRunCommand = { cmd -> onRunCommand(cmd, emptyMap()) }
        )

        CommandGroupCard(
            title = "4. Sistema y Energía (Home, Back, Ajustes, Suspender)",
            commands = listOf(
                TvCommand.GO_HOME,
                TvCommand.GO_BACK,
                TvCommand.OPEN_SETTINGS,
                TvCommand.POWER_OFF
            ),
            onRunCommand = { cmd -> onRunCommand(cmd, emptyMap()) }
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun LastResultCard(result: CommandExecutionResult) {
    val accent = if (result.success) StatusGreen else StatusRed
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.12f)),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Última ejecución: ${result.command}",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatusPill(text = result.status.name, color = accent)
            }
            Text(
                text = result.message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (result.detail.isNotBlank()) {
                Text(
                    text = result.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommandGroupCard(
    title: String,
    commands: List<TvCommand>,
    onRunCommand: (TvCommand) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = TvSurface),
        border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = AlexaCyan
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                commands.forEach { cmd ->
                    TvFocusButton(
                        text = cmd.displayName,
                        primary = false,
                        onClick = { onRunCommand(cmd) }
                    )
                }
            }
        }
    }
}
