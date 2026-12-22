package com.alexatv.controller.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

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
 * - GLOBAL_ACTION_DPAD_UP/DOWN/LEFT/RIGHT/CENTER (Android 13 / API 33+)
 * - Soporte en API < 33 para:
 *   1) Apps TV con rejilla de foco 3x3 (motor Cobalt de YouTube TV).
 *   2) Navegación de foco estándar (focusSearch + ACTION_FOCUS / ACTION_CLICK).
 *   3) Toque sobre el nodo enfocado mediante GestureDescription (API 24+).
 * - GLOBAL_ACTION_LOCK_SCREEN (API 28+) para suspensión/bloqueo de pantalla.
 */
class TvAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
        Log.i(TAG, "TvAccessibilityService conectado (SDK_INT=${Build.VERSION.SDK_INT})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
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
        disneyAutomationGen.incrementAndGet()
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        _isConnected.value = false
        Log.i(TAG, "TvAccessibilityService desconectado")
        super.onDestroy()
    }

    /**
     * Devuelve el paquete real que está en primer plano ahora mismo consultando
     * rootInActiveWindow antes de recurrir a lastForegroundPackage.
     */
    fun getCurrentForegroundPackage(launcherPackage: String? = null): String? {
        val livePkg = runCatching { rootInActiveWindow?.packageName?.toString()?.trim() }
            .getOrNull()
            .orEmpty()
        if (livePkg.isNotEmpty() && !isIgnoredForegroundPackage(livePkg, launcherPackage)) {
            lastForegroundPackage = livePkg
            return livePkg
        }
        val cached = lastForegroundPackage
        if (!cached.isNullOrBlank() && !isIgnoredForegroundPackage(cached, launcherPackage)) {
            return cached
        }
        return null
    }

    /**
     * Automatiza la búsqueda real dentro de Disney+ TV (`com.disney.disneyplus`) usando
     * únicamente nodos públicos de Accesibilidad verificados en hardware real:
     * 1. Si aparece la pantalla "¿Quién anda ahí?" (`profilesRoot`), selecciona el primer perfil.
     * 2. Espera a que cargue `gridKeyboardView`, limpia cualquier búsqueda previa y escribe la consulta.
     * 3. Espera los resultados (`shelfItemRootLayout`).
     * 4. Si `autoPlay` es true, abre el mejor título coincidente y pulsa `detailPageMainButtonOne` ("VER AHORA").
     */
    fun scheduleDisneyPlusSearch(query: String, autoPlay: Boolean) {
        val normalized = normalizeDisneyQuery(query)
        if (normalized.isEmpty()) return
        val myGen = disneyAutomationGen.incrementAndGet()

        automationExecutor.execute {
            runCatching {
                runDisneyPlusSearchAutomation(
                    rawQuery = query.trim(),
                    normalizedQuery = normalized,
                    autoPlay = autoPlay,
                    generation = myGen
                )
            }.onFailure { ex ->
                Log.w(TAG, "Error en automatización de búsqueda Disney+: ${ex.message}")
            }
        }
    }

    private fun runDisneyPlusSearchAutomation(
        rawQuery: String,
        normalizedQuery: String,
        autoPlay: Boolean,
        generation: Long
    ) {
        val startDeadline = System.currentTimeMillis() + 14_000L
        var profileClicked = false
        var keyboardReady = false

        while (System.currentTimeMillis() < startDeadline) {
            if (disneyAutomationGen.get() != generation) return
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() == DISNEY_PACKAGE) {
                val keyboard = findNodeById(root, "$DISNEY_PACKAGE:id/gridKeyboardView")
                if (keyboard != null) {
                    keyboardReady = true
                    break
                }
                if (!profileClicked && findNodeById(root, "$DISNEY_PACKAGE:id/profilesRoot") != null) {
                    val profileNode = findFirstDisneyProfileNode(root)
                    if (profileNode != null && tryClickNodeOrParent(profileNode)) {
                        profileClicked = true
                        Log.i(TAG, "Disney+: perfil seleccionado automáticamente")
                        Thread.sleep(1200L)
                        continue
                    }
                }
            }
            Thread.sleep(350L)
        }

        if (!keyboardReady || disneyAutomationGen.get() != generation) {
            Log.w(TAG, "Disney+: no se detectó gridKeyboardView a tiempo para '$normalizedQuery'")
            return
        }

        // Si había texto de una búsqueda previa, limpiarlo antes de escribir
        clearDisneySearchBoxIfNeeded(generation)
        if (disneyAutomationGen.get() != generation) return

        // Escribir la consulta carácter a carácter sobre el teclado en pantalla de Disney+
        for (ch in normalizedQuery) {
            if (disneyAutomationGen.get() != generation) return
            val root = rootInActiveWindow ?: break
            if (root.packageName?.toString() != DISNEY_PACKAGE) return

            val keyNode = if (ch == ' ') {
                findNodeById(root, "$DISNEY_PACKAGE:id/keyboardSpaceButton")
            } else {
                findDisneyKeyboardKey(root, ch)
            }
            if (keyNode != null) {
                keyNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Thread.sleep(75L)
            }
        }

        // Esperar a que carguen los resultados de búsqueda reales (shelfItemRootLayout)
        val resultsDeadline = System.currentTimeMillis() + 4_500L
        var bestResult: AccessibilityNodeInfo? = null
        while (System.currentTimeMillis() < resultsDeadline) {
            if (disneyAutomationGen.get() != generation) return
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() == DISNEY_PACKAGE) {
                val resultNodes = root.findAccessibilityNodeInfosByViewId(
                    "$DISNEY_PACKAGE:id/shelfItemRootLayout"
                ).orEmpty().filter { it.isVisibleToUser && it.isClickable }
                if (resultNodes.isNotEmpty()) {
                    bestResult = pickBestDisneyResult(resultNodes, rawQuery, normalizedQuery)
                    break
                }
            }
            Thread.sleep(300L)
        }

        if (bestResult == null || disneyAutomationGen.get() != generation) {
            Log.i(TAG, "Disney+: búsqueda '$normalizedQuery' escrita en pantalla")
            return
        }

        if (!autoPlay) {
            // En SEARCH_CONTENT dejamos los resultados visibles y enfocamos el primero
            bestResult.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            Log.i(TAG, "Disney+: resultados visibles y primer título enfocado para '$normalizedQuery'")
            return
        }

        // En SEARCH_AND_PLAY abrimos el título y pulsamos "VER AHORA" / "REANUDAR"
        if (!tryClickNodeOrParent(bestResult)) {
            val rect = Rect()
            bestResult.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())
            }
        }

        val playDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < playDeadline) {
            if (disneyAutomationGen.get() != generation) return
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() == DISNEY_PACKAGE) {
                val playBtn = findNodeById(root, "$DISNEY_PACKAGE:id/detailPageMainButtonOne")
                if (playBtn != null && playBtn.isVisibleToUser) {
                    Thread.sleep(250L)
                    if (disneyAutomationGen.get() != generation) return
                    val clicked = tryClickNodeOrParent(playBtn)
                    if (!clicked) {
                        val rect = Rect()
                        playBtn.getBoundsInScreen(rect)
                        if (!rect.isEmpty) {
                            dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())
                        }
                    }
                    Log.i(TAG, "Disney+: reproducción iniciada (detailPageMainButtonOne) para '$normalizedQuery'")
                    return
                }
            }
            Thread.sleep(300L)
        }
    }

    private fun clearDisneySearchBoxIfNeeded(generation: Long) {
        val root = rootInActiveWindow ?: return
        val edit = findNodeById(root, "$DISNEY_PACKAGE:id/searchEditText") ?: return
        val showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && edit.isShowingHintText
        val currentText = edit.text?.toString()?.trim().orEmpty()
        if (showingHint || currentText.isEmpty()) return
        val lower = currentText.lowercase(Locale.ROOT)
        if ("título" in lower || "titulo" in lower || "title" in lower || "género" in lower) return

        val deleteCount = currentText.length.coerceAtMost(35)
        repeat(deleteCount) {
            if (disneyAutomationGen.get() != generation) return
            val curRoot = rootInActiveWindow ?: return
            val delBtn = findNodeById(curRoot, "$DISNEY_PACKAGE:id/keyboardDeleteButton") ?: return
            delBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            Thread.sleep(40L)
        }
    }

    private fun findNodeById(root: AccessibilityNodeInfo, fullId: String): AccessibilityNodeInfo? {
        return root.findAccessibilityNodeInfosByViewId(fullId)?.firstOrNull()
    }

    private fun findFirstDisneyProfileNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val profilesRoot = findNodeById(root, "$DISNEY_PACKAGE:id/profilesRoot") ?: root
        for (i in 0 until profilesRoot.childCount) {
            val child = profilesRoot.getChild(i) ?: continue
            val desc = child.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val id = child.viewIdResourceName.orEmpty()
            if (!child.isClickable) continue
            if ("crear" in desc || "add" in desc || "editar" in desc || "editAllProfiles" in id) continue
            if ("perfil" in desc || "profile" in desc || findNodeById(child, "$DISNEY_PACKAGE:id/avatarImageView") != null) {
                return child
            }
        }
        return null
    }

    private fun findDisneyKeyboardKey(root: AccessibilityNodeInfo, ch: Char): AccessibilityNodeInfo? {
        val target = ch.toString()
        val keyboard = findNodeById(root, "$DISNEY_PACKAGE:id/gridKeyboardView") ?: root
        return findNodeByExactText(keyboard, target)
    }

    private fun findNodeByExactText(node: AccessibilityNodeInfo, targetLower: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 8) return null
        if (node.isClickable && node.text?.toString()?.trim()?.lowercase(Locale.ROOT) == targetLower) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeByExactText(child, targetLower, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun pickBestDisneyResult(
        nodes: List<AccessibilityNodeInfo>,
        rawQuery: String,
        normalizedQuery: String
    ): AccessibilityNodeInfo {
        val tokens = normalizedQuery.split(" ").filter { it.length >= 2 }
        var bestNode = nodes.first()
        var bestScore = -1
        for (node in nodes.take(8)) {
            val desc = normalizeDisneyQuery(node.contentDescription?.toString().orEmpty())
            val titleNode = findNodeById(node, "$DISNEY_PACKAGE:id/title")
            val title = normalizeDisneyQuery(titleNode?.text?.toString().orEmpty())
            val combined = "$title $desc".trim()
            var score = 0
            if (title == normalizedQuery) score += 100
            else if (title.startsWith(normalizedQuery) || desc.startsWith(normalizedQuery)) score += 60
            else if (normalizedQuery in combined) score += 40
            for (tok in tokens) {
                if (tok in title) score += 15
                else if (tok in desc) score += 8
            }
            if ("creando " in title || "making " in title) score -= 25
            if (rawQuery.isNotBlank() && score > bestScore) {
                bestScore = score
                bestNode = node
            }
        }
        return bestNode
    }

    private fun isIgnoredForegroundPackage(pkg: String, launcherPackage: String?): Boolean {
        if (IGNORED_PACKAGES.contains(pkg)) return true
        if (!launcherPackage.isNullOrBlank() && pkg == launcherPackage) return true
        return pkg.contains("launcher", ignoreCase = true)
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

        // Ruta real de compatibilidad para API < 33 (ej. TV Box con SDK_INT=29)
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
                    detail = "Usa Samsung SmartThings en Alexa para encender o apagar el televisor."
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
            message = "No hay ventana activa accesible en API ${Build.VERSION.SDK_INT}",
            detail = "rootInActiveWindow devolvió null."
        )

        // 1. Detectar rejilla 3x3 direccional (YouTube TV / motor Cobalt)
        val cobaltPad = findCobalt3x3FocusPad(root)
        if (cobaltPad != null) {
            val cobaltResult = executeOnCobaltPad(cobaltPad, action, cmdName)
            if (cobaltResult != null) return cobaltResult
        }

        // 2. Navegación estándar por árbol de foco de Android TV
        var currentFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

        if (currentFocus == null) {
            currentFocus = findFirstFocusableNode(root)
            currentFocus?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }

        if (action == DpadAction.SELECT) {
            if (currentFocus != null) {
                if (tryClickNodeOrParent(currentFocus)) {
                    return CommandExecutionResult(
                        command = cmdName,
                        status = CommandStatus.OK,
                        message = "Elemento seleccionado",
                        detail = "Ejecutado mediante ACTION_CLICK sobre el nodo enfocado."
                    )
                }
                val rect = Rect()
                currentFocus.getBoundsInScreen(rect)
                if (!rect.isEmpty && dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())) {
                    return CommandExecutionResult(
                        command = cmdName,
                        status = CommandStatus.OK,
                        message = "Elemento seleccionado",
                        detail = "Ejecutado mediante toque de accesibilidad en (${rect.centerX()}, ${rect.centerY()})."
                    )
                }
            }
            return CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.UNSUPPORTED,
                message = "No se encontró un elemento seleccionable en la pantalla actual (API ${Build.VERSION.SDK_INT})",
                detail = "La app activa no expone foco clicable."
            )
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

        if (focused) {
            return CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.OK,
                message = "Foco movido ($cmdName)",
                detail = "Ejecutado vía AccessibilityNodeInfo.focusSearch."
            )
        }

        // 3. Fallback con gesto direccional (API 24+) para listas desplazables si no hubo focusSearch
        val swiped = dispatchDirectionalSwipe(action)
        return if (swiped) {
            CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.OK,
                message = "Desplazamiento enviado ($cmdName)",
                detail = "Ejecutado vía AccessibilityService.dispatchGesture (modo compatibilidad API ${Build.VERSION.SDK_INT})."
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

    /**
     * YouTube TV (motor Cobalt) expone una vista contenedora con 9 hijos enfocables de 10x10 px
     * dispuestos en cuadrícula 3x3 en [0..30, 0..30] para trasladar cambios de foco a eventos D-pad.
     */
    private fun findCobalt3x3FocusPad(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 8) return null
        if (node.childCount == 9) {
            var allSmallFocusable = true
            val rect = Rect()
            for (i in 0 until 9) {
                val child = node.getChild(i)
                if (child == null || !child.isFocusable) {
                    allSmallFocusable = false
                    break
                }
                child.getBoundsInScreen(rect)
                if (rect.width() !in 1..40 || rect.height() !in 1..40) {
                    allSmallFocusable = false
                    break
                }
            }
            if (allSmallFocusable) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findCobalt3x3FocusPad(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun executeOnCobaltPad(
        pad: AccessibilityNodeInfo,
        action: DpadAction,
        cmdName: String
    ): CommandExecutionResult? {
        val center = pad.getChild(4) ?: return null
        if (action == DpadAction.SELECT) {
            val clicked = center.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                pad.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                return CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.OK,
                    message = "Elemento seleccionado en YouTube",
                    detail = "Ejecutado vía rejilla de foco 3x3 de YouTube TV (ACTION_CLICK)."
                )
            }
            // Fallback toque central sobre el primer resultado enfocado
            val tapped = dispatchTapGesture(640f, 360f)
            return if (tapped) {
                CommandExecutionResult(
                    command = cmdName,
                    status = CommandStatus.OK,
                    message = "Selección enviada a YouTube",
                    detail = "Ejecutado vía dispatchGesture en YouTube TV."
                )
            } else {
                null
            }
        }

        val targetIndex = when (action) {
            DpadAction.UP -> 1
            DpadAction.LEFT -> 3
            DpadAction.RIGHT -> 5
            DpadAction.DOWN -> 7
            DpadAction.SELECT -> 4
        }
        val target = pad.getChild(targetIndex) ?: return null
        center.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val moved = target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (moved) {
            return CommandExecutionResult(
                command = cmdName,
                status = CommandStatus.OK,
                message = "Navegación ejecutada en YouTube ($cmdName)",
                detail = "Ejecutado vía rejilla de foco 3x3 de YouTube TV (nodo 4 -> nodo $targetIndex)."
            )
        }
        return null
    }

    private fun findFirstFocusableNode(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 10) return null
        if (node.isFocusable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findFirstFocusableNode(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun tryClickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            cur = cur.parent
            hops++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun dispatchTapGesture(x: Float, y: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    private fun dispatchDirectionalSwipe(action: DpadAction): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val cy = metrics.heightPixels / 2f
        val dx = metrics.widthPixels * 0.25f
        val dy = metrics.heightPixels * 0.25f
        val path = Path().apply {
            when (action) {
                DpadAction.UP -> {
                    moveTo(cx, cy - dy / 2)
                    lineTo(cx, cy + dy)
                }
                DpadAction.DOWN -> {
                    moveTo(cx, cy + dy / 2)
                    lineTo(cx, cy - dy)
                }
                DpadAction.LEFT -> {
                    moveTo(cx - dx / 2, cy)
                    lineTo(cx + dx, cy)
                }
                DpadAction.RIGHT -> {
                    moveTo(cx + dx / 2, cy)
                    lineTo(cx - dx, cy)
                }
                DpadAction.SELECT -> {
                    moveTo(cx, cy)
                }
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 180L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "TvAccessibilityService"
        private const val DISNEY_PACKAGE = "com.disney.disneyplus"
        private val IGNORED_PACKAGES = setOf(
            "com.alexatv.controller",
            "com.android.systemui",
            "android",
            "com.google.android.inputmethod.latin"
        )

        private val automationExecutor = Executors.newSingleThreadExecutor()
        private val disneyAutomationGen = AtomicLong(0L)

        @Volatile
        private var instanceRef: WeakReference<TvAccessibilityService>? = null

        @Volatile
        var lastForegroundPackage: String? = null
            private set

        fun clearLastForegroundPackageIfMatches(packageName: String) {
            if (lastForegroundPackage == packageName) {
                lastForegroundPackage = null
            }
        }

        internal fun normalizeDisneyQuery(raw: String): String {
            val lower = raw.trim().lowercase(Locale.ROOT)
                .replace("á", "a")
                .replace("é", "e")
                .replace("í", "i")
                .replace("ó", "o")
                .replace("ú", "u")
                .replace("ü", "u")
            val cleaned = lower.replace(Regex("[^a-z0-9ñ\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return cleaned.take(30).trim()
        }

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        val activeInstance: TvAccessibilityService?
            get() = instanceRef?.get()
    }
}
