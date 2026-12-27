package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.view.Window
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.reflect.Field

/**
 * Folder and app drawer hooks.
 * Column count and width, blur, the privacy folder, and closing on launch.
 */
object LauncherFolderHooks {

    private const val PREF_FOLDER_WIDTH = "launcher_folderwidth"
    private const val PREF_FOLDER_BLUR = "launcher_folderblur_opacity"
    private const val PREF_FOLDER_BLUR_DISABLED = "launcher_folderblur_disable"
    private const val PREF_CLOSE_FOLDERS = "launcher_closefolders"
    private const val PREF_FOLDER_COLS = "launcher_folder_cols"
    private const val PREF_FOLDER_SPACE = "launcher_folderspace"
    private const val PREF_PRIVACY_GEST = "launcher_privacyapps_gest"
    private const val PREF_CLOSE_DRAWER = "launcher_closedrawer"

    /**
     * Folder state read from layout and blur callbacks.
     *
     * `Folder.onLayout` and `BlurUtils.getLauncherBlur` run per frame during folder animations,
     * so they read these primitives instead of the preference map. Both are refreshed only when
     * the corresponding preference changes.
     */
    @Volatile
    private var folderWidthEnabled = false

    @Volatile
    private var folderBlurRatio = 0f

    @Volatile
    private var folderBlurOverrideEnabled = false

    @Volatile
    private var closeFoldersMode = 1

    @Volatile
    private var folderCols = 1

    @Volatile
    private var folderSpace = false

    @Volatile
    private var privacyGest = false

    @Volatile
    private var closeDrawer = false

    @Volatile
    private var folderPreferenceObserverRegistered = false

    internal fun refreshFolderPreferences() {
        folderWidthEnabled = MainModule.mPrefs.getBoolean(PREF_FOLDER_WIDTH)
        val disabled = MainModule.mPrefs.getBoolean(PREF_FOLDER_BLUR_DISABLED)
        val opacityPercent = MainModule.mPrefs.getInt(PREF_FOLDER_BLUR, 0)
        folderBlurRatio = resolveFolderBlurRatio(disabled, opacityPercent)
        folderBlurOverrideEnabled = resolveFolderBlurOverrideEnabled(disabled, opacityPercent)
        closeFoldersMode = MainModule.mPrefs.getStringAsInt(PREF_CLOSE_FOLDERS, 1)
        folderCols = MainModule.mPrefs.getInt(PREF_FOLDER_COLS, 1)
        folderSpace = MainModule.mPrefs.getBoolean(PREF_FOLDER_SPACE)
        privacyGest = MainModule.mPrefs.getBoolean(PREF_PRIVACY_GEST)
        closeDrawer = MainModule.mPrefs.getBoolean(PREF_CLOSE_DRAWER)
    }

    @JvmStatic
    internal fun installFolderPreferenceSnapshot() {
        refreshFolderPreferences()
        if (folderPreferenceObserverRegistered) return
        folderPreferenceObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (
                    key == null ||
                    key == PREF_FOLDER_WIDTH ||
                    key == PREF_FOLDER_BLUR ||
                    key == PREF_FOLDER_BLUR_DISABLED ||
                    key == PREF_CLOSE_FOLDERS ||
                    key == PREF_FOLDER_COLS ||
                    key == PREF_FOLDER_SPACE ||
                    key == PREF_PRIVACY_GEST ||
                    key == PREF_CLOSE_DRAWER
                ) {
                    refreshFolderPreferences()
                }
            }
        })
    }

    @JvmStatic
    fun CloseFolderOnLaunchHook(lpparam: PackageReadyParam) {
        installFolderPreferenceSnapshot()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "launch", "com.miui.home.launcher.ShortcutInfo", View::class.java, object : MethodHook() {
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

                    if (closeFoldersMode != 2) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val mHasLaunchedAppFromFolder = XposedHelpers.getBooleanField(thisObject, "mHasLaunchedAppFromFolder")
                    if (mHasLaunchedAppFromFolder) XposedHelpers.callMethod(thisObject, "closeFolder")

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun FolderColumnsRes(folderCols: Int) {
        MainModule.getResourceHooks().setThemeValueReplacement("com.miui.home", "integer", "config_folder_columns_count", folderCols)
    }

    internal fun applyFolderWidth(content: View) {
        val params = content.layoutParams ?: return
        if (params.width == ViewGroup.LayoutParams.MATCH_PARENT) return
        params.width = ViewGroup.LayoutParams.MATCH_PARENT
        content.layoutParams = params
    }

    internal fun layoutFolderFakeIcon(content: View, icon: View) {
        val left = content.left
        val top = content.top
        val right = content.right
        val bottom = top + content.width
        if (icon.isLayoutRequested || icon.left != left || icon.top != top ||
            icon.right != right || icon.bottom != bottom
        ) {
            icon.layout(left, top, right, bottom)
        }
    }

    @JvmStatic
    fun FolderColumnsHook(lpparam: PackageReadyParam) {
        installFolderPreferenceSnapshot()
        val folder = XposedHelpers.findClass("com.miui.home.launcher.Folder", lpparam.classLoader)
        val content = XposedHelpers.findFieldIfExists(folder, "mContent")
        val background = XposedHelpers.findFieldIfExists(folder, "mBackgroundView")
        val fakeIcon = XposedHelpers.findFieldIfExists(folder, "mFakeIcon")

        ModuleHelper.findAndHookMethod(folder, "onFinishInflate", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                ModuleHelper.guarded {
                    val owner = chain.thisObject
                    if (folderWidthEnabled) (content?.get(owner) as? View)?.let(::applyFolderWidth)
                    if (folderCols > 3 && folderSpace) {
                        val view = background?.get(owner) as? View ?: return@guarded
                        view.setPadding(view.paddingLeft / 3, view.paddingTop, view.paddingRight / 3, view.paddingBottom)
                    }
                }
                return result
            }
        })

        if (content == null) return
        ModuleHelper.findAndHookMethod(folder, "resetViewsLayoutParams", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                if (folderWidthEnabled) ModuleHelper.guarded {
                    (content.get(chain.thisObject) as? View)?.let(::applyFolderWidth)
                }
                return result
            }
        })

        if (fakeIcon == null) return
        ModuleHelper.findAndHookMethod(folder, "onLayout",
            Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            folderLayoutHook(content, fakeIcon))
    }

    internal fun folderLayoutHook(content: Field, fakeIcon: Field) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val result = chain.proceed()
            if (folderWidthEnabled) ModuleHelper.guarded {
                val owner = chain.thisObject
                val grid = content.get(owner) as? View ?: return@guarded
                val icon = fakeIcon.get(owner) as? View ?: return@guarded
                layoutFolderFakeIcon(grid, icon)
            }
            return result
        }
    }

    @JvmStatic
    fun PrivacyFolderHook(lpparam: PackageReadyParam) {
        installFolderPreferenceSnapshot()
        if (privacyGest) {
            ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "registerBroadcastReceivers", object : MethodHook() {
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

                        val act = thisObject as Activity
                        val intentFilter = IntentFilter()
                        intentFilter.addAction("android.telephony.action.SECRET_CODE")
                        intentFilter.addDataAuthority("233233", null)
                        intentFilter.addDataScheme("android_secret_code")

                        val secretCodeReceiver = ModuleHelper.registerOwnedReceiver(
                            act,
                            act,
                            "secretCodeReceiver",
                            intentFilter,
                            Context.RECEIVER_NOT_EXPORTED
                        ) { _, owner, _, intent ->
                            ModuleHelper.guarded {
                                if ("android.telephony.action.SECRET_CODE" == intent.action) {
                                    XposedHelpers.setAdditionalInstanceField(owner, "fromSecretCode", true)
                                    XposedHelpers.callMethod(owner, "startSecurityHide")
                                }
                            }
                        }

                    } catch (t: Throwable) {
                        XposedHelpers.log(t)
                    }
                    return XposedHelpers.throwOrReturn(throwable, result)
                }
            })
        }
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "startSecurityHide", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {

                    if (XposedHelpers.getAdditionalInstanceField(thisObject, "fromSecretCode") != null) {
                        XposedHelpers.removeAdditionalInstanceField(thisObject, "fromSecretCode")
                        return XposedHelpers.proceedOrThrow(chain, throwable)
                    }
                    if (GlobalActions.handleAction(thisObject as Activity, "launcher_spread")) {
                        return XposedHelpers.throwOrReturn(throwable, result)
                    }
                    val opt = privacyGest
                    if (opt) { skipped = true; result = null; throwable = null }

                    if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        ModuleHelper.findAndHookMethod("com.miui.home.launcher.Launcher", lpparam.classLoader, "onDestroy", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                try {
                    val act = chain.getThisObject() as Activity
                    ModuleHelper.unregisterOwnedReceiver(act, "secretCodeReceiver")
                    ModuleHelper.unregisterOwnedReceiver(act, "fetchAppConfigReceiver")
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun FolderBlurHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val blur = LauncherBlur.resolve(lpparam.classLoader) ?: return FeatureInstallResult.FAILED_PERMANENT
        if (ModuleHelper.hookMethod(blur.endpoint, folderFastBlurHook(blur)) == null) {
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        installFolderPreferenceSnapshot()
        ModuleHelper.findAndHookMethod(blur.utils, "fastBlurWhenOpenOrCloseFolder",
            blur.launcher, java.lang.Boolean.TYPE, object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    if (!folderBlurOverrideEnabled) return chain.proceed()
                    val launcher = chain.getArg(0) as? Activity ?: return chain.proceed()
                    val active = blur.isFolderActiveForBlur(launcher) ?: return chain.proceed()
                    val window = launcher.window ?: return chain.proceed()
                    val ratio = resolveAppliedFolderBlurRatio(folderBlurOverrideEnabled, active, folderBlurRatio)
                        ?: return chain.proceed()
                    blur.apply(ratio, window, chain.getArg(1) as Boolean)
                    return null
                }
            })
        ModuleHelper.findAndHookMethod(blur.utils, "getLauncherBlur", blur.launcher, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!folderBlurOverrideEnabled) return chain.proceed()
                return if (blur.isFolderActiveForBlur(chain.getArg(0)) == true) folderBlurRatio else chain.proceed()
            }
        })
        ModuleHelper.findAndHookMethod(blur.launcher, "cancelShortcutMenu", java.lang.Integer.TYPE,
            "com.miui.home.launcher.shortcuts.CancelShortcutMenuReason", object : MethodHook() {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    if (!folderBlurOverrideEnabled) return result
                    val launcher = chain.thisObject as? Activity ?: return result
                    if (blur.isFolderActiveForBlur(launcher) == true) {
                        ModuleHelper.guarded { blur.apply(folderBlurRatio, launcher.window, true) }
                    }
                    return result
                }
            })
        return FeatureInstallResult.INSTALLED
    }

    internal fun folderFastBlurHook(blur: LauncherBlur) = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            if (!folderBlurOverrideEnabled) return chain.proceed()
            val ratio = folderBlurRatio
            if (chain.getArg(0) == ratio) return chain.proceed()
            val window = chain.getArg(1) as? Window ?: return chain.proceed()
            if (!shouldClampFolderFastBlur(folderBlurOverrideEnabled, blur.isFolderActiveForBlur(window.context) == true)) {
                return chain.proceed()
            }
            val args = XposedHelpers.getArgsArray(chain)
            args[0] = ratio
            return chain.proceed(args)
        }
    }

    @JvmStatic
    internal fun resolveFolderBlurRatio(disabled: Boolean, opacityPercent: Int): Float =
        if (disabled) 0f else opacityPercent.coerceIn(0, 100) / 100f

    @JvmStatic
    internal fun resolveFolderBlurOverrideEnabled(disabled: Boolean, opacityPercent: Int): Boolean =
        disabled || opacityPercent > 0

    /**
     * Open/close entry: when the override is on, never fall through to HyperOS default blur.
     * An active folder uses the requested ratio; a closing or drag-gap frame uses 0.
     */
    @JvmStatic
    internal fun resolveAppliedFolderBlurRatio(
        overrideEnabled: Boolean,
        folderActive: Boolean,
        folderBlurRatio: Float
    ): Float? {
        if (!overrideEnabled) return null
        return if (folderActive) folderBlurRatio else 0f
    }

    @JvmStatic
    internal fun shouldClampFolderFastBlur(overrideEnabled: Boolean, folderActive: Boolean): Boolean =
        overrideEnabled && folderActive

    @JvmStatic
    fun CloseFolderOrDrawerOnLaunchShortcutMenuHook(lpparam: PackageReadyParam) {
        installFolderPreferenceSnapshot()
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.shortcuts.AppShortcutMenuItem", lpparam.classLoader, "getOnClickListener", object : MethodHook() {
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

                    val listener = result as View.OnClickListener
                    result = View.OnClickListener {
                        listener.onClick(it)
                        val appCls = XposedHelpers.findClassIfExists("com.miui.home.launcher.Application", lpparam.classLoader)
                        if (appCls == null) return@OnClickListener
                        val launcher = XposedHelpers.callStaticMethod(appCls, "getLauncher")
                        if (launcher == null) return@OnClickListener
                        if (closeDrawer) XposedHelpers.callMethod(launcher, "hideAppView")
                        if (closeFoldersMode > 1) XposedHelpers.callMethod(launcher, "closeFolder")
                    }
                    throwable = null

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun CloseDrawerOnLaunchHook(lpparam: PackageReadyParam) {
        val hook = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val thisObject = chain.getThisObject()
                try {

                    XposedHelpers.callMethod(XposedHelpers.getObjectField(thisObject, "mLauncher"), "hideAppView")

                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        }
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.allapps.category.fragment.AppsListFragment", lpparam.classLoader, "onClick", View::class.java, hook)
        ModuleHelper.findAndHookMethod("com.miui.home.launcher.allapps.category.fragment.RecommendCategoryAppListFragment", lpparam.classLoader, "onClick", View::class.java, hook)
    }

}
