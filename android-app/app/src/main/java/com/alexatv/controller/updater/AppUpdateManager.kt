package com.alexatv.controller.updater

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.alexatv.controller.BuildConfig
import com.alexatv.controller.model.CommandLogEntry
import com.alexatv.controller.model.ReleaseUpdateInfo
import com.alexatv.controller.model.UpdatePhase
import com.alexatv.controller.model.UpdateUiState
import com.alexatv.controller.network.DeviceConfigStore
import com.alexatv.controller.services.ControllerStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gestiona la comprobación periódica, descarga segura HTTPS, verificación SHA-256
 * y lanzamiento del instalador oficial de Android 13 (con confirmación del usuario).
 */
class AppUpdateManager(
    context: Context,
    private val configStore: DeviceConfigStore,
    private val stateStore: ControllerStateStore,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val appContext = context.applicationContext

    fun resolveManifestUrl(): String? {
        val updateConfig = configStore.loadUpdateConfig()
        val custom = updateConfig.customManifestUrl.trim()
        if (custom.isNotEmpty()) return custom

        return DEFAULT_GITHUB_MANIFEST_URL
    }

    suspend fun checkForUpdates(source: String = "Actualizador"): UpdateUiState = withContext(Dispatchers.IO) {
        val currentVersionCode = BuildConfig.VERSION_CODE
        val currentVersionName = BuildConfig.VERSION_NAME
        val manifestUrl = resolveManifestUrl()

        if (manifestUrl.isNullOrBlank()) {
            val state = UpdateUiState(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                phase = UpdatePhase.ERROR,
                statusMessage = "Configura la URL HTTPS del backend o una URL de manifiesto para buscar actualizaciones.",
                lastCheckedAt = configStore.loadUpdateConfig().lastCheckedAt
            )
            stateStore.updateAppUpdateState(state)
            return@withContext state
        }

        if (!manifestUrl.startsWith("https://")) {
            val state = UpdateUiState(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                phase = UpdatePhase.ERROR,
                statusMessage = "Por seguridad, la URL de actualizaciones debe usar HTTPS.",
                lastCheckedAt = configStore.loadUpdateConfig().lastCheckedAt
            )
            stateStore.updateAppUpdateState(state)
            return@withContext state
        }

        stateStore.updateAppUpdateState(
            stateStore.updateState.value.copy(
                phase = UpdatePhase.CHECKING,
                statusMessage = "Buscando actualizaciones en $manifestUrl..."
            )
        )

        val requestBuilder = Request.Builder()
            .url(manifestUrl)
            .get()
            .header("Accept", "application/json")
            .header("X-App-Version-Code", currentVersionCode.toString())
            .header("X-App-Version-Name", currentVersionName)

        configStore.getDeviceToken()?.let { token ->
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val nowStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())

        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errorState = UpdateUiState(
                        currentVersionCode = currentVersionCode,
                        currentVersionName = currentVersionName,
                        phase = UpdatePhase.ERROR,
                        statusMessage = "El servidor respondió HTTP ${response.code} al comprobar actualizaciones.",
                        lastCheckedAt = nowStr
                    )
                    configStore.saveLastUpdateCheck(nowStr)
                    stateStore.updateAppUpdateState(errorState)
                    return@withContext errorState
                }

                configStore.saveLastUpdateCheck(nowStr)

                when (val parsed = UpdateManifestParser.parse(body)) {
                    is ManifestParseResult.Invalid -> {
                        val invalidState = UpdateUiState(
                            currentVersionCode = currentVersionCode,
                            currentVersionName = currentVersionName,
                            phase = UpdatePhase.ERROR,
                            statusMessage = parsed.reason,
                            lastCheckedAt = nowStr
                        )
                        stateStore.updateAppUpdateState(invalidState)
                        invalidState
                    }
                    is ManifestParseResult.Valid -> {
                        val release = parsed.release
                        val hasNewer = UpdateManifestParser.isNewerVersion(
                            remoteVersionCode = release.versionCode,
                            currentVersionCode = currentVersionCode
                        )
                        val nextState = if (hasNewer) {
                            stateStore.appendLog(
                                CommandLogEntry(
                                    command = "UPDATE_AVAILABLE",
                                    source = source,
                                    success = true,
                                    detail = "Nueva versión disponible: v${release.versionName} (código ${release.versionCode})."
                                )
                            )
                            UpdateUiState(
                                currentVersionCode = currentVersionCode,
                                currentVersionName = currentVersionName,
                                phase = UpdatePhase.UPDATE_AVAILABLE,
                                statusMessage = "Nueva versión v${release.versionName} disponible.",
                                availableRelease = release,
                                lastCheckedAt = nowStr
                            )
                        } else {
                            UpdateUiState(
                                currentVersionCode = currentVersionCode,
                                currentVersionName = currentVersionName,
                                phase = UpdatePhase.UP_TO_DATE,
                                statusMessage = "Tu TV Box ya tiene la última versión (v$currentVersionName).",
                                availableRelease = null,
                                lastCheckedAt = nowStr
                            )
                        }
                        stateStore.updateAppUpdateState(nextState)
                        nextState
                    }
                }
            }
        } catch (ex: IOException) {
            val failState = UpdateUiState(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                phase = UpdatePhase.ERROR,
                statusMessage = "No se pudo consultar actualizaciones: ${ex.message ?: "error de red/TLS"}",
                lastCheckedAt = nowStr
            )
            stateStore.updateAppUpdateState(failState)
            failState
        }
    }

    suspend fun downloadAndVerifyUpdate(release: ReleaseUpdateInfo): UpdateUiState = withContext(Dispatchers.IO) {
        val currentVersionCode = BuildConfig.VERSION_CODE
        val currentVersionName = BuildConfig.VERSION_NAME

        if (!release.apkUrl.startsWith("https://")) {
            val err = stateStore.updateState.value.copy(
                phase = UpdatePhase.ERROR,
                statusMessage = "Descarga bloqueada: la URL del APK debe ser HTTPS."
            )
            stateStore.updateAppUpdateState(err)
            return@withContext err
        }

        val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
        val tempFile = File(updatesDir, "alexa-tv-${release.versionCode}.apk.part")
        val finalFile = File(updatesDir, "alexa-tv-${release.versionCode}.apk")
        if (tempFile.exists()) tempFile.delete()

        stateStore.updateAppUpdateState(
            stateStore.updateState.value.copy(
                phase = UpdatePhase.DOWNLOADING,
                statusMessage = "Descargando v${release.versionName}...",
                downloadProgress = 0f,
                availableRelease = release
            )
        )

        val requestBuilder = Request.Builder().url(release.apkUrl).get()
        configStore.getDeviceToken()?.let { token ->
            requestBuilder.header("Authorization", "Bearer $token")
        }

        try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = stateStore.updateState.value.copy(
                        phase = UpdatePhase.ERROR,
                        statusMessage = "Error descargando APK (HTTP ${response.code})."
                    )
                    stateStore.updateAppUpdateState(err)
                    return@withContext err
                }

                val body = response.body ?: throw IOException("Cuerpo de descarga vacío")
                val totalBytes = body.contentLength()
                val digest = MessageDigest.getInstance("SHA-256")

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var copied = 0L
                        var read: Int
                        var lastReported = -1

                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            copied += read

                            if (totalBytes > 0) {
                                val pct = ((copied * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastReported && (pct % 5 == 0 || pct == 100)) {
                                    lastReported = pct
                                    stateStore.updateAppUpdateState(
                                        stateStore.updateState.value.copy(
                                            phase = UpdatePhase.DOWNLOADING,
                                            statusMessage = "Descargando v${release.versionName} ($pct%)...",
                                            downloadProgress = pct / 100f
                                        )
                                    )
                                }
                            }
                        }
                        output.flush()
                    }
                }

                stateStore.updateAppUpdateState(
                    stateStore.updateState.value.copy(
                        phase = UpdatePhase.VERIFYING,
                        statusMessage = "Verificando integridad SHA-256 del APK...",
                        downloadProgress = 1f
                    )
                )

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (release.sha256.isNotEmpty() && !actualSha256.equals(release.sha256, ignoreCase = true)) {
                    tempFile.delete()
                    val err = stateStore.updateState.value.copy(
                        phase = UpdatePhase.ERROR,
                        statusMessage = "Verificación SHA-256 fallida: el archivo descargado fue descartado por seguridad.",
                        downloadedApkPath = null
                    )
                    stateStore.updateAppUpdateState(err)
                    stateStore.appendLog(
                        CommandLogEntry(
                            command = "UPDATE_VERIFY_FAILED",
                            source = "Actualizador",
                            success = false,
                            detail = "SHA-256 no coincide para v${release.versionName}."
                        )
                    )
                    return@withContext err
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }

                val ready = UpdateUiState(
                    currentVersionCode = currentVersionCode,
                    currentVersionName = currentVersionName,
                    phase = UpdatePhase.READY_TO_INSTALL,
                    statusMessage = "v${release.versionName} descargada y verificada. Lista para instalar.",
                    availableRelease = release,
                    downloadProgress = 1f,
                    downloadedApkPath = finalFile.absolutePath,
                    lastCheckedAt = configStore.loadUpdateConfig().lastCheckedAt
                )
                stateStore.updateAppUpdateState(ready)
                stateStore.appendLog(
                    CommandLogEntry(
                        command = "UPDATE_DOWNLOADED",
                        source = "Actualizador",
                        success = true,
                        detail = "APK v${release.versionName} verificada (SHA-256: ${actualSha256.take(12)}...)."
                    )
                )
                ready
            }
        } catch (ex: Exception) {
            tempFile.delete()
            val err = stateStore.updateState.value.copy(
                phase = UpdatePhase.ERROR,
                statusMessage = "Error al descargar la actualización: ${ex.message ?: "fallo de I/O"}",
                downloadedApkPath = null
            )
            stateStore.updateAppUpdateState(err)
            err
        }
    }

    fun buildInstallIntent(apkPath: String): Intent? {
        val file = File(apkPath)
        if (!file.exists()) return null

        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        const val DEFAULT_GITHUB_MANIFEST_URL =
            "https://raw.githubusercontent.com/haironbocio/Alexa-TV-Casa/main/updates/latest.json"
    }
}
