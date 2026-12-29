package tv.withaibuild.customiuizer.utils

import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Identity
import java.util.Locale

/** Shared wire/data contract. Safe to load in the settings process without the Hook API. */
internal object VpnAutoSwitchSettings {
    const val PREFIX = "system_vpnauto_"
    const val OPTIONS = "tv.withaibuild.customiuizer.r14.action.VPN_AUTO_OPTIONS"
    const val LEGACY = "[Legacy VPN]"
    const val DEFAULT_CLOSE_DELAY_SECONDS = 3
    const val MAX_CLOSE_DELAY_SECONDS = 30
    const val START_TIMEOUT = 20_000L
    const val MAX_APPS = 256
    const val MAX_TASKS = 128

    data class Target(val kind: String, val id: String) {
        val valid: Boolean get() = id.isNotBlank() && id.length <= 256 && (kind == "app" || kind == "system")

        companion object {
            fun read(values: Map<String, Any>): Target {
                val kind = values["${PREFIX}kind"] as? String ?: "app"
                val key = if (kind == "system") "${PREFIX}profile" else "${PREFIX}client"
                return Target(kind, values[key] as? String ?: "")
            }
        }
    }

    data class NetworkRules(
        val wifi: Set<Identity> = emptySet(),
        val allWifi: Boolean = false,
        val mobile: Boolean = false,
        val onlySelected: Boolean = false,
    ) {
        val hasSelection get() = allWifi || mobile || wifi.isNotEmpty()
        val needsIdentity get() = !allWifi && wifi.isNotEmpty()

        companion object {
            // WifiInfo.getSSID on A14 returns quoted UTF-8 or unquoted hex for the raw bytes.
            // Keep that distinction even for short names which are also valid text, e.g. "fffe".
            private fun validHex(value: String) = value.length in 2..64 && value.length % 2 == 0 &&
                value.all { it in '0'..'9' || it in 'a'..'f' }

            fun identity(ssid: String?, bssid: String?): Identity? {
                if (ssid == null) return null
                if (validHex(ssid)) return Identity(ssid, WifiAutomaticSettings.normalizedBssid(bssid), binary = true)
                return WifiAutomaticSettings.identity(ssid, bssid)
            }

            // Store BSSID first so an SSID can contain spaces, quotes or the separator itself.
            // A leading '#' is outside the BSSID alphabet. Existing text entries are unchanged.
            fun encode(identity: Identity) = (if (identity.binary) "#" else "") +
                identity.bssid.orEmpty() + PrefPair.DELIMITER + identity.ssid

            fun decode(entries: Set<*>?): Set<Identity> {
                if (entries.isNullOrEmpty() || entries.size > WifiAutomaticSettings.MAX_RULES) return emptySet()
                return buildSet {
                    for (entry in entries) {
                        if (entry !is String || entry.length > 83 || PrefPair.DELIMITER !in entry) continue
                        val ssid = entry.substringAfter(PrefPair.DELIMITER)
                        val binary = entry.startsWith('#')
                        val bssid = PrefPair.first(entry).removePrefix("#").lowercase(Locale.ROOT).ifEmpty { null }
                        if (bssid != null && !WifiAutomaticSettings.validBssid(bssid)) continue
                        val valid = if (binary) validHex(ssid) else WifiAutomaticSettings.validSsid(ssid)
                        if (valid) add(Identity(ssid, bssid, binary))
                    }
                }
            }
        }
    }

    data class Options(val enabled: Boolean, val target: Target, val apps: Set<String>, val autoClose: Boolean,
        val closeDelaySeconds: Int = DEFAULT_CLOSE_DELAY_SECONDS, val networkRules: NetworkRules = NetworkRules()) {
        val configured: Boolean = enabled && target.valid && apps.isNotEmpty() && apps.size <= MAX_APPS
        val closeDelayMs: Long = closeDelaySeconds.coerceIn(0, MAX_CLOSE_DELAY_SECONDS) * 1_000L

        fun acceptsResumeFrom(observed: Options, pkg: String): Boolean =
            configured && target == observed.target && pkg in apps
        companion object {
            fun read(prefs: PrefMap): Options {
                val values = prefs.getAll()
                val target = Target.read(values)
                val apps = values["${PREFIX}apps"] as? Set<*>
                val selected = if (apps == null || apps.size > MAX_APPS) emptySet() else buildSet {
                    for (pkg in apps) if (pkg is String && pkg.isNotBlank() && (target.kind != "app" || pkg != target.id)) add(pkg)
                }
                return Options(values["${PREFIX}enabled"] as? Boolean ?: false,
                    target, selected,
                    values["${PREFIX}close"] as? Boolean ?: true,
                    (values["${PREFIX}delay"] as? Int ?: DEFAULT_CLOSE_DELAY_SECONDS).coerceIn(0, MAX_CLOSE_DELAY_SECONDS),
                    NetworkRules(NetworkRules.decode(values["${PREFIX}exclude_networks"] as? Set<*>),
                        allWifi = values["${PREFIX}exclude_wifi"] == true,
                        mobile = values["${PREFIX}exclude_mobile"] == true,
                        onlySelected = values["${PREFIX}network_mode"] == "include"))
            }
        }
    }
}
