package com.alexatv.controller.network

import com.alexatv.controller.model.CommandExecutionResult
import com.alexatv.controller.model.PermissionDiagnostics
import org.json.JSONObject

sealed class ServerWsFrame {
    data class Welcome(val deviceId: String, val serverTime: String) : ServerWsFrame()
    data class Command(
        val commandId: String,
        val command: String,
        val source: String,
        val payload: Map<String, String>
    ) : ServerWsFrame()
    data class Pong(val serverTime: String) : ServerWsFrame()
    data object Ping : ServerWsFrame()
    data class Unknown(val type: String) : ServerWsFrame()
}

/**
 * Codifica y decodifica los mensajes JSON del canal persistente WSS Android <-> FastAPI.
 */
object ProtocolCodec {

    fun buildWebSocketUrl(httpsBaseUrl: String, deviceId: String): String? {
        val cleanBase = httpsBaseUrl.trim().trimEnd('/')
        val cleanId = deviceId.trim()
        if (!cleanBase.startsWith("https://") || cleanId.isEmpty()) {
            return null
        }
        val wssBase = "wss://" + cleanBase.removePrefix("https://")
        return "$wssBase/ws/device/$cleanId"
    }

    fun decodeServerFrame(rawText: String): ServerWsFrame? {
        val json = runCatching { JSONObject(rawText) }.getOrNull() ?: return null
        val type = json.optString("type", "").trim().lowercase()
        return when (type) {
            "welcome" -> ServerWsFrame.Welcome(
                deviceId = json.optString("device_id", ""),
                serverTime = json.optString("server_time", "")
            )
            "command" -> {
                val commandId = json.optString("command_id", "").trim()
                val command = json.optString("command", "").trim()
                if (commandId.isEmpty() || command.isEmpty()) return null
                val source = json.optString("source", "Backend").trim().ifEmpty { "Backend" }
                val payloadObj = json.optJSONObject("payload")
                val payloadMap = mutableMapOf<String, String>()
                if (payloadObj != null) {
                    val keys = payloadObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        payloadMap[k] = payloadObj.optString(k, "")
                    }
                }
                ServerWsFrame.Command(
                    commandId = commandId,
                    command = command,
                    source = source,
                    payload = payloadMap
                )
            }
            "pong" -> ServerWsFrame.Pong(serverTime = json.optString("server_time", ""))
            "ping" -> ServerWsFrame.Ping
            else -> ServerWsFrame.Unknown(type)
        }
    }

    fun encodeAck(commandId: String, result: CommandExecutionResult): String {
        return JSONObject().apply {
            put("type", "ack")
            put("command_id", commandId)
            put("command", result.command)
            put("status", result.status.name)
            put("success", result.success)
            put("message", result.message)
            put("detail", result.detail)
        }.toString()
    }

    fun encodePing(): String = JSONObject().apply {
        put("type", "ping")
    }.toString()

    fun encodePong(): String = JSONObject().apply {
        put("type", "pong")
    }.toString()

    fun encodeHeartbeat(
        diagnostics: PermissionDiagnostics,
        appVersion: String
    ): String {
        val perms = JSONObject().apply {
            put("post_notifications", diagnostics.postNotificationsGranted)
            put("draw_overlays", diagnostics.drawOverlaysGranted)
            put("battery_unrestricted", diagnostics.ignoringBatteryOptimizations)
            put("accessibility", diagnostics.accessibilityServiceEnabled)
            put("notification_listener", diagnostics.notificationListenerEnabled)
            put("install_packages", diagnostics.canRequestPackageInstalls)
        }
        return JSONObject().apply {
            put("type", "heartbeat")
            put("local_ip", diagnostics.localIpAddress)
            put("android_version", diagnostics.androidRelease)
            put("sdk_int", diagnostics.sdkInt)
            put("app_version", appVersion)
            put("permissions", perms)
        }.toString()
    }
}
