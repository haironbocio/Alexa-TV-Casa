package com.alexatv.controller.controllers

import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.model.IncomingCommandRequest
import com.alexatv.controller.model.TvCommand
import com.alexatv.controller.services.ControllerStateStore
import com.alexatv.controller.services.DpadAction

/**
 * Contrato desacoplado de los ejecutores de comandos para permitir pruebas unitarias reales
 * en JVM sin simular acciones del sistema operativo.
 */
interface TvCommandHandlers {
    fun launchApp(slot: AppSlot, fromBackground: Boolean): CommandExecutionResult
    fun launchAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult
    fun closeCurrentApp(fromBackground: Boolean): CommandExecutionResult
    fun closeAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult
    fun closeAllApps(fromBackground: Boolean): CommandExecutionResult
    fun searchAndPlay(query: String, appHint: String, videoId: String, fromBackground: Boolean): CommandExecutionResult
    fun searchContent(query: String, appHint: String, fromBackground: Boolean): CommandExecutionResult
    fun goHome(fromBackground: Boolean): CommandExecutionResult
    fun goBack(): CommandExecutionResult
    fun openSettings(fromBackground: Boolean): CommandExecutionResult
    fun volumeUp(steps: Int = 1): CommandExecutionResult
    fun volumeDown(steps: Int = 1): CommandExecutionResult
    fun setVolume(percent: Int): CommandExecutionResult
    fun mute(explicitMute: Boolean? = null): CommandExecutionResult
    fun playPause(mode: String = "toggle"): CommandExecutionResult
    fun fastForward(deltaMs: Long = 30_000L): CommandExecutionResult
    fun rewind(deltaMs: Long = 30_000L): CommandExecutionResult
    fun navigate(action: DpadAction): CommandExecutionResult
    fun powerOff(): CommandExecutionResult
}

class AndroidTvCommandHandlers(
    private val appLauncher: AppLauncherController,
    private val contentSearch: ContentSearchController,
    private val audioController: AudioController,
    private val mediaController: MediaControlController,
    private val navigationAndPower: NavigationAndPowerController
) : TvCommandHandlers {

    override fun launchApp(slot: AppSlot, fromBackground: Boolean): CommandExecutionResult =
        appLauncher.launchAppSlot(slot, fromBackground)

    override fun launchAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult =
        appLauncher.launchAppByQuery(appName, fromBackground)

    override fun closeCurrentApp(fromBackground: Boolean): CommandExecutionResult =
        appLauncher.closeCurrentApp(fromBackground, mediaController)

    override fun closeAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult =
        appLauncher.closeAppByQuery(appName, fromBackground, mediaController)

    override fun closeAllApps(fromBackground: Boolean): CommandExecutionResult =
        appLauncher.closeAllApps(fromBackground, mediaController)

    override fun searchAndPlay(
        query: String,
        appHint: String,
        videoId: String,
        fromBackground: Boolean
    ): CommandExecutionResult =
        contentSearch.searchAndPlay(
            query = query,
            appHint = appHint,
            videoIdHint = videoId,
            fromBackground = fromBackground
        )

    override fun searchContent(
        query: String,
        appHint: String,
        fromBackground: Boolean
    ): CommandExecutionResult =
        contentSearch.searchContent(
            query = query,
            appHint = appHint,
            fromBackground = fromBackground
        )

    override fun goHome(fromBackground: Boolean): CommandExecutionResult =
        navigationAndPower.goHome(fromBackground)

    override fun goBack(): CommandExecutionResult = navigationAndPower.goBack()

    override fun openSettings(fromBackground: Boolean): CommandExecutionResult =
        appLauncher.openSettings(fromBackground)

    override fun volumeUp(steps: Int): CommandExecutionResult = audioController.volumeUp(steps)

    override fun volumeDown(steps: Int): CommandExecutionResult = audioController.volumeDown(steps)

    override fun setVolume(percent: Int): CommandExecutionResult = audioController.setVolume(percent)

    override fun mute(explicitMute: Boolean?): CommandExecutionResult = audioController.toggleMute(explicitMute)

    override fun playPause(mode: String): CommandExecutionResult = mediaController.playPause(mode)

    override fun fastForward(deltaMs: Long): CommandExecutionResult = mediaController.fastForward(deltaMs)

    override fun rewind(deltaMs: Long): CommandExecutionResult = mediaController.rewind(deltaMs)

    override fun navigate(action: DpadAction): CommandExecutionResult =
        navigationAndPower.navigate(action)

    override fun powerOff(): CommandExecutionResult = navigationAndPower.powerOff()
}

/**
 * Punto único de recepción, validación estricta (lista blanca de comandos) y despacho.
 * Registra todos los resultados reales en ControllerStateStore para visibilidad en el panel.
 */
class CommandDispatcher(
    private val handlers: TvCommandHandlers,
    private val stateStore: ControllerStateStore
) {

    fun dispatch(
        request: IncomingCommandRequest,
        fromBackground: Boolean = false
    ): CommandExecutionResult {
        val parsedCommand = TvCommand.fromWireName(request.command)
        val result = if (parsedCommand == null) {
            CommandExecutionResult(
                command = request.command,
                status = CommandStatus.INVALID_COMMAND,
                message = "Comando no reconocido: ${request.command}",
                detail = "Solo se aceptan los comandos oficiales definidos en TvCommand."
            )
        } else {
            executeKnownCommand(parsedCommand, request.payload, fromBackground)
        }

        stateStore.appendLog(
            CommandLogEntry(
                command = parsedCommand?.name ?: request.command,
                source = request.source,
                success = result.success,
                detail = buildString {
                    append("[${result.status.name}] ${result.message}")
                    if (result.detail.isNotBlank()) {
                        append(" — ${result.detail}")
                    }
                }
            )
        )
        return result
    }

    private fun executeKnownCommand(
        command: TvCommand,
        payload: Map<String, String>,
        fromBackground: Boolean
    ): CommandExecutionResult {
        val appName = payload["app_name"] ?: payload["package_name"] ?: ""
        val steps = payload["steps"]?.toIntOrNull()?.coerceIn(1, 5) ?: 1
        return when (command) {
            TvCommand.OPEN_YOUTUBE -> handlers.launchApp(AppSlot.YOUTUBE, fromBackground)
            TvCommand.OPEN_NETFLIX -> handlers.launchApp(AppSlot.NETFLIX, fromBackground)
            TvCommand.OPEN_DISNEY -> handlers.launchApp(AppSlot.DISNEY, fromBackground)
            TvCommand.OPEN_PRIME_VIDEO -> handlers.launchApp(AppSlot.PRIME_VIDEO, fromBackground)
            TvCommand.OPEN_SPOTIFY -> handlers.launchApp(AppSlot.SPOTIFY, fromBackground)
            TvCommand.OPEN_APP -> handlers.launchAppByName(appName, fromBackground)
            TvCommand.CLOSE_CURRENT_APP -> handlers.closeCurrentApp(fromBackground)
            TvCommand.CLOSE_APP -> handlers.closeAppByName(appName, fromBackground)
            TvCommand.CLOSE_ALL_APPS -> handlers.closeAllApps(fromBackground)
            TvCommand.SEARCH_AND_PLAY -> handlers.searchAndPlay(
                query = payload["query"].orEmpty(),
                appHint = payload["app"] ?: payload["app_name"] ?: "",
                videoId = payload["video_id"].orEmpty(),
                fromBackground = fromBackground
            )
            TvCommand.SEARCH_CONTENT -> handlers.searchContent(
                query = payload["query"].orEmpty(),
                appHint = payload["app"] ?: payload["app_name"] ?: "",
                fromBackground = fromBackground
            )
            TvCommand.GO_HOME -> handlers.goHome(fromBackground)
            TvCommand.GO_BACK -> handlers.goBack()
            TvCommand.OPEN_SETTINGS -> handlers.openSettings(fromBackground)
            TvCommand.VOLUME_UP -> handlers.volumeUp(steps)
            TvCommand.VOLUME_DOWN -> handlers.volumeDown(steps)
            TvCommand.SET_VOLUME -> {
                val level = payload["level"]?.toIntOrNull()
                    ?: return CommandExecutionResult(
                        command = "SET_VOLUME",
                        status = CommandStatus.INVALID_COMMAND,
                        message = "Nivel de volumen inválido",
                        detail = "Se requiere payload['level'] entre 0 y 100."
                    )
                handlers.setVolume(level)
            }
            TvCommand.MUTE -> {
                val explicit = when (payload["muted"]?.trim()?.lowercase()) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> null
                }
                handlers.mute(explicit)
            }
            TvCommand.PLAY_PAUSE -> handlers.playPause(payload["mode"] ?: "toggle")
            TvCommand.FAST_FORWARD -> handlers.fastForward(payload["delta_ms"]?.toLongOrNull() ?: 30_000L)
            TvCommand.REWIND -> handlers.rewind(payload["delta_ms"]?.toLongOrNull() ?: 30_000L)
            TvCommand.NAVIGATE_UP -> handlers.navigate(DpadAction.UP)
            TvCommand.NAVIGATE_DOWN -> handlers.navigate(DpadAction.DOWN)
            TvCommand.NAVIGATE_LEFT -> handlers.navigate(DpadAction.LEFT)
            TvCommand.NAVIGATE_RIGHT -> handlers.navigate(DpadAction.RIGHT)
            TvCommand.SELECT -> handlers.navigate(DpadAction.SELECT)
            TvCommand.POWER_OFF -> handlers.powerOff()
        }
    }
}
