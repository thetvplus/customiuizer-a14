package tv.withaibuild.customiuizer.mods.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Handler
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ReceiverRegistry
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.NetworkDecision
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.Exclusions
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

/** One passive, handler-owned request for the best Internet route below the VPN. */
internal class VpnNetworkMonitor(private val context: Context, private val handler: Handler, private val changed: () -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()
    private var callback: Watch? = null

    private fun identityAllowed() = ModuleHelper.guarded(false) { WifiNetworkAccess.canReadInBackground(context) }

    fun wifiAccessChanged(): Boolean {
        val watch = callback ?: return true
        return watch.rules.needsIdentity && watch.onWifi && watch.readIdentity != identityAllowed()
    }

    fun decision(rules: Exclusions): NetworkDecision {
        if (!rules.active) {
            close()
            return NetworkDecision.ALLOW
        }
        val current = callback
        if (current != null && current.rules == rules && !wifiAccessChanged()) return current.decision
        close()
        val next = Watch(rules, rules.needsIdentity && identityAllowed())
        // Do not start against a guessed default or a synchronous, location-redacted capabilities read.
        connectivity.registerBestMatchingNetworkCallback(request, next, handler)
        callback = next
        return NetworkDecision.WAIT
    }

    fun close() {
        val previous = callback ?: return
        callback = null
        ReceiverRegistry.releaseOwnedRegistration("vpnAutoNetwork") { connectivity.unregisterNetworkCallback(previous) }
    }

    private inner class Watch(val rules: Exclusions, val readIdentity: Boolean) :
        ConnectivityManager.NetworkCallback(if (readIdentity) FLAG_INCLUDE_LOCATION_INFO else 0) {
        private var current: Network? = null
        var onWifi = false
            private set
        var decision = NetworkDecision.WAIT
            private set

        override fun onAvailable(network: Network) = ModuleHelper.guarded {
            if (callback !== this) return@guarded
            current = network
            onWifi = false
            publish(NetworkDecision.WAIT)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = ModuleHelper.guarded {
            if (callback !== this || current != network) return@guarded
            val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val enteringWifi = !onWifi && wifi
            onWifi = wifi
            val next = ModuleHelper.guarded(NetworkDecision.WAIT) { classify(caps) }
            // A grant may have changed on mobile while no Wi-Fi identity was needed.
            if (enteringWifi && rules.needsIdentity && next == decision) changed() else publish(next)
        }

        override fun onLost(network: Network) = ModuleHelper.guarded {
            if (callback !== this || current != network) return@guarded
            current = null
            onWifi = false
            publish(NetworkDecision.WAIT)
        }

        private fun publish(next: NetworkDecision) {
            if (decision == next) return
            decision = next
            changed()
        }

        private fun classify(caps: NetworkCapabilities): NetworkDecision {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return NetworkDecision.WAIT
            val mobile = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            if (!onWifi)
                return if (mobile && rules.mobile) NetworkDecision.EXCLUDE else NetworkDecision.ALLOW
            if (mobile) return NetworkDecision.WAIT
            if (rules.allWifi) return NetworkDecision.EXCLUDE
            if (!rules.needsIdentity) return NetworkDecision.ALLOW
            if (!readIdentity) return NetworkDecision.WAIT
            val info = caps.transportInfo as? WifiInfo ?: return NetworkDecision.WAIT
            val wifi = WifiAutomaticSettings.identity(info.ssid, info.bssid) ?: return NetworkDecision.WAIT
            var result = NetworkDecision.ALLOW
            for (rule in rules.wifi) {
                if (rule.ssid != wifi.ssid) continue
                if (rule.bssid == null || rule.bssid == wifi.bssid) return NetworkDecision.EXCLUDE
                if (wifi.bssid == null) result = NetworkDecision.WAIT
            }
            return result
        }
    }
}
