package tv.withaibuild.customiuizer.mods.vpn

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.net.NetworkInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.LinkProperties
import android.os.Binder
import android.util.SparseArray
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.Connection
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings
import java.lang.reflect.Field
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

/** Resolved once per system_server loader; all calls happen on the native background handler. */
internal class VpnAutoSwitchAccess(private val context: Context, loader: ClassLoader) : VpnAutoSwitchCoordinator.Backend {
    private val managerClass = Class.forName("com.android.server.VpnManagerService", false, loader)
    private val vpnClass = Class.forName("com.android.server.connectivity.Vpn", false, loader)
    private val configClass = Class.forName("com.android.internal.net.VpnConfig", false, loader)
    private val serviceManager = Class.forName("android.os.ServiceManager", false, loader)
        .getDeclaredMethod("getService", String::class.java)
    private val vpns = field(managerClass, "mVpns")
    private val managerLockdown = field(managerClass, "mLockdownEnabled")
    private val owner = field(vpnClass, "mPackage")
    private val config = field(vpnClass, "mConfig")
    private val connection = field(vpnClass, "mConnection")
    private val runner = field(vpnClass, "mVpnRunner")
    private val alwaysOn = field(vpnClass, "mAlwaysOn")
    private val lockdown = field(vpnClass, "mLockdown")
    private val networkInfo = field(vpnClass, "mNetworkInfo")
    private val configUser = field(configClass, "user")
    // Clients and session checks do not depend on the ROM's system-profile store.
    private val profiles by lazy(LazyThreadSafetyMode.NONE) { Profiles(loader, managerClass) }
    private val startLegacy by lazy(LazyThreadSafetyMode.NONE) {
        vpnClass.getDeclaredMethod("startLegacyVpn", profiles.profileClass, Network::class.java, LinkProperties::class.java)
    }
    private val prepare = vpnClass.getDeclaredMethod("prepare", String::class.java, String::class.java, Int::class.javaPrimitiveType)

    override fun snapshot(): VpnAutoSwitchPolicy.Snapshot = ModuleHelper.guarded(null) {
        withVpn { manager, vpn -> snapshotOf(manager, vpn) }
    } ?: VpnAutoSwitchPolicy.Snapshot(false)

    @Suppress("DEPRECATION") // Android 14's Vpn.updateState publishes terminal IKEv2 failure here.
    private fun snapshotOf(manager: Any, vpn: Any): VpnAutoSwitchPolicy.Snapshot {
        val session = (runner.get(vpn) ?: connection.get(vpn))?.let { token ->
            val pkg = owner.get(vpn) as String
            val target = if (pkg == Settings.LEGACY) Settings.Target("system", config.get(vpn)?.let { configUser.get(it) as? String } ?: "")
                else Settings.Target("app", pkg)
            VpnAutoSwitchPolicy.Session(target, token)
        }
        val state = when ((networkInfo.get(vpn) as NetworkInfo).detailedState) {
            NetworkInfo.DetailedState.CONNECTED -> Connection.CONNECTED
            NetworkInfo.DetailedState.FAILED -> Connection.FAILED
            else -> Connection.CONNECTING
        }
        val protected = managerLockdown.getBoolean(manager) || alwaysOn.getBoolean(vpn) || lockdown.getBoolean(vpn)
        return VpnAutoSwitchPolicy.Snapshot(true, protected, session, state)
    }

    override fun stop(expected: VpnAutoSwitchPolicy.Session): Boolean = ModuleHelper.guarded(false) { identity {
        withVpn { manager, vpn ->
            val current = snapshotOf(manager, vpn)
            if (current.protected || !expected.same(current.session)) false
            else prepare.invoke(vpn, expected.target.let { if (it.kind == "system") Settings.LEGACY else it.id }, Settings.LEGACY, 1) == true
        } ?: false
    } }

    override fun start(target: Settings.Target): VpnAutoSwitchPolicy.Snapshot? = ModuleHelper.guarded(null) { identity {
        if (!target.valid) return@identity null
        if (target.kind == "system") {
            val manager = serviceManager.invoke(null, "vpn_management")?.takeIf(managerClass::isInstance) ?: return@identity null
            // Store I/O and network Binder calls must finish before taking native VPN locks.
            val profile = profiles.load(manager, target.id) ?: return@identity null
            val start = startLegacy
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val network = connectivity.activeNetwork ?: return@identity null
            val egress = connectivity.getLinkProperties(network) ?: return@identity null
            withVpn { manager, vpn ->
                val state = snapshotOf(manager, vpn)
                if (state.protected || state.session != null) return@withVpn null
                start.invoke(vpn, profile, null, egress)
                // The native runner is installed synchronously. Capture it before a manual reconnect can replace it.
                snapshotOf(manager, vpn)
            }
        } else {
            val pm = context.packageManager
            val uid = pm.getApplicationInfo(target.id, 0).uid
            if (uid / 100000 != 0 || context.getSystemService(AppOpsManager::class.java)
                    .checkOpNoThrow("android:activate_vpn", uid, target.id) != AppOpsManager.MODE_ALLOWED) return@identity null
            val intent = clientControlIntent(pm, target.id)
            if (intent != null) {
                val latest = snapshot()
                if (!latest.known || latest.protected || latest.session != null) return@identity null
                context.startActivity(intent)
            } else {
                val services = pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE).setPackage(target.id), PackageManager.GET_META_DATA)
                    .mapNotNull { it.serviceInfo }.filter { it.enabled && it.permission == "android.permission.BIND_VPN_SERVICE" }
                val service = services.singleOrNull() ?: return@identity null
                if (service.metaData?.getBoolean(VpnService.SERVICE_META_DATA_SUPPORTS_ALWAYS_ON, true) == false) return@identity null
                val latest = snapshot()
                if (!latest.known || latest.protected || latest.session != null) return@identity null
                context.startService(Intent(VpnService.SERVICE_INTERFACE).setComponent(ComponentName(target.id, service.name))) ?: return@identity null
            }
            snapshot()
        }
    } }

    /** Only profile identifiers and labels cross IPC. Credentials remain in the system store. */
    fun profiles(): List<Pair<String, String>>? = identity {
        val manager = serviceManager.invoke(null, "vpn_management")?.takeIf(managerClass::isInstance) ?: return@identity null
        profiles.list(manager)
    }

    private class Profiles(loader: ClassLoader, managerClass: Class<*>) {
        val profileClass = Class.forName("com.android.internal.net.VpnProfile", false, loader)
        private val storeClass = Class.forName("com.android.server.connectivity.VpnProfileStore", false, loader)
        private val store = field(managerClass, "mVpnProfileStore")
        private val get = storeClass.getDeclaredMethod("get", String::class.java)
        private val decode = profileClass.getDeclaredMethod("decode", String::class.java, ByteArray::class.java)
        private val type = field(profileClass, "type")

        fun load(manager: Any, key: String): Any? {
            if (key.isBlank() || key.length > 256) return null
            val bytes = get.invoke(store.get(manager), "VPN_$key") as? ByteArray ?: return null
            val profile = decode.invoke(null, key, bytes) ?: return null
            // Android 14's supported system profiles are IKEv2. Do not revive retired protocols.
            return profile.takeIf { type.getInt(it) in 6..9 }
        }

        fun list(manager: Any): List<Pair<String, String>>? {
            val list = storeClass.getDeclaredMethod("list", String::class.java)
            val keys = list.invoke(store.get(manager), "VPN_") as? Array<*> ?: return null
            val name = field(profileClass, "name")
            return keys.take(Settings.MAX_PROFILES).mapNotNull { raw ->
                val key = raw as? String ?: return@mapNotNull null
                val profile = load(manager, key) ?: return@mapNotNull null
                key to (name.get(profile) as String).take(120)
            }
        }
    }

    private fun <T> withVpn(block: (Any, Any) -> T): T? {
        val manager = serviceManager.invoke(null, "vpn_management")?.takeIf(managerClass::isInstance) ?: return null
        val array = vpns.get(manager) as SparseArray<*>
        return synchronized(array) {
            val vpn = array.get(0) ?: return@synchronized null
            synchronized(vpn) { block(manager, vpn) }
        }
    }

    companion object {
        fun clientControlIntent(pm: PackageManager, pkg: String): Intent? {
            val intent = Intent("$pkg.action.START_CLASH").setPackage(pkg).addCategory(Intent.CATEGORY_DEFAULT)
            val activity = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo ?: return null
            if (!activity.exported || !activity.enabled || activity.packageName != pkg) return null
            intent.component = ComponentName(pkg, activity.name)
            // NEW_TASK alone can bring the client's existing task forward. A one-shot control
            // activity must finish back to the triggering app without exposing the client UI.
            if (activity.launchMode == ActivityInfo.LAUNCH_MULTIPLE && activity.flags and ActivityInfo.FLAG_NO_HISTORY != 0) {
                intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            }
            return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }

        fun field(type: Class<*>, name: String): Field = type.getDeclaredField(name).apply { isAccessible = true }
        inline fun <T> identity(block: () -> T): T {
            val token = Binder.clearCallingIdentity()
            try { return block() } finally { Binder.restoreCallingIdentity(token) }
        }
    }
}
