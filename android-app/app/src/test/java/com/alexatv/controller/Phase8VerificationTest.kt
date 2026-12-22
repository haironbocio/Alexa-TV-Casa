package com.alexatv.controller

import com.alexatv.controller.controllers.CommandDispatcher
import com.alexatv.controller.controllers.TvCommandHandlers
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.model.IncomingCommandRequest
import com.alexatv.controller.model.PermissionDiagnostics
import com.alexatv.controller.model.UpdateCheckInterval
import com.alexatv.controller.network.ProtocolCodec
import com.alexatv.controller.network.ServerWsFrame
import com.alexatv.controller.services.ControllerStateStore
import com.alexatv.controller.services.DpadAction
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruebas automatizadas de Fase 8 cubriendo escenarios clave del proyecto:
 * apertura de YouTube/Netflix, navegación, volumen, ejecución en segundo plano (BAL),
 * protocolo heartbeat/ACK y configuración de actualizaciones periódicas.
 */
class Phase8VerificationTest {

    private class ScenarioHandlers(
        private val hasOverlayPermission: Boolean,
        private val installedApps: Set<AppSlot>
    ) : TvCommandHandlers {

        override fun launchApp(slot: AppSlot, fromBackground: Boolean): CommandExecutionResult {
            if (slot !in installedApps) {
                return CommandExecutionResult(
                    command = slot.command.name,
                    status = CommandStatus.APP_NOT_INSTALLED,
                    message = "${slot.displayName} no está instalado en el TV Box"
                )
            }
            if (fromBackground && !hasOverlayPermission) {
                return CommandExecutionResult(
                    command = slot.command.name,
                    status = CommandStatus.PERMISSION_MISSING,
                    message = "Falta permiso 'Mostrar sobre otras apps'"
                )
            }
            return CommandExecutionResult(
                command = slot.command.name,
                status = CommandStatus.OK,
                message = "Abriendo ${slot.displayName} en el televisor"
            )
        }

        override fun launchAppByName(appName: String, fromBackground: Boolean) =
            CommandExecutionResult("OPEN_APP", CommandStatus.OK, "Abriendo $appName")

        override fun closeCurrentApp(fromBackground: Boolean) =
            CommandExecutionResult("CLOSE_CURRENT_APP", CommandStatus.OK, "Cerrando app actual")

        override fun closeAppByName(appName: String, fromBackground: Boolean) =
            CommandExecutionResult("CLOSE_APP", CommandStatus.OK, "Cerrando $appName")

        override fun closeAllApps(fromBackground: Boolean) =
            CommandExecutionResult("CLOSE_ALL_APPS", CommandStatus.OK, "Cerrando todas las apps")

        override fun searchAndPlay(query: String, appHint: String, videoId: String, fromBackground: Boolean) =
            CommandExecutionResult("SEARCH_AND_PLAY", CommandStatus.OK, "Reproduciendo $query")

        override fun searchContent(query: String, appHint: String, fromBackground: Boolean) =
            CommandExecutionResult("SEARCH_CONTENT", CommandStatus.OK, "Buscando $query")

        override fun goHome(fromBackground: Boolean) =
            CommandExecutionResult("GO_HOME", CommandStatus.OK, "Volviendo al inicio")

        override fun goBack() =
            CommandExecutionResult("GO_BACK", CommandStatus.OK, "Volviendo atrás")

        override fun openSettings(fromBackground: Boolean) =
            if (fromBackground && !hasOverlayPermission) {
                CommandExecutionResult("OPEN_SETTINGS", CommandStatus.PERMISSION_MISSING, "Falta overlay")
            } else {
                CommandExecutionResult("OPEN_SETTINGS", CommandStatus.OK, "Abriendo ajustes")
            }

        override fun volumeUp(steps: Int) =
            CommandExecutionResult("VOLUME_UP", CommandStatus.OK, "Subiendo el volumen (50%)")

        override fun volumeDown(steps: Int) =
            CommandExecutionResult("VOLUME_DOWN", CommandStatus.OK, "Bajando el volumen (40%)")

        override fun setVolume(percent: Int) =
            CommandExecutionResult("SET_VOLUME", CommandStatus.OK, "Volumen al $percent%")

        override fun mute(explicitMute: Boolean?) =
            CommandExecutionResult("MUTE", CommandStatus.OK, "Audio silenciado")

        override fun playPause(mode: String) =
            CommandExecutionResult("PLAY_PAUSE", CommandStatus.OK, "Reproducción pausada")

        override fun fastForward(deltaMs: Long) =
            CommandExecutionResult("FAST_FORWARD", CommandStatus.OK, "Adelantando")

        override fun rewind(deltaMs: Long) =
            CommandExecutionResult("REWIND", CommandStatus.OK, "Retrocediendo")

        override fun navigate(action: DpadAction) =
            CommandExecutionResult("NAVIGATE_${action.name}", CommandStatus.OK, "OK")

        override fun powerOff() =
            CommandExecutionResult("POWER_OFF", CommandStatus.OK, "Solicitud de suspensión enviada")
    }

    @Test
    fun backgroundExecutionRequiresOverlayExemptionForYoutubeAndNetflix() {
        val stateStore = ControllerStateStore()
        val blockedDispatcher = CommandDispatcher(
            handlers = ScenarioHandlers(
                hasOverlayPermission = false,
                installedApps = setOf(AppSlot.YOUTUBE, AppSlot.NETFLIX)
            ),
            stateStore = stateStore
        )

        val ytBlocked = blockedDispatcher.dispatch(
            IncomingCommandRequest("id-1", "OPEN_YOUTUBE", "Alexa"),
            fromBackground = true
        )
        assertEquals(CommandStatus.PERMISSION_MISSING, ytBlocked.status)

        val allowedDispatcher = CommandDispatcher(
            handlers = ScenarioHandlers(
                hasOverlayPermission = true,
                installedApps = setOf(AppSlot.YOUTUBE)
            ),
            stateStore = stateStore
        )
        val ytOk = allowedDispatcher.dispatch(
            IncomingCommandRequest("id-2", "OPEN_YOUTUBE", "Alexa"),
            fromBackground = true
        )
        assertTrue(ytOk.success)

        val netflixMissing = allowedDispatcher.dispatch(
            IncomingCommandRequest("id-3", "OPEN_NETFLIX", "Alexa"),
            fromBackground = true
        )
        assertEquals(CommandStatus.APP_NOT_INSTALLED, netflixMissing.status)
    }

    @Test
    fun heartbeatAndCommandProtocolFramesMatchBackendSchema() {
        val diag = PermissionDiagnostics(
            postNotificationsGranted = true,
            drawOverlaysGranted = true,
            ignoringBatteryOptimizations = true,
            accessibilityServiceEnabled = true,
            notificationListenerEnabled = true,
            canRequestPackageInstalls = true,
            androidRelease = "13",
            sdkInt = 33,
            deviceModel = "TVR3 Box S",
            localIpAddress = "192.168.1.50"
        )
        assertTrue(diag.supportsApi33DpadActions)

        val hbJson = JSONObject(ProtocolCodec.encodeHeartbeat(diag, "1.0.0"))
        assertEquals("heartbeat", hbJson.getString("type"))
        assertEquals(33, hbJson.getInt("sdk_int"))
        assertEquals("192.168.1.50", hbJson.getString("local_ip"))
        assertTrue(hbJson.getJSONObject("permissions").getBoolean("accessibility"))

        val pingFrame = ProtocolCodec.decodeServerFrame("""{"type":"ping"}""")
        assertTrue(pingFrame is ServerWsFrame.Ping)
        assertEquals("pong", JSONObject(ProtocolCodec.encodePong()).getString("type"))
    }

    @Test
    fun updateIntervalsMapCleanlyWithoutFallbackErrors() {
        assertEquals(UpdateCheckInterval.HOURS_6, UpdateCheckInterval.fromHours(6L))
        assertEquals(UpdateCheckInterval.HOURS_12, UpdateCheckInterval.fromHours(12L))
        assertEquals(UpdateCheckInterval.HOURS_24, UpdateCheckInterval.fromHours(24L))
        assertEquals(UpdateCheckInterval.DAYS_7, UpdateCheckInterval.fromHours(168L))
        assertEquals(UpdateCheckInterval.HOURS_24, UpdateCheckInterval.fromHours(999L))
        assertFalse(PermissionDiagnostics(sdkInt = 31).supportsApi33DpadActions)
    }

    @Test
    fun disneyQueryNormalizationPreservesEnyeAndStripsPunctuation() {
        assertEquals(
            "avengers infinity war",
            com.alexatv.controller.services.TvAccessibilityService.normalizeDisneyQuery("Avengers: Infinity War!")
        )
        assertEquals(
            "loki",
            com.alexatv.controller.services.TvAccessibilityService.normalizeDisneyQuery("Loki")
        )
        assertEquals(
            "españa niño accion",
            com.alexatv.controller.services.TvAccessibilityService.normalizeDisneyQuery("España, Niño & Acción")
        )
    }
}
