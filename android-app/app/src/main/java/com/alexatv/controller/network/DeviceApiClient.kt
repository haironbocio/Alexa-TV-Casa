package com.alexatv.controller.network

import com.alexatv.controller.model.PermissionDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class RegisterDeviceOutcome {
    data class Success(
        val deviceId: String,
        val deviceName: String,
        val deviceToken: String,
        val registeredAt: String
    ) : RegisterDeviceOutcome()

    data class Failure(val message: String) : RegisterDeviceOutcome()
}

data class HeartbeatOutcome(
    val success: Boolean,
    val wsConnected: Boolean = false,
    val message: String = ""
)

/**
 * Cliente HTTPS para los endpoints REST del dispositivo:
 * - POST /api/register (autenticado con X-Pairing-Key temporal)
 * - POST /api/heartbeat (autenticado con Bearer device_token)
 */
class DeviceApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()
) {

    suspend fun registerDevice(
        baseUrl: String,
        pairingKey: String,
        deviceId: String,
        deviceName: String,
        diagnostics: PermissionDiagnostics,
        appVersion: String
    ): RegisterDeviceOutcome = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val cleanPairing = pairingKey.trim()

        if (!cleanBase.startsWith("https://")) {
            return@withContext RegisterDeviceOutcome.Failure(
                "Configura una URL HTTPS válida del backend antes de registrar."
            )
        }
        if (cleanPairing.isEmpty()) {
            return@withContext RegisterDeviceOutcome.Failure(
                "Introduce la clave de emparejamiento (PAIRING_SECRET) configurada en el backend."
            )
        }

        val payload = JSONObject().apply {
            put("device_id", deviceId.trim())
            put("device_name", deviceName.trim().ifEmpty { "TVR3 Box S" })
            put("android_version", diagnostics.androidRelease)
            put("sdk_int", diagnostics.sdkInt)
            put("local_ip", diagnostics.localIpAddress)
            put("app_version", appVersion)
        }.toString()

        val request = Request.Builder()
            .url("$cleanBase/api/register")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("X-Pairing-Key", cleanPairing)
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val serverDetail = runCatching {
                        JSONObject(rawBody).optString("detail")
                    }.getOrNull().orEmpty()
                    val reason = when (response.code) {
                        401 -> "Clave de emparejamiento rechazada (HTTP 401)."
                        503 -> "PAIRING_SECRET no está configurado en el servidor (HTTP 503)."
                        else -> "Error HTTP ${response.code}: ${serverDetail.ifBlank { response.message }}"
                    }
                    return@withContext RegisterDeviceOutcome.Failure(reason)
                }

                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                    ?: return@withContext RegisterDeviceOutcome.Failure("Respuesta JSON inválida del servidor.")

                val returnedId = json.optString("device_id", "").trim()
                val returnedName = json.optString("device_name", deviceName).trim()
                val returnedToken = json.optString("device_token", "").trim()
                val registeredAt = json.optString("registered_at", "").trim()

                if (returnedId.isEmpty() || returnedToken.isEmpty()) {
                    return@withContext RegisterDeviceOutcome.Failure("El servidor no devolvió un token válido.")
                }

                RegisterDeviceOutcome.Success(
                    deviceId = returnedId,
                    deviceName = returnedName,
                    deviceToken = returnedToken,
                    registeredAt = registeredAt
                )
            }
        } catch (ex: IOException) {
            RegisterDeviceOutcome.Failure("Error de red/TLS al registrar: ${ex.message ?: "sin conexión"}")
        }
    }

    suspend fun sendHeartbeat(
        baseUrl: String,
        deviceToken: String,
        deviceId: String,
        diagnostics: PermissionDiagnostics,
        appVersion: String
    ): HeartbeatOutcome = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("https://") || deviceToken.isBlank()) {
            return@withContext HeartbeatOutcome(success = false, message = "Sin configuración HTTPS o token")
        }

        val perms = JSONObject().apply {
            put("post_notifications", diagnostics.postNotificationsGranted)
            put("draw_overlays", diagnostics.drawOverlaysGranted)
            put("battery_unrestricted", diagnostics.ignoringBatteryOptimizations)
            put("accessibility", diagnostics.accessibilityServiceEnabled)
            put("notification_listener", diagnostics.notificationListenerEnabled)
            put("install_packages", diagnostics.canRequestPackageInstalls)
        }

        val payload = JSONObject().apply {
            put("device_id", deviceId)
            put("local_ip", diagnostics.localIpAddress)
            put("android_version", diagnostics.androidRelease)
            put("sdk_int", diagnostics.sdkInt)
            put("app_version", appVersion)
            put("permissions", perms)
        }.toString()

        val request = Request.Builder()
            .url("$cleanBase/api/heartbeat")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $deviceToken")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext HeartbeatOutcome(
                        success = false,
                        message = "Heartbeat HTTP ${response.code}"
                    )
                }
                val json = runCatching { JSONObject(rawBody) }.getOrNull()
                HeartbeatOutcome(
                    success = true,
                    wsConnected = json?.optBoolean("ws_connected", false) == true,
                    message = "OK"
                )
            }
        } catch (ex: IOException) {
            HeartbeatOutcome(success = false, message = ex.message ?: "Error de red")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
