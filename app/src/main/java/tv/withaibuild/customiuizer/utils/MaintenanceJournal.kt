package tv.withaibuild.customiuizer.utils

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import tv.withaibuild.customiuizer.mods.GlobalActions

/** Read a single installed system package, including the components we may need to restore. */
internal fun PackageManager.maintenanceComponents(pkg: String): Set<String> {
    val info = try {
        getPackageInfo(pkg, PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS)
    } catch (_: PackageManager.NameNotFoundException) {
        return emptySet()
    }
    val flags = info.applicationInfo?.flags ?: return emptySet()
    if (flags and ApplicationInfo.FLAG_SYSTEM == 0 || flags and ApplicationInfo.FLAG_INSTALLED == 0) return emptySet()
    return HashSet<String>().apply {
        info.activities?.forEach { add(it.name) }
        info.services?.forEach { add(it.name) }
        info.receivers?.forEach { add(it.name) }
        info.providers?.forEach { add(it.name) }
    }
}

/** Cold-path write-ahead recovery, separate from transferable preference backups. */
internal class MaintenanceJournal(private val storage: SharedPreferences, private val backend: Backend) {
    data class Target(val packageName: String, val component: String? = null) {
        fun accepts(state: Int) = if (component == null) isPackageState(state) else isComponentState(state)
        val restrictedState get() = if (component == null) PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }
    data class Snapshot(val targets: List<Target>, val original: IntArray)
    interface Backend {
        fun identity(packageName: String): String
        fun state(target: Target): Int
    }

    private fun record(key: String): JSONObject? = storage.getString(key, null)?.let(::JSONObject)
    fun contains(key: String) = storage.contains(key)

    fun snapshot(key: String, expectedPackage: String? = null): Snapshot? =
        record(key)?.let { snapshot(it, expectedPackage) }

    private fun snapshot(json: JSONObject, expectedPackage: String?): Snapshot? {
        val entries = json.getJSONArray("targets")
        require(entries.length() in 1..32)
        val targets = (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            Target(item.getString("package"), item.optString("component").takeIf { it.isNotEmpty() })
        }
        if (expectedPackage != null) {
            val identities = json.getJSONObject("identity")
            if (identities.length() != 1 || targets.any { it.packageName != expectedPackage } ||
                identities.getString(expectedPackage) != backend.identity(expectedPackage)) return null
        }
        val originals = IntArray(entries.length()) { index ->
            val state = entries.getJSONObject(index).get("original") as? Int ?: return null
            if (!targets[index].accepts(state)) return null
            state
        }
        return Snapshot(targets, originals)
    }

    /** Never parse the old record for a reset. Its opaque value only guards against a newer operation. */
    inner class ComponentRepair(private val key: String, private val pkg: String, private val names: List<String>) {
        private val previous = storage.all[key]
        private val identity = backend.identity(pkg)

        fun current() = storage.all[key] == previous && backend.identity(pkg) == identity

        fun request(before: IntArray? = null) = Intent().apply {
            setPackage("android")
            putExtra(EXTRA_IDENTITY, JSONObject().put(pkg, identity).toString())
            if (key == UpdaterServices.KEY) {
                action = GlobalActions.REPAIR_UPDATER_SERVICES_ACTION
                putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES, names.toTypedArray())
                if (before != null) putExtra(EXTRA_BEFORE_RESTORE, before)
            } else {
                action = GlobalActions.SET_XIAOMI_COMPONENTS_ACTION
                putExtra(GlobalActions.EXTRA_PACKAGE_NAMES, Array(names.size) { pkg })
                putExtra(GlobalActions.EXTRA_COMPONENT_NAMES, names.toTypedArray())
                putExtra(GlobalActions.EXTRA_COMPONENT_STATES, IntArray(names.size))
                putExtra(EXTRA_BEFORE_RESTORE, IntArray(names.size) { PackageManager.COMPONENT_ENABLED_STATE_DISABLED })
            }
        }

        fun finish(save: () -> Unit) {
            check(current())
            for (name in names) check(backend.state(Target(pkg, name)) == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            save()
            if (previous != null) check(storage.edit().remove(key).commit())
        }
    }

    /** Existing legacy snapshots remain explicit restore inputs; never invent DEFAULT. */
    fun prepare(key: String, intent: Intent, enable: Boolean): Attempt {
        require(key in PROFILES)
        val targets = targets(intent)
        val requested = states(intent)
        require(targets.size in 1..32 && targets.size == requested.size && targets.distinct().size == targets.size)
        require(targets.indices.all {
            if (enable) requested[it] == targets[it].restrictedState else targets[it].accepts(requested[it])
        })
        val encodedBefore = storage.getString(key, null)
        val previous = encodedBefore?.let(::JSONObject)
        require(!enable || previous == null) { "Recovery must finish before another restriction" }
        if (previous != null) {
            val saved = requireNotNull(snapshot(previous, null))
            require(saved.targets == targets && saved.original.contentEquals(requested))
        }
        val identities = JSONObject()
        for (name in targets.map { it.packageName }.distinct()) identities.put(name, backend.identity(name))
        var updated = false
        if (previous != null) {
            val saved = previous.getJSONObject("identity")
            require(saved.length() == identities.length())
            for (name in identities.keys()) {
                val old = saved.getString(name)
                val current = identities.getString(name)
                if (old == current) continue
                // Updater has a separate, manifest-based repair flow.
                require(key != UpdaterServices.KEY && isVersionUpgrade(old, current))
                updated = true
            }
        }
        val live = readStates(targets)
        val originals = if (enable) live else requested
        val entries = JSONArray()
        targets.forEachIndexed { index, target -> entries.put(JSONObject().apply {
            put("package", target.packageName)
            target.component?.let { put("component", it) }
            put("original", originals[index])
        }) }
        val encoded = JSONObject().put("targets", entries).put("identity", identities)
            .put("operation", UUID.randomUUID().toString()).toString()
        val desired = if (enable) requested else restoreStates(intent, targets, originals, live)
        val attempt = Attempt(key, encoded, identities, targets, originals, desired, enable,
            alreadyRestored = !enable && live.contentEquals(desired), upgradeFrom = if (updated) encodedBefore else null)
        if (!updated) saveRequest(key, encoded, identities, intent)
        return attempt
    }

    private fun saveRequest(key: String, encoded: String, identities: JSONObject, intent: Intent) {
        check(storage.edit().putString(key, encoded).commit()) { "Recovery record was not saved" }
        intent.putExtra(EXTRA_IDENTITY, identities.toString())
    }

    private fun readStates(targets: List<Target>) = IntArray(targets.size) { index ->
        val target = targets[index]
        backend.state(target).also { require(target.accepts(it)) }
    }

    // A user or another manager can change an override while our switch is on.
    // Preserve that choice on the wire without rewriting the original recovery record.
    private fun restoreStates(intent: Intent, targets: List<Target>, originals: IntArray, live: IntArray): IntArray {
        val desired = IntArray(targets.size) { i ->
            if (live[i] == targets[i].restrictedState) originals[i] else live[i]
        }
        intent.putExtra(EXTRA_BEFORE_RESTORE, live)
        when (intent.action) {
            GlobalActions.SET_MIUI_DAEMON_STATE_ACTION -> intent.putExtra(GlobalActions.EXTRA_APPLICATION_STATE, desired.single())
            GlobalActions.SET_UPDATER_SERVICES_ACTION -> intent.putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_STATES, desired)
            else -> intent.putExtra(GlobalActions.EXTRA_COMPONENT_STATES, desired)
        }
        return desired
    }

    inner class Attempt(private val key: String, private val encoded: String, private val identities: JSONObject,
        private val targets: List<Target>, private val originals: IntArray, private val requested: IntArray,
        private val enable: Boolean, val alreadyRestored: Boolean, private val upgradeFrom: String?) {
        val needsConfirmation get() = upgradeFrom != null
        val packageNames get() = identities.keys().asSequence().joinToString("\n")

        // Until confirmation the old record stays intact and the request has no bridge identity.
        fun confirmUpgrade(intent: Intent, pm: PackageManager): Boolean {
            if (upgradeFrom == null || storage.getString(key, null) != upgradeFrom || !samePackages()) return false
            if (targets.first().component != null) {
                val pkg = targets.first().packageName
                val declared = pm.maintenanceComponents(pkg)
                if (targets.any { it.packageName != pkg || it.component !in declared }) return false
            }
            if (!readStates(targets).contentEquals(intent.getIntArrayExtra(EXTRA_BEFORE_RESTORE))) return false
            saveRequest(key, encoded, identities, intent)
            return true
        }

        private fun current() = storage.getString(key, null) == encoded
        private fun samePackages(): Boolean {
            for (name in identities.keys()) if (backend.identity(name) != identities.getString(name)) return false
            return true
        }
        private fun liveStates(): IntArray? = if (current() && samePackages()) readStates(targets) else null
        fun verify(): Boolean = liveStates().contentEquals(requested)
        fun finish() {
            check(current()) { "A newer maintenance operation owns recovery" }
            if (!enable) check(storage.edit().remove(key).commit()) { "Recovery completion was not saved" }
        }
        fun rollbackComplete(): Boolean {
            // Only a failed restriction can be compensated. A failed restore still owns its
            // record until both the system state and the complete preference edit succeed.
            if (!enable) return false
            val live = liveStates() ?: return false
            return targets.indices.none { live[it] == requested[it] && live[it] != originals[it] }
        }
        fun rollbackIntent(request: Intent): Intent? {
            if (!enable) return null
            val live = liveStates() ?: return null
            val rollback = Intent(request)
            val desired = restoreStates(rollback, targets, originals, live)
            return rollback.takeUnless { live.contentEquals(desired) }
        }
        fun recovered() {
            check(rollbackComplete())
            check(storage.edit().remove(key).commit()) { "Recovery record was not cleared" }
        }
    }

    companion object {
        // NativeBackend.identity: ROM | SDK | per-user UID | version | signing certificates.
        private fun isVersionUpgrade(previous: String, current: String): Boolean {
            val old = previous.split('|')
            val next = current.split('|')
            if (old.size != 5 || next.size != 5 || old[0] != next[0] || old[1] != next[1] ||
                old[2] != next[2] || old[4] != next[4]) return false
            val version = old[3].toLongOrNull() ?: return false
            return version >= 0 && (next[3].toLongOrNull() ?: return false) > version
        }

        const val EXTRA_IDENTITY = "maintenance_identity"
        const val EXTRA_BEFORE_RESTORE = "maintenance_before_restore"
        private val PROFILES = setOf(UpdaterServices.KEY, "pref_key_various_disable_miui_daemon",
            "pref_key_various_trim_miui_daemon_network", "pref_key_various_disable_xiaomi_analytics",
            "pref_key_various_trim_security_center_marketing", "pref_key_various_remove_security_center_antivirus",
            "pref_key_various_disable_system_app_updater")

        // The old snapshots live in the main preferences. Only this installation owns them.
        val localKeys = buildSet {
            addAll(PROFILES)
            for (profile in PROFILES) {
                if (profile == UpdaterServices.KEY || profile == "pref_key_various_disable_miui_daemon") continue
                add(profile + "_packages")
                add(profile + "_components")
                add(profile + "_states")
            }
        }

        fun open(context: Context) = MaintenanceJournal(context.getSharedPreferences("maintenance_recovery", Context.MODE_PRIVATE),
            NativeBackend(context))

        fun targets(intent: Intent): List<Target> = when (intent.action) {
            GlobalActions.SET_MIUI_DAEMON_STATE_ACTION -> listOf(Target("com.miui.daemon"))
            GlobalActions.SET_UPDATER_SERVICES_ACTION, GlobalActions.REPAIR_UPDATER_SERVICES_ACTION ->
                intent.getStringArrayExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES)
                    ?.map { Target(UpdaterServices.PACKAGE, it) } ?: emptyList()
            GlobalActions.SET_XIAOMI_COMPONENTS_ACTION -> {
                val packages = requireNotNull(intent.getStringArrayExtra(GlobalActions.EXTRA_PACKAGE_NAMES))
                val names = requireNotNull(intent.getStringArrayExtra(GlobalActions.EXTRA_COMPONENT_NAMES))
                require(packages.size == names.size)
                packages.indices.map { Target(packages[it], names[it]) }
            }
            GlobalActions.SET_XIAOMI_PACKAGES_ACTION -> intent.getStringArrayExtra(GlobalActions.EXTRA_PACKAGE_NAMES)
                ?.map { Target(it) } ?: emptyList()
            else -> emptyList()
        }

        private fun states(intent: Intent): IntArray = when (intent.action) {
            GlobalActions.SET_MIUI_DAEMON_STATE_ACTION -> intArrayOf(intent.getIntExtra(GlobalActions.EXTRA_APPLICATION_STATE, -1))
            GlobalActions.SET_UPDATER_SERVICES_ACTION -> intent.getIntArrayExtra(GlobalActions.EXTRA_UPDATER_SERVICE_STATES)
            else -> intent.getIntArrayExtra(GlobalActions.EXTRA_COMPONENT_STATES)
        } ?: intArrayOf()

        /** Runs again inside the authenticated bridge, before any privileged mutation. */
        fun matches(context: Context, intent: Intent): Boolean {
            val targets = targets(intent)
            if (targets.size !in 1..32) return false
            val expected = JSONObject(intent.getStringExtra(EXTRA_IDENTITY) ?: return false)
            val names = targets.map { it.packageName }.toSet()
            if (names.size != expected.length()) return false
            val backend = NativeBackend(context)
            return names.all { expected.getString(it) == backend.identity(it) }
        }
    }

    class NativeBackend(private val context: Context) : Backend {
        @Suppress("DEPRECATION")
        override fun identity(packageName: String): String {
            check(Build.VERSION.SDK_INT == 34)
            val info = context.packageManager.getPackageInfo(packageName,
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES or PackageManager.MATCH_DISABLED_COMPONENTS)
            val app = requireNotNull(info.applicationInfo)
            check(app.flags and ApplicationInfo.FLAG_SYSTEM != 0 && app.flags and ApplicationInfo.FLAG_INSTALLED != 0)
            val certificates = info.signingInfo?.apkContentsSigners ?: info.signatures
            check(!certificates.isNullOrEmpty())
            val digest = MessageDigest.getInstance("SHA-256")
            val signatures = certificates.map { digest.digest(it.toByteArray()).toHexString() }.sorted().joinToString(",")
            return "${Build.FINGERPRINT}|${Build.VERSION.SDK_INT}|${app.uid}|${info.longVersionCode}|$signatures"
        }

        override fun state(target: Target): Int = if (target.component == null)
            context.packageManager.getApplicationEnabledSetting(target.packageName)
        else context.packageManager.getComponentEnabledSetting(ComponentName(target.packageName, target.component))
    }
}
