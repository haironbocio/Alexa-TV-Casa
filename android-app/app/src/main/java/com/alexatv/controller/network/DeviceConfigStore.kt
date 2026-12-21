package com.alexatv.controller.network

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.ConnectionConfig
import com.alexatv.controller.model.UpdateCheckInterval
import com.alexatv.controller.model.UpdateConfig
import java.util.UUID

/**
 * Almacén seguro de configuración local del TV Box.
 * Usa EncryptedSharedPreferences (AES256-GCM vía Android Keystore) y nunca guarda
 * contraseñas ni tokens hardcodeados en el código fuente.
 */
class DeviceConfigStore(context: Context) {

    private val appContext = context.applicationContext
    private var encrypted: Boolean = true

    private val prefs: SharedPreferences = createSecurePreferences()

    private fun createSecurePreferences(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                appContext,
                PREFS_FILE_ENCRYPTED,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (ex: Exception) {
            // Algunos TV Box AOSP económicos presentan fallos en su Keystore de hardware.
            // Evitamos un crash al iniciar y registramos el estado en diagnóstico.
            Log.w(TAG, "EncryptedSharedPreferences no disponible en este firmware: ${ex.message}")
            encrypted = false
            appContext.getSharedPreferences(PREFS_FILE_FALLBACK, Context.MODE_PRIVATE)
        }
    }

    fun loadConfig(): ConnectionConfig {
        val deviceId = getOrCreateDeviceId()
        val defaultName = buildString {
            val model = Build.MODEL?.trim().orEmpty()
            append(if (model.isNotEmpty()) model else "TVR3 Box S")
        }
        return ConnectionConfig(
            serverBaseUrl = prefs.getString(KEY_SERVER_URL, "")?.trim().orEmpty(),
            deviceId = deviceId,
            deviceName = prefs.getString(KEY_DEVICE_NAME, defaultName)?.trim().orEmpty().ifEmpty { defaultName },
            isRegistered = !getDeviceToken().isNullOrBlank(),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_START_BOOT, true),
            usingEncryptedStorage = encrypted
        )
    }

    fun saveConnectionSettings(
        serverBaseUrl: String,
        deviceName: String,
        autoStartOnBoot: Boolean
    ): ConnectionConfig {
        val normalizedUrl = serverBaseUrl.trim().trimEnd('/')
        val cleanName = deviceName.trim().ifEmpty { "TVR3 Box S" }
        prefs.edit()
            .putString(KEY_SERVER_URL, normalizedUrl)
            .putString(KEY_DEVICE_NAME, cleanName)
            .putBoolean(KEY_AUTO_START_BOOT, autoStartOnBoot)
            .apply()
        return loadConfig()
    }

    fun saveRegistration(deviceId: String, deviceToken: String) {
        prefs.edit()
            .putString(KEY_DEVICE_ID, deviceId.trim())
            .putString(KEY_DEVICE_TOKEN, deviceToken.trim())
            .apply()
    }

    fun clearRegistration() {
        prefs.edit()
            .remove(KEY_DEVICE_TOKEN)
            .apply()
    }

    fun getDeviceToken(): String? = prefs.getString(KEY_DEVICE_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "tvbox-${UUID.randomUUID().toString().take(8)}"
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun getManualAppPackage(slot: AppSlot): String? {
        return prefs.getString("$KEY_APP_OVERRIDE_PREFIX${slot.name}", null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun setManualAppPackage(slot: AppSlot, packageName: String?) {
        val editor = prefs.edit()
        if (packageName.isNullOrBlank()) {
            editor.remove("$KEY_APP_OVERRIDE_PREFIX${slot.name}")
        } else {
            editor.putString("$KEY_APP_OVERRIDE_PREFIX${slot.name}", packageName.trim())
        }
        editor.apply()
    }

    fun loadUpdateConfig(): UpdateConfig {
        return UpdateConfig(
            autoCheckEnabled = prefs.getBoolean(KEY_UPDATE_AUTO_ENABLED, true),
            interval = UpdateCheckInterval.fromHours(
                prefs.getLong(KEY_UPDATE_INTERVAL_HOURS, UpdateCheckInterval.HOURS_24.hours)
            ),
            customManifestUrl = prefs.getString(KEY_UPDATE_MANIFEST_URL, "")?.trim().orEmpty(),
            lastCheckedAt = prefs.getString(KEY_UPDATE_LAST_CHECKED, null)
        )
    }

    fun saveUpdateConfig(
        autoCheckEnabled: Boolean,
        interval: UpdateCheckInterval,
        customManifestUrl: String
    ): UpdateConfig {
        prefs.edit()
            .putBoolean(KEY_UPDATE_AUTO_ENABLED, autoCheckEnabled)
            .putLong(KEY_UPDATE_INTERVAL_HOURS, interval.hours)
            .putString(KEY_UPDATE_MANIFEST_URL, customManifestUrl.trim())
            .apply()
        return loadUpdateConfig()
    }

    fun saveLastUpdateCheck(timestamp: String) {
        prefs.edit().putString(KEY_UPDATE_LAST_CHECKED, timestamp).apply()
    }

    fun getRemoteClientKeyBase64(): String? =
        prefs.getString(KEY_REMOTE_CLIENT_KEY, null)?.takeIf { it.isNotBlank() }

    fun getRemoteClientCertBase64(): String? =
        prefs.getString(KEY_REMOTE_CLIENT_CERT, null)?.takeIf { it.isNotBlank() }

    fun saveRemoteClientIdentity(privateKeyBase64: String, certificateBase64: String) {
        prefs.edit()
            .putString(KEY_REMOTE_CLIENT_KEY, privateKeyBase64)
            .putString(KEY_REMOTE_CLIENT_CERT, certificateBase64)
            .apply()
    }

    fun isRemotePaired(): Boolean = prefs.getBoolean(KEY_REMOTE_PAIRED, false)

    fun setRemotePaired(paired: Boolean) {
        prefs.edit().putBoolean(KEY_REMOTE_PAIRED, paired).apply()
    }

    fun clearRemotePairing() {
        prefs.edit()
            .putBoolean(KEY_REMOTE_PAIRED, false)
            .remove(KEY_REMOTE_CLIENT_KEY)
            .remove(KEY_REMOTE_CLIENT_CERT)
            .apply()
    }

    companion object {
        private const val TAG = "DeviceConfigStore"
        private const val PREFS_FILE_ENCRYPTED = "alexa_tv_controller_secure_prefs"
        private const val PREFS_FILE_FALLBACK = "alexa_tv_controller_prefs_fallback"
        private const val KEY_SERVER_URL = "server_base_url"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_DEVICE_TOKEN = "device_token"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_APP_OVERRIDE_PREFIX = "app_override_"
        private const val KEY_UPDATE_AUTO_ENABLED = "update_auto_enabled"
        private const val KEY_UPDATE_INTERVAL_HOURS = "update_interval_hours"
        private const val KEY_UPDATE_MANIFEST_URL = "update_manifest_url"
        private const val KEY_UPDATE_LAST_CHECKED = "update_last_checked"
        private const val KEY_REMOTE_CLIENT_KEY = "remote_v2_client_key_b64"
        private const val KEY_REMOTE_CLIENT_CERT = "remote_v2_client_cert_b64"
        private const val KEY_REMOTE_PAIRED = "remote_v2_paired"
    }
}
