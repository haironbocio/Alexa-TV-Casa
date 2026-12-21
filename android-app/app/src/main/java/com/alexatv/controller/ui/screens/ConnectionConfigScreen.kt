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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
fun ConnectionConfigScreen(
    state: MainUiState,
    onSaveConfig: (serverUrl: String, deviceName: String, autoStartOnBoot: Boolean) -> Unit,
    onRegisterDevice: (serverUrl: String, deviceName: String, autoStartOnBoot: Boolean, pairingKey: String) -> Unit,
    onUnregisterDevice: () -> Unit,
    onTestConnection: () -> Unit
) {
    var serverUrl by remember { mutableStateOf(state.config.serverBaseUrl) }
    var deviceName by remember { mutableStateOf(state.config.deviceName) }
    var autoStart by remember { mutableStateOf(state.config.autoStartOnBoot) }
    var pairingKey by remember { mutableStateOf("") }

    LaunchedEffect(state.config.serverBaseUrl, state.config.deviceName, state.config.autoStartOnBoot) {
        serverUrl = state.config.serverBaseUrl
        deviceName = state.config.deviceName
        autoStart = state.config.autoStartOnBoot
    }

    LaunchedEffect(state.config.isRegistered) {
        if (state.config.isRegistered) {
            pairingKey = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Configuración y Registro Seguro",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = "Configura el servidor backend HTTPS y registra este TV Box usando tu PAIRING_SECRET (nunca se almacena en el código ni en disco).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Parámetros del servidor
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
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("URL HTTPS del Backend") },
                    placeholder = { Text("https://tu-backend.ejemplo.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("Nombre del TV Box") },
                    placeholder = { Text("TVR3 Box S Salón") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Iniciar automáticamente al encender el TV Box",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Arranca el Foreground Service y reconecta por WSS tras reiniciar (BOOT_COMPLETED).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoStart,
                        onCheckedChange = { autoStart = it }
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusButton(
                        text = "Guardar configuración",
                        icon = Icons.Rounded.CheckCircle,
                        primary = true,
                        onClick = { onSaveConfig(serverUrl, deviceName, autoStart) }
                    )
                    TvFocusButton(
                        text = "Probar conexión",
                        icon = Icons.Rounded.Cloud,
                        primary = false,
                        onClick = {
                            onSaveConfig(serverUrl, deviceName, autoStart)
                            onTestConnection()
                        }
                    )
                }
            }
        }

        // Registro del dispositivo (POST /api/register)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = TvSurface),
            border = BorderStroke(1.dp, TvOutline.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Emparejamiento con el Backend",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = if (state.config.isRegistered) "REGISTRADO" else "SIN REGISTRAR",
                        color = if (state.config.isRegistered) StatusGreen else StatusAmber
                    )
                }

                Text(
                    text = "ID único del TV Box: ${state.config.deviceId}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = FontFamily.Monospace,
                    color = AlexaCyan
                )

                OutlinedTextField(
                    value = pairingKey,
                    onValueChange = { pairingKey = it },
                    label = { Text("Clave de emparejamiento (PAIRING_SECRET)") },
                    placeholder = { Text("Introdúcela solo una vez para registrar") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusButton(
                        text = if (state.isRegisteringDevice) "Registrando..." else if (state.config.isRegistered) "Re-registrar dispositivo" else "Registrar dispositivo",
                        icon = Icons.Rounded.VpnKey,
                        primary = true,
                        enabled = !state.isRegisteringDevice,
                        containerColor = StatusGreen,
                        contentColor = Color.White,
                        onClick = {
                            onRegisterDevice(serverUrl, deviceName, autoStart, pairingKey)
                        }
                    )

                    if (state.isRegisteringDevice) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(28.dp)
                                .align(Alignment.CenterVertically),
                            strokeWidth = 3.dp
                        )
                    }

                    if (state.config.isRegistered) {
                        TvFocusButton(
                            text = "Desvincular",
                            icon = Icons.Rounded.Delete,
                            primary = false,
                            containerColor = StatusRed,
                            onClick = onUnregisterDevice
                        )
                    }
                }

                Text(
                    text = if (state.config.usingEncryptedStorage) {
                        "Almacenamiento seguro activo: EncryptedSharedPreferences (AES-256 GCM vía Android Keystore)."
                    } else {
                        "Aviso: Este firmware no soportó Android Keystore; se usa almacenamiento privado local."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}
