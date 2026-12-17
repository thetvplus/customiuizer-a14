package tv.withaibuild.customiuizer.mods

import android.animation.ValueAnimator
import android.os.IBinder
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/**
 * Launcher animation and wallpaper hooks.
 * Spring stiffness, unlock animations, the legacy launch animation, and
 * wallpaper scale and colour mode.
 */
object LauncherAnimationHooks {

    internal fun scaleStiffness(stiffness: Float, scale: Float): Float {
        if (!stiffness.isFinite() || stiffness <= 0f || !scale.isFinite() || scale < 0f) return stiffness
        val duration = if (scale == 0f) .01 else scale.toDouble()
        // Spring frequency is sqrt(k); duration therefore needs inverse-square stiffness.
        return (stiffness / (duration * duration)).coerceAtMost(Float.MAX_VALUE.toDouble()).toFloat()
    }

    @JvmStatic
    fun FixAnimHook(lpparam: PackageReadyParam) {
        LauncherCompatibility.observe()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.animate.SpringAnimator", lpparam.classLoader, "getSpringForce",
            Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val scale = ValueAnimator.getDurationScale()
                if (scale == 1.0f) return chain.proceed()
                if (!LauncherCompatibility.fixAnim) return chain.proceed()
                val original = chain.getArg(2) as Float
                val updated = scaleStiffness(original, scale)
                if (updated == original) return chain.proceed()
                val args = XposedHelpers.getArgsArray(chain); args[2] = updated
                return chain.proceed(args)
            }
        })
    }

    @JvmStatic
    fun NoUnlockAnimationHook(lpparam: PackageReadyParam) {
        ModuleHelper.hookAllMethods("com.miui.launcher.utils.MiuiSettingsUtils", lpparam.classLoader, "isSystemAnimationOpen", HookerClassHelper.returnConstant(false))
    }

    @JvmStatic
    fun UseOldLaunchAnimationHook(lpparam: PackageReadyParam) {
        ModuleHelper.hookAllMethods("com.miui.home.recents.QuickstepAppTransitionManagerImpl", lpparam.classLoader, "hasControlRemoteAppTransitionPermission", HookerClassHelper.returnConstant(false))
    }

    private const val PREF_LAUNCHER_WALLPAPER_SCALE = "launcher_disable_wallpaperscale"
    private const val PREF_RECENTS_WALLPAPER_SCALE = "system_recents_disable_wallpaperscale"
    private const val PREF_WALLPAPER_COLOR_MODE = "launcher_wallpaper_colormode"

    /**
     * Wallpaper zoom is applied from recents and app-open/close callbacks. Snapshot the two
     * preference keys so those paths do not hit the preference map, and so toggling one key
     * cannot leave the other key's intent stuck in a recents-session flag.
     */
    @Volatile
    private var suppressLauncherWallpaperZoom = false

    @Volatile
    private var disableLauncherWallpaperScale = false

    @Volatile
    private var wallpaperColorMode = 1

    // WallpaperT owns the unlock animation. The recents-only switch never overrides it.
    internal object UnlockWallpaperScale : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? =
            if (disableLauncherWallpaperScale) true else chain.proceed()
    }

    @JvmStatic
    fun DisableUnlockWallpaperScale(lpparam: PackageReadyParam): FeatureInstallResult {
        val method = XposedHelpers.findMethodExactIfExists(
            "com.miui.miwallpaper.manager.WallpaperServiceController", lpparam.classLoader,
            "noNeedDesktopWallpaperScaleAnim"
        ) ?: return FeatureInstallResult.FAILED_PERMANENT
        if (method.returnType != java.lang.Boolean.TYPE || Modifier.isStatic(method.modifiers)) {
            return FeatureInstallResult.FAILED_PERMANENT
        }
        installWallpaperZoomSnapshot()
        return if (ModuleHelper.hookMethod(method, UnlockWallpaperScale) != null) FeatureInstallResult.INSTALLED
        else FeatureInstallResult.FAILED_TRANSIENT
    }

    internal object WallpaperZoomOut : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (!suppressLauncherWallpaperZoom || chain.getArg(1) == 0f) return chain.proceed()
            return chain.proceed(arrayOf(chain.getArg(0), 0f))
        }
    }

    @JvmStatic
    fun DisableLauncherWallpaperScale(lpparam: PackageReadyParam): FeatureInstallResult {
        installWallpaperZoomSnapshot()
        val loader = lpparam.classLoader
        // Both MIUI WallpaperElement and POCO WallpaperZoomManager reflect this exact API.
        // Do not hook the Binder proxy a second time or rewrite the ROM's final ZOOM_ENABLED.
        fun clampAt(owner: String) = ModuleHelper.findAndHookMethodSilently(
            owner, loader, "setWallpaperZoomOut", IBinder::class.java, java.lang.Float.TYPE, WallpaperZoomOut
        )
        if (!clampAt("android.app.WallpaperManager") && !clampAt("android.view.IWindowSession\$Stub\$Proxy")) {
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        ModuleHelper.findAndHookMethodSilently(
            "com.miui.home.launcher.wallpaper.WallpaperZoomManager", loader, "animateWallpaperZoom",
            java.lang.Boolean.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? =
                    if (suppressLauncherWallpaperZoom) null else chain.proceed()
            }
        )
        ModuleHelper.findAndHookMethodSilently(
            "com.miui.home.recents.DimLayer", loader, "isSupportDim", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? =
                    if (disableLauncherWallpaperScale) false else chain.proceed()
            }
        )
        return FeatureInstallResult.INSTALLED
    }

    private object WallpaperPreferences : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) {
            if (key == null || key == PREF_LAUNCHER_WALLPAPER_SCALE ||
                key == PREF_RECENTS_WALLPAPER_SCALE || key == PREF_WALLPAPER_COLOR_MODE
            ) refreshWallpaperZoomPreferences()
        }
    }

    @JvmStatic
    internal fun installWallpaperZoomSnapshot() {
        ModuleHelper.observePreferenceChange(WallpaperPreferences)
        refreshWallpaperZoomPreferences()
    }

    private fun refreshWallpaperZoomPreferences() {
        val prefs = MainModule.mPrefs
        val launcher = prefs.getBoolean(PREF_LAUNCHER_WALLPAPER_SCALE)
        disableLauncherWallpaperScale = launcher
        suppressLauncherWallpaperZoom = launcher || prefs.getBoolean(PREF_RECENTS_WALLPAPER_SCALE)
        wallpaperColorMode = prefs.getStringAsInt(PREF_WALLPAPER_COLOR_MODE, 1)
    }

    @JvmStatic
    fun WallpaperColorModeHook(lpparam: PackageReadyParam) {
        installWallpaperZoomSnapshot()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.WallpaperUtils", lpparam.classLoader, "setCurrentStatusBarAreaColorMode", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    val v = wallpaperColorMode
                    if (v <= 1) return XposedHelpers.proceedOrThrow(chain, null)
                    val colorMode = if (v == 2) 2 else 0
                    if (chain.getArg(0) == colorMode) return XposedHelpers.proceedOrThrow(chain, null)
                    val args = XposedHelpers.getArgsArray(chain)
                    args[0] = colorMode
                    result = chain.proceed(args)
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.WallpaperUtils", lpparam.classLoader, "setCurrentWallpaperColorMode", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    val v = wallpaperColorMode
                    if (v <= 1) return XposedHelpers.proceedOrThrow(chain, null)
                    val colorMode = if (v == 2) 2 else 0
                    if (chain.getArg(0) == colorMode) return XposedHelpers.proceedOrThrow(chain, null)
                    val args = XposedHelpers.getArgsArray(chain)
                    args[0] = colorMode
                    result = chain.proceed(args)
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

}
