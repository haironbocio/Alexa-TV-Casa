package com.alexatv.controller.controllers

import android.view.KeyEvent
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.remote.AndroidTvRemoteClient
import com.alexatv.controller.services.DpadAction
import com.alexatv.controller.services.TvAccessibilityService

/**
 * Coordina navegación D-pad, inicio, atrás y suspensión de pantalla.
 * Prioridad 1: Android TV Remote Protocol v2 (mTLS local en 127.0.0.1:6466) — inyecta teclas
 *   hardware reales dentro de YouTube, Netflix, Disney+, Magis TV, Kodi y cualquier app (incluso en API 29).
 * Prioridad 2 (fallback si aún no se emparejó el control nativo): TvAccessibilityService / CATEGORY_HOME.
 */
class NavigationAndPowerController(
    private val appLauncherController: AppLauncherController,
    private val remoteClient: AndroidTvRemoteClient? = null
) {

    fun goHome(fromBackground: Boolean): CommandExecutionResult {
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(KeyEvent.KEYCODE_HOME)) {
            return CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.OK,
                message = "Volviendo al inicio",
                detail = "Ejecutado mediante Android TV Remote v2 (KEYCODE_HOME)."
            )
        }
        val service = TvAccessibilityService.activeInstance
        if (service != null) {
            return service.executeGoHome()
        }
        return appLauncherController.goHomeViaIntent(fromBackground = fromBackground)
    }

    fun goBack(): CommandExecutionResult {
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(KeyEvent.KEYCODE_BACK)) {
            return CommandExecutionResult(
                command = "GO_BACK",
                status = CommandStatus.OK,
                message = "Volviendo atrás",
                detail = "Ejecutado mediante Android TV Remote v2 (KEYCODE_BACK)."
            )
        }
        val service = TvAccessibilityService.activeInstance ?: return missingControl("GO_BACK")
        return service.executeGoBack()
    }

    fun navigate(action: DpadAction): CommandExecutionResult {
        val (cmdName, keyCode, label) = when (action) {
            DpadAction.UP -> Triple("NAVIGATE_UP", KeyEvent.KEYCODE_DPAD_UP, "Navegando hacia arriba")
            DpadAction.DOWN -> Triple("NAVIGATE_DOWN", KeyEvent.KEYCODE_DPAD_DOWN, "Navegando hacia abajo")
            DpadAction.LEFT -> Triple("NAVIGATE_LEFT", KeyEvent.KEYCODE_DPAD_LEFT, "Navegando a la izquierda")
            DpadAction.RIGHT -> Triple("NAVIGATE_RIGHT", KeyEvent.KEYCODE_DPAD_RIGHT, "Navegando a la derecha")
            DpadAction.SELECT -> Triple("SELECT", KeyEvent.KEYCODE_DPAD_CENTER, "Elemento seleccionado")
        }

        if (remoteClient?.isConnected() == true && remoteClient.sendKey(keyCode)) {
            return CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.OK,
                message = label,
                detail = "Tecla nativa $cmdName (keycode=$keyCode) enviada vía Android TV Remote v2."
            )
        }

        val service = TvAccessibilityService.activeInstance ?: return missingControl(cmdName)
        return service.executeDpad(action)
    }

    fun powerOff(): CommandExecutionResult {
        if (remoteClient?.isConnected() == true && remoteClient.sendKey(KeyEvent.KEYCODE_SLEEP)) {
            return CommandExecutionResult(
                command = "POWER_OFF",
                status = CommandStatus.OK,
                message = "Suspendiendo el TV Box",
                detail = "Ejecutado mediante Android TV Remote v2 (KEYCODE_SLEEP)."
            )
        }
        val service = TvAccessibilityService.activeInstance ?: return missingControl("POWER_OFF")
        return service.executeLockScreen()
    }

    private fun missingControl(command: String): CommandExecutionResult {
        return CommandExecutionResult(
            command = command,
            status = CommandStatus.PERMISSION_MISSING,
            message = "Control remoto nativo no emparejado y Accesibilidad desactivada",
            detail = "Empareja 'Control Remoto Nativo' en Permisos o activa el servicio de Accesibilidad."
        )
    }
}
