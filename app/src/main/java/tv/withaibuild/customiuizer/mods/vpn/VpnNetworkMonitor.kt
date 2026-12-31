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
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiNetworkAccess

private fun NetworkRules.result(selected: Boolean) =
    if (selected == onlySelected) NetworkDecision.ALLOW else NetworkDecision.EXCLUDE

internal fun NetworkRules.fixedDecision(): NetworkDecision? = if (hasSelection) null else result(false)

/** One passive, handler-owned request for the best Internet route below the VPN. */
internal class VpnNetworkMonitor(private val context: Context, private val handler: Handler, private val changed: (NetworkDecision) -> Unit) {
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
        // The change callback queues reconciliation on this same handler before the status is read.
        if (!handler.post(reply)) reply.run()
    }

    // A14 can deliver the connected SSID to system_server even with Location off.
    // A redacted callback still yields WAIT, never a presumed mismatch.
    private fun identityAllowed() = ModuleHelper.guarded(false) { WifiNetworkAccess.canReadInBackground(context) }

    /** Retry a redacted callback only on a settings or location event, never from reconciliation. */
    fun refreshWifiAccess(): Boolean {
        if (wifiAccessChanged()) return true
        if (callback?.waitingForWifiIdentity != true) return false
        close()
        return true
    }

    private fun wifiAccessChanged(): Boolean {
        val watch = callback ?: return true
        return watch.rules.needsIdentity && watch.onWifi && watch.readIdentity != identityAllowed()
    }

    fun decision(rules: NetworkRules): NetworkDecision {
        rules.fixedDecision()?.let {
            close()
            return it
        }
        val current = callback
        if (current != null && current.rules.needsIdentity == rules.needsIdentity && !wifiAccessChanged())
            return current.applyRules(rules)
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

    private enum class Route { UNKNOWN, WIFI, MOBILE, WIFI_OR_MOBILE, OTHER }

    private inner class Watch(rules: NetworkRules, val readIdentity: Boolean) :
        ConnectivityManager.NetworkCallback(if (readIdentity) FLAG_INCLUDE_LOCATION_INFO else 0) {
        var rules = rules
            private set
        private var current: Network? = null
        private var route = Route.UNKNOWN
        private var identity: Identity? = null
        val onWifi get() = route == Route.WIFI
        var awaitingIdentity = readIdentity
            private set
        private var decision = NetworkDecision.WAIT
        val waitingForWifiIdentity get() = readIdentity && onWifi && decision == NetworkDecision.WAIT

        // Called from reconciliation. Recheck the last route without a second registration or signal.
        fun applyRules(updated: NetworkRules): NetworkDecision {
            if (rules != updated) {
                rules = updated
                decision = classify()
            }
            return decision
        }

        override fun onAvailable(network: Network) = ModuleHelper.guarded {
            if (callback !== this) return@guarded
            reset(network)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = ModuleHelper.guarded {
            if (callback !== this || current != network) return@guarded
            awaitingIdentity = false
            val wasWifi = onWifi
            identity = null
            route = ModuleHelper.guarded(Route.UNKNOWN) { readRoute(caps) }
            val next = classify()
            // A grant may have changed on mobile while no Wi-Fi identity was needed.
            if (!wasWifi && onWifi && rules.needsIdentity && next == decision) changed(next) else publish(next)
            releaseReply()
        }

        override fun onLost(network: Network) = ModuleHelper.guarded {
            if (callback !== this || current != network) return@guarded
            awaitingIdentity = false
            reset(null)
            releaseReply()
        }

        private fun reset(network: Network?) {
            current = network
            route = Route.UNKNOWN
            identity = null
            publish(NetworkDecision.WAIT)
        }

        private fun publish(next: NetworkDecision) {
            if (decision == next) return
            decision = next
            changed(next)
        }

        private fun readRoute(caps: NetworkCapabilities): Route {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return Route.UNKNOWN
            val mobile = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val transport = caps.transportInfo
            val info = if (mobile && transport?.javaClass?.name == "android.net.vcn.VcnTransportInfo") {
                // A14 labels carrier VCN as cellular even when its underlying network is Wi-Fi.
                val wifi = XposedHelpers.callMethod(transport, "getWifiInfo") as? WifiInfo
                if (wifi == null) {
                    return if ((XposedHelpers.callMethod(transport, "getSubId") as Int) >= 0) Route.MOBILE else Route.WIFI_OR_MOBILE
                }
                wifi
            } else {
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return if (mobile) Route.MOBILE else Route.OTHER
                if (mobile && transport !is WifiInfo) return Route.WIFI_OR_MOBILE
                transport as? WifiInfo
            }
            if (readIdentity && info != null) identity = WifiAutomaticSettings.identity(info.ssid, info.bssid)
            return Route.WIFI
        }

        private fun classify(): NetworkDecision {
            when (route) {
                Route.UNKNOWN -> return NetworkDecision.WAIT
                Route.OTHER -> return rules.result(false)
                Route.MOBILE -> return rules.result(rules.mobile)
                Route.WIFI_OR_MOBILE -> return if (rules.mobile && rules.allWifi) rules.result(true) else NetworkDecision.WAIT
                Route.WIFI -> Unit
            }
            if (!rules.needsIdentity) return rules.result(rules.allWifi)
            val wifi = identity ?: return NetworkDecision.WAIT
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
