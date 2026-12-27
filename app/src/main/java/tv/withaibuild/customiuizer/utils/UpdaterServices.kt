package tv.withaibuild.customiuizer.utils

import android.Manifest
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager

/** Updater schedules its daily job from Application.onCreate, before MainActivity can appear. */
internal object UpdaterServices {
    const val PACKAGE = "com.android.updater"
    const val KEY = "pref_key_various_disable_update_services"
    private const val DAILY_JOB = "$PACKAGE.DailyCheckJobService"
    private const val UPDATE_SERVICE = "$PACKAGE.UpdateService"
    private const val UPLOAD_JOB = "$PACKAGE.server.UploadInfoJobService"

    // Only these manifest-enabled services have been verified across the A14 Updater variants.
    private val known = setOf(UPDATE_SERVICE, DAILY_JOB, UPLOAD_JOB)

    data class Status(
        val version: String,
        // Current per-user overrides, sorted by component name. Only verified,
        // manifest-enabled services can be reset without an original snapshot.
        val states: Map<String, Int>,
        val blocked: List<String>,
    ) {
        val disabled get() = states.filterValues { it == PackageManager.COMPONENT_ENABLED_STATE_DISABLED }.keys.toList()

        // Upload scheduling failures are caught separately, including a disabled upload job.
        val readyToOpen get() = blocked.all { it == UPLOAD_JOB } && states.none { (name, state) ->
            name != UPLOAD_JOB && state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
    }

    // Do not infer an enabled component from its manifest or override alone. The activity
    // starts and binds UpdateService; JobScheduler looks up the daily job with these flags.
    private fun resolves(pm: PackageManager, name: String, uid: Int): Boolean {
        val service = try {
            pm.getServiceInfo(ComponentName(PACKAGE, name),
                PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE)
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return service.packageName == PACKAGE && service.name == name && service.applicationInfo.uid == uid &&
            (name == UPDATE_SERVICE || service.permission == "android.permission.BIND_JOB_SERVICE")
    }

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
        val version = info.versionName ?: info.longVersionCode.toString()
        if (!app.enabled || app.flags and ApplicationInfo.FLAG_SUSPENDED != 0)
            return Status(version, emptyMap(), listOf(PACKAGE))
        val services = info.updaterServices() ?: return null
        val states = linkedMapOf<String, Int>()
        val blocked = ArrayList<String>()
        for (service in services) {
            val name = service.name
            val verified = name in known
            if (!service.enabled && !verified) continue
            val state = pm.getComponentEnabledSetting(ComponentName(PACKAGE, name))
            if (verified && service.enabled && isComponentState(state)) {
                states[name] = state
                if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) continue
            } else if (state != PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                (state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || !service.enabled)) {
                blocked.add(name)
                continue
            }
            if (verified && !resolves(pm, name, app.uid)) blocked.add(name)
        }
        // Persisted jobs need boot permission. Android 14 also checks network access
        // for apps targeting 34 when a job specifies a connectivity constraint.
        if (services.any { it.name == DAILY_JOB }) {
            fun checkPermission(name: String) {
                if (pm.checkPermission(name, PACKAGE) != PackageManager.PERMISSION_GRANTED) blocked.add(name)
            }
            checkPermission(Manifest.permission.RECEIVE_BOOT_COMPLETED)
            if (app.targetSdkVersion >= 34) checkPermission(Manifest.permission.ACCESS_NETWORK_STATE)
        }
        return Status(version, states, blocked)
    }
}
