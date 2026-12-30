package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import io.github.libxposed.api.XposedInterface.Chain
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.util.WeakHashMap

internal object QsToggleToast : ModuleHelper.PreferenceObserver {
    const val PREF_KEY = "system_cc_tile_toggle_toast"
    private const val MAX_DELAY_MS = 3500L
    private class Tap(val wasOn: Boolean, val expires: Long)
    // The same map owns taps and posted feedback until the preference is turned off.
    @Volatile private var activeTaps: WeakHashMap<Any, Tap>? = null

    @Synchronized
    override fun onChange(key: String?) {
        if (key != null && key != PREF_KEY) return
        if (!MainModule.mPrefs.getBoolean(PREF_KEY)) activeTaps = null
        else if (activeTaps == null) activeTaps = WeakHashMap()
    }

    fun install(param: PackageReadyParam): FeatureInstallResult {
        val loader = param.classLoader
        val tile = XposedHelpers.findClass("com.android.systemui.qs.tileimpl.QSTileImpl", loader)
        val booleanState = XposedHelpers.findClass("com.android.systemui.plugins.qs.QSTile\$BooleanState", loader)
        val getState = tile.getMethod("getState")
        val label = tile.getMethod("getTileLabel")
        val context = XposedHelpers.findField(tile, "mContext")
        val value = XposedHelpers.findField(booleanState, "value")
        val transient = XposedHelpers.findFieldIfExists(booleanState, "isTransient")
        val disabledByPolicy = XposedHelpers.findFieldIfExists(booleanState, "disabledByPolicy")
        val main = Handler(Looper.getMainLooper())
        var toast: Toast? = null
        val installed = PreparedHookBatch().install(listOf(
            tile.getDeclaredMethod("click", View::class.java) to object : MethodHook() {
                override fun intercept(chain: Chain): Any? {
                    val pending = activeTaps ?: return chain.proceed()
                    val instance = chain.thisObject ?: return chain.proceed()
                    val tap = ModuleHelper.guarded<Tap?>(null) {
                        val before = getState.invoke(instance)
                        // A policy-managed click opens the native admin details instead of toggling.
                        if (!booleanState.isInstance(before) || disabledByPolicy?.getBoolean(before) == true) null
                        else Tap(value.getBoolean(before), SystemClock.uptimeMillis() + MAX_DELAY_MS)
                    }
                    synchronized(pending) {
                        if (tap == null) pending.remove(instance) else pending[instance] = tap
                    }
                    if (tap == null) return chain.proceed()
                    try {
                        return chain.proceed()
                    } catch (error: Throwable) {
                        synchronized(pending) { pending.remove(instance, tap) }
                        throw error
                    }
                }
            },
            tile.getDeclaredMethod("handleRefreshState", Any::class.java) to object : MethodHook() {
                override fun intercept(chain: Chain): Any? {
                    val pending = activeTaps ?: return chain.proceed()
                    val result = chain.proceed()
                    val instance = chain.thisObject ?: return result
                    val tap = synchronized(pending) {
                        val recent = pending[instance] ?: return result
                        if (recent.expires < SystemClock.uptimeMillis()) {
                            pending.remove(instance)
                            return result
                        }
                        recent
                    }
                    ModuleHelper.guarded {
                        val next = getState.invoke(instance)
                        if (!booleanState.isInstance(next) || disabledByPolicy?.getBoolean(next) == true) {
                            synchronized(pending) { pending.remove(instance, tap) }
                            return@guarded
                        }
                        if (transient?.getBoolean(next) == true) return@guarded
                        val isOn = value.getBoolean(next)
                        if (tap.wasOn == isOn) return@guarded
                        val consumed = synchronized(pending) { pending.remove(instance, tap) }
                        if (!consumed || activeTaps !== pending) return@guarded
                        val name = label.invoke(instance) as? CharSequence ?: return@guarded
                        if (name.isBlank()) return@guarded
                        val tileContext = context.get(instance) as Context
                        val app = tileContext.applicationContext ?: tileContext
                        main.post {
                            if (activeTaps !== pending || tap.expires < SystemClock.uptimeMillis()) return@post
                            ModuleHelper.guarded {
                                val text = ModuleHelper.getModuleRes(app).getString(
                                    if (isOn) R.string.system_cc_tile_state_on else R.string.system_cc_tile_state_off, name)
                                toast?.cancel()
                                toast = Toast.makeText(app, text, Toast.LENGTH_SHORT).also(Toast::show)
                            }
                        }
                    }
                    return result
                }
            },
        ))
        if (installed.isActive) {
            ModuleHelper.observePreferenceChange(this)
            onChange(null)
        }
        return installed
    }
}
