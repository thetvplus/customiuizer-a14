package tv.withaibuild.customiuizer.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Bundle

internal object WifiNetworkAccess {
    const val CURRENT = "tv.withaibuild.customiuizer.r14.action.CURRENT_WIFI"

    fun foregroundPermissions() = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)

    fun missingCurrentPermission(context: Context): String? = when {
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED ->
            Manifest.permission.ACCESS_FINE_LOCATION
        context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED ->
            Manifest.permission.NEARBY_WIFI_DEVICES
        else -> null
    }

    fun canReadCurrent(context: Context) = missingCurrentPermission(context) == null

    fun current(context: Context): WifiInfo? {
        if (!canReadCurrent(context)) return null
        return connectedInfo(context.getSystemService(WifiManager::class.java))
    }

    // A14 populates both identifiers during association and preserves the state even in redacted copies.
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // One snapshot, without a scan or a second network subscription.
    fun connectedInfo(manager: WifiManager): WifiInfo? = try {
        manager.connectionInfo?.takeIf { it.supplicantState == SupplicantState.COMPLETED }
    } catch (_: SecurityException) {
        null
    }

    /** system_server must check the module's grants, even when the caller itself is privileged. */
    fun canReadInBackground(context: Context) = moduleHasAccess(context, background = true)

    private fun moduleHasAccess(context: Context, background: Boolean): Boolean {
        fun granted(permission: String) =
            context.packageManager.checkPermission(permission, Helpers.modulePkg) == PackageManager.PERMISSION_GRANTED
        return granted(Manifest.permission.ACCESS_FINE_LOCATION) && granted(Manifest.permission.NEARBY_WIFI_DEVICES) &&
            granted(Manifest.permission.ACCESS_WIFI_STATE) && (!background || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }

    /** One foreground request from the signed settings UI. Never return the full WifiInfo or scan results. */
    fun connectedForSettings(context: Context): Bundle? {
        if (!moduleHasAccess(context, background = false)) return null
        val info = current(context) ?: return null
        val name = info.ssid
        if (name == null || name == WifiManager.UNKNOWN_SSID) return null
        return Bundle().apply {
            putString("ssid", name)
            putString("bssid", WifiAutomaticSettings.normalizedBssid(info.bssid))
        }
    }
}
