package tv.withaibuild.customiuizer.mods

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.res.Resources
import android.graphics.Rect
import android.os.Handler
import android.os.Message
import android.view.View
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.HookUtils

/**
 * Workspace layout hooks.
 * Grid limits, dock geometry, cell and widget spacing, page indicator, and
 * infinite scroll.
 */
object LauncherLayoutHooks {

    @Volatile
    private var hideSeekPointsEdit = false

    @Volatile
    private var horizWidgetMargin = 0

    private var layoutObserverRegistered = false

    internal fun refreshLayoutSnapshot() {
        val prefs = MainModule.mPrefs
        hideSeekPointsEdit = prefs.getBoolean("launcher_hideseekpoints_edit")
        horizWidgetMargin = prefs.getInt("launcher_horizwidgetmargin", 0).coerceIn(0, 41)
    }

    private fun installLayoutSnapshot() {
        refreshLayoutSnapshot()
        if (layoutObserverRegistered) return
        layoutObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == "launcher_hideseekpoints_edit" || key == "launcher_horizwidgetmargin") {
                    refreshLayoutSnapshot()
                }
            }
        })
    }

    @JvmStatic
    fun HideSeekPointsHook(lpparam: PackageReadyParam) {
        installLayoutSnapshot()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.pageindicators.AllAppsIndicator", lpparam.classLoader, "shouldHide", HookerClassHelper.returnConstant(true))
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.pageindicators.AllAppsIndicator", lpparam.classLoader, "hideAllAppsArrow", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val mLauncher = XposedHelpers.getObjectField(thisObject, "mLauncher")
                    if (mLauncher == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val workspace = XposedHelpers.getObjectField(mLauncher, "mWorkspace") as View
                    val isInEditingMode = XposedHelpers.callMethod(workspace, "isInNormalEditingMode") as Boolean
                    val mContext = workspace.context
                    var mHandler = XposedHelpers.getAdditionalInstanceField(workspace, "mHandlerEx") as Handler?
                    if (mHandler == null) {
                        mHandler = Handler(mContext.mainLooper, object : Handler.Callback {
                            override fun handleMessage(msg: Message): Boolean {
                                ModuleHelper.guarded {
                                    val seekBar = msg.obj as? View
                                    if (seekBar != null) {
                                        seekBar.animate().alpha(0.0f).setDuration(300).withEndAction {
                                            ModuleHelper.guarded { seekBar.visibility = View.GONE }
                                        }
                                    }
                                }
                                return true
                            }
                        })
                        XposedHelpers.setAdditionalInstanceField(workspace, "mHandlerEx", mHandler)
                    }
                    if (mHandler.hasMessages(666)) mHandler.removeMessages(666)
                    val mScreenSeekBar = XposedHelpers.getObjectField(thisObject, "mScreenIndicator") as View
                    mScreenSeekBar.animate().cancel()
                    if (!isInEditingMode && hideSeekPointsEdit) {
                        mScreenSeekBar.alpha = 0.0f
                        mScreenSeekBar.visibility = View.GONE
                        return XposedHelpers.throwOrReturn(throwable, result)
                    }
                    mScreenSeekBar.visibility = View.VISIBLE
                    mScreenSeekBar.animate().alpha(1.0f).setDuration(300)
                    if (!isInEditingMode) {
                        val msg = Message.obtain(mHandler, 666)
                        msg.obj = mScreenSeekBar
                        mHandler.sendMessageDelayed(msg, 600)
                    }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun InfiniteScrollHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.ScreenView", lpparam.classLoader, "getSnapToScreenIndex", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()
                    val args = chain.args

                    if (args[0] != result) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val screenCount = XposedHelpers.callMethod(thisObject, "getScreenCount") as Int
                    if (args[2] as Int == -1 && args[0] as Int == 0)
                    { result = screenCount; throwable = null }
                    else if (args[2] as Int == 1 && args[0] as Int == screenCount - 1)
                    { result = 0; throwable = null }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        ModuleHelper.findAndHookMethod("com.miui.home.launcher.ScreenView", lpparam.classLoader, "getSnapUnitIndex", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.getThisObject()

                    val mCurrentScreenIndex = XposedHelpers.getIntField(thisObject, if (lpparam.packageName == "com.miui.home") "mCurrentScreenIndex" else "mCurrentScreen")
                    if (mCurrentScreenIndex != result as Int) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val screenCount = XposedHelpers.callMethod(thisObject, "getScreenCount") as Int
                    if (result == 0)
                    { result = screenCount; throwable = null }
                    else if (result == screenCount - 1)
                    { result = 0; throwable = null }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun UnlockGridsRes() {
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_x", 3)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_y", 4)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_x_min", 3)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_y_min", 4)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_x_max", 8)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_cell_count_y_max", 10)
    }

    @JvmStatic
    fun UnlockGridsHook(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val device = XposedHelpers.findClass("com.miui.home.launcher.DeviceConfig", loader)
        val rows = XposedHelpers.findFieldIfExists(device, "sCellCountY")
        val folderHeight = XposedHelpers.findFieldIfExists(device, "sFolderCellHeight")
        val cellHeight = XposedHelpers.findMethodExactIfExists(device, "getCellHeight")
        if (rows != null && folderHeight != null && cellHeight != null) {
            ModuleHelper.findAndHookMethod(device, "loadCellsCountConfig", Context::class.java,
                java.lang.Boolean.TYPE, object : MethodHook() {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val result = chain.proceed()
                        ModuleHelper.guarded {
                            if (rows.getInt(null) > 6) {
                                val height = cellHeight.invoke(null) as Int
                                if (height > 0 && folderHeight.getInt(null) != height) folderHeight.setInt(null, height)
                            }
                        }
                        return result
                    }
                })
        }

        // MiuiHomeSettings owns the preference and builds its entries from this list.
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.ScreenUtils", loader,
            "getScreenCellsSizeOptions", Context::class.java, GridOptions)
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.compat.LauncherCellCountCompatNoWord",
            loader, "setLoadResCellConfig", java.lang.Boolean.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? =
                    if (chain.getArg(0) == true) chain.proceed() else chain.proceed(arrayOf(true))
            })

        // The compare helpers read Utilities.isNoWordModel inside this call only.
        val scope = ModuleHelper.findAndHookMethod(device, "isCellSizeChangedByTheme", Context::class.java,
            "com.miui.home.launcher.compat.LauncherCellCount", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    unlockGridsNoWordScope.enter()
                    return try {
                        chain.proceed()
                    } finally {
                        unlockGridsNoWordScope.exit()
                    }
                }
            })
        if (scope != null) installUnlockGridsNoWordScope(loader)
    }

    internal object GridOptions : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): ArrayList<CharSequence> {
            val options = ArrayList<CharSequence>(42)
            for (x in 3..8) for (y in 4..10) options.add("${x}x$y")
            return options
        }
    }

    @JvmStatic
    fun HorizontalSpacingRes() {
        val opt = MainModule.mPrefs.getInt("launcher_horizmargin", 0) - 21
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "dimen", "workspace_cell_padding_side", opt)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "dimen", "workspace_cell_padding_side_no_word", opt)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "dimen", "workspace_cell_padding_side_rotatable", opt)
    }

    @JvmStatic
    fun IndicatorHeightRes() {
        val opt = MainModule.mPrefs.getInt("launcher_indicatorheight", 9)
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "dimen", "slide_bar_height", opt)
    }

    // Keep density dynamic across display changes. The configured dp belongs to this install.
    private class Dimension(private val dp: Int) : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Int = Math.round(HookUtils.dp2px(dp.toFloat()))
    }

    @JvmStatic
    fun DockMarginTopHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.DeviceConfig", lpparam.classLoader,
            "calcHotSeatsMarginTop", Context::class.java, java.lang.Boolean.TYPE,
            Dimension(MainModule.mPrefs.getInt("launcher_dock_topmargin", 0)))
    }

    @JvmStatic
    fun DockMarginBottomHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.DeviceConfig", lpparam.classLoader,
            "calcHotSeatsMarginBottom", Context::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE,
            Dimension(MainModule.mPrefs.getInt("launcher_dock_bottommargin", 0)))
    }

    @JvmStatic
    fun DockHeightHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.DeviceConfig", lpparam.classLoader,
            "calcHotSeatsHeight", Context::class.java, java.lang.Boolean.TYPE,
            Dimension(MainModule.mPrefs.getInt("launcher_dock_height", 60)))
    }

    @JvmStatic
    fun WorkspaceCellPaddingTopHook(lpparam: PackageReadyParam) {
        val hook = Dimension(MainModule.mPrefs.getInt("launcher_topmargin", 0) - 21)
        val device = "com.miui.home.launcher.DeviceConfig"
        if (!ModuleHelper.findAndHookMethodSilently(device, lpparam.classLoader,
                "getWorkspaceCellPaddingTop", Context::class.java, hook)) {
            ModuleHelper.findAndHookMethod(device, lpparam.classLoader, "getWorkspaceCellPaddingTop", hook)
        }
    }

    @JvmStatic
    fun IndicatorMarginTopHook(lpparam: PackageReadyParam) {
        val opt = MainModule.mPrefs.getInt("launcher_indicator_topmargin", 0) - 21
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "dimen", "slide_bar_margin_top", opt)
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.util.DimenUtils1X", lpparam.classLoader,
            "getDimensionPixelSize", Context::class.java, String::class.java, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? =
                    if (chain.getArg(1) == "slide_bar_margin_top") Math.round(HookUtils.dp2px(opt.toFloat()))
                    else chain.proceed()
            })
    }

    @JvmStatic
    fun HorizontalWidgetSpacingHook(lpparam: PackageReadyParam): FeatureInstallResult {
        // The three-argument overload delegates here with mActiveProfile.
        val loader = lpparam.classLoader
        val device = XposedHelpers.findClassIfExists("com.miui.home.launcher.DeviceConfig", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val profile = XposedHelpers.findClassIfExists("com.miui.home.launcher.DeviceProfile", loader)
            ?: return FeatureInstallResult.FAILED_PERMANENT
        val size = widgetSizeMethod(device, profile) ?: return FeatureInstallResult.FAILED_PERMANENT
        val padding = XposedHelpers.findMethodExactIfExists("com.miui.home.launcher.MIUIWidgetUtil", loader,
            "getMiuiWidgetPadding", Context::class.java) ?: return FeatureInstallResult.FAILED_PERMANENT
        if (padding.returnType != Rect::class.java || !Modifier.isStatic(padding.modifiers)) {
            return FeatureInstallResult.FAILED_PERMANENT
        }
        val installed = ModuleHelper.hookMethod(size, horizontalWidgetSizeHook()) ?: return FeatureInstallResult.FAILED_TRANSIENT
        if (ModuleHelper.hookMethod(padding, horizontalWidgetPaddingHook()) == null) {
            installed.unhook()
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        installLayoutSnapshot()
        return FeatureInstallResult.INSTALLED
    }

    internal fun widgetSizeMethod(device: Class<*>, profile: Class<*>): Method? =
        XposedHelpers.findMethodExactIfExists(device, "getMiuiWidgetSizeSpec", profile, java.lang.Integer.TYPE,
            java.lang.Integer.TYPE, java.lang.Boolean.TYPE)?.takeIf {
                it.returnType == java.lang.Long.TYPE && Modifier.isStatic(it.modifiers)
            }

    internal fun horizontalWidgetSizeHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            val margin = horizWidgetMargin
            if (margin == 0 || margin == 21 || result !is Long) return result
            return try {
                val width = result shr 32
                if (width <= 0) return result
                val inset = Math.round((margin - 21) * Resources.getSystem().displayMetrics.density) * 2L
                val adjusted = (width - inset).coerceIn(1L, Int.MAX_VALUE.toLong())
                (adjusted shl 32) or (result and 0xffffffffL)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                XposedHelpers.log(t)
                result
            }
        }
    }

    internal fun horizontalWidgetPaddingHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            return if (horizWidgetMargin > 0 && result is Rect &&
                (result.left or result.top or result.right or result.bottom) != 0) Rect() else result
        }
    }

    @JvmStatic
    fun NoWidgetOnlyHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.CellLayout", lpparam.classLoader,
            "setScreenType", java.lang.Integer.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? =
                    if (chain.getArg(0) == 0) chain.proceed() else chain.proceed(arrayOf(0))
            })
    }

    @JvmStatic
    fun MaxHotseatIconsCountHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.DeviceConfig", lpparam.classLoader, "getHotseatMaxCount", HookerClassHelper.returnConstant(666))
    }

    @JvmStatic
    fun ResizableWidgetsHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("android.appwidget.AppWidgetHostView", lpparam.classLoader, "getAppWidgetInfo", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {

                    val widgetInfo = result as AppWidgetProviderInfo?
                    if (widgetInfo == null) { return XposedHelpers.throwOrReturn(throwable, result) }
                    widgetInfo.resizeMode = AppWidgetProviderInfo.RESIZE_VERTICAL or AppWidgetProviderInfo.RESIZE_HORIZONTAL
                    widgetInfo.minHeight = 0
                    widgetInfo.minWidth = 0
                    widgetInfo.minResizeHeight = 0
                    widgetInfo.minResizeWidth = 0
                    result = widgetInfo
                    throwable = null

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

}
