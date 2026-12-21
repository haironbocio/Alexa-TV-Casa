package com.alexatv.controller.controllers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.alexatv.controller.model.PermissionDiagnostics
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Inspecciona el estado real del dispositivo y los permisos de Android 13 sin suposiciones.
 */
class DeviceDiagnosticsProvider(context: Context) {

    private val appContext = context.applicationContext

    fun collect(): PermissionDiagnostics {
        val postNotifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val drawOverlays = Settings.canDrawOverlays(appContext)

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(appContext.packageName) == true

        val accessibilityEnabled = isSecureServiceEnabled(
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )

        val notificationListenerEnabled = isSecureServiceEnabled(
            "enabled_notification_listeners"
        )

        val canRequestInstalls = runCatching {
            appContext.packageManager.canRequestPackageInstalls()
        }.getOrDefault(false)

        val modelLabel = listOfNotNull(
            Build.MANUFACTURER?.trim()?.takeIf { it.isNotEmpty() },
            Build.MODEL?.trim()?.takeIf { it.isNotEmpty() }
        ).joinToString(" ").ifBlank { "Dispositivo Android" }

        return PermissionDiagnostics(
            postNotificationsGranted = postNotifications,
            drawOverlaysGranted = drawOverlays,
            ignoringBatteryOptimizations = ignoringBattery,
            accessibilityServiceEnabled = accessibilityEnabled,
            notificationListenerEnabled = notificationListenerEnabled,
            canRequestPackageInstalls = canRequestInstalls,
            androidRelease = Build.VERSION.RELEASE ?: "Desconocida",
            sdkInt = Build.VERSION.SDK_INT,
            deviceModel = modelLabel,
            localIpAddress = getLocalIpv4Address()
        )
    }

    fun getLocalIpv4Address(): String {
        // 1. Vía ConnectivityManager (preferida en Android 10–13)
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null
        val activeIp = linkProps?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
        if (!activeIp.isNullOrBlank()) {
            return activeIp
        }

        // 2. Fallback por NetworkInterface (útil en algunos TV Box con Ethernet/Wi-Fi custom)
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "Sin red"
            for (networkInterface in interfaces.toList()) {
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (addr in networkInterface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank()) return ip
                    }
                }
            }
            "Sin red"
        }.getOrDefault("Sin red")
    }

    private fun isSecureServiceEnabled(settingKey: String): Boolean {
        val enabledServices = runCatching {
            Settings.Secure.getString(appContext.contentResolver, settingKey)
        }.getOrNull().orEmpty()

        if (enabledServices.isBlank()) return false
        return enabledServices
            .split(':')
            .any { entry -> entry.startsWith("${appContext.packageName}/") }
    }
}
