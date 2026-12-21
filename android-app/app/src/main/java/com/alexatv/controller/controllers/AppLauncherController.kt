package com.alexatv.controller.controllers

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus

/**
 * Abre aplicaciones instaladas y Ajustes usando PackageManager + Intent.
 * Verifica la disponibilidad real de cada paquete (sin asumir nombres fijos)
 * e informa si falta SYSTEM_ALERT_WINDOW cuando se llama desde segundo plano.
 */
class AppLauncherController(
    context: Context,
    private val appDiscovery: AppDiscoveryController
) {
    private val appContext = context.applicationContext

    fun launchAppSlot(slot: AppSlot, fromBackground: Boolean = false): CommandExecutionResult {
        val mappings = appDiscovery.resolveAllSlotMappings()
        val mapping = mappings.firstOrNull { it.slot == slot }

        val targetPackage = mapping?.resolvedPackage
        if (targetPackage.isNullOrBlank() || mapping.isInstalled.not()) {
            return CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "${slot.displayName} no está instalado en el TV Box",
                detail = if (targetPackage != null) {
                    "Paquete configurado ($targetPackage) no encontrado o sin actividad lanzable."
                } else {
                    "Ninguno de los paquetes conocidos (${slot.defaultCandidatePackages.joinToString()}) está instalado."
                }
            )
        }

        val launchIntent = appDiscovery.resolveLaunchIntent(targetPackage)
            ?: return CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "No se encontró actividad de inicio para ${slot.displayName}",
                detail = "Paquete: $targetPackage"
            )

        if (fromBackground && !Settings.canDrawOverlays(appContext)) {
            return CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.PERMISSION_MISSING,
                message = "Falta el permiso 'Mostrar sobre otras apps' para abrir ${slot.displayName} en segundo plano",
                detail = "Android 13 bloquea startActivity() desde segundo plano sin SYSTEM_ALERT_WINDOW."
            )
        }

        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            appContext.startActivity(launchIntent)
            CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.OK,
                message = "Abriendo ${slot.displayName} en el televisor",
                detail = "Intent lanzado para el paquete $targetPackage"
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.ERROR,
                message = "No se pudo abrir ${slot.displayName}",
                detail = ex.message ?: "Error al lanzar Intent ($targetPackage)"
            )
        }
    }

    fun openSettings(fromBackground: Boolean = false): CommandExecutionResult {
        if (fromBackground && !Settings.canDrawOverlays(appContext)) {
            return CommandExecutionResult(
                command = "OPEN_SETTINGS",
                status = CommandStatus.PERMISSION_MISSING,
                message = "Falta permiso 'Mostrar sobre otras apps' para abrir Ajustes desde segundo plano",
                detail = "Habilita SYSTEM_ALERT_WINDOW en la pestaña Permisos."
            )
        }

        val intent = Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            CommandExecutionResult(
                command = "OPEN_SETTINGS",
                status = CommandStatus.OK,
                message = "Abriendo los ajustes del televisor",
                detail = "Intent Settings.ACTION_SETTINGS lanzado."
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = "OPEN_SETTINGS",
                status = CommandStatus.ERROR,
                message = "No se pudieron abrir los ajustes del sistema",
                detail = ex.message ?: "Error al abrir ACTION_SETTINGS"
            )
        }
    }

    fun goHomeViaIntent(fromBackground: Boolean = false): CommandExecutionResult {
        if (fromBackground && !Settings.canDrawOverlays(appContext)) {
            return CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.PERMISSION_MISSING,
                message = "Activa Accesibilidad o 'Mostrar sobre otras apps' para volver al inicio",
                detail = "Android 13 bloquea CATEGORY_HOME desde segundo plano sin exención BAL."
            )
        }

        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            appContext.startActivity(intent)
            CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.OK,
                message = "Volviendo al inicio",
                detail = "Ejecutado mediante Intent CATEGORY_HOME (fallback sin Accesibilidad)."
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.ERROR,
                message = "No se pudo volver a la pantalla de inicio",
                detail = ex.message ?: "Error al abrir CATEGORY_HOME"
            )
        }
    }
}
