package tv.withaibuild.customiuizer.mods.wifiauto

import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Options

/** null entry = identity pending/redacted; an empty map alone proves disconnection. */
internal class WifiNetworkTracker {
    data class State(val known: Boolean, val identity: Identity? = null)
    private val wifi = HashMap<Any, Identity?>()
    private val pending = HashSet<Any>()
    private val vpn = HashSet<Any>()
    private var overflow = false
    private var initialized = false
    val snapshotReady get() = initialized && !overflow
    fun initialReadComplete() { initialized = true }
    fun invalidateSnapshot() { initialized = false }
    /** Only a complete native enumeration may lift an overflow quarantine. */
    fun beginSnapshot() {
        initialized = false
        wifi.clear(); pending.clear(); vpn.clear(); overflow = false
    }
    private fun accepts(key: Any): Boolean {
        if (key in wifi || key in pending || key in vpn || wifi.size + pending.size + vpn.size < 16) return true
        overflow = true
        return false
    }
    fun available(key: Any) { if (accepts(key) && key !in wifi && key !in vpn) pending.add(key) }
    fun wifi(key: Any, identity: Identity?) { if (!accepts(key)) return; pending.remove(key); vpn.remove(key); wifi[key] = identity }
    fun vpn(key: Any): Boolean {
        if (!accepts(key)) return false
        pending.remove(key)
        wifi.remove(key)
        return vpn.add(key)
    }
    fun lost(key: Any): Boolean {
        pending.remove(key)
        wifi.remove(key)
        return vpn.remove(key)
    }
    fun state(options: Options): State {
        if (!snapshotReady || pending.isNotEmpty()) return State(false)
        var identity: Identity? = null
        var multipleAddresses = false
        for (entry in wifi.values) {
            val candidate = entry ?: return State(false)
            if (identity != null) {
                if (identity.ssid != candidate.ssid || identity.binary != candidate.binary) return State(false)
                if (identity.bssid != candidate.bssid) multipleAddresses = true
            }
            identity = candidate
        }
        // Roaming callbacks can overlap. A missing address may conceal a more specific rule,
        // but two known APs that both miss every pinned rule still share the name rule.
        if (identity != null && (multipleAddresses || identity.bssid == null)) {
            if (options.needsBssid(identity) && wifi.values.any { it?.bssid == null || !options.match(it)?.bssid.isNullOrEmpty() }) {
                return State(false)
            }
            if (multipleAddresses && identity.bssid != null) identity = identity.copy(bssid = null)
        }
        return State(true, identity)
    }
}
