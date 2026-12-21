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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ConnectionState
import com.alexatv.controller.model.UpdatePhase
import com.alexatv.controller.ui.MainUiState
import com.alexatv.controller.ui.components.StatusPill
import com.alexatv.controller.ui.components.TvFocusButton
import com.alexatv.controller.ui.components.TvStatusCard
import com.alexatv.controller.ui.theme.AlexaCyan
import com.alexatv.controller.ui.theme.StatusAmber
import com.alexatv.controller.ui.theme.StatusGreen
import com.alexatv.controller.ui.theme.StatusRed
import com.alexatv.controller.ui.theme.TvOutline
import com.alexatv.controller.ui.theme.TvSurface
import com.alexatv.controller.ui.theme.TvSurfaceVariant

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    state: MainUiState,
    onToggleService: () -> Unit,
    onTestConnection: () -> Unit,
    onRefresh: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenUpdates: () -> Unit = {}
) {
    val connectionColor = when (state.connectionState) {
        ConnectionState.CONNECTED -> StatusGreen
        ConnectionState.CONNECTING -> StatusAmber
        ConnectionState.ERROR -> StatusRed
        ConnectionState.DISCONNECTED -> if (state.serviceRunning) AlexaCyan else StatusAmber
    }

    val serverColor = when (state.serverHealth.reachable) {
        true -> StatusGreen
        false -> StatusRed
        null -> StatusAmber
    }

    val alexaColor = when (state.alexaState.configured) {
        true -> StatusGreen
        false -> StatusAmber
        null -> AlexaCyan
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Alexa TV Controller",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Panel de control del dispositivo (${state.config.deviceName} · ID: ${state.config.deviceId})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(
                    text = if (state.serviceRunning) "SERVICIO ACTIVO" else "SERVICIO DETENIDO",
                    color = if (state.serviceRunning) StatusGreen else StatusAmber
                )
            }
        }

        // Banner destacado cuando hay nueva actualización OTA verificada en GitHub
        val hasPendingUpdate = state.updateState.phase == UpdatePhase.UPDATE_AVAILABLE ||
            state.updateState.phase == UpdatePhase.READY_TO_INSTALL
        if (hasPendingUpdate) {
            item {
                val rel = state.updateState.availableRelease
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = StatusGreen.copy(alpha = 0.16f)),
                    border = BorderStroke(1.dp, StatusGreen.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = StatusGreen
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Nueva versión disponible: v${rel?.versionName ?: "nueva"}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = rel?.changelog?.take(140) ?: state.updateState.statusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TvFocusButton(
                            text = "Actualizar ahora",
                            primary = true,
                            containerColor = StatusGreen,
                            contentColor = Color.White,
                            onClick = onOpenUpdates
                        )
                    }
                }
            }
        }

        // Alertas reales de hardware / Control Remoto Nativo
        val needsRemotePairing = !state.remoteControlStatus.isConnected && !state.diagnostics.supportsApi33DpadActions
        if (needsRemotePairing || !state.diagnostics.drawOverlaysGranted) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = StatusAmber.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = StatusAmber
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            if (needsRemotePairing) {
                                Text(
                                    text = "Empareja el Control Remoto Nativo (1 sola vez con PIN) para navegar dentro de YouTube, Netflix, Disney+ y todas las apps (API ${state.diagnostics.sdkInt}).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (!state.diagnostics.drawOverlaysGranted) {
                                Text(
                                    text = "Falta permiso 'Mostrar sobre otras apps': es necesario para abrir YouTube/Netflix desde segundo plano.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        TvFocusButton(
                            text = if (needsRemotePairing) "Emparejar" else "Ver permisos",
                            primary = false,
                            onClick = onOpenPermissions
                        )
                    }
                }
            }
        }

        // Tarjetas de estado (2 columnas en TV / adaptables)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvStatusCard(
                        title = "Estado de conexión",
                        value = state.connectionState.label,
                        subtitle = if (state.serviceRunning) {
                            "Foreground Service ejecutándose en segundo plano"
                        } else {
                            "Activa el servicio para recibir comandos en segundo plano"
                        },
                        icon = Icons.Rounded.Wifi,
                        accentColor = connectionColor,
                        modifier = Modifier.weight(1f)
                    )
                    TvStatusCard(
                        title = "Estado del servidor",
                        value = state.serverHealth.statusText,
                        subtitle = buildString {
                            append(state.config.serverBaseUrl.ifBlank { "URL no configurada" })
                            state.serverHealth.latencyMs?.let { append(" · ${it} ms") }
                        },
                        icon = Icons.Rounded.Cloud,
                        accentColor = serverColor,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TvStatusCard(
                        title = "Estado de Alexa",
                        value = if (state.alexaState.configured == true) "Lista" else "En espera",
                        subtitle = state.alexaState.statusText,
                        icon = Icons.Rounded.RecordVoiceOver,
                        accentColor = alexaColor,
                        modifier = Modifier.weight(1f)
                    )
                    TvStatusCard(
                        title = "IP y Control Nativo",
                        value = state.diagnostics.localIpAddress,
                        subtitle = "${state.diagnostics.deviceModel} · Remote v2: ${state.remoteControlStatus.phase.label}",
                        icon = Icons.Rounded.Tv,
                        accentColor = if (state.remoteControlStatus.isConnected) StatusGreen else AlexaCyan,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Botones de acción principales
        item {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TvFocusButton(
                    text = if (state.serviceRunning) "Desactivar servicio" else "Activar servicio",
                    icon = if (state.serviceRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    primary = true,
                    containerColor = if (state.serviceRunning) StatusRed else StatusGreen,
                    contentColor = Color.White,
                    onClick = onToggleService
                )
                TvFocusButton(
                    text = if (state.isTestingConnection) "Probando..." else "Probar conexión",
                    icon = Icons.Rounded.Cloud,
                    primary = true,
                    enabled = !state.isTestingConnection,
                    onClick = onTestConnection
                )
                if (state.isTestingConnection) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(28.dp)
                            .align(Alignment.CenterVertically),
                        strokeWidth = 3.dp
                    )
                }
                TvFocusButton(
                    text = "Actualizar",
                    icon = Icons.Rounded.Refresh,
                    primary = false,
                    onClick = onRefresh
                )
            }
        }

        // Registro de últimos comandos recibidos
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Registro de últimos comandos y eventos (${state.commandLogs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (state.commandLogs.isNotEmpty()) {
                    TvFocusButton(
                        text = "Limpiar",
                        icon = Icons.Rounded.Delete,
                        primary = false,
                        onClick = onClearLogs
                    )
                }
            }
        }

        if (state.commandLogs.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = TvSurface),
                    border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Aún no se han recibido comandos. Activa el servicio o prueba la conexión para ver eventos reales aquí.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(state.commandLogs, key = { it.id }) { entry ->
                CommandLogRow(entry = entry)
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun CommandLogRow(entry: CommandLogEntry) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = TvSurfaceVariant.copy(alpha = 0.7f)),
        border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = entry.timestamp,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = entry.command,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = entry.source,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    StatusPill(
                        text = if (entry.success) "OK" else "ERROR",
                        color = if (entry.success) StatusGreen else StatusRed
                    )
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = TvOutline.copy(alpha = 0.3f)
            )
            Text(
                text = entry.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
