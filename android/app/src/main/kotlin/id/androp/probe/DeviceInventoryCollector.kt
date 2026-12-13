package id.androp.probe

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.net.NetworkInterface

/**
 * Collects a snapshot of the attached Android device.
 *
 * The returned keys match the Dart `DeviceInventory` field names exactly.
 */
object DeviceInventoryCollector {

    fun snapshot(context: Context): Map<String, Any> {
        val packageManager = context.packageManager
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()
                ?.toList()
                ?.map { it.name }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        return mapOf(
            "model" to (Build.MODEL ?: ""),
            "manufacturer" to (Build.MANUFACTURER ?: ""),
            "androidVersion" to (Build.VERSION.RELEASE ?: ""),
            "sdkInt" to Build.VERSION.SDK_INT,
            // Wi-Fi Aware system feature exists from API 26 (this app's minSdk is 29).
            "wifiAwareSupported" to packageManager.hasSystemFeature(
                PackageManager.FEATURE_WIFI_AWARE,
            ),
            "wifiP2pSupported" to packageManager.hasSystemFeature(
                PackageManager.FEATURE_WIFI_DIRECT,
            ),
            // Local-only hotspot API (ConnectivityManager.startLocalOnlyHotspot)
            // exists from API 26; there is no system-feature flag for it.
            "localOnlyHotspotSupported" to (Build.VERSION.SDK_INT >= 26),
            "interfaces" to interfaces,
        )
    }
}
