package tv.withaibuild.customiuizer.mods

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.IBinder
import android.os.Process
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.appbehavior.AppWindowBehaviorHooks.field
import tv.withaibuild.customiuizer.mods.appbehavior.AppWindowBehaviorHooks.method
import tv.withaibuild.customiuizer.mods.utils.ContextResolver
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchHooks.backgroundHandler

internal object CardNfcHooks {
    private const val KEY = "system_card_nfc"
    const val PACKAGE = "com.miui.tsmclient"
    const val ACTIVITY = "$PACKAGE.ui.quick.DoubleClickActivity"

    fun install(loader: ClassLoader) {
        val record = Class.forName("com.android.server.wm.ActivityRecord", false, loader)
        val state = Class.forName("com.android.server.wm.ActivityRecord\$State", false, loader)
        val setState = method(record, "setState", state, String::class.java)
        val current = field(record, "mState")
        val info = field(record, "info")
        val token = field(record, "token")
        val user = field(record, "mUserId")
        val launchedBy = field(record, "launchedFromUid")
        val handler = backgroundHandler(loader)
        val currentUser = method(ActivityManager::class.java, "getCurrentUser")
        val runtime = object : PreferenceObserverRegistry.PreferenceObserver {
            @Volatile var enabled = false
            private var session: CardNfcSession? = null

            override fun onChange(key: String?) {
                if (key != null && key != KEY) return
                val active = MainModule.mPrefs.getBoolean(KEY)
                if (enabled == active) return
                enabled = active
                if (!active) handler.post { ModuleHelper.guarded { session?.leave() } }
            }

            fun update(id: IBinder, entering: Boolean) {
                handler.post {
                    ModuleHelper.guarded {
                        if (!entering) session?.leave(id)
                        else if (enabled && currentUser.invoke(null) == 0) {
                            val active = session ?: ContextResolver.findContext(null)?.let {
                                CardNfcSession(it, handler).also { created -> session = created }
                            }
                            active?.enter(id)
                        }
                    }
                }
            }
        }
        val hook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                if (!runtime.enabled) return result
                val next = chain.getArg(0) as? Enum<*> ?: return result
                // PAUSED can be the notification shade. Wait until the card is actually hidden.
                val entering = when (next.name) {
                    "RESUMED" -> true
                    "STOPPED", "FINISHING", "DESTROYING", "DESTROYED" -> false
                    else -> return result
                }
                ModuleHelper.guarded {
                    val owner = chain.thisObject ?: return@guarded
                    val activity = info.get(owner) as? ActivityInfo ?: return@guarded
                    if (activity.name != ACTIVITY || activity.packageName != PACKAGE || user.getInt(owner) != 0 ||
                        current.get(owner) !== next) return@guarded
                    // The page is exported. An arbitrary app launching it must not turn on a radio.
                    if (entering && !trustedLaunch(activity.applicationInfo, launchedBy.getInt(owner))) return@guarded
                    val id = token.get(owner) as? IBinder ?: return@guarded
                    runtime.update(id, entering)
                }
                return result
            }
        }
        checkNotNull(ModuleHelper.hookMethod(setState, hook))
        PreferenceObserverRegistry.observePreferenceChange(runtime)
        runtime.onChange(null)
    }

    internal fun trustedLaunch(app: ApplicationInfo, uid: Int) =
        app.flags and ApplicationInfo.FLAG_SYSTEM != 0 && (uid == Process.SYSTEM_UID || uid == app.uid)
}

/** Confined to the system background handler. The singleInstance page owns at most one enable. */
internal class CardNfcSession(private val context: Context, private val handler: Handler) {
    private companion object { const val USER_SWITCHED = "android.intent.action.USER_SWITCHED" }
    private val state = method(NfcAdapter::class.java, "getAdapterState")
    private val enable = method(NfcAdapter::class.java, "enable")
    private val disable = method(NfcAdapter::class.java, "disable")
    private var visible: IBinder? = null
    private var owned: Activation? = null

    fun enter(token: IBinder) {
        if (visible === token) return
        visible = token
        if (owned != null) return
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return
        if (state.invoke(adapter) != NfcAdapter.STATE_OFF) return
        val request = Activation(adapter)
        context.registerReceiver(request, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED).apply {
            addAction(USER_SWITCHED)
        }, android.Manifest.permission.WRITE_SECURE_SETTINGS, handler, Context.RECEIVER_EXPORTED)
        try {
            if (enable.invoke(adapter) == true) owned = request
        } finally {
            if (owned !== request) context.unregisterReceiver(request)
        }
    }

    fun leave(token: IBinder? = null) {
        if (token != null && visible !== token) return
        visible = null
        val request = owned ?: return
        request.release()
        // The NFC service serializes enable/disable. A quick exit can precede the first ON broadcast.
        disable.invoke(request.adapter)
    }

    private inner class Activation(val adapter: NfcAdapter) : BroadcastReceiver() {
        fun release() {
            owned = null
            context.unregisterReceiver(this)
        }

        override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
            if (owned !== this) return@guarded
            if (intent.action == USER_SWITCHED) {
                visible = null
                release()
            } else when (intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, -1)) {
                NfcAdapter.STATE_TURNING_OFF, NfcAdapter.STATE_OFF -> release()
            }
        }
    }
}
