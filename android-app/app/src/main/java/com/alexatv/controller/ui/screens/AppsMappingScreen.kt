package com.alexatv.controller.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.AppSlotMapping
import com.alexatv.controller.model.InstalledAppInfo
import com.alexatv.controller.ui.MainUiState
import com.alexatv.controller.ui.components.StatusPill
import com.alexatv.controller.ui.components.TvFocusButton
import com.alexatv.controller.ui.theme.AlexaCyan
import com.alexatv.controller.ui.theme.StatusAmber
import com.alexatv.controller.ui.theme.StatusGreen
import com.alexatv.controller.ui.theme.StatusRed
import com.alexatv.controller.ui.theme.TvOutline
import com.alexatv.controller.ui.theme.TvSurface
import com.alexatv.controller.ui.theme.TvSurfaceVariant

@Composable
fun AppsMappingScreen(
    state: MainUiState,
    onSelectPackage: (slot: AppSlot, packageName: String?) -> Unit,
    onRefresh: () -> Unit
) {
    var editingSlot by remember { mutableStateOf<AppSlot?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Aplicaciones Detectadas",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Detectadas ${state.installedApps.size} apps instaladas en el TV Box. Puedes asignar manualmente el paquete exacto de cada servicio.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TvFocusButton(
                    text = "Reescanear",
                    icon = Icons.Rounded.Refresh,
                    primary = false,
                    onClick = onRefresh
                )
            }
        }

        items(state.appMappings, key = { it.slot.name }) { mapping ->
            AppMappingCard(
                mapping = mapping,
                onEditClick = { editingSlot = mapping.slot },
                onResetClick = { onSelectPackage(mapping.slot, null) }
            )
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    val targetSlot = editingSlot
    if (targetSlot != null) {
        AppPickerDialog(
            slot = targetSlot,
            installedApps = state.installedApps,
            onDismiss = { editingSlot = null },
            onPick = { pkg ->
                onSelectPackage(targetSlot, pkg)
                editingSlot = null
            },
            onResetAuto = {
                onSelectPackage(targetSlot, null)
                editingSlot = null
            }
        )
    }
}

@Composable
private fun AppMappingCard(
    mapping: AppSlotMapping,
    onEditClick: () -> Unit,
    onResetClick: () -> Unit
) {
    var editFocused by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = TvSurface),
        border = BorderStroke(
            width = if (editFocused) 2.dp else 1.dp,
            color = if (editFocused) AlexaCyan else TvOutline.copy(alpha = 0.65f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = mapping.slot.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StatusPill(
                        text = if (mapping.isInstalled) "DISPONIBLE" else "NO INSTALADA",
                        color = if (mapping.isInstalled) StatusGreen else StatusRed
                    )
                    StatusPill(
                        text = if (mapping.isManualOverride) "MANUAL" else "AUTO",
                        color = if (mapping.isManualOverride) AlexaCyan else StatusAmber
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Comando: ${mapping.slot.command.name}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = mapping.resolvedPackage?.let { pkg ->
                        val labelPart = mapping.resolvedAppLabel?.let { "$it — " }.orEmpty()
                        "$labelPart$pkg"
                    } ?: "No se detectó ningún paquete instalado para ${mapping.slot.displayName}.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (mapping.resolvedPackage != null) FontFamily.Monospace else FontFamily.Default,
                    color = if (mapping.isInstalled) AlexaCyan else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (mapping.isManualOverride) {
                OutlinedButton(
                    onClick = onResetClick,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null)
                }
            }

            OutlinedButton(
                onClick = onEditClick,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(if (editFocused) 2.dp else 1.dp, if (editFocused) Color.White else TvOutline),
                modifier = Modifier.onFocusChanged { editFocused = it.isFocused }
            ) {
                Text("Elegir app")
            }
        }
    }
}

@Composable
private fun AppPickerDialog(
    slot: AppSlot,
    installedApps: List<InstalledAppInfo>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onResetAuto: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, installedApps) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TvSurface,
        title = {
            Text(text = "Asignar aplicación para ${slot.displayName}")
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Buscar por nombre o paquete...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = "No se encontraron aplicaciones instaladas que coincidan.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.packageName }) { app ->
                            Card(
                                onClick = { onPick(app.packageName) },
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = TvSurfaceVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = app.packageName,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    StatusPill(
                                        text = if (app.isLeanback) "TV" else "APP",
                                        color = if (app.isLeanback) AlexaCyan else StatusAmber
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onResetAuto) {
                Text("Automático")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
