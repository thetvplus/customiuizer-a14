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
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.NetworkDecision
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.NetworkRules
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

private fun NetworkRules.result(selected: Boolean) =
    if (selected == onlySelected) NetworkDecision.ALLOW else NetworkDecision.EXCLUDE

internal fun NetworkRules.fixedDecision(): NetworkDecision? = if (hasSelection) null else result(false)

/** One passive, handler-owned request for the best Internet route below the VPN. */
internal class VpnNetworkMonitor(private val context: Context, private val handler: Handler, private val changed: () -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()
    private var callback: Watch? = null
    private var initialReply: Runnable? = null
    private val replyTimeout = Runnable { ModuleHelper.guarded { releaseReply() } }

    // Permission changes re-register the callback. Let the settings request see the first
    // decision, without holding an ordered broadcast indefinitely when no route exists.
    fun awaitInitialIdentity(reply: Runnable): Boolean {
        val watch = callback ?: return false
        if (!watch.awaitingIdentity) return false
        releaseReply()
        if (!handler.postDelayed(replyTimeout, 1_000)) return false
        initialReply = reply
        return true
    }

    private fun releaseReply() {
        val reply = initialReply ?: return
        initialReply = null
        handler.removeCallbacks(replyTimeout)
        // changed() queues reconciliation on this same handler before the status is read.
        if (!handler.post(reply)) reply.run()
    }

    private fun identityAllowed() = ModuleHelper.guarded(false) { WifiNetworkAccess.canReadInBackground(context) }

    fun wifiAccessChanged(): Boolean {
        val watch = callback ?: return true
        return watch.rules.needsIdentity && watch.onWifi && watch.readIdentity != identityAllowed()
    }

    fun decision(rules: NetworkRules): NetworkDecision {
        rules.fixedDecision()?.let {
            close()
            return it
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
        releaseReply()
        ReceiverRegistry.releaseOwnedRegistration("vpnAutoNetwork") { connectivity.unregisterNetworkCallback(previous) }
    }

    private inner class Watch(val rules: NetworkRules, val readIdentity: Boolean) :
        ConnectivityManager.NetworkCallback(if (readIdentity) FLAG_INCLUDE_LOCATION_INFO else 0) {
        private var current: Network? = null
        var awaitingIdentity = readIdentity
            private set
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
            awaitingIdentity = false
            val wasWifi = onWifi
            val next = ModuleHelper.guarded(NetworkDecision.WAIT) { classify(caps) }
            // A grant may have changed on mobile while no Wi-Fi identity was needed.
            if (!wasWifi && onWifi && rules.needsIdentity && next == decision) changed() else publish(next)
            releaseReply()
        }

        override fun onLost(network: Network) = ModuleHelper.guarded {
            if (callback !== this || current != network) return@guarded
            current = null
            onWifi = false
            awaitingIdentity = false
            publish(NetworkDecision.WAIT)
            releaseReply()
        }

        private fun publish(next: NetworkDecision) {
            if (decision == next) return
            decision = next
            changed()
        }

        private fun classify(caps: NetworkCapabilities): NetworkDecision {
            onWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return NetworkDecision.WAIT
            val mobile = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val transport = caps.transportInfo
            val info = if (mobile && transport?.javaClass?.name == "android.net.vcn.VcnTransportInfo") {
                // A14 labels carrier VCN as cellular even when its underlying network is Wi-Fi.
                val wifi = XposedHelpers.callMethod(transport, "getWifiInfo") as? WifiInfo
                if (wifi == null) {
                    if ((XposedHelpers.callMethod(transport, "getSubId") as Int) >= 0) return rules.result(rules.mobile)
                    return NetworkDecision.WAIT
                }
                onWifi = true
                wifi
            } else {
                if (!onWifi) return rules.result(mobile && rules.mobile)
                if (mobile && transport !is WifiInfo) return NetworkDecision.WAIT
                transport as? WifiInfo
            }
            if (!rules.needsIdentity) return rules.result(rules.allWifi)
            if (!readIdentity || info == null) return NetworkDecision.WAIT
            val wifi = NetworkRules.identity(info.ssid, info.bssid) ?: return NetworkDecision.WAIT
            var result = rules.result(false)
            for (rule in rules.wifi) {
                if (rule.binary != wifi.binary || rule.ssid != wifi.ssid) continue
                if (rule.bssid == null || rule.bssid == wifi.bssid) return rules.result(true)
                if (wifi.bssid == null) result = NetworkDecision.WAIT
            }
            return result
        }
    }
}
