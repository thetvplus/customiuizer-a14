package tv.withaibuild.customiuizer.mods.vpn

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Handler
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ContextResolver
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.NetworkDecision
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings as Settings
import java.util.concurrent.atomic.AtomicBoolean

/** Observe primary-user task transitions. Run VPN work on the system background handler. */
internal object VpnAutoSwitchHooks {
    @Volatile private var options: Settings.Options? = null
    @Volatile private var runtime: Runtime? = null
    @Volatile var status = "UNAVAILABLE"
        private set

    /** Includes a retiring asynchronous client start after application rules were disabled. */
    internal fun busyForWifi(): Boolean = options?.enabled == true || runtime != null

    /** Settings can return from a permission grant without changing any preference or network. */
    internal fun refreshWifiAccess(reply: Runnable): Boolean = runtime?.refreshWifiAccess(reply) == true

    fun install(loader: ClassLoader) {
        val activity = Class.forName("com.android.server.wm.ActivityRecord", false, loader)
        val state = Class.forName("com.android.server.wm.ActivityRecord\$State", false, loader)
        val task = Class.forName("com.android.server.wm.Task", false, loader)
        val vpn = Class.forName("com.android.server.connectivity.Vpn", false, loader)
        val resumed = checkNotNull(state.enumConstants) { "ActivityRecord.State is not an enum" }
            .singleOrNull { (it as Enum<*>).name == "RESUMED" }
            ?: error("ActivityRecord.State is missing RESUMED")
        val pkgField = VpnAutoSwitchAccess.field(activity, "packageName")
        val userField = VpnAutoSwitchAccess.field(activity, "mUserId")
        val activityState = VpnAutoSwitchAccess.field(activity, "mState")
        val taskId = VpnAutoSwitchAccess.field(task, "mTaskId")
        val taskUser = VpnAutoSwitchAccess.field(task, "mUserId")
        val vpnUser = VpnAutoSwitchAccess.field(vpn, "mUserId")
        val getTask = activity.getDeclaredMethod("getTask").apply { isAccessible = true }
        val resumeMethod = activity.getDeclaredMethod("setState", state, String::class.java).apply { isAccessible = true }
        val removeMethod = task.getDeclaredMethod("removedFromRecents").apply { isAccessible = true }
        val updateMethod = vpn.getDeclaredMethod("updateState", Class.forName("android.net.NetworkInfo\$DetailedState", false, loader), String::class.java)
            .apply { isAccessible = true }
        val handler = backgroundHandler(loader)
        val installed = ArrayList<CustomMethodUnhooker>()
        try {
            fun hook(method: java.lang.reflect.Method, callback: MethodHook) {
                installed.add(checkNotNull(ModuleHelper.hookMethod(method, callback)))
            }
            hook(resumeMethod, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val config = options
                    if (config?.configured != true || chain.getArg(0) !== resumed) return chain.proceed()
                    val record = chain.thisObject ?: return chain.proceed()
                    // setState also runs when already RESUMED. Retry only on a real transition.
                    val pkg = ModuleHelper.guarded<String?>(null) {
                        val name = pkgField.get(record) as? String
                        if (name != null && name in config.apps && userField.getInt(record) == 0 &&
                            activityState.get(record) !== resumed) name else null
                    }
                    val result = chain.proceed()
                    if (pkg != null) ModuleHelper.guarded {
                        if (activityState.get(record) !== resumed) return@guarded
                        val nativeTask = getTask.invoke(record) ?: return@guarded
                        val id = taskId.getInt(nativeTask)
                        handler.post { ModuleHelper.guarded {
                            val latest = options ?: return@guarded
                            if (!latest.acceptsResumeFrom(config, pkg)) return@guarded
                            current(latest, loader, handler)?.let {
                                if (it.policy.resumed(pkg, 0, id, nativeTask)) it.check()
                            }
                        } }
                    }
                    return result
                }
            })
            hook(removeMethod, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    if (options?.configured != true) return result
                    ModuleHelper.guarded {
                        val removed = chain.thisObject ?: return@guarded
                        if (taskUser.getInt(removed) != 0) return@guarded
                        val id = taskId.getInt(removed)
                        handler.post { ModuleHelper.guarded {
                            runtime?.let {
                                if (it.policy.removed(id, 0, SystemClock.elapsedRealtime(), removed)) it.check()
                            }
                        } }
                    }
                    return result
                }
            })
            hook(updateMethod, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    val value = runtime ?: return result
                    ModuleHelper.guarded {
                        if (vpnUser.getInt(chain.thisObject) == 0) value.signal()
                    }
                    return result
                }
            })
        } catch (failure: Throwable) {
            installed.asReversed().forEach { ModuleHelper.guarded { it.unhook() } }
            throw failure
        }
        val initial = MainModule.mPrefs.getAll()
        options = Settings.Options.read(MainModule.mPrefs)
        status = if (options?.enabled == true) "READY" else "DISABLED"
        val observer = object : PreferenceObserverRegistry.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null && !key.startsWith(Settings.PREFIX)) return
                handler.post { ModuleHelper.guarded {
                    // Read at delivery time so reordered listener threads cannot restore an older snapshot.
                    val updated = Settings.Options.read(MainModule.mPrefs)
                    if (updated == options) return@guarded
                    options = updated
                    runtime?.check(updated)
                    if (runtime == null) status = if (updated.enabled) "READY" else "DISABLED"
                } }
            }
        }
        PreferenceObserverRegistry.observePreferenceChange(observer)
        if (initial !== MainModule.mPrefs.getAll()) observer.onChange(null)
    }

    private fun current(config: Settings.Options, loader: ClassLoader, handler: Handler): Runtime? {
        if (options !== config || !config.configured) return null
        runtime?.let { return it }
        val context = ContextResolver.findContext(null) ?: return null
        return Runtime(context, loader, config, handler).also { it.start(); runtime = it }
    }

    internal fun backgroundHandler(loader: ClassLoader): Handler = XposedHelpers.callStaticMethod(
        XposedHelpers.findClass("com.android.internal.os.BackgroundThread", loader), "getHandler") as Handler

    private class Runtime(private val context: Context, loader: ClassLoader, config: Settings.Options, private val handler: Handler) {
        private val coordinator = VpnAutoSwitchCoordinator(config, VpnAutoSwitchAccess(context, loader))
        val policy: VpnAutoSwitchPolicy get() = coordinator.policy
        private var networks: VpnNetworkMonitor? = null
        private val currentUser = ActivityManager::class.java.getDeclaredMethod("getCurrentUser")
        @Volatile private var closed = false
        private val queued = AtomicBoolean()
        private val reconcile = Runnable { queued.set(false); ModuleHelper.guarded { check() } }
        private val timer = Runnable { ModuleHelper.guarded { check() } }
        private val userSwitch = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // A different user's session must never inherit primary-user app tracking.
                if (intent.action == "android.intent.action.USER_SWITCHED") handler.post { ModuleHelper.guarded {
                    close()
                } }
                if (intent.action == LocationManager.MODE_CHANGED_ACTION) handler.post { ModuleHelper.guarded {
                    refreshWifiAccess()
                } }
            }
        }

        fun start() {
            check(ModuleHelper.registerModuleReceiver(context, "vpnAutoUserSwitch", userSwitch,
                IntentFilter("android.intent.action.USER_SWITCHED").apply { addAction(LocationManager.MODE_CHANGED_ACTION) },
                Context.RECEIVER_NOT_EXPORTED))
        }

        fun refreshWifiAccess(reply: Runnable? = null): Boolean {
            if (policy.options.networkRules.needsIdentity && networks?.refreshWifiAccess() == true) check()
            // An owned VPN can still be disconnected by the first unredacted Wi-Fi callback.
            return reply != null && !closed && networks?.awaitInitialIdentity(reply) == true
        }

        private fun networkDecision(): NetworkDecision {
            val rules = policy.options.networkRules
            val fixed = if (!policy.options.configured || !policy.active || (!policy.hasTasks && !policy.options.autoClose))
                NetworkDecision.ALLOW else rules.fixedDecision()
            if (fixed != null) {
                networks?.close()
                networks = null
                return fixed
            }
            return ModuleHelper.guarded(NetworkDecision.WAIT) {
                val monitor = networks ?: VpnNetworkMonitor(context, handler) { decision ->
                    coordinator.observeRoute(decision)
                    signal()
                }.also { networks = it }
                monitor.decision(rules)
            }
        }

        fun signal() {
            if (!closed && queued.compareAndSet(false, true) && !handler.post(reconcile)) queued.set(false)
        }

        fun check(updated: Settings.Options? = null) {
            if (closed) return
            if (!ModuleHelper.guarded(false) { currentUser.invoke(null) == 0 }) {
                close()
                status = "UNAVAILABLE"
                return
            }
            val startedAt = SystemClock.elapsedRealtime()
            if (updated != null) coordinator.configure(updated, startedAt)
            val next = coordinator.reconcile(startedAt, networkDecision())
            status = coordinator.status.name
            if (!coordinator.active) return close()
            handler.removeCallbacks(timer)
            next?.let { handler.postDelayed(timer, (it - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0L)) }
        }

        private fun close() {
            if (closed) return
            closed = true
            if (runtime === this) runtime = null
            handler.removeCallbacks(reconcile)
            handler.removeCallbacks(timer)
            coordinator.abandon()
            networks?.close()
            networks = null
            ModuleHelper.unregisterModuleReceiver("vpnAutoUserSwitch", userSwitch)
        }
    }
}
