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

internal object QsToggleToast {
    const val PREF_KEY = "system_cc_tile_toggle_toast"
    private const val MAX_DELAY_MS = 3500L
    private data class Tap(val wasOn: Boolean, val expires: Long)

    fun install(param: PackageReadyParam): FeatureInstallResult {
        val loader = param.classLoader
        val tile = XposedHelpers.findClass("com.android.systemui.qs.tileimpl.QSTileImpl", loader)
        val booleanState = XposedHelpers.findClass("com.android.systemui.plugins.qs.QSTile\$BooleanState", loader)
        val getState = tile.getMethod("getState")
        val label = tile.getMethod("getTileLabel")
        val context = XposedHelpers.findField(tile, "mContext")
        val value = XposedHelpers.findField(booleanState, "value")
        val transient = XposedHelpers.findFieldIfExists(booleanState, "isTransient")
        val main = Handler(Looper.getMainLooper())
        val pending = WeakHashMap<Any, Tap>()
        var toast: Toast? = null
        return PreparedHookBatch().install(listOf(
            tile.getDeclaredMethod("click", View::class.java) to object : MethodHook() {
                override fun intercept(chain: Chain): Any? {
                    val instance = chain.thisObject
                    if (instance != null && MainModule.mPrefs.getBoolean(PREF_KEY)) {
                        ModuleHelper.guarded {
                            val before = getState.invoke(instance)
                            if (booleanState.isInstance(before)) synchronized(pending) {
                                pending[instance] = Tap(value.getBoolean(before), SystemClock.uptimeMillis() + MAX_DELAY_MS)
                            }
                        }
                    }
                    return chain.proceed()
                }
            },
            tile.getDeclaredMethod("handleRefreshState", Any::class.java) to object : MethodHook() {
                override fun intercept(chain: Chain): Any? {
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
                        if (!booleanState.isInstance(next) || transient?.getBoolean(next) == true) return@guarded
                        val isOn = value.getBoolean(next)
                        if (tap.wasOn == isOn) return@guarded
                        val consumed = synchronized(pending) { pending.remove(instance, tap) }
                        if (!consumed || !MainModule.mPrefs.getBoolean(PREF_KEY)) return@guarded
                        val name = label.invoke(instance) as? CharSequence ?: return@guarded
                        if (name.isBlank()) return@guarded
                        val tileContext = context.get(instance) as Context
                        val app = tileContext.applicationContext ?: tileContext
                        main.post {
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
    }
}
