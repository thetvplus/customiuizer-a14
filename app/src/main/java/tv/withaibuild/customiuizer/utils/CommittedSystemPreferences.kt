package tv.withaibuild.customiuizer.utils

import android.content.SharedPreferences
import android.os.Bundle
import tv.withaibuild.customiuizer.mods.appbehavior.AppBehaviorPolicy
import tv.withaibuild.customiuizer.mods.locationauto.LocationAutomationOptions

/** Fixed cold bridge for system_server frameworks that acknowledge writes but cache old values. */
internal object CommittedSystemPreferences {
    private const val APP = "pref_key_system_appbehavior_"
    private const val WIFI = "pref_key_system_wifiauto_"
    private const val LOCATION = "pref_key_" + LocationAutomationOptions.PREFIX
    private const val CHARGE_WAKE = "pref_key_system_nolightuponcharges"
    private val defaults: Map<String, Any> = buildMap {
        for (name in listOf("rotation", "volume", "brightness", "block")) {
            put(APP + name, false)
            put(APP + name + "_apps", emptySet<String>())
        }
        put(APP + "brightness_values", "")
        put(APP + "exceptions", "")
        put(APP + "block_limit", 0)
        put(WIFI + "enabled", false)
        put(WIFI + "rules", "")
        put(LOCATION + "enabled", false)
        put(LOCATION + "mode", LocationAutomationOptions.ALLOW)
        put(LOCATION + "apps", emptySet<String>())
        put(LOCATION + "close", false)
        put(LOCATION + "close_delay", 0)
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
                        if (name != CHARGE_WAKE) throw e
                        remote.getInt(name, 1)
                    }
                    else -> remote.getStringSet(name, emptySet()) ?: emptySet<String>()
                }
                when (default) {
                    is Boolean -> putBoolean(name, value as Boolean)
                    is Int -> putInt(name, value as Int)
                    is String -> {
                        // Match PrefMap.getStringAsInt for older numeric charge options, including bulk restores.
                        val text = if (name == CHARGE_WAKE && value is Number) value.toInt().toString() else value as String
                        putString(name, text.take(if (name == APP + "brightness_values") AppBehaviorPolicy.MAX_LEVEL_CHARS else 65537))
                    }
                    else -> {
                        val apps = value as Set<*>
                        val names = if (name == APP + "brightness_apps" && apps.size > AppBehaviorPolicy.MAX_APPS)
                            AppBehaviorPolicy.brightnessApps(apps)
                        else apps.take(256).filterIsInstance<String>().filter { it.length <= 255 }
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
