package com.alexatv.controller.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ConnectionTestResult(
    val success: Boolean,
    val statusText: String,
    val alexaStatusText: String,
    val alexaConfigured: Boolean?,
    val latencyMs: Long?
)

/**
 * Ejecuta pruebas reales HTTPS contra el endpoint GET /api/status del backend.
 * No simula resultados exitosos cuando el servidor no responde o la URL es inválida.
 */
class ConnectionTester(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()
) {

    suspend fun testServerStatus(
        baseUrl: String,
        bearerToken: String?
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (cleanUrl.isBlank()) {
            return@withContext ConnectionTestResult(
                success = false,
                statusText = "Configura primero la URL HTTPS del backend",
                alexaStatusText = "Sin verificar",
                alexaConfigured = null,
                latencyMs = null
            )
        }

        if (!cleanUrl.startsWith("https://")) {
            return@withContext ConnectionTestResult(
                success = false,
                statusText = "La URL del backend debe usar HTTPS seguro (https://...)",
                alexaStatusText = "Sin verificar",
                alexaConfigured = null,
                latencyMs = null
            )
        }

        val targetUrl = "$cleanUrl/api/status"
        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .get()
            .header("Accept", "application/json")

        if (!bearerToken.isNullOrBlank()) {
            requestBuilder.header("Authorization", "Bearer $bearerToken")
        }

        val startNanos = System.nanoTime()
        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
                val body = response.body?.string().orEmpty()

                if (!response.isSuccessful) {
                    val authHint = if (response.code == 401 || response.code == 403) {
                        "HTTP ${response.code}: servidor accesible, requiere autenticación/registro"
                    } else {
                        "HTTP ${response.code}: ${response.message.ifBlank { "Error del servidor" }}"
                    }
                    return@withContext ConnectionTestResult(
                        success = false,
                        statusText = authHint,
                        alexaStatusText = "Requiere autenticación",
                        alexaConfigured = null,
                        latencyMs = elapsedMs
                    )
                }

                val parsed = runCatching { JSONObject(body) }.getOrNull()
                val serverState = parsed?.optString("status")?.takeIf { it.isNotBlank() } ?: "online"
                val alexaReady = parsed?.let {
                    if (it.has("alexa_configured")) it.optBoolean("alexa_configured") else null
                }
                val alexaText = when (alexaReady) {
                    true -> "Skill configurada en backend"
                    false -> "Skill pendiente de configurar en backend"
                    null -> "Backend respondió ($serverState)"
                }

                ConnectionTestResult(
                    success = true,
                    statusText = "Servidor activo ($serverState)",
                    alexaStatusText = alexaText,
                    alexaConfigured = alexaReady,
                    latencyMs = elapsedMs
                )
            }
        } catch (ex: IOException) {
            ConnectionTestResult(
                success = false,
                statusText = "No se pudo conectar: ${ex.message ?: "error de red/TLS"}",
                alexaStatusText = "Sin conexión con backend",
                alexaConfigured = null,
                latencyMs = null
            )
        } catch (ex: IllegalArgumentException) {
            ConnectionTestResult(
                success = false,
                statusText = "URL inválida: ${ex.message}",
                alexaStatusText = "Sin verificar",
                alexaConfigured = null,
                latencyMs = null
            )
        }
    }
}
