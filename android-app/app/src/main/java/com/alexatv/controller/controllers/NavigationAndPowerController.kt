package com.alexatv.controller.controllers

import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.services.DpadAction
import com.alexatv.controller.services.TvAccessibilityService

/**
 * Coordina navegación D-pad, inicio, atrás y suspensión de pantalla usando
 * TvAccessibilityService (API pública oficial de Android 13).
 */
class NavigationAndPowerController(
    private val appLauncherController: AppLauncherController
) {

    fun goHome(fromBackground: Boolean): CommandExecutionResult {
        val service = TvAccessibilityService.activeInstance
        if (service != null) {
            return service.executeGoHome()
        }
        return appLauncherController.goHomeViaIntent(fromBackground = fromBackground)
    }

    fun goBack(): CommandExecutionResult {
        val service = TvAccessibilityService.activeInstance ?: return missingAccessibility("GO_BACK")
        return service.executeGoBack()
    }

    fun navigate(action: DpadAction): CommandExecutionResult {
        val cmdName = when (action) {
            DpadAction.UP -> "NAVIGATE_UP"
            DpadAction.DOWN -> "NAVIGATE_DOWN"
            DpadAction.LEFT -> "NAVIGATE_LEFT"
            DpadAction.RIGHT -> "NAVIGATE_RIGHT"
            DpadAction.SELECT -> "SELECT"
        }
        val service = TvAccessibilityService.activeInstance ?: return missingAccessibility(cmdName)
        return service.executeDpad(action)
    }

    fun powerOff(): CommandExecutionResult {
        val service = TvAccessibilityService.activeInstance ?: return missingAccessibility("POWER_OFF")
        return service.executeLockScreen()
    }

    private fun missingAccessibility(command: String): CommandExecutionResult {
        return CommandExecutionResult(
            command = command,
            status = CommandStatus.PERMISSION_MISSING,
            message = "Servicio de Accesibilidad desactivado",
            detail = "Activa 'Alexa TV Controller' en Ajustes → Accesibilidad (recuerda permitir 'Ajustes restringidos' en Android 13)."
        )
    }
}
