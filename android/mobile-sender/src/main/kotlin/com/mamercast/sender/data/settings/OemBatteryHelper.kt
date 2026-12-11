package com.mamercast.sender.data.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

data class OemPowerGuidance(
    val brandLabel: String,
    val tip: String,
    val needsExtraOemStep: Boolean,
)

/**
 * Reusable OEM-aware helper for Android background-kill protection across major phone brands.
 */
object OemBatteryHelper {

    fun getGuidance(): OemPowerGuidance {
        val m = Build.MANUFACTURER.orEmpty().lowercase()
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemPowerGuidance(
                brandLabel = "Xiaomi / MIUI",
                tip = "Enable Autostart, set Battery Saver to No restrictions, and lock Mamer Cast in Recent Apps (or Game Turbo exceptions).",
                needsExtraOemStep = true,
            )
            m.contains("samsung") -> OemPowerGuidance(
                brandLabel = "Samsung One UI",
                tip = "Set Battery to Unrestricted and make sure Mamer Cast is not in Sleeping or Deep Sleeping apps.",
                needsExtraOemStep = true,
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemPowerGuidance(
                brandLabel = "OPPO / Realme / OnePlus",
                tip = "Enable Allow background activity and Auto-launch in App Info so casting stays alive during games.",
                needsExtraOemStep = true,
            )
            m.contains("vivo") || m.contains("iqoo") -> OemPowerGuidance(
                brandLabel = "Vivo / iQOO",
                tip = "Enable High background power consumption and Autostart in App Info.",
                needsExtraOemStep = true,
            )
            else -> OemPowerGuidance(
                brandLabel = Build.MANUFACTURER.orEmpty().ifBlank { "Android" },
                tip = "Standard Android respects Mamer Cast's foreground service once battery optimization is unrestricted.",
                needsExtraOemStep = false,
            )
        }
    }

    fun openOemBackgroundSettings(context: Context) {
        val m = Build.MANUFACTURER.orEmpty().lowercase()
        val candidates = when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            )
            m.contains("oppo") || m.contains("realme") -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            )
            m.contains("oneplus") -> listOf(
                ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            )
            m.contains("vivo") || m.contains("iqoo") -> listOf(
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            )
            else -> emptyList()
        }

        val pm = context.packageManager
        for (component in candidates) {
            val intent = Intent().apply {
                this.component = component
                putExtra("package_name", context.packageName)
                putExtra("package_label", "Mamer Cast")
            }
            if (intent.resolveActivity(pm) != null) {
                val launched = runCatching { context.startActivity(intent) }.isSuccess
                if (launched) return
            }
        }

        // Universal safe fallback: Android App Info screen
        val appInfoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        runCatching { context.startActivity(appInfoIntent) }
    }
}
