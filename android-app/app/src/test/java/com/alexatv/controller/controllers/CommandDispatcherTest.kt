package com.alexatv.controller.controllers

import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.CommandStatus
import com.alexatv.controller.model.IncomingCommandRequest
import com.alexatv.controller.model.TvCommand
import com.alexatv.controller.services.ControllerStateStore
import com.alexatv.controller.services.DpadAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandDispatcherTest {

    private class RecordingHandlers : TvCommandHandlers {
        val calls = mutableListOf<String>()
        var failYoutubeAsNotInstalled = false
        var failNavigationMissingPermission = false

        override fun launchApp(slot: AppSlot, fromBackground: Boolean): CommandExecutionResult {
            calls += "launchApp:${slot.name}:bg=$fromBackground"
            if (failYoutubeAsNotInstalled && slot == AppSlot.YOUTUBE) {
                return CommandExecutionResult(
                    command = slot.command.name,
                    status = CommandStatus.APP_NOT_INSTALLED,
                    message = "YouTube no instalado"
                )
            }
            return ok(slot.command.name)
        }

        override fun launchAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult {
            calls += "launchAppByName:$appName:bg=$fromBackground"
            return ok("OPEN_APP")
        }

        override fun closeCurrentApp(fromBackground: Boolean): CommandExecutionResult {
            calls += "closeCurrentApp:bg=$fromBackground"
            return ok("CLOSE_CURRENT_APP")
        }

        override fun closeAppByName(appName: String, fromBackground: Boolean): CommandExecutionResult {
            calls += "closeAppByName:$appName:bg=$fromBackground"
            return ok("CLOSE_APP")
        }

        override fun closeAllApps(fromBackground: Boolean): CommandExecutionResult {
            calls += "closeAllApps:bg=$fromBackground"
            return ok("CLOSE_ALL_APPS")
        }

        override fun goHome(fromBackground: Boolean): CommandExecutionResult {
            calls += "goHome:bg=$fromBackground"
            return ok("GO_HOME")
        }

        override fun goBack(): CommandExecutionResult {
            calls += "goBack"
            return ok("GO_BACK")
        }

        override fun openSettings(fromBackground: Boolean): CommandExecutionResult {
            calls += "openSettings:bg=$fromBackground"
            return ok("OPEN_SETTINGS")
        }

        override fun volumeUp(): CommandExecutionResult {
            calls += "volumeUp"
            return ok("VOLUME_UP")
        }

        override fun volumeDown(): CommandExecutionResult {
            calls += "volumeDown"
            return ok("VOLUME_DOWN")
        }

        override fun mute(): CommandExecutionResult {
            calls += "mute"
            return ok("MUTE")
        }

        override fun playPause(): CommandExecutionResult {
            calls += "playPause"
            return ok("PLAY_PAUSE")
        }

        override fun navigate(action: DpadAction): CommandExecutionResult {
            calls += "navigate:${action.name}"
            if (failNavigationMissingPermission) {
                return CommandExecutionResult(
                    command = action.name,
                    status = CommandStatus.PERMISSION_MISSING,
                    message = "Accesibilidad desactivada"
                )
            }
            return ok(action.name)
        }

        override fun powerOff(): CommandExecutionResult {
            calls += "powerOff"
            return ok("POWER_OFF")
        }

        private fun ok(cmd: String) = CommandExecutionResult(
            command = cmd,
            status = CommandStatus.OK,
            message = "OK"
        )
    }

    @Test
    fun dispatchesAll18OfficialCommandsAndLogsEachExecution() {
        val handlers = RecordingHandlers()
        val stateStore = ControllerStateStore()
        val dispatcher = CommandDispatcher(handlers, stateStore)

        assertEquals(22, TvCommand.entries.size)

        TvCommand.entries.forEachIndexed { index, cmd ->
            val result = dispatcher.dispatch(
                request = IncomingCommandRequest(
                    commandId = "cmd-$index",
                    command = cmd.name,
                    source = "UnitTest",
                    payload = if (cmd == TvCommand.OPEN_APP || cmd == TvCommand.CLOSE_APP) {
                        mapOf("app_name" to "kodi")
                    } else {
                        emptyMap()
                    }
                ),
                fromBackground = true
            )
            assertTrue("Command ${cmd.name} should succeed", result.success)
            assertEquals(CommandStatus.OK, result.status)
        }

        assertEquals(22, handlers.calls.size)
        assertEquals(22, stateStore.commandLogs.value.size)
    }

    @Test
    fun rejectsUnknownCommandWithInvalidCommandStatus() {
        val handlers = RecordingHandlers()
        val stateStore = ControllerStateStore()
        val dispatcher = CommandDispatcher(handlers, stateStore)

        val result = dispatcher.dispatch(
            IncomingCommandRequest(commandId = "bad-1", command = "REBOOT_ROOT_SHELL", source = "Test")
        )

        assertFalse(result.success)
        assertEquals(CommandStatus.INVALID_COMMAND, result.status)
        assertTrue(handlers.calls.isEmpty())
        assertEquals(1, stateStore.commandLogs.value.size)
        assertFalse(stateStore.commandLogs.value.first().success)
    }

    @Test
    fun propagatesRealFailureStatusesWithoutFakingSuccess() {
        val handlers = RecordingHandlers().apply {
            failYoutubeAsNotInstalled = true
            failNavigationMissingPermission = true
        }
        val stateStore = ControllerStateStore()
        val dispatcher = CommandDispatcher(handlers, stateStore)

        val yt = dispatcher.dispatch(IncomingCommandRequest("1", "OPEN_YOUTUBE"))
        assertEquals(CommandStatus.APP_NOT_INSTALLED, yt.status)
        assertFalse(yt.success)

        val nav = dispatcher.dispatch(IncomingCommandRequest("2", "NAVIGATE_UP"))
        assertEquals(CommandStatus.PERMISSION_MISSING, nav.status)
        assertFalse(nav.success)
    }
}
