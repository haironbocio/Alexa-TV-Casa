package com.alexatv.controller.services

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

enum class DpadAction {
    UP,
    DOWN,
    LEFT,
    RIGHT,
    SELECT
}

/**
 * Servicio oficial de Accesibilidad de Android para ejecutar acciones globales públicas:
 * - GLOBAL_ACTION_HOME / GLOBAL_ACTION_BACK
 * - GLOBAL_ACTION_DPAD_UP/DOWN/LEFT/RIGHT/CENTER (introducidas oficialmente en Android 13 / API 33)
 * - GLOBAL_ACTION_LOCK_SCREEN (API 28+) para suspensión/bloqueo de pantalla
 *
 * No intercepta teclas del control remoto físico (canRequestFilterKeyEvents=false) para no interferir
 * con el botón OK del mando original del TV Box.
 */
class TvAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
        Log.i(TAG, "TvAccessibilityService conectado (SDK_INT=${Build.VERSION.SDK_INT})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Rastreamos livianamente la última app activa en pantalla para soportar CLOSE_CURRENT_APP
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.trim().orEmpty()
            if (pkg.isNotEmpty() && !IGNORED_PACKAGES.contains(pkg) && !pkg.contains("launcher")) {
                lastForegroundPackage = pkg
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "TvAccessibilityService interrumpido por el sistema")
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        _isConnected.value = false
        Log.i(TAG, "TvAccessibilityService desconectado")
        super.onDestroy()
    }

    fun executeGoHome(): CommandExecutionResult {
        val ok = performGlobalAction(GLOBAL_ACTION_HOME)
        return if (ok) {
            CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.OK,
                message = "Volviendo a la pantalla de inicio",
                detail = "Ejecutado mediante GLOBAL_ACTION_HOME"
            )
        } else {
            CommandExecutionResult(
                command = "GO_HOME",
                status = CommandStatus.ERROR,
                message = "El sistema rechazó GLOBAL_ACTION_HOME",
                detail = "El launcher OEM o el estado actual de ventana no aceptaron la acción."
            )
        }
    }

    fun executeGoBack(): CommandExecutionResult {
        val ok = performGlobalAction(GLOBAL_ACTION_BACK)
        return if (ok) {
            CommandExecutionResult(
                command = "GO_BACK",
                status = CommandStatus.OK,
                message = "Volviendo atrás",
                detail = "Ejecutado mediante GLOBAL_ACTION_BACK"
            )
        } else {
            CommandExecutionResult(
                command = "GO_BACK",
                status = CommandStatus.ERROR,
                message = "No se pudo ejecutar volver atrás",
                detail = "performGlobalAction(GLOBAL_ACTION_BACK) devolvió false."
            )
        }
    }

    fun executeDpad(action: DpadAction): CommandExecutionResult {
        val cmdName = when (action) {
            DpadAction.UP -> "NAVIGATE_UP"
            DpadAction.DOWN -> "NAVIGATE_DOWN"
            DpadAction.LEFT -> "NAVIGATE_LEFT"
            DpadAction.RIGHT -> "NAVIGATE_RIGHT"
            DpadAction.SELECT -> "SELECT"
        }

        // Ruta oficial Android 13 (API 33+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val globalActionId = when (action) {
                DpadAction.UP -> GLOBAL_ACTION_DPAD_UP
                DpadAction.DOWN -> GLOBAL_ACTION_DPAD_DOWN
                DpadAction.LEFT -> GLOBAL_ACTION_DPAD_LEFT
                DpadAction.RIGHT -> GLOBAL_ACTION_DPAD_RIGHT
                DpadAction.SELECT -> GLOBAL_ACTION_DPAD_CENTER
            }
            val ok = performGlobalAction(globalActionId)
            return if (ok) {
                CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.OK,
                    message = "Navegación ejecutada ($cmdName)",
                    detail = "Ejecutado mediante API pública Android 13 (GLOBAL_ACTION_DPAD)."
                )
            } else {
                CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.ERROR,
                    message = "El sistema no aceptó la acción de navegación",
                    detail = "performGlobalAction($globalActionId) devolvió false en la ventana activa."
                )
            }
        }

        // Fallback real y limitado para dispositivos cuyo firmware reporte API < 33
        return executeLegacyFocusFallback(action, cmdName)
    }

    fun executeLockScreen(): CommandExecutionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return CommandExecutionResult(
                command = "POWER_OFF",
                status = CommandStatus.UNSUPPORTED,
                message = "Bloqueo de pantalla no soportado en esta versión de Android",
                detail = "GLOBAL_ACTION_LOCK_SCREEN requiere Android 9 (API 28) o superior."
            )
        }

        val ok = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        return if (ok) {
            CommandExecutionResult(
                command = "POWER_OFF",
                status = CommandStatus.OK,
                message = "Solicitud de suspensión enviada al TV Box",
                detail = "Ejecutado con GLOBAL_ACTION_LOCK_SCREEN. El apagado de la TV por HDMI-CEC depende del firmware del TV Box."
            )
        } else {
            // Intentamos abrir el diálogo de energía del sistema como alternativa real no simulada
            val dialogOpened = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            if (dialogOpened) {
                CommandExecutionResult(
                    command = "POWER_OFF",
                    status = CommandStatus.OK,
                    message = "Menú de apagado abierto en pantalla",
                    detail = "GLOBAL_ACTION_LOCK_SCREEN no fue aceptado por este firmware; se abrió GLOBAL_ACTION_POWER_DIALOG."
                )
            } else {
                CommandExecutionResult(
                    command = "POWER_OFF",
                    status = CommandStatus.UNSUPPORTED,
                    message = "Este TV Box no permite apagar o suspender desde apps de terceros",
                    detail = "Ni GLOBAL_ACTION_LOCK_SCREEN ni GLOBAL_ACTION_POWER_DIALOG fueron aceptados. Usa HDMI-CEC nativo o emisor IR externo."
                )
            }
        }
    }

    private fun executeLegacyFocusFallback(
        action: DpadAction,
        cmdName: String
    ): CommandExecutionResult {
        val root = rootInActiveWindow ?: return CommandExecutionResult(
            command = cmdName,
            status = CommandStatus.UNSUPPORTED,
            message = "Navegación D-pad requiere Android 13 (API 33) real",
            detail = "SDK_INT=${Build.VERSION.SDK_INT} (< 33) y no hay árbol de ventana activo accesible."
        )

        val currentFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

        if (action == DpadAction.SELECT) {
            val clicked = currentFocus?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            return if (clicked) {
                CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.OK,
                    message = "Elemento seleccionado (modo compatibilidad API < 33)",
                    detail = "Ejecutado mediante ACTION_CLICK sobre el nodo enfocado."
                )
            } else {
                CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.UNSUPPORTED,
                    message = "No se pudo seleccionar en modo compatibilidad (API ${Build.VERSION.SDK_INT})",
                    detail = "Sin nodo enfocable clicable; GLOBAL_ACTION_DPAD_CENTER requiere API 33 real."
                )
            }
        }

        val viewDirection = when (action) {
            DpadAction.UP -> View.FOCUS_UP
            DpadAction.DOWN -> View.FOCUS_DOWN
            DpadAction.LEFT -> View.FOCUS_LEFT
            DpadAction.RIGHT -> View.FOCUS_RIGHT
            DpadAction.SELECT -> View.FOCUS_FORWARD
        }

        val nextNode = currentFocus?.focusSearch(viewDirection)
        val focused = nextNode?.performAction(AccessibilityNodeInfo.ACTION_FOCUS) == true ||
            nextNode?.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) == true

        return if (focused) {
            CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.OK,
                message = "Foco movido (modo compatibilidad API < 33)",
                detail = "Ejecutado vía AccessibilityNodeInfo.focusSearch."
            )
        } else {
            CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.UNSUPPORTED,
                message = "La app activa no soporta navegación D-pad en API ${Build.VERSION.SDK_INT}",
                detail = "Se requiere Android 13 real (API 33) para GLOBAL_ACTION_DPAD_*."
            )
        }
    }

    companion object {
        private const val TAG = "TvAccessibilityService"
        private val IGNORED_PACKAGES = setOf(
            "com.alexatv.controller",
            "com.android.systemui",
            "android",
            "com.google.android.inputmethod.latin"
        )

        @Volatile
        private var instanceRef: WeakReference<TvAccessibilityService>? = null

        @Volatile
        var lastForegroundPackage: String? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        val activeInstance: TvAccessibilityService?
            get() = instanceRef?.get()
    }
}
