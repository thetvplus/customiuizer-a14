package tv.withaibuild.customiuizer.utils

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

    data class Options(val enabled: Boolean, val target: Target, val apps: Set<String>, val autoClose: Boolean,
        val closeDelaySeconds: Int = DEFAULT_CLOSE_DELAY_SECONDS) {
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
                    (values["${PREFIX}delay"] as? Int ?: DEFAULT_CLOSE_DELAY_SECONDS).coerceIn(0, MAX_CLOSE_DELAY_SECONDS))
            }
        }
    }
}
