package tv.withaibuild.customiuizer.mods.appbehavior

import android.content.pm.ActivityInfo
import tv.withaibuild.customiuizer.utils.PrefMap

/** Immutable configuration, prepared only on preference publication. No host objects are retained. */
internal data class AppBehaviorPolicy(
    val rotation: Set<String> = emptySet(),
    val brightness: Set<String> = emptySet(),
    val levels: Map<String, Int> = emptyMap(),
    val blocked: Set<String> = emptySet(),
    val limit: Int = 0,
    val exceptions: Set<String> = emptySet(),
) {
    private val scenes = if (exceptions.isEmpty()) emptyMap() else
        exceptions.groupBy({ it.substringBefore('/') }, { it.substringAfter('/') }).mapValues { it.value.toSet() }

    fun orientation(pkg: String, requested: Int): Int {
        if (pkg !in rotation) return requested
        return when (requested) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, ActivityInfo.SCREEN_ORIENTATION_USER -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> requested // Explicit locks, BEHIND and the native ignore sentinel remain native.
        }
    }

    fun brightness(pkg: String, activity: String, requested: Float): Float {
        if (scenes[pkg]?.contains(activity) == true) return requested
        // Explicit user preference wins; an unset preference follows the system when selected.
        if (pkg in brightness) return levels[pkg]?.let { it / 100f } ?: -1f
        if (pkg !in blocked || requested < 0f || !requested.isFinite()) return requested
        return if (limit == 0) -1f else minOf(requested, limit / 100f)
    }

    companion object {
        const val PREFIX = "system_appbehavior_"
        const val MAX_APPS = 256
        const val MAX_LEVEL_CHARS = MAX_APPS * (255 + 5) - 1 // package=100; without a trailing separator

        fun brightnessApps(apps: Set<*>): List<String> = apps.asSequence().filterIsInstance<String>()
            .filter { it.length in 1..255 }.sorted().take(MAX_APPS).toList()

        fun volumeApps(prefs: PrefMap) = selectedApps(prefs.getAll(), "volume")

        private fun selectedApps(snapshot: Map<String, Any>, name: String): Set<String> {
            if (snapshot[PREFIX + name] != true) return emptySet()
            @Suppress("UNCHECKED_CAST")
            val apps = snapshot[PREFIX + name + "_apps"] as? Set<String> ?: return emptySet()
            if (apps.size <= MAX_APPS) return apps.toSet()
            return if (name == "brightness") brightnessApps(apps).toSet() else apps.take(MAX_APPS).toSet()
        }

        fun read(prefs: PrefMap, rotationInstalled: Boolean = true, brightnessInstalled: Boolean = true): AppBehaviorPolicy {
            val values = prefs.getAll()
            val rotation = if (rotationInstalled) selectedApps(values, "rotation") else emptySet()
            if (!brightnessInstalled) return AppBehaviorPolicy(rotation)
            val brightness = selectedApps(values, "brightness")
            val blocked = selectedApps(values, "block")
            if (brightness.isEmpty() && blocked.isEmpty()) return AppBehaviorPolicy(rotation)
            return AppBehaviorPolicy(
                rotation, brightness,
                levels = if (brightness.isEmpty()) emptyMap() else decodeLevels((values[PREFIX + "brightness_values"] as? String).orEmpty()),
                blocked = blocked,
                limit = if (blocked.isEmpty()) 0 else (values[PREFIX + "block_limit"] as? Int ?: 0).coerceIn(0, 100),
                exceptions = (values[PREFIX + "exceptions"] as? String).orEmpty().take(32768).split(',', '\n').asSequence()
                    .map(String::trim).filter { '/' in it }.take(128).toSet(),
            )
        }

        fun decodeLevels(value: String): Map<String, Int> = value.take(MAX_LEVEL_CHARS).splitToSequence(';')
            .take(MAX_APPS).mapNotNull { entry ->
                val at = entry.indexOf('=')
                if (at !in 1..255) return@mapNotNull null
                val level = entry.substring(at + 1).toIntOrNull()?.takeIf { it in 1..100 } ?: return@mapNotNull null
                entry.substring(0, at) to level
            }.toMap()
    }
}
