package com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject

object OemOptimizationHelper {

    data class OemProfile(
        val key: String,
        val label: String,
        val tip: String,
        val hasDedicatedAutoStart: Boolean
    )

    fun detectOemProfile(): OemProfile {
        val m = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") || brand.contains("redmi") || brand.contains("poco") -> OemProfile(
                key = "xiaomi",
                label = "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
                tip = "Enable Autostart, set Battery Saver to 'No restrictions', and lock the app in Recents.",
                hasDedicatedAutoStart = true
            )
            m.contains("samsung") -> OemProfile(
                key = "samsung",
                label = "Samsung (One UI)",
                tip = "Set App Battery to 'Unrestricted' and ensure this app is removed from Sleeping / Deep Sleeping apps.",
                hasDedicatedAutoStart = true
            )
            m.contains("oppo") || m.contains("realme") || brand.contains("realme") -> OemProfile(
                key = "oppo",
                label = "OPPO / Realme (ColorOS)",
                tip = "Allow Auto-launch, allow Background activity, and disable battery optimization.",
                hasDedicatedAutoStart = true
            )
            m.contains("oneplus") -> OemProfile(
                key = "oneplus",
                label = "OnePlus (OxygenOS)",
                tip = "Allow Auto-launch / Background activity and set Battery Optimization to 'Don\'t optimize'.",
                hasDedicatedAutoStart = true
            )
            m.contains("vivo") || m.contains("iqoo") || brand.contains("iqoo") -> OemProfile(
                key = "vivo",
                label = "Vivo / iQOO (Funtouch OS / OriginOS)",
                tip = "Enable Autostart and allow 'High background power consumption' in Battery settings.",
                hasDedicatedAutoStart = true
            )
            else -> OemProfile(
                key = "standard",
                label = "${Build.MANUFACTURER} Android",
                tip = "Set Battery Usage to 'Unrestricted' and Location access to 'Allow all the time'.",
                hasDedicatedAutoStart = false
            )
        }
    }

    fun isGpsProviderEnabled(context: Context): Boolean {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }
    }

    fun isNetworkConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    fun openOemBackgroundSettings(context: Context): Boolean {
        val pkg = context.packageName
        val appLabel = BuildConfig.BUSINESS_NAME
        val candidates = mutableListOf<Intent>()
        val oem = detectOemProfile().key

        if (oem == "xiaomi") {
            candidates.add(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")))
            candidates.add(Intent().apply {
                component = ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                putExtra("package_name", pkg)
                putExtra("package_label", appLabel)
            })
        } else if (oem == "oppo" || oem == "oneplus") {
            candidates.add(Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")))
        } else if (oem == "vivo") {
            candidates.add(Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")))
        } else if (oem == "samsung") {
            candidates.add(Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")))
            candidates.add(Intent().setComponent(ComponentName("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity")))
        }

        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (context.packageManager.resolveActivity(intent, 0) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Exception) {}
        }

        return openAppDetailsSettings(context)
    }

    fun openAppDetailsSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openLocationSourceSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun appendDeviceInfo(target: JSONObject) {
        val profile = detectOemProfile()
        target.put("deviceManufacturer", Build.MANUFACTURER)
        target.put("deviceModel", Build.MODEL)
        target.put("androidVersion", Build.VERSION.RELEASE)
        target.put("sdkInt", Build.VERSION.SDK_INT)
        target.put("oemKey", profile.key)
        target.put("oemLabel", profile.label)
        target.put("oemTip", profile.tip)
    }
}
