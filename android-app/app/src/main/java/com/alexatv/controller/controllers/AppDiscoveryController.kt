package com.alexatv.controller.controllers

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.alexatv.controller.model.AppSlot
import com.alexatv.controller.model.AppSlotMapping
import com.alexatv.controller.model.InstalledAppInfo
import com.alexatv.controller.network.DeviceConfigStore

/**
 * Descubre aplicaciones instaladas en el TV Box combinando CATEGORY_LEANBACK_LAUNCHER (Android TV)
 * y CATEGORY_LAUNCHER (AOSP estándar) sin asumir un único package name fijo.
 */
class AppDiscoveryController(
    context: Context,
    private val configStore: DeviceConfigStore
) {
    private val pm: PackageManager = context.applicationContext.packageManager
    private val selfPackage: String = context.packageName

    fun getInstalledLaunchableApps(): List<InstalledAppInfo> {
        val byPackage = linkedMapOf<String, InstalledAppInfo>()

        queryCategory(Intent.CATEGORY_LEANBACK_LAUNCHER, isLeanback = true, target = byPackage)
        queryCategory(Intent.CATEGORY_LAUNCHER, isLeanback = false, target = byPackage)

        return byPackage.values
            .filter { it.packageName != selfPackage }
            .sortedBy { it.label.lowercase() }
    }

    fun resolveAllSlotMappings(installedApps: List<InstalledAppInfo> = getInstalledLaunchableApps()): List<AppSlotMapping> {
        val installedByPackage = installedApps.associateBy { it.packageName }

        return AppSlot.entries.map { slot ->
            val manualPkg = configStore.getManualAppPackage(slot)
            if (manualPkg != null) {
                val installed = isPackageLaunchable(manualPkg)
                val label = installedByPackage[manualPkg]?.label ?: resolveAppLabel(manualPkg)
                AppSlotMapping(
                    slot = slot,
                    resolvedPackage = manualPkg,
                    resolvedAppLabel = label,
                    isManualOverride = true,
                    isInstalled = installed
                )
            } else {
                val detectedPkg = slot.defaultCandidatePackages.firstOrNull { isPackageLaunchable(it) }
                val label = detectedPkg?.let { installedByPackage[it]?.label ?: resolveAppLabel(it) }
                AppSlotMapping(
                    slot = slot,
                    resolvedPackage = detectedPkg,
                    resolvedAppLabel = label,
                    isManualOverride = false,
                    isInstalled = detectedPkg != null
                )
            }
        }
    }

    fun resolveLaunchIntent(packageName: String): Intent? {
        val leanbackIntent = pm.getLeanbackLaunchIntentForPackage(packageName)
        if (leanbackIntent != null) return leanbackIntent
        return pm.getLaunchIntentForPackage(packageName)
    }

    fun isPackageLaunchable(packageName: String): Boolean {
        return resolveLaunchIntent(packageName) != null
    }

    private fun resolveAppLabel(packageName: String): String? {
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        }.getOrNull()
    }

    private fun queryCategory(
        category: String,
        isLeanback: Boolean,
        target: MutableMap<String, InstalledAppInfo>
    ) {
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(category) }
        val resolvedList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        for (resolveInfo in resolvedList) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (target.containsKey(pkg)) continue
            val label = resolveInfo.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            target[pkg] = InstalledAppInfo(
                label = label,
                packageName = pkg,
                isLeanback = isLeanback
            )
        }
    }
}
