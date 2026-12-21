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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.alexatv.controller.model.ReleaseUpdateInfo
import com.alexatv.controller.model.UpdateCheckInterval
import com.alexatv.controller.model.UpdatePhase
import com.alexatv.controller.ui.MainUiState
import com.alexatv.controller.ui.components.StatusPill
import com.alexatv.controller.ui.components.TvFocusButton
import com.alexatv.controller.ui.theme.AlexaCyan
import com.alexatv.controller.ui.theme.StatusAmber
import com.alexatv.controller.ui.theme.StatusGreen
import com.alexatv.controller.ui.theme.StatusRed
import com.alexatv.controller.ui.theme.TvOutline
import com.alexatv.controller.ui.theme.TvSurface

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdatesScreen(
    state: MainUiState,
    onCheckNow: () -> Unit,
    onDownloadUpdate: (ReleaseUpdateInfo) -> Unit,
    onInstallDownloaded: (String) -> Unit,
    onSaveUpdateSettings: (Boolean, UpdateCheckInterval, String) -> Unit,
    onOpenInstallPermissionSettings: () -> Unit
) {
    val updateState = state.updateState
    val updateConfig = state.updateConfig

    var autoEnabled by remember { mutableStateOf(updateConfig.autoCheckEnabled) }
    var selectedInterval by remember { mutableStateOf(updateConfig.interval) }
    var customManifestUrl by remember { mutableStateOf(updateConfig.customManifestUrl) }

    LaunchedEffect(
        updateConfig.autoCheckEnabled,
        updateConfig.interval,
        updateConfig.customManifestUrl
    ) {
        autoEnabled = updateConfig.autoCheckEnabled
        selectedInterval = updateConfig.interval
        customManifestUrl = updateConfig.customManifestUrl
    }

    val phaseColor = when (updateState.phase) {
        UpdatePhase.UP_TO_DATE -> StatusGreen
        UpdatePhase.UPDATE_AVAILABLE, UpdatePhase.READY_TO_INSTALL -> AlexaCyan
        UpdatePhase.CHECKING, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING -> StatusAmber
        UpdatePhase.ERROR -> StatusRed
        UpdatePhase.IDLE -> StatusAmber
    }

    val phaseLabel = when (updateState.phase) {
        UpdatePhase.IDLE -> "SIN COMPROBAR"
        UpdatePhase.CHECKING -> "COMPROBANDO"
        UpdatePhase.UP_TO_DATE -> "ACTUALIZADA"
        UpdatePhase.UPDATE_AVAILABLE -> "NUEVA VERSIÓN"
        UpdatePhase.DOWNLOADING -> "DESCARGANDO"
        UpdatePhase.VERIFYING -> "VERIFICANDO SHA-256"
        UpdatePhase.READY_TO_INSTALL -> "LISTA PARA INSTALAR"
        UpdatePhase.ERROR -> "ERROR"
    }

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
                    text = "Actualizaciones Automáticas",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Versión instalada: v${updateState.currentVersionName} (código ${updateState.currentVersionCode}) · Última revisión: ${updateState.lastCheckedAt ?: updateConfig.lastCheckedAt ?: "Nunca"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(text = phaseLabel, color = phaseColor)
        }

        // Tarjeta de estado de actualización
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = TvSurface),
            border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = phaseColor
                    )
                    Text(
                        text = updateState.statusMessage,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (updateState.phase == UpdatePhase.CHECKING ||
                    updateState.phase == UpdatePhase.DOWNLOADING ||
                    updateState.phase == UpdatePhase.VERIFYING
                ) {
                    if (updateState.phase == UpdatePhase.DOWNLOADING && updateState.downloadProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { updateState.downloadProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                val release = updateState.availableRelease
                if (release != null) {
                    Text(
                        text = "Nueva versión: v${release.versionName} (código ${release.versionCode})",
                        style = MaterialTheme.typography.bodyLarge,
                        color = AlexaCyan
                    )
                    Text(
                        text = "Cambios: ${release.changelog}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (release.sha256.isNotBlank()) {
                        Text(
                            text = "SHA-256 esperado: ${release.sha256.take(24)}...",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusButton(
                        text = "Buscar ahora",
                        icon = Icons.Rounded.Refresh,
                        primary = release == null,
                        enabled = updateState.phase != UpdatePhase.CHECKING &&
                            updateState.phase != UpdatePhase.DOWNLOADING &&
                            updateState.phase != UpdatePhase.VERIFYING,
                        onClick = onCheckNow
                    )

                    if (release != null && updateState.phase == UpdatePhase.UPDATE_AVAILABLE) {
                        TvFocusButton(
                            text = "Descargar actualización",
                            icon = Icons.Rounded.Download,
                            primary = true,
                            containerColor = StatusGreen,
                            contentColor = Color.White,
                            onClick = { onDownloadUpdate(release) }
                        )
                    }

                    val apkPath = updateState.downloadedApkPath
                    if (!apkPath.isNullOrBlank() && updateState.phase == UpdatePhase.READY_TO_INSTALL) {
                        TvFocusButton(
                            text = "Instalar actualización",
                            icon = Icons.Rounded.InstallMobile,
                            primary = true,
                            containerColor = StatusGreen,
                            contentColor = Color.White,
                            onClick = { onInstallDownloaded(apkPath) }
                        )
                    }

                    if (!state.diagnostics.canRequestPackageInstalls) {
                        TvFocusButton(
                            text = "Permitir instalación de APKs",
                            primary = false,
                            onClick = onOpenInstallPermissionSettings
                        )
                    }
                }
            }
        }

        // Configuración de comprobación periódica automática (WorkManager)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = TvSurface),
            border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, tint = AlexaCyan)
                    Text(
                        text = "Programación periódica automática",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Comprobar actualizaciones automáticamente",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "WorkManager consulta en segundo plano si existe una nueva versión verificada cuando hay red.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoEnabled,
                        onCheckedChange = { autoEnabled = it }
                    )
                }

                Text(
                    text = "Frecuencia de comprobación",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UpdateCheckInterval.entries.forEach { interval ->
                        FilterChip(
                            selected = selectedInterval == interval,
                            onClick = { selectedInterval = interval },
                            label = { Text(interval.label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = customManifestUrl,
                    onValueChange = { customManifestUrl = it },
                    label = { Text("URL HTTPS de manifiesto (opcional)") },
                    placeholder = { Text("Vacío = GitHub oficial (Alexa-TV-Casa)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                TvFocusButton(
                    text = "Guardar preferencias de actualización",
                    icon = Icons.Rounded.CheckCircle,
                    primary = true,
                    onClick = {
                        onSaveUpdateSettings(autoEnabled, selectedInterval, customManifestUrl)
                    }
                )
            }
        }

        // Nota transparente de seguridad de Android 13
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = AlexaCyan.copy(alpha = 0.1f)),
            border = BorderStroke(1.dp, AlexaCyan.copy(alpha = 0.4f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Nota de seguridad en Android 13",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "La búsqueda de nuevas versiones se ejecuta automáticamente en segundo plano y las descargas solo aceptan HTTPS con validación SHA-256. Por restricciones de seguridad de Android 13 en apps de terceros, la instalación final siempre muestra el diálogo oficial del sistema para tu confirmación.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
