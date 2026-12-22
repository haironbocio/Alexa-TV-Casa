package com.alexatv.controller.controllers

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.services.TvAccessibilityService

/**
 * Abre y cierra aplicaciones instaladas y Ajustes usando únicamente APIs públicas de Android:
 * - Apertura: PackageManager + Intent (con verificación BAL en segundo plano).
 * - Cierre: pausa MediaSession activa + salida al inicio (GLOBAL_ACTION_HOME / CATEGORY_HOME)
 *   + ActivityManager.killBackgroundProcesses() (API pública, permiso KILL_BACKGROUND_PROCESSES).
 */
class AppLauncherController(
    context: Context,
    private val appDiscovery: AppDiscoveryController
) {
    private val appContext = context.applicationContext
    private val activityManager =
        appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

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

        return launchPackage(
            commandName = slot.command.name,
            displayName = mapping.resolvedAppLabel ?: slot.displayName,
            targetPackage = targetPackage,
            fromBackground = fromBackground
        )
    }

    fun launchAppByQuery(appQuery: String, fromBackground: Boolean = false): CommandExecutionResult {
        val cleanQuery = appQuery.trim()
        if (cleanQuery.isEmpty()) {
            return CommandExecutionResult(
                command = "OPEN_APP",
                status = CommandStatus.INVALID_COMMAND,
                message = "No indicaste qué aplicación abrir",
                detail = "Falta payload['app_name'] en el comando OPEN_APP."
            )
        }

        val resolved = appDiscovery.resolveAppByQuery(cleanQuery)
            ?: return CommandExecutionResult(
                command = "OPEN_APP",
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "No encontré $cleanQuery instalado en el TV Box",
                detail = "Sin coincidencias en las aplicaciones instaladas para '$cleanQuery'."
            )

        return launchPackage(
            commandName = "OPEN_APP",
            displayName = resolved.label,
            targetPackage = resolved.packageName,
            fromBackground = fromBackground
        )
    }

    fun closeCurrentApp(
        fromBackground: Boolean,
        mediaController: MediaControlController
    ): CommandExecutionResult {
        val launcherPkg = appDiscovery.getCurrentLauncherPackage()
        val targetPackage = TvAccessibilityService.activeInstance?.getCurrentForegroundPackage(launcherPkg)
            ?: TvAccessibilityService.lastForegroundPackage
        val pausedMedia = mediaController.pauseActivePlayback(targetPackage)
        val homeResult = navigateHomeForClose(fromBackground)

        if (!homeResult.success) {
            return homeResult.copy(command = "CLOSE_CURRENT_APP")
        }

        val killed = if (!targetPackage.isNullOrBlank()) {
            waitForBackgroundTransition()
            TvAccessibilityService.clearLastForegroundPackageIfMatches(targetPackage)
            killBackgroundPackage(targetPackage)
        } else {
            false
        }

        val appLabel = targetPackage?.let { pkg ->
            appDiscovery.getInstalledLaunchableApps().firstOrNull { it.packageName == pkg }?.label ?: pkg
        }

        val userMsg = if (appLabel != null) {
            "Cerrando $appLabel"
        } else {
            "Cerrando la aplicación actual y volviendo al inicio"
        }

        val detail = buildString {
            append("Salida al inicio ejecutada")
            if (pausedMedia) append(" · reproducción pausada")
            if (targetPackage != null) {
                append(" · killBackgroundProcesses($targetPackage)=$killed")
            } else {
                append(" · sin paquete previo registrado")
            }
        }

        return CommandExecutionResult(
            command = "CLOSE_CURRENT_APP",
            status = CommandStatus.OK,
            message = userMsg,
            detail = detail
        )
    }

    fun closeAppByQuery(
        appQuery: String,
        fromBackground: Boolean,
        mediaController: MediaControlController
    ): CommandExecutionResult {
        val cleanQuery = appQuery.trim()
        if (cleanQuery.isEmpty()) {
            return closeCurrentApp(fromBackground, mediaController)
        }

        val resolved = appDiscovery.resolveAppByQuery(cleanQuery)
            ?: return CommandExecutionResult(
                command = "CLOSE_APP",
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "No encontré $cleanQuery instalado en el TV Box",
                detail = "Sin coincidencias instaladas para cerrar '$cleanQuery'."
            )

        val launcherPkg = appDiscovery.getCurrentLauncherPackage()
        val liveForeground = TvAccessibilityService.activeInstance?.getCurrentForegroundPackage(launcherPkg)
        val pausedMedia = mediaController.pauseActivePlayback(resolved.packageName)

        // Si la app pedida está en primer plano, o si no podemos verificar qué está en primer plano
        // (liveForeground == null), salimos primero a Home para pasarla a segundo plano antes de cerrarla.
        val shouldReturnHome = liveForeground == null || liveForeground == resolved.packageName
        var wentHome = false
        if (shouldReturnHome) {
            val homeRes = navigateHomeForClose(fromBackground)
            wentHome = homeRes.success
            if (wentHome) {
                waitForBackgroundTransition()
            }
        }

        TvAccessibilityService.clearLastForegroundPackageIfMatches(resolved.packageName)
        val killed = killBackgroundPackage(resolved.packageName)
        val detail = buildString {
            append("Paquete: ${resolved.packageName}")
            if (pausedMedia) append(" · reproducción pausada")
            if (wentHome) append(" · retirado del primer plano (Home)")
            else if (liveForeground != null) append(" · cerrada en segundo plano (en pantalla: $liveForeground)")
            append(" · killBackgroundProcesses=$killed")
        }

        return CommandExecutionResult(
            command = "CLOSE_APP",
            status = CommandStatus.OK,
            message = "Cerrando ${resolved.label} en el televisor",
            detail = detail
        )
    }

    fun closeAllApps(
        fromBackground: Boolean,
        mediaController: MediaControlController
    ): CommandExecutionResult {
        val pausedMedia = mediaController.pauseActivePlayback(null)
        val homeResult = navigateHomeForClose(fromBackground)
        if (!homeResult.success) {
            return homeResult.copy(command = "CLOSE_ALL_APPS")
        }

        waitForBackgroundTransition()
        val launcherPkg = appDiscovery.getCurrentLauncherPackage()
        val apps = appDiscovery.getInstalledLaunchableApps()
        var count = 0
        for (app in apps) {
            if (app.packageName == appContext.packageName || app.packageName == launcherPkg) continue
            TvAccessibilityService.clearLastForegroundPackageIfMatches(app.packageName)
            if (killBackgroundPackage(app.packageName)) {
                count++
            }
        }

        return CommandExecutionResult(
            command = "CLOSE_ALL_APPS",
            status = CommandStatus.OK,
            message = "Cerrando las aplicaciones abiertas en el televisor",
            detail = buildString {
                append("Home ejecutado")
                if (pausedMedia) append(" · multimedia pausada")
                append(" · solicitud killBackgroundProcesses enviada a $count apps.")
            }
        )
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

    private fun launchPackage(
        commandName: String,
        displayName: String,
        targetPackage: String,
        fromBackground: Boolean
    ): CommandExecutionResult {
        val launchIntent = appDiscovery.resolveLaunchIntent(targetPackage)
            ?: return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.APP_NOT_INSTALLED,
                message = "No se encontró actividad de inicio para $displayName",
                detail = "Paquete: $targetPackage"
            )

        if (fromBackground && !Settings.canDrawOverlays(appContext)) {
            return CommandExecutionResult(
                command = commandName,
                status = CommandStatus.PERMISSION_MISSING,
                message = "Falta el permiso 'Mostrar sobre otras apps' para abrir $displayName en segundo plano",
                detail = "Android bloquea startActivity() desde segundo plano sin SYSTEM_ALERT_WINDOW."
            )
        }

        return runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            appContext.startActivity(launchIntent)
            CommandExecutionResult(
                command = commandName,
                status = CommandStatus.OK,
                message = "Abriendo $displayName en el televisor",
                detail = "Intent lanzado para el paquete $targetPackage"
            )
        }.getOrElse { ex ->
            CommandExecutionResult(
                command = commandName,
                status = CommandStatus.ERROR,
                message = "No se pudo abrir $displayName",
                detail = ex.message ?: "Error al lanzar Intent ($targetPackage)"
            )
        }
    }

    private fun navigateHomeForClose(fromBackground: Boolean): CommandExecutionResult {
        val service = TvAccessibilityService.activeInstance
        if (service != null) {
            return service.executeGoHome()
        }
        return goHomeViaIntent(fromBackground = fromBackground)
    }

    private fun waitForBackgroundTransition() {
        runCatching { Thread.sleep(320L) }
    }

    private fun killBackgroundPackage(packageName: String): Boolean {
        val manager = activityManager ?: return false
        return runCatching {
            manager.killBackgroundProcesses(packageName)
            true
        }.getOrDefault(false)
    }
}
