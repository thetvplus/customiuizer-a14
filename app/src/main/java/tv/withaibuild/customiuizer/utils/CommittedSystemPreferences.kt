package tv.withaibuild.customiuizer.utils

import android.content.SharedPreferences
import android.os.Bundle
import tv.withaibuild.customiuizer.mods.appbehavior.AppBehaviorPolicy
import tv.withaibuild.customiuizer.mods.locationauto.LocationAutomationOptions

/** Fixed cold bridge for system_server frameworks that acknowledge writes but cache old values. */
internal object CommittedSystemPreferences {
    private const val APP = "pref_key_system_appbehavior_"
    private const val WIFI = "pref_key_system_wifiauto_"
    private const val VPN = "pref_key_" + VpnAutoSwitchSettings.PREFIX
    private const val LOCATION = "pref_key_" + LocationAutomationOptions.PREFIX
    private const val CHARGE_WAKE = "pref_key_system_nolightuponcharges"
    private const val ALL_ROTATIONS = "pref_key_system_allrotations2"
    private const val MEDIA_UP = "pref_key_controls_volumemedia_up"
    private const val MEDIA_DOWN = "pref_key_controls_volumemedia_down"
    private fun numericChoice(key: String) =
        key == CHARGE_WAKE || key == ALL_ROTATIONS || key == MEDIA_UP || key == MEDIA_DOWN

    private val defaults: Map<String, Any> = buildMap {
        put("pref_key_controls_powerflash", false)
        put("pref_key_controls_powerflash_delay", false)
        put("pref_key_controls_powerdt_action", 1)
        put("pref_key_controls_volumedowndt_torch", false)
        put(MEDIA_UP, "0")
        put(MEDIA_DOWN, "0")
        for (name in listOf("rotation", "volume", "brightness", "block")) {
            put(APP + name, false)
            put(APP + name + "_apps", emptySet<String>())
        }
        put(APP + "brightness_values", "")
        put(APP + "exceptions", "")
        put(APP + "block_limit", 0)
        put(WIFI + "enabled", false)
        put(WIFI + "rules", "")
        put(VPN + "enabled", false)
        put(VPN + "kind", "app")
        put(VPN + "client", "")
        put(VPN + "profile", "")
        put(VPN + "apps", emptySet<String>())
        put(VPN + "close", true)
        put(VPN + "delay", VpnAutoSwitchSettings.DEFAULT_CLOSE_DELAY_SECONDS)
        put(VPN + "network_mode", "exclude")
        put(VPN + "exclude_networks", emptySet<String>())
        put(VPN + "exclude_wifi", false)
        put(VPN + "exclude_mobile", false)
        put(LOCATION + "enabled", false)
        put(LOCATION + "mode", LocationAutomationOptions.ALLOW)
        put(LOCATION + "apps", emptySet<String>())
        put(LOCATION + "close", false)
        put(LOCATION + "close_delay", 0)
        put("pref_key_system_external_links", false)
        put("pref_key_system_external_links_apps", emptySet<String>())
        put("pref_key_system_card_nfc", false)
        put("pref_key_system_orientationlock", false)
        put(ALL_ROTATIONS, "1")
        put("pref_key_qs_autorotate_state", 0)
        put("pref_key_system_screenanim_duration", 0)
        put("pref_key_system_other_wallpaper_scale", 6)
        put("pref_key_system_force_darken_allapps", false)
        put("pref_key_system_dimtime", 0)
        put(CHARGE_WAKE, "1")
        put("pref_key_system_autobrightness_reset_when_screenoff", false)
        put("pref_key_system_autobrightness", false)
        put("pref_key_system_autobrightness_limitmin", false)
        put("pref_key_system_autobrightness_limitmax", false)
        put("pref_key_system_autobrightness_min", 25)
        put("pref_key_system_autobrightness_max", 75)
    }

    fun owns(key: String) = key in defaults

    fun read(remote: SharedPreferences, key: String?): Bundle {
        require(key == null || owns(key))
        // Bulk publication needs one atomic snapshot; a single change only reads its typed value.
        val snapshot = if (key == null) remote.all else null
        return Bundle().apply {
            for ((name, default) in defaults) {
                if (key != null && key != name) continue
                val value = if (snapshot != null) snapshot[name] ?: default else when (default) {
                    is Boolean -> remote.getBoolean(name, default)
                    is Int -> remote.getInt(name, default)
                    is String -> try {
                        remote.getString(name, default) ?: default
                    } catch (e: ClassCastException) {
                        if (!numericChoice(name)) throw e
                        remote.getInt(name, default.toInt())
                    }
                    else -> remote.getStringSet(name, emptySet()) ?: emptySet<String>()
                }
                when (default) {
                    is Boolean -> putBoolean(name, value as Boolean)
                    is Int -> putInt(name, value as Int)
                    is String -> {
                        // Match PrefMap.getStringAsInt for numeric choices, including bulk restores.
                        val text = if (value is Number && numericChoice(name)) value.toInt().toString() else value as String
                        putString(name, text.take(if (name == APP + "brightness_values") AppBehaviorPolicy.MAX_LEVEL_CHARS else 65537))
                    }
                    else -> {
                        val apps = value as Set<*>
                        val names = when {
                            name == VPN + "apps" && apps.size > VpnAutoSwitchSettings.MAX_APPS -> emptyList()
                            name == VPN + "exclude_networks" && apps.size > WifiAutomaticSettings.MAX_RULES -> emptyList()
                            name == APP + "brightness_apps" && apps.size > AppBehaviorPolicy.MAX_APPS ->
                                AppBehaviorPolicy.brightnessApps(apps)
                            else -> apps.take(256).filterIsInstance<String>().filter { it.length <= 255 }
                        }
                        putStringArrayList(name, ArrayList(names))
                    }
                }
            }
        }
    }

    fun values(bundle: Bundle): Map<String, Any> = buildMap {
        for ((name, default) in defaults) if (bundle.containsKey(name)) {
            put(name, when (default) {
                is Boolean -> bundle.getBoolean(name)
                is Int -> bundle.getInt(name)
                is String -> checkNotNull(bundle.getString(name))
                else -> checkNotNull(bundle.getStringArrayList(name)).toSet()
            })
        }
    }
}
