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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * Consola local para probar de forma real los 18 comandos directamente en el TV Box
 * y verificar la respuesta real de Android 13 sin simular resultados.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommandsTestScreen(
    state: MainUiState,
    onRunCommand: (TvCommand) -> Unit
) {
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
                    text = "Prueba Local de los 18 Comandos",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Ejecuta cada controlador real en este dispositivo y observa el resultado exacto devuelto por Android.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill(
                    text = if (state.accessibilityConnected) "ACCESIBILIDAD ON" else "ACCESIBILIDAD OFF",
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
            onRunCommand = onRunCommand
        )

        CommandGroupCard(
            title = "2. Volumen y Multimedia (AudioManager + MediaSession)",
            commands = listOf(
                TvCommand.VOLUME_UP,
                TvCommand.VOLUME_DOWN,
                TvCommand.MUTE,
                TvCommand.PLAY_PAUSE
            ),
            onRunCommand = onRunCommand
        )

        CommandGroupCard(
            title = "3. Navegación D-pad (AccessibilityService API 33+)",
            commands = listOf(
                TvCommand.NAVIGATE_UP,
                TvCommand.NAVIGATE_DOWN,
                TvCommand.NAVIGATE_LEFT,
                TvCommand.NAVIGATE_RIGHT,
                TvCommand.SELECT
            ),
            onRunCommand = onRunCommand
        )

        CommandGroupCard(
            title = "4. Sistema y Energía (Home, Back, Ajustes, Lock Screen)",
            commands = listOf(
                TvCommand.GO_HOME,
                TvCommand.GO_BACK,
                TvCommand.OPEN_SETTINGS,
                TvCommand.POWER_OFF
            ),
            onRunCommand = onRunCommand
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
