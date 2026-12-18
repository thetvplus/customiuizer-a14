package tv.withaibuild.customiuizer.utils

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager

/** Updater schedules its daily job from Application.onCreate, before MainActivity can appear. */
internal object UpdaterServices {
    const val PACKAGE = "com.android.updater"
    const val KEY = "pref_key_various_disable_update_services"

    // Only these manifest-enabled services have been verified across the A14 Updater variants.
    private val known = setOf(
        "$PACKAGE.UpdateService",
        "$PACKAGE.DailyCheckJobService",
        "$PACKAGE.server.UploadInfoJobService",
    )

    data class Status(val disabled: List<String>, val blocked: Boolean) {
        val ready get() = !blocked && disabled.isEmpty()
    }

    private val restricted = Status(emptyList(), blocked = true)

    private fun installed(pm: PackageManager): PackageInfo? {
        val info = try {
            pm.getPackageInfo(PACKAGE, PackageManager.GET_SERVICES or PackageManager.MATCH_DISABLED_COMPONENTS)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val app = info.applicationInfo ?: return null
        if (app.flags and ApplicationInfo.FLAG_SYSTEM == 0 || app.flags and ApplicationInfo.FLAG_INSTALLED == 0) return null
        return info
    }

    private fun PackageInfo.updaterServices() = services.orEmpty().filter { it.name.startsWith("$PACKAGE.") }
        .distinctBy { it.name }.sortedBy { it.name }.takeIf { it.size <= 32 }

    fun declared(pm: PackageManager) = installed(pm)?.updaterServices()?.map { it.name }
        ?.takeIf { it.isNotEmpty() }?.toTypedArray()

    /** Read only on a user action. A disabled package or another kind of override is outside repair. */
    fun status(pm: PackageManager): Status? {
        val info = installed(pm) ?: return null
        val app = info.applicationInfo ?: return null
        if (!app.enabled || app.flags and ApplicationInfo.FLAG_SUSPENDED != 0) return restricted
        val services = info.updaterServices() ?: return null
        val disabled = ArrayList<String>()
        for (service in services) {
            // A ROM may ship unrelated, opt-in services. Never change their manifest defaults.
            val verified = service.name in known
            if (!service.enabled && !verified) continue
            when (pm.getComponentEnabledSetting(ComponentName(PACKAGE, service.name))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> Unit
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> if (!service.enabled) return restricted
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> {
                    if (!verified || !service.enabled) return restricted
                    disabled.add(service.name)
                }
                else -> return restricted
            }
        }
        return Status(disabled, false)
    }
}
