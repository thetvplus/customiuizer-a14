package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.os.Bundle
import android.os.Handler
import android.os.UserHandle
import android.view.View
import android.widget.ImageView
import androidx.core.content.res.ResourcesCompat
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.LockScreenAlbumArtController
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefPair
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.util.ArrayList

/**
 * Lock screen surface hooks.
 * Album art background, the bottom shortcuts and their launch path, top margin,
 * and the keyguard editor and zen mode entry points.
 */
object SystemUILockScreenHooks {

    private const val PREF_SHORTCUTS = "system_lockscreenshortcuts"
    private const val PREF_SWIPE_RIGHT_OFF = "system_lockscreenshortcuts_right_off"
    private const val PREF_SWIPE_LEFT_OFF = "system_lockscreenshortcuts_left_off"

    /**
     * Swipe suppression flags for `KeyguardMoveHelper.setTranslation`.
     *
     * setTranslation runs for every touch sample of a keyguard swipe, so it must not reach the
     * preference map. These flags are published on the cold install path and refreshed only when
     * the preference actually changes.
     */
    @Volatile
    internal var swipeRightOff = false

    @Volatile
    internal var swipeLeftOff = false

    @Volatile
    private var swipeSuppressionObserverRegistered = false

    internal data class LockScreenConfigSnapshot(
        val albumArtBlur: Int = 0,
        val albumArtScale: Int = 1,
        val albumArtGray: Boolean = false,
        val leftTapAction: Boolean = false,
        val leftOff: Boolean = false,
        val rightAction: Int = 1,
        val rightOff: Boolean = false,
        val calendarAppUser: Int = 0,
        val calendarApp: String = "",
        val clockAppUser: Int = 0,
        val clockApp: String = "",
    )

    @Volatile
    internal var lockScreenConfig = LockScreenConfigSnapshot()

    @Volatile
    private var shortcutButtons: LockScreenShortcutButtons? = null

    private var lockScreenConfigObserverRegistered = false

    private val LOCK_SCREEN_CONFIG_KEYS = setOf(
        "system_albumartonlock_blur",
        "system_albumartonlock_scale",
        "system_albumartonlock_gray",
        PREF_SHORTCUTS,
        "system_lockscreenshortcuts_left_tapaction",
        PREF_SWIPE_LEFT_OFF,
        "system_lockscreenshortcuts_right_action",
        PREF_SWIPE_RIGHT_OFF,
        "system_calendar_app_user",
        "system_calendar_app",
        "system_clock_app_user",
        "system_clock_app",
    )

    internal fun refreshLockScreenConfig() {
        val prefs = MainModule.mPrefs
        val previous = lockScreenConfig
        val shortcuts = prefs.getBoolean(PREF_SHORTCUTS)
        val next = LockScreenConfigSnapshot(
            albumArtBlur = prefs.getInt("system_albumartonlock_blur", 0),
            albumArtScale = prefs.getStringAsInt("system_albumartonlock_scale", 1),
            albumArtGray = prefs.getBoolean("system_albumartonlock_gray"),
            leftTapAction = shortcuts && prefs.getBoolean("system_lockscreenshortcuts_left_tapaction"),
            leftOff = shortcuts && prefs.getBoolean(PREF_SWIPE_LEFT_OFF),
            rightAction = if (shortcuts) prefs.getInt("system_lockscreenshortcuts_right_action", 1) else 1,
            rightOff = shortcuts && prefs.getBoolean(PREF_SWIPE_RIGHT_OFF),
            calendarAppUser = prefs.getInt("system_calendar_app_user", 0),
            calendarApp = prefs.getString("system_calendar_app", ""),
            clockAppUser = prefs.getInt("system_clock_app_user", 0),
            clockApp = prefs.getString("system_clock_app", ""),
        )
        lockScreenConfig = next
        if (previous.leftTapAction != next.leftTapAction || previous.leftOff != next.leftOff ||
            (previous.rightAction > 1) != (next.rightAction > 1) || previous.rightOff != next.rightOff) {
            shortcutButtons?.requestRefresh()
        }
    }

    @JvmStatic
    internal fun installLockScreenConfigSnapshot() {
        refreshLockScreenConfig()
        if (lockScreenConfigObserverRegistered) return
        lockScreenConfigObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key in LOCK_SCREEN_CONFIG_KEYS) refreshLockScreenConfig()
            }
        })
    }

    internal fun refreshSwipeSuppression() {
        val enabled = MainModule.mPrefs.getBoolean(PREF_SHORTCUTS)
        swipeRightOff = enabled && MainModule.mPrefs.getBoolean(PREF_SWIPE_RIGHT_OFF)
        swipeLeftOff = enabled && MainModule.mPrefs.getBoolean(PREF_SWIPE_LEFT_OFF)
    }

    internal fun onSwipeSuppressionPreferenceChanged(key: String?) {
        if (key == null || key == PREF_SHORTCUTS || key == PREF_SWIPE_RIGHT_OFF || key == PREF_SWIPE_LEFT_OFF) {
            refreshSwipeSuppression()
        }
    }

    @JvmStatic
    internal fun installSwipeSuppressionSnapshot() {
        refreshSwipeSuppression()
        if (swipeSuppressionObserverRegistered) return
        swipeSuppressionObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                onSwipeSuppressionPreferenceChanged(key)
            }
        })
    }

    @JvmStatic
    fun LockScreenTopMarginHook(lpparam: PackageReadyParam) {
        val statusBarPaddingTop = IntArray(1)
        ModuleHelper.findAndHookMethod("com.android.systemui.SystemUIApplication", lpparam.classLoader, "onCreate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mContext = XposedHelpers.callMethod(callback.getThisObject(), "getApplicationContext") as Context
                val dimenResId = mContext.resources.getIdentifier("status_bar_padding_top", "dimen", lpparam.packageName)
                statusBarPaddingTop[0] = mContext.resources.getDimensionPixelSize(dimenResId)
            }
        })
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView", lpparam.classLoader, "updateViewStatusBarPaddingTop", View::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val view = callback.getArg(0) as View?
                if (view != null) {
                    view.setPadding(view.paddingLeft, statusBarPaddingTop[0], view.paddingRight, view.paddingBottom)
                    callback.returnAndSkip(null)
                }
            }
        })
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView", lpparam.classLoader, "onFinishInflate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                XposedHelpers.callMethod(callback.getThisObject(), "onDensityOrFontScaleChanged")
            }
        })
    }

    private var lockScreenAlbumArtController: WeakReference<Any>? = null

    private var lockScreenAlbumArtReceiverRegistered = false

    private val lockScreenAlbumArtReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
            if (intent.action != GlobalActions.EVENT_PREFIX + "UPDATE_LS_ALBUM_ART") return@guarded
            val controller = lockScreenAlbumArtController?.get() ?: return@guarded
            XposedHelpers.callMethod(controller, "updateThemeBackgroundVisibility")
        }
    }

    private fun registerLockScreenAlbumArtReceiver(context: Context, controller: Any) {
        lockScreenAlbumArtController = WeakReference(controller)
        if (lockScreenAlbumArtReceiverRegistered) return
        ModuleHelper.registerModuleReceiver(
            context.applicationContext,
            "lockScreenAlbumArtReceiver",
            lockScreenAlbumArtReceiver,
            IntentFilter(GlobalActions.EVENT_PREFIX + "UPDATE_LS_ALBUM_ART"),
            Context.RECEIVER_NOT_EXPORTED
        )
        lockScreenAlbumArtReceiverRegistered = true
    }

    @JvmStatic
    fun LockScreenAlbumArtHook(lpparam: PackageReadyParam) {
        installLockScreenConfigSnapshot()
        val themeClass = XposedHelpers.findClassIfExists("com.android.keyguard.utils.MiuiKeyguardUtils", lpparam.classLoader) ?: return
        val isDefaultTheme = albumArtThemeCheck(themeClass)
        LockScreenAlbumArtController.setMiuiThemeUtilsClass(themeClass)

        val panelClassNames = arrayOf(
            "com.android.systemui.statusbar.phone.MiuiNotificationPanelViewController",
            "com.android.systemui.shade.MiuiNotificationPanelViewController"
        )

        for (panelClassName in panelClassNames) {
            val panelClass = XposedHelpers.findClassIfExists(panelClassName, lpparam.classLoader) ?: continue

            ModuleHelper.hookAllConstructors(panelClass, object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    try {
                        if (!isDefaultTheme()) return
                        val panel = callback.getThisObject() ?: return
                        val view = XposedHelpers.getObjectField(panel, "mThemeBackgroundView") as? View ?: return
                        val mBlurRatioChangedListener = XposedHelpers.getObjectField(panel, "mBlurRatioChangedListener")
                        val notificationShadeDepthController = XposedHelpers.getObjectField(panel, "mDepthController")
                        val listeners = XposedHelpers.getObjectField(notificationShadeDepthController, "listeners") as ArrayList<*>
                        listeners.remove(mBlurRatioChangedListener)
                        view.alpha = 1.0f
                        registerLockScreenAlbumArtReceiver(view.context, panel)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        XposedHelpers.log(t)
                    }
                }
            })

            val updateLockscreenHook = object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    try {
                        if (!isDefaultTheme()) return
                        val panel = callback.getThisObject() ?: return
                        val view = XposedHelpers.getObjectField(panel, "mThemeBackgroundView") as? View ?: return
                        val isOnShade = XposedHelpers.callMethod(panel, "isOnShade") as Boolean
                        if (isOnShade) {
                            view.visibility = View.GONE
                        } else {
                            val applied = LockScreenAlbumArtController.applyTo(view)
                            view.visibility = if (applied) View.VISIBLE else View.GONE
                        }
                        callback.returnAndSkip(null)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        XposedHelpers.log(t)
                    }
                }
            }
            ModuleHelper.findAndHookMethodSilently(panelClass, "updateThemeBackground", updateLockscreenHook)
            ModuleHelper.findAndHookMethodSilently(panelClass, "updateThemeBackgroundVisibility", updateLockscreenHook)

            installAlbumArtScreenHooks(panelClass)
        }

        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.NotificationMediaManager", lpparam.classLoader, "updateMediaMetaData", Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                try {
                    if (!isDefaultTheme()) {
                        LockScreenAlbumArtController.clear()
                        return
                    }
                    val mContext = XposedHelpers.getObjectField(callback.getThisObject(), "mContext") as Context
                    val mMediaMetadata = XposedHelpers.getObjectField(callback.getThisObject(), "mMediaMetadata") as MediaMetadata?
                    var art: Bitmap? = null
                    if (mMediaMetadata != null) {
                        art = mMediaMetadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                        if (art == null) art = mMediaMetadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        if (art == null) art = mMediaMetadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                    }
                    val config = lockScreenConfig
                    LockScreenAlbumArtController.updateMediaMetaData(
                        mContext,
                        art,
                        config.albumArtBlur,
                        config.albumArtScale,
                        config.albumArtGray,
                    )
                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                    XposedHelpers.log(t)
                }
            }
        })
    }

    internal fun installAlbumArtScreenHooks(panelClass: Class<*>) {
        fun transition(asleep: Boolean?) = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val panel = callback.getThisObject() ?: return
                LockScreenAlbumArtController.setAod(asleep ?: !(callback.getArg(0) as Boolean))
                XposedHelpers.callMethod(panel, "updateThemeBackgroundVisibility")
            }
        }

        // Both callbacks set mInteractive before the optional linkage animation.
        // Fast unlock can skip the animation on wake even if it ran on sleep.
        fun event(name: String) = XposedHelpers.findMethodExactIfExists(panelClass, name)?.takeIf {
            it.returnType == Void.TYPE && !Modifier.isStatic(it.modifiers)
        }
        val sleep = event("onStartedGoingToSleep")
        val wake = event("onStartedWakingUp")
        if (sleep != null && wake != null) {
            val pair = listOf(sleep to transition(true), wake to transition(false))
            if (PreparedHookBatch().install(pair).isActive) return
        }
        ModuleHelper.findAndHookMethodSilently(panelClass, "linkageViewAnim", Boolean::class.javaPrimitiveType!!, transition(null))
    }

    internal fun albumArtThemeCheck(cls: Class<*>): () -> Boolean {
        // Resolve once. A14 panels usually expose only the second name, while the
        // actual theme may still change between consecutive background updates.
        val names = arrayOf("isDefaultLockScreenTheme", "isDefaultKeyguardNotTheme").filter { name ->
            try {
                XposedHelpers.findMethodBestMatch(cls, name)
                true
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                false
            }
        }.toTypedArray()
        return check@{
            for (name in names) {
                try {
                    return@check XposedHelpers.callStaticMethod(cls, name) as Boolean
                } catch (t: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t)
                }
            }
            false
        }
    }

    internal fun torchStateObserver(reference: WeakReference<Any>, handler: Handler): ContentObserver {
        return object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = ModuleHelper.guarded {
                if (selfChange || !lockScreenConfig.leftTapAction) return@guarded
                val current = reference.get() ?: return@guarded
                XposedHelpers.callMethod(current, "updateLeftIcon")
            }
        }
    }

    @JvmStatic
    fun LockScreenShortcutHook(lpparam: PackageReadyParam) {
        installLockScreenConfigSnapshot()
        ModuleHelper.findAndHookMethod("com.android.keyguard.injector.KeyguardBottomAreaInjector", lpparam.classLoader, "updateLeftIcon", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val thisObject = callback.getThisObject()
                val mLeftButton = XposedHelpers.getObjectField(thisObject, "mLeftButton") as ImageView?
                if (mLeftButton == null) return
                val config = lockScreenConfig
                if (config.leftTapAction) {
                    val mContext = XposedHelpers.getObjectField(thisObject, "mContext") as Context
                    val mDarkMode = XposedHelpers.getBooleanField(thisObject, "mBottomIconRectIsDeep")
                    val iconImg = if (mDarkMode) R.drawable.keyguard_bottom_flashlight_img_light else R.drawable.keyguard_bottom_flashlight_img_dark
                    val iconDrawable = ResourcesCompat.getDrawable(ModuleHelper.getModuleRes(mContext), iconImg, mContext.theme)
                    XposedHelpers.callMethod(mLeftButton, "setImageDrawable", iconDrawable, false)
                    val mFlashlightController = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.statusbar.policy.FlashlightController")
                    val isOn = XposedHelpers.callMethod(mFlashlightController, "isEnabled") as Boolean
                    XposedHelpers.callMethod(mLeftButton, "setCircleRadiusWithoutAnimation", if (isOn) LockScreenShortcutButtons.TORCH_RADIUS else 0f)
                } else if (config.leftOff) {
                    mLeftButton.visibility = View.GONE
                }
            }
        })

        val updateRightButtonHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val thisObject = callback.getThisObject()
                val mRightButton = XposedHelpers.getObjectField(thisObject, "mRightButton") as ImageView?
                if (mRightButton == null) return
                val config = lockScreenConfig
                if (config.rightAction > 1) {
                    val mContext = XposedHelpers.getObjectField(thisObject, "mContext") as Context
                    val mDarkMode = XposedHelpers.getBooleanField(thisObject, "mBottomIconRectIsDeep")
                    val iconImg = if (mDarkMode) R.drawable.keyguard_bottom_miuizer_img_dark else R.drawable.keyguard_bottom_miuizer_img_light
                    val iconDrawable = ResourcesCompat.getDrawable(ModuleHelper.getModuleRes(mContext), iconImg, mContext.theme)
                    mRightButton.setImageDrawable(iconDrawable)
                } else if (config.rightOff) {
                    mRightButton.visibility = View.GONE
                }
            }
        }
        ModuleHelper.findAndHookMethod("com.android.keyguard.injector.KeyguardBottomAreaInjector", lpparam.classLoader, "updateRightIcon", updateRightButtonHook)
        ModuleHelper.findAndHookMethod("com.android.keyguard.injector.KeyguardBottomAreaInjector", lpparam.classLoader, "updateRightAffordanceViewLayoutVisibility", updateRightButtonHook)

        val buttons = LockScreenShortcutButtons(lpparam.classLoader)
        ModuleHelper.findAndHookMethod("com.android.keyguard.injector.KeyguardBottomAreaInjector", lpparam.classLoader, "updateIcons", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                buttons.bind(callback.getThisObject() ?: return, lockScreenConfig)
            }
        })
        shortcutButtons = buttons

        installSwipeSuppressionSnapshot()

        ModuleHelper.findAndHookMethod("com.android.keyguard.KeyguardMoveHelper", lpparam.classLoader, "setTranslation", Float::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val rightOff = swipeRightOff
                val leftOff = swipeLeftOff
                onKeyguardMoveHelperSetTranslationBefore(callback, rightOff, leftOff)
            }
        })

        ModuleHelper.findAndHookMethod("com.android.keyguard.KeyguardMoveHelper", lpparam.classLoader, "endMotion", Float::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                onKeyguardMoveHelperEndMotionBefore(callback)
            }
        })

        ModuleHelper.hookAllMethods("com.android.keyguard.KeyguardMoveRightController", lpparam.classLoader, "onTouchDown", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                onKeyguardMoveRightControllerOnTouchDownBefore(callback)
            }
        })

        ModuleHelper.hookAllMethods("com.android.keyguard.KeyguardMoveRightController", lpparam.classLoader, "onTouchMove", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                onKeyguardMoveRightControllerOnTouchMoveBefore(callback)
            }
        })
    }

    /**
     * Swipe suppression callbacks. These are installed once and remain permanent;
     * live preference changes are gated by the volatile [swipeRightOff]/[swipeLeftOff]
     * snapshots instead of dynamic hook install/uninstall.
     */
    internal fun onKeyguardMoveHelperSetTranslationBefore(
        param: BeforeHookCallback,
        rightOff: Boolean = swipeRightOff,
        leftOff: Boolean = swipeLeftOff
    ) {
        if (!rightOff && !leftOff) return
        val mCurrentScreen = XposedHelpers.getIntField(param.getThisObject(), "mCurrentScreen")
        if (mCurrentScreen != 1) return
        val translation = param.getArg(0) as Float
        if ((translation < 0 && rightOff) || (translation > 0 && leftOff)) {
            param.getArgs()[0] = 0.0f
        }
    }

    internal fun onKeyguardMoveHelperEndMotionBefore(param: BeforeHookCallback) {
        val rightOff = swipeRightOff
        val leftOff = swipeLeftOff
        if ((!rightOff && !leftOff) || param.getArg(1) == true) return
        val helper = param.getThisObject()
        if (XposedHelpers.getIntField(helper, "mCurrentScreen") != 1) return
        val translation = XposedHelpers.getFloatField(helper, "mTranslation")
        // A blocked swipe is clamped to zero. Ask endMotion to snap back so it still
        // recycles its velocity tracker and finishes the native swipe animation.
        if ((rightOff && translation <= 0f) || (leftOff && translation >= 0f)) {
            param.getArgs()[1] = true
        }
    }

    internal fun onKeyguardMoveRightControllerOnTouchDownBefore(param: BeforeHookCallback) {
        if (!swipeRightOff) return
        param.returnAndSkip(null)
    }

    internal fun onKeyguardMoveRightControllerOnTouchMoveBefore(param: BeforeHookCallback) {
        if (!swipeRightOff) return
        param.returnAndSkip(true)
    }

    @JvmStatic
    fun LockScreenSecureLaunchHook() {
        ModuleHelper.findAndHookMethod(Activity::class.java, "onCreate", Bundle::class.java, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val act = callback.getThisObject() as Activity? ?: return
                val intent = act.intent
                if (intent == null) return
                val mFromSecureKeyguard = intent.getBooleanExtra("StartActivityWhenLocked", false)
                var mStartedFromLockScreen = false
                try {
                    mStartedFromLockScreen = XposedHelpers.getAdditionalInstanceField(act.application, "wasStartedFromLockScreen") as Boolean
                } catch (ignore: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(ignore)
                }
                if (mFromSecureKeyguard || mStartedFromLockScreen) {
                    XposedHelpers.setAdditionalInstanceField(act.application, "wasStartedFromLockScreen", true)
                    act.setShowWhenLocked(true)
                    act.setInheritShowWhenLocked(true)
                }
            }
        })
    }

    @JvmStatic
    fun ReplaceShortcutAppHook(lpparam: PackageReadyParam) {
        installLockScreenConfigSnapshot()
        val openAppHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val mContext = ModuleHelper.findContext(lpparam)
                var user = 0
                var pkgAppName = ""
                val config = lockScreenConfig
                when (callback.getMember().name) {
                    "startCalendarApp" -> {
                        user = config.calendarAppUser
                        pkgAppName = config.calendarApp
                    }
                    "startClockApp" -> {
                        user = config.clockAppUser
                        pkgAppName = config.clockApp
                    }
                }
                if (pkgAppName.isNotEmpty()) {
                    val pkgAppArray = pkgAppName.split(PrefPair.DELIMITER)
                    if (pkgAppArray.size < 2) return

                    val name = ComponentName(pkgAppArray[0], pkgAppArray[1])
                    val intent = Intent(Intent.ACTION_MAIN)
                    intent.addCategory(Intent.CATEGORY_LAUNCHER)
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    intent.component = name
                    if (user != 0) {
                        try {
                            val mStatusBar = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.statusbar.phone.CentralSurfaces")
                            XposedHelpers.callMethod(mStatusBar, "collapsePanels")
                            XposedHelpers.callMethod(mContext, "startActivityAsUser", intent, XposedHelpers.newInstance(UserHandle::class.java, user))
                        } catch (t: Throwable) {
                            FatalErrors.rethrowIfFatal(t)
                            XposedHelpers.log(t)
                        }
                    } else {
                        val activityStarter = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.plugins.ActivityStarter")
                        XposedHelpers.callMethod(activityStarter, "startActivity", intent, true)
                    }
                    callback.returnAndSkip(null)
                }
            }
        }
        val config = lockScreenConfig
        if (config.calendarApp.isNotEmpty()) {
            ModuleHelper.findAndHookMethod("com.miui.systemui.util.CommonUtil", lpparam.classLoader, "startCalendarApp", Context::class.java, openAppHook)
        }
        if (config.clockApp.isNotEmpty()) {
            ModuleHelper.findAndHookMethod("com.miui.systemui.util.CommonUtil", lpparam.classLoader, "startClockApp", openAppHook)
        }
    }

    @JvmStatic
    fun DisableKeyguardEditorHook(lpparam: PackageReadyParam) {
        ModuleHelper.hookAllConstructors("com.android.keyguard.KeyguardEditorHelper", lpparam.classLoader, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mMiuiKeyguardUpdateMonitorCallback = XposedHelpers.getObjectField(callback.getThisObject(), "mMiuiKeyguardUpdateMonitorCallback")
                val keyguardUpdateMonitorInjector = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.keyguard.injector.KeyguardUpdateMonitorInjector")
                XposedHelpers.callMethod(keyguardUpdateMonitorInjector, "removeCallback", mMiuiKeyguardUpdateMonitorCallback)
                XposedHelpers.setObjectField(callback.getThisObject(), "mIsMagazinePreViewVisibility", true)
            }
        })
    }

    @JvmStatic
    fun HideLockscreenZenModeHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.zen.ZenModeViewController", lpparam.classLoader, "updateVisibility", object : MethodHook() {
            private var manuallyDismissed = false
            override fun before(callback: BeforeHookCallback) {
                manuallyDismissed = XposedHelpers.getBooleanField(callback.getThisObject(), "manuallyDismissed")
                XposedHelpers.setObjectField(callback.getThisObject(), "manuallyDismissed", true)
            }
            override fun after(callback: AfterHookCallback) {
                XposedHelpers.setObjectField(callback.getThisObject(), "manuallyDismissed", manuallyDismissed)
            }
        })
    }

}
