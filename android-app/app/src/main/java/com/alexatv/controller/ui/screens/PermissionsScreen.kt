package com.alexatv.controller.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alexatv.controller.ui.MainUiState
import com.alexatv.controller.ui.components.PermissionRowCard
import com.alexatv.controller.ui.components.TvFocusButton
import com.alexatv.controller.ui.theme.AlexaCyan

@Composable
fun PermissionsScreen(
    state: MainUiState,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onOpenInstallUnknownAppsSettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onRefresh: () -> Unit
) {
    val diag = state.diagnostics

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Permisos de Android 13",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Sistema detectado: Android ${diag.androidRelease} (API ${diag.sdkInt}) · ${diag.deviceModel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TvFocusButton(
                text = "Comprobar",
                icon = Icons.Rounded.Refresh,
                primary = false,
                onClick = onRefresh
            )
        }

        // Guía de Ajustes restringidos de Android 13
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = AlexaCyan.copy(alpha = 0.12f)),
            border = BorderStroke(1.dp, AlexaCyan.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = AlexaCyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Android 13: Ajustes restringidos para APKs manuales",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Si Android bloquea Accesibilidad o Acceso a Notificaciones al instalar la APK manualmente: abre Información de la app → menú (⋮) arriba a la derecha → 'Permitir ajustes restringidos'.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TvFocusButton(
                    text = "Info de la app",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    primary = false,
                    onClick = onOpenAppInfoSettings
                )
            }
        }

        PermissionRowCard(
            title = "1. Notificaciones (POST_NOTIFICATIONS)",
            description = "Obligatorio en Android 13 para mostrar la notificación permanente del servicio en segundo plano y avisos de actualizaciones.",
            granted = diag.postNotificationsGranted,
            actionLabel = if (diag.postNotificationsGranted) "Revisar" else "Solicitar",
            onActionClick = onRequestNotifications
        )

        PermissionRowCard(
            title = "2. Mostrar sobre otras apps (SYSTEM_ALERT_WINDOW)",
            description = "Requisito crítico de Android 13 (exención BAL) para poder abrir YouTube, Netflix, Disney+ o Ajustes cuando la app está en segundo plano.",
            granted = diag.drawOverlaysGranted,
            actionLabel = "Abrir ajuste",
            onActionClick = onOpenOverlaySettings
        )

        PermissionRowCard(
            title = "3. Excluir de optimización de batería",
            description = "Reduce la probabilidad de que Android 13 o el firmware del TV Box cierren el servicio al reproducir video.",
            granted = diag.ignoringBatteryOptimizations,
            actionLabel = "Configurar",
            onActionClick = onOpenBatterySettings
        )

        PermissionRowCard(
            title = "4. Servicio de Accesibilidad (TvAccessibilityService)",
            description = "Habilita GO_HOME, GO_BACK, navegación D-pad (GLOBAL_ACTION_DPAD_* en API 33+) y suspensión/bloqueo de pantalla (POWER_OFF).",
            granted = diag.accessibilityServiceEnabled || state.accessibilityConnected,
            actionLabel = "Accesibilidad",
            onActionClick = onOpenAccessibilitySettings
        )

        PermissionRowCard(
            title = "5. Acceso a Notificaciones (MediaSession PLAY_PAUSE)",
            description = "Permite pausar y reanudar reproducción multimedia mediante MediaSessionManager de forma oficial en Android 13.",
            granted = diag.notificationListenerEnabled || state.mediaListenerConnected,
            actionLabel = "Notificaciones",
            onActionClick = onOpenNotificationListenerSettings
        )

        PermissionRowCard(
            title = "6. Instalar aplicaciones desconocidas (Actualizaciones)",
            description = "Necesario para lanzar el instalador de Android cuando descargues una actualización verificada por SHA-256 desde el apartado Actualizaciones.",
            granted = diag.canRequestPackageInstalls,
            actionLabel = "Permitir",
            onActionClick = onOpenInstallUnknownAppsSettings
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}
