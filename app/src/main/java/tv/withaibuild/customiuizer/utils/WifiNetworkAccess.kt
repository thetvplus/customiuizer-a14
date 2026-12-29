package tv.withaibuild.customiuizer.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager

internal object WifiNetworkAccess {
    fun foregroundPermissions() = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)

    fun canReadCurrent(context: Context) =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // One explicit settings action, without a scan or a second network subscription.
    fun current(context: Context): WifiAutomaticSettings.Identity? {
        if (!canReadCurrent(context) || !context.getSystemService(LocationManager::class.java).isLocationEnabled) return null
        val info = try { context.getSystemService(WifiManager::class.java).connectionInfo } catch (_: SecurityException) { null }
        return WifiAutomaticSettings.identity(info?.ssid, info?.bssid)
    }

    /** system_server must check the module's grants, even when the caller itself is privileged. */
    fun canReadInBackground(context: Context): Boolean {
        fun granted(permission: String) =
            context.packageManager.checkPermission(permission, Helpers.modulePkg) == PackageManager.PERMISSION_GRANTED
        return granted(Manifest.permission.ACCESS_FINE_LOCATION) && granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) &&
            granted(Manifest.permission.NEARBY_WIFI_DEVICES) && granted(Manifest.permission.ACCESS_WIFI_STATE) &&
            context.getSystemService(LocationManager::class.java).isLocationEnabled
    }
}
