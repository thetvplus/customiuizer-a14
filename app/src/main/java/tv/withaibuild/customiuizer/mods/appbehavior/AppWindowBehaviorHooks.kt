package tv.withaibuild.customiuizer.mods.appbehavior

import android.content.pm.ActivityInfo
import android.os.Handler
import android.view.WindowManager
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.reflect.Field
import java.lang.reflect.Method

/** Window manager owns visibility, ordering, sensor activation and restoration. */
internal object AppWindowBehaviorHooks {
    private const val FINISH_LAYOUT_REDO_CONFIG = 0x2
    @Volatile private var policy = AppBehaviorPolicy()

    fun install(loader: ClassLoader) {
        val prefs = MainModule.mPrefs.getAll()
        val rotation = prefs[AppBehaviorPolicy.PREFIX + "rotation"] == true
        val brightness = prefs[AppBehaviorPolicy.PREFIX + "brightness"] == true ||
            prefs[AppBehaviorPolicy.PREFIX + "block"] == true
        if (!rotation && !brightness) return
        val handles = ArrayList<tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker>()
        val handler = XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.android.internal.os.BackgroundThread", loader), "getHandler") as Handler
        val common = CommonAccess(loader)
        val rotationInstalled: Boolean
        val brightnessInstalled: Boolean
        try {
            rotationInstalled = rotation && ModuleHelper.guarded(false) {
                val access = WindowAccess(loader, true, common)
                handles.add(checkNotNull(ModuleHelper.hookMethod(checkNotNull(access.orientation), object : MethodHook() {
                    override fun after(callback: AfterHookCallback) = ModuleHelper.guarded {
                        if (callback.getThrowable() != null) return@guarded
                        val record = callback.getThisObject() ?: return@guarded
                        val cfg = policy
                        if (cfg.rotation.isEmpty()) return@guarded
                        val pkg = access.pkg.get(record) as String
                        val requested = callback.getResult() as Int
                        val target = cfg.orientation(pkg, requested)
                        if (target != requested && access.eligible(record)) callback.setResult(target)
                    }
                })))
            }
            brightnessInstalled = brightness && ModuleHelper.guarded(false) {
                val access = WindowAccess(loader, false, common)
                handles.add(checkNotNull(ModuleHelper.hookMethod(checkNotNull(access.handleWindow), object : MethodHook() {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val cfg = policy
                        if (cfg.brightness.isEmpty() && cfg.blocked.isEmpty()) return chain.proceed()
                        var target = 0f
                        val attrs = ModuleHelper.guarded<WindowManager.LayoutParams?>(null) {
                            val window = chain.getArg(0) ?: return@guarded null
                            val record = checkNotNull(access.activity).get(window) ?: return@guarded null
                            val pkg = access.pkg.get(record) as String
                            if (pkg !in cfg.brightness && pkg !in cfg.blocked) return@guarded null
                            if (!access.eligible(record)) return@guarded null
                            val params = checkNotNull(access.attrs).get(window) as WindowManager.LayoutParams
                            val info = checkNotNull(access.info).get(record) as ActivityInfo
                            target = cfg.brightness(pkg, info.name, params.screenBrightness)
                            params
                        } ?: return chain.proceed()
                        return withBrightness(attrs, target, chain.thisObject, access.brightnessOverride) { chain.proceed() }
                    }
                })))
            }
        } catch (error: Throwable) {
            handles.asReversed().forEach { ModuleHelper.guarded { it.unhook() } }
            throw error
        }
        check(rotationInstalled || brightnessInstalled) { "No enabled app-window capability could be installed" }
        fun readPolicy() = AppBehaviorPolicy.read(MainModule.mPrefs, rotationInstalled, brightnessInstalled)
        policy = readPolicy()
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null && (!key.startsWith(AppBehaviorPolicy.PREFIX) ||
                    key == AppBehaviorPolicy.PREFIX + "volume" || key == AppBehaviorPolicy.PREFIX + "volume_apps")) return
                handler.post { ModuleHelper.guarded {
                    val next = readPolicy()
                    val previous = policy
                    if (next == previous) return@guarded
                    policy = next
                    common.refresh(next.rotation != previous.rotation)
                } }
            }
        })
    }

    internal inline fun <T> withBrightness(
        attrs: WindowManager.LayoutParams, target: Float, root: Any?, brightnessOverride: Field?, block: () -> T,
    ): T {
        val raw = attrs.screenBrightness
        if (raw == target) return block()
        if (raw >= 0f && target >= 0f && root != null && brightnessOverride != null) {
            // HyperOS compares the real request with the user's manual adjustment. Only change
            // the result if this window won the previously unclaimed override under the WM lock.
            val unclaimed = ModuleHelper.guarded(false) { brightnessOverride.getFloat(root).isNaN() }
            val result = block()
            if (unclaimed) ModuleHelper.guarded {
                if (brightnessOverride.getFloat(root) == raw) brightnessOverride.setFloat(root, target)
            }
            return result
        }
        // Adding or suppressing a request must go through the native visibility and ordering checks.
        attrs.screenBrightness = target
        try { return block() } finally { attrs.screenBrightness = raw }
    }

    /** Only resolve the display's configuration flag when rotation rules actually change. */
    private class CommonAccess(loader: ClassLoader) {
        val record = Class.forName("com.android.server.wm.ActivityRecord", false, loader)
        private val wmClass = Class.forName("com.android.server.wm.WindowManagerService", false, loader)
        val pkg = field(record, "packageName")
        val user = field(record, "mUserId")
        val multi = method(record, "inMultiWindowMode")
        val display = method(record, "getDisplayId")
        private val globalLock = field(wmClass, "mGlobalLock")
        private val traverse = method(wmClass, "requestTraversal")
        private val getService = XposedHelpers.findMethodExact("android.os.ServiceManager", loader, "getService", String::class.java)

        fun refresh(rotate: Boolean) {
            // A newly selected foreground app may never have matched either hook.
            val wm = getService.invoke(null, "window")?.takeIf(wmClass::isInstance) ?: return
            synchronized(checkNotNull(globalLock.get(wm))) {
                if (rotate) ModuleHelper.guarded {
                    // updateRotation() uses mLastOrientation. Let the normal layout pass ask the app again.
                    val display = method(wmClass, "getDefaultDisplayContentLocked").invoke(wm) ?: return@guarded
                    val pending = field(display.javaClass, "pendingLayoutChanges")
                    pending.setInt(display, pending.getInt(display) or FINISH_LAYOUT_REDO_CONFIG)
                }
                traverse.invoke(wm)
            }
        }
    }

    private class WindowAccess(loader: ClassLoader, rotation: Boolean, common: CommonAccess) {
        private val record = common.record
        private val window = if (rotation) null else Class.forName("com.android.server.wm.WindowState", false, loader)
        private val root = if (rotation) null else Class.forName("com.android.server.wm.RootWindowContainer", false, loader)
        val pkg = common.pkg
        val info = if (rotation) null else field(record, "info")
        private val user = common.user
        private val multi = common.multi
        private val display = common.display
        val activity = if (rotation) null else field(checkNotNull(window), "mActivityRecord")
        val attrs = if (rotation) null else field(checkNotNull(window), "mAttrs")
        val brightnessOverride = root?.let { XposedHelpers.findFieldIfExists(it, "mScreenBrightnessOverride") }
        val orientation = if (rotation) method(record, "getOrientation", Int::class.javaPrimitiveType!!) else null
        val handleWindow = if (rotation) null else method(checkNotNull(root), "handleNotObscuredLocked", checkNotNull(window), Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
        fun eligible(value: Any): Boolean = user.getInt(value) == 0 && display.invoke(value) == 0 && multi.invoke(value) == false
    }

    internal fun field(type: Class<*>, name: String): Field {
        var current: Class<*>? = type
        while (current != null) {
            try { return current.getDeclaredField(name).apply { isAccessible = true } }
            catch (_: NoSuchFieldException) { current = current.superclass }
        }
        throw NoSuchFieldException("${type.name}.$name")
    }

    internal fun method(type: Class<*>, name: String, vararg args: Class<*>): Method {
        var current: Class<*>? = type
        while (current != null) {
            try { return current.getDeclaredMethod(name, *args).apply { isAccessible = true } }
            catch (_: NoSuchMethodException) { current = current.superclass }
        }
        throw NoSuchMethodException("${type.name}.$name")
    }
}
