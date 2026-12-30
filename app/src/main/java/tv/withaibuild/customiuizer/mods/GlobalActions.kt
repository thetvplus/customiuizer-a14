package tv.withaibuild.customiuizer.mods

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.hardware.input.InputManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.MiuiMultiWindowUtils
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchHooks.backgroundHandler
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.HookUtils
import java.lang.ref.WeakReference
import java.util.concurrent.Executor

object GlobalActions {

    @Volatile
    private var settingsIconPos = 1

    private var globalActionsObserverRegistered = false

    private fun refreshGlobalActionsSnapshot() {
        settingsIconPos = MainModule.mPrefs.getStringAsInt("miuizer_settingsiconpos", 1)
    }

    private fun installGlobalActionsSnapshot() {
        refreshGlobalActionsSnapshot()
        if (globalActionsObserverRegistered) return
        globalActionsObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == "miuizer_settingsiconpos") refreshGlobalActionsSnapshot()
            }
        })
    }

    const val ACTION_PREFIX = "tv.withaibuild.customiuizer.mods.action."
    const val EVENT_PREFIX = "tv.withaibuild.customiuizer.mods.event."

    /**
     * Signature permission for module-to-host broadcasts.
     *
     * Only the CustoMIUIzer module package holds this permission, so receivers that
     * protect module-issued commands (FastReboot, FetchCachedDevices, FETCHAPPCONFIG)
     * are not reachable from a third-party app that merely knows the action string.
     *
     * Host-to-host commands (RestartSystemUI, LockDevice, TakeScreenshot, etc.) use
     * [android.app.BroadcastOptions] sender identity and action-specific package
     * whitelists instead, because the host processes do not inherit the module signature.
     */
    const val BROADCAST_PERMISSION = "tv.withaibuild.customiuizer.r14.permission.BROADCAST"
    const val SET_ANIMATION_SCALE_ACTION = ACTION_PREFIX + "SetAnimationScale"
    const val EXTRA_ANIMATION_SCALE_TYPE = "animation_scale_type"
    const val EXTRA_ANIMATION_SCALE_VALUE = "animation_scale_value"
    const val SET_UPDATER_SERVICES_ACTION = ACTION_PREFIX + "SetUpdaterServices"
    const val REPAIR_UPDATER_SERVICES_ACTION = ACTION_PREFIX + "RepairUpdaterServices"
    const val CLEAR_UPDATER_REMINDER_ACTION = ACTION_PREFIX + "ClearUpdaterReminder"
    const val SET_MIUI_DAEMON_STATE_ACTION = ACTION_PREFIX + "SetMiuiDaemonState"
    const val SET_XIAOMI_COMPONENTS_ACTION = ACTION_PREFIX + "SetXiaomiComponents"
    const val SET_XIAOMI_PACKAGES_ACTION = ACTION_PREFIX + "SetXiaomiPackages"
    const val EXTRA_UPDATER_SERVICE_NAMES = "updater_service_names"
    const val EXTRA_UPDATER_SERVICE_STATES = "updater_service_states"
    const val EXTRA_PACKAGE_NAMES = "package_names"
    const val EXTRA_COMPONENT_NAMES = "component_names"
    const val EXTRA_COMPONENT_STATES = "component_states"
    const val EXTRA_APPLICATION_STATE = "application_state"

    /**
     * Result codes for actions the settings app sends as an ordered broadcast.
     *
     * They exist so the settings app can tell "the module is not in the host" from "the
     * module handled it", without asking a question the settings process cannot answer from
     * its own LSPosed bind state. [fastRebootReceiver] sets [ACTION_HANDLED] immediately
     * before invoking the reboot service. A broadcast no receiver claims arrives at the
     * sender's result receiver still carrying [ACTION_UNHANDLED], while a claimed action
     * that cannot invoke the service returns [ACTION_FAILED].
     */
    const val ACTION_UNHANDLED = Activity.RESULT_CANCELED
    const val ACTION_HANDLED = Activity.RESULT_OK
    const val ACTION_FAILED = Activity.RESULT_FIRST_USER
    private const val TOGGLE_WITHOUT_TOAST = -1

    @JvmStatic
    fun handleAction(context: Context, key: String?): Boolean {
        return handleAction(context, key, false)
    }

    @JvmStatic
    fun handleAction(context: Context, key: String?, skipLock: Boolean): Boolean {
        return handleAction(context, key, skipLock, null)
    }

    @JvmStatic
    fun handleAction(context: Context, key: String?, skipLock: Boolean, bundle: Bundle?): Boolean {
        if (key == null || key.isEmpty()) return false
        val action = MainModule.mPrefs.getInt(key + "_action", 1)
        return handleResolvedAction(context, key, action, skipLock, bundle)
    }

    /**
     * Executes the action identified by [action] for [key].
     *
     * This overload does not read `key + "_action"` again: the action type is fixed by the
     * caller. The [key] is still used for action-specific payloads such as the launch target
     * app, shortcut or toggle state, which are resolved by the existing helpers.
     */
    @JvmStatic
    @JvmOverloads
    fun handleResolvedAction(
        context: Context,
        key: String,
        action: Int,
        skipLock: Boolean = false,
        bundle: Bundle? = null,
    ): Boolean {
        if (action <= 1) return false
        if (action in 85..88) {
            if (isMediaActionsAllowed(context)) {
                sendDownUpKeyEvent(context, action, false)
            }
            return true
        }
        return executeResolvedAction(context, key, action, skipLock, bundle)
    }

    private fun executeResolvedAction(
        context: Context,
        key: String,
        action: Int,
        skipLock: Boolean,
        bundle: Bundle?,
    ): Boolean {
        return when (action) {
            2 -> commonSendAction(context, "ExpandNotifications")
            3 -> commonSendAction(context, "ExpandSettings")
            4 -> commonSendAction(context, "LockDevice")
            5 -> commonSendAction(context, "GoToSleep")
            6 -> commonSendAction(context, "TakeScreenshot")
            7 -> commonSendAction(context, "OpenRecents")
            8 -> GlobalActionsIntentHelper.launchAppIntent(context, key, skipLock)
            9 -> GlobalActionsIntentHelper.launchShortcutIntent(context, key, skipLock)
            10 -> toggleThis(context, MainModule.mPrefs.getInt(key + "_toggle", 0))
            11 -> commonSendAction(context, "SwitchToPrevApp")
            12 -> commonSendAction(context, "OpenPowerMenu")
            13 -> commonSendAction(context, "ClearMemory")
            14 -> commonSendAction(context, "ToggleColorInversion")
            15 -> commonSendAction(context, "GoBack")
            16 -> commonSendAction(context, "SimulateMenu")
            17 -> commonSendAction(context, "OpenVolumeDialog")
            18 -> commonSendAction(context, "VolumeUp")
            19 -> commonSendAction(context, "VolumeDown")
            20 -> GlobalActionsIntentHelper.launchActivityIntent(context, key, skipLock)
            22 -> commonSendAction(context, "SwitchOneHanded")
            23 -> commonSendAction(context, "ClearNotifications")
            24 -> commonSendAction(context, "ForceClose")
            25 -> commonSendAction(context, "ScrollToTop")
            26 -> showSidebar(context, bundle)
            27 -> commonSendAction(context, "FloatingWindow")
            28 -> commonSendAction(context, "PinningWindow")
            29 -> commonSendAction(context, "SplitScreen")
            33 -> commonSendAction(context, "TogglePipVisibility")
            34 -> commonSendAction(context, "TogglePipStash")
            else -> false
        }
    }

    @JvmStatic
    fun getActionResId(action: Int): Int = GlobalActionPresentation.titleResId(action)

    // The state reads and the requests wait for Binder. Use the process's serial worker
    // only after sender validation, and finish each delivery even when the queue rejects it.
    private fun BroadcastReceiver.dispatchServiceToggle(context: Context, action: String) {
        val ordered = isOrderedBroadcast
        if (ordered) resultCode = ACTION_FAILED
        val handler = backgroundHandler(context.classLoader)
        val pending = goAsync()
        var queued = false
        try {
            queued = handler.post {
                ModuleHelper.guarded {
                    try {
                        val label = ModuleHelper.guarded(0) { requestServiceToggle(context, action) }
                        if (ordered && label != 0) pending.resultCode = ACTION_HANDLED
                        if (label != TOGGLE_WITHOUT_TOAST) {
                            context.mainExecutor.execute { ModuleHelper.guarded { showToggleFeedback(context, label) } }
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
        } finally {
            if (!queued) pending.finish()
        }
    }

    private fun showToggleFeedback(context: Context, label: Int) {
        val id = if (label == 0) R.string.preference_unavailable else label
        Toast.makeText(context, ModuleHelper.getModuleRes(context).getString(id), Toast.LENGTH_SHORT).show()
    }

    internal fun reportControllerToggle(receiver: BroadcastReceiver, context: Context, label: Int) {
        if (receiver.isOrderedBroadcast) receiver.resultCode = if (label != 0) ACTION_HANDLED else ACTION_FAILED
        showToggleFeedback(context, label)
    }

    /** Radios acknowledge requests while transitioning. Read back modes written synchronously. */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun requestServiceToggle(context: Context, action: String): Int {
        return when (action) {
            ACTION_PREFIX + "ToggleWiFi" -> {
                val wifi = context.getSystemService(WifiManager::class.java) ?: return 0
                val enable = !wifi.isWifiEnabled
                if (!wifi.setWifiEnabled(enable)) return 0
                if (enable) R.string.toggle_wifi_on else R.string.toggle_wifi_off
            }
            ACTION_PREFIX + "ToggleBluetooth" -> {
                val bt = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return 0
                val enable = !bt.isEnabled
                val accepted = if (enable) bt.enable() else bt.disable()
                if (!accepted) return 0
                if (enable) R.string.toggle_bt_on else R.string.toggle_bt_off
            }
            ACTION_PREFIX + "ToggleNFC" -> {
                val nfc = XposedHelpers.callStaticMethod(NfcAdapter::class.java, "getNfcAdapter",
                    context.applicationContext) as? NfcAdapter ?: return 0
                val enable = !nfc.isEnabled
                if (XposedHelpers.callMethod(nfc, if (enable) "enable" else "disable") != true) return 0
                if (enable) R.string.toggle_nfc_on else R.string.toggle_nfc_off
            }
            ACTION_PREFIX + "ToggleMobileData" -> {
                val id = dataSubscription(context) ?: return 0
                val phone = context.getSystemService(TelephonyManager::class.java)
                    ?.createForSubscriptionId(id) ?: return 0
                if (!phone.isDataCapable || phone.simState != TelephonyManager.SIM_STATE_READY) return 0
                val enable = !phone.isDataEnabled
                // MIUI dispatches the user request asynchronously across phones. Never
                // apply a direction computed before a change of the selected data SIM.
                if (dataSubscription(context) != id) return 0
                phone.setDataEnabledForReason(TelephonyManager.DATA_ENABLED_REASON_USER, enable)
                if (enable) R.string.toggle_mobiledata_on else R.string.toggle_mobiledata_off
            }
            ACTION_PREFIX + "ToggleSoundProfile" -> {
                val audio = context.getSystemService(AudioManager::class.java) ?: return 0
                val target = when (audio.ringerMode) {
                    AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_SILENT
                    AudioManager.RINGER_MODE_SILENT -> AudioManager.RINGER_MODE_VIBRATE
                    AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_NORMAL
                    else -> return 0
                }
                audio.ringerMode = target
                if (audio.ringerMode != target) return 0
                when (target) {
                    AudioManager.RINGER_MODE_SILENT -> R.string.toggle_sound_silent
                    AudioManager.RINGER_MODE_VIBRATE -> R.string.toggle_sound_vibrate
                    else -> R.string.toggle_sound_normal
                }
            }
            ACTION_PREFIX + "ToggleZenMode" -> {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return 0
                fun mode() = XposedHelpers.callMethod(manager, "getZenMode") as Int
                val target = when (mode()) {
                    0 -> 1 // Off to priority interruptions.
                    in 1..3 -> 0
                    else -> return 0
                }
                // Use the same manual request as QuietModeTile. MIUI's wrapper also
                // replaces the user's suppressedVisualEffects when turning Zen on.
                XposedHelpers.callMethod(manager, "setZenMode", target, null, "DNDTile")
                if (mode() == target) TOGGLE_WITHOUT_TOAST else 0
            }
            ACTION_PREFIX + "ToggleAutoRotation" -> {
                // Match the tile's foreground user. Let WindowManager choose the current
                // angle without resetting the accessibility toggle in RotationPolicy.
                val policy = XposedHelpers.findClass("com.android.internal.view.RotationPolicy", context.classLoader)
                fun locked() = XposedHelpers.callStaticMethod(policy, "isRotationLocked", context) as Boolean
                val wasLocked = locked()
                val global = XposedHelpers.findClass("android.view.WindowManagerGlobal", context.classLoader)
                val wm = XposedHelpers.callStaticMethod(global, "getWindowManagerService") ?: return 0
                if (wasLocked) XposedHelpers.callMethod(wm, "thawRotation")
                else XposedHelpers.callMethod(wm, "freezeRotation", -1)
                if (locked() == wasLocked) return 0
                if (wasLocked) R.string.toggle_autorotate_on else R.string.toggle_autorotate_off
            }
            else -> 0
        }
    }

    // Match DataUsageController. An unbound TelephonyManager can default to the voice SIM.
    private fun dataSubscription(context: Context): Int? {
        val id = SubscriptionManager.getDefaultDataSubscriptionId()
        if (SubscriptionManager.isUsableSubscriptionId(id)) return id
        val manager = context.getSystemService(SubscriptionManager::class.java) ?: return null
        val active = XposedHelpers.callMethod(manager, "getActiveSubscriptionIdList") as? IntArray
        return active?.firstOrNull { SubscriptionManager.isUsableSubscriptionId(it) }
    }

    private fun requestLocationChange(context: Context): Int {
        val controller = ModuleHelper.getDepInstance(context.classLoader,
            "com.android.systemui.statusbar.policy.LocationController") ?: return 0
        val enable = !(XposedHelpers.callMethod(controller, "isLocationEnabled") as Boolean)
        if (XposedHelpers.callMethod(controller, "setLocationEnabled", enable) != true) return 0
        return if (enable) R.string.toggle_gps_on else R.string.toggle_gps_off
    }

    private fun requestHotspotChange(context: Context): Int {
        val controller = ModuleHelper.getDepInstance(context.classLoader,
            "com.android.systemui.statusbar.policy.HotspotController") ?: return 0
        // The void setter silently ignores requests while waiting. Match MiuiHotspotTile's
        // terminal states so a second gesture during shutdown cannot turn tethering back on.
        if (XposedHelpers.getBooleanField(controller, "mWaitingForTerminalState")) return 0
        val enable = when (XposedHelpers.getIntField(controller, "mHotspotState")) {
            11, 14 -> true // disabled or failed
            13 -> false // enabled
            else -> return 0
        }
        if (XposedHelpers.callMethod(controller, "isHotspotSupported") != true) return 0
        XposedHelpers.callMethod(controller, "setHotspotEnabled", enable)
        return if (enable) R.string.toggle_hotspot_on else R.string.toggle_hotspot_off
    }

    private fun requestNightModeChange(context: Context): Boolean {
        val manager = context.getSystemService(UiModeManager::class.java) ?: return false
        // NightModeTile inverts the displayed configuration, including automatic schedules.
        val enable = !context.resources.configuration.isNightModeActive
        val resolver = context.contentResolver
        val key = "dark_mode_enable_by_setting"
        val previous = Settings.System.getString(resolver, key)
        val marked = previous != "1" && Settings.System.putInt(resolver, key, 1)
        var accepted = false
        try {
            accepted = XposedHelpers.callMethod(manager, "setNightModeActivated", enable) == true
            return accepted
        } finally {
            // A schedule change can reset the marker while the service is handling the request.
            if (!accepted && marked && Settings.System.getString(resolver, key) == "1") {
                Settings.System.putString(resolver, key, previous)
            }
        }
    }

    @JvmField
    val mSBReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        @SuppressLint("WrongConstant", "MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            ModuleHelper.guarded {
                val action = intent.action
                if (action == null) return
                if (!ModuleHelper.isTrustedBroadcast(
                        this,
                        Helpers.modulePkg,
                        "android",
                        "com.android.systemui",
                        "com.miui.home",
                        rejectionResultCode = ACTION_FAILED
                    )
                ) return

                when (action) {
                    ACTION_PREFIX + "TogglePipVisibility", ACTION_PREFIX + "TogglePipStash" -> {
                        val code = if (action.endsWith("Visibility")) SystemPipActions.HIDE else SystemPipActions.STASH
                        val accepted = SystemPipActions.request(code)
                        if (isOrderedBroadcast) resultCode = if (accepted) ACTION_HANDLED else ACTION_FAILED
                        return
                    }
                    ACTION_PREFIX + "RestartSystemUI" -> Process.killProcess(Process.myPid())
                    ACTION_PREFIX + "ClearNotifications" -> {
                        val nms = XposedHelpers.callStaticMethod(NotificationManager::class.java, "getService")
                        XposedHelpers.callMethod(nms, "cancelAllNotifications", null, 0)
                    }
                    ACTION_PREFIX + "ClearMemory" -> {
                        val clearIntent = Intent("com.android.systemui.taskmanager.Clear")
                        clearIntent.putExtra("show_toast", true)
                        context.sendBroadcast(clearIntent)
                    }
                    ACTION_PREFIX + "RestartLauncher" -> {
                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        XposedHelpers.callMethod(am, "forceStopPackage", "com.miui.home")
                    }
                    ACTION_PREFIX + "RestartSecurityCenter" -> {
                        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        XposedHelpers.callMethod(am, "forceStopPackage", "com.miui.securitycenter")
                    }
                    ACTION_PREFIX + "FloatingWindow" -> {
                        ModuleHelper.guarded {
                            MiuiMultiWindowUtils.startSmallFreeformForControlCenter(context)
                        }
                    }
                    ACTION_PREFIX + "SwitchOneHanded" -> {
                        Settings.Secure.putInt(context.contentResolver, "one_handed_mode_activated", 1)
                        return
                    }
                    ACTION_PREFIX + "ScrollToTop" -> {
                        Handler(Looper.getMainLooper()).postDelayed({
                            var swipeDownEvt: MotionEvent? = null
                            var swipeMoveEvt: MotionEvent? = null
                            var swipeUpEvt: MotionEvent? = null
                            ModuleHelper.guarded {
                                try {
                                    val injectInputEventMethod = InputManager::class.java.getDeclaredMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                                    val instanceMethod = InputManager::class.java.getDeclaredMethod("getInstance")
                                    val im = instanceMethod.invoke(InputManager::class.java) as InputManager
                                    val uptimeMillis = SystemClock.uptimeMillis()
                                    swipeDownEvt = MotionEvent.obtain(uptimeMillis, uptimeMillis, MotionEvent.ACTION_DOWN, 500f, 500f, 0)
                                    swipeDownEvt?.setSource(InputDevice.SOURCE_TOUCHSCREEN)
                                    injectInputEventMethod.invoke(im, swipeDownEvt, 1)
                                    swipeMoveEvt = MotionEvent.obtain(uptimeMillis, uptimeMillis + 25, MotionEvent.ACTION_MOVE, 500f, 240000f, 0)
                                    swipeMoveEvt?.setSource(InputDevice.SOURCE_TOUCHSCREEN)
                                    injectInputEventMethod.invoke(im, swipeMoveEvt, 2)
                                    swipeUpEvt = MotionEvent.obtain(uptimeMillis, uptimeMillis + 25, MotionEvent.ACTION_UP, 500f, 240000f, 0)
                                    swipeUpEvt?.setSource(InputDevice.SOURCE_TOUCHSCREEN)
                                    injectInputEventMethod.invoke(im, swipeUpEvt, 2)
                                } finally {
                                    swipeDownEvt?.recycle()
                                    swipeMoveEvt?.recycle()
                                    swipeUpEvt?.recycle()
                                }
                            }
                        }, 100L)
                    }
                    ACTION_PREFIX + "ExpandNotifications" -> {
                        val mStatusBar = ModuleHelper.getDepInstance(context.classLoader, "com.android.systemui.statusbar.phone.CentralSurfaces")
                        val callbacks = XposedHelpers.getObjectField(mStatusBar, "mCommandQueueCallbacks")
                        XposedHelpers.callMethod(callbacks, "animateExpandNotificationsPanel")
                    }
                    ACTION_PREFIX + "ExpandSettings" -> {
                        val forceExpand = intent.getBooleanExtra("forceExpand", false)
                        val mStatusBar = ModuleHelper.getDepInstance(context.classLoader, "com.android.systemui.statusbar.phone.CentralSurfaces")
                        val mControlCenterController = XposedHelpers.getObjectField(mStatusBar, "mControlCenterController")
                        val isUseControlCenter = XposedHelpers.callMethod(mControlCenterController, "isUseControlCenter") as Boolean
                        if (isUseControlCenter) {
                            if (forceExpand || XposedHelpers.callMethod(mControlCenterController, "isCollapsed") as Boolean) {
                                val lazyControlCenter = XposedHelpers.getObjectField(mControlCenterController, "controlCenter")
                                val controlCenter = XposedHelpers.callMethod(lazyControlCenter, "get")
                                XposedHelpers.callMethod(controlCenter, "animateExpandSettingsPanel", "")
                            } else {
                                XposedHelpers.callMethod(mControlCenterController, "collapseControlCenter", true, true)
                            }
                            return
                        }
                        val callbacks = XposedHelpers.getObjectField(mStatusBar, "mCommandQueueCallbacks")
                        XposedHelpers.callMethod(callbacks, "animateExpandSettingsPanel", "")
                    }
                    ACTION_PREFIX + "OpenRecents" -> {
                        val recentIntent = Intent("SYSTEM_ACTION_RECENTS")
                        recentIntent.setPackage("com.android.systemui")
                        context.sendBroadcast(recentIntent)
                    }
                    ACTION_PREFIX + "OpenVolumeDialog" -> {
                        val mStatusBar = ModuleHelper.getDepInstance(context.classLoader, "com.android.systemui.statusbar.phone.CentralSurfaces")
                        val mVolumeComponent = XposedHelpers.getObjectField(mStatusBar, "mVolumeComponent")
                        val mVolumeDialogPlugin = XposedHelpers.getObjectField(mVolumeComponent, "mDialog")
                        val miuiVolumeDialog = XposedHelpers.getObjectField(mVolumeDialogPlugin, "mVolumeDialogImpl")
                        if (miuiVolumeDialog == null) {
                            XposedHelpers.log("OpenVolumeDialog", "MIUI volume dialog is NULL!")
                            return
                        }

                        val mHandler = XposedHelpers.getObjectField(miuiVolumeDialog, "mHandler") as Handler
                        mHandler.post {
                            ModuleHelper.guarded {
                                val mShowing = XposedHelpers.getBooleanField(miuiVolumeDialog, "mShowing")
                                val mExpanded = XposedHelpers.getBooleanField(miuiVolumeDialog, "mExpanded")

                                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                val isInCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
                                if (mShowing) {
                                    if (mExpanded || isInCall) {
                                        XposedHelpers.callMethod(miuiVolumeDialog, "dismissH", 1)
                                    } else {
                                        val mDialogView = XposedHelpers.getObjectField(miuiVolumeDialog, "mDialogView")
                                        val mExpandButton = XposedHelpers.getObjectField(mDialogView, "mExpandButton") as View
                                        val mClickExpand = XposedHelpers.getObjectField(mDialogView, "expandListener") as View.OnClickListener
                                        mClickExpand.onClick(mExpandButton)
                                    }
                                } else {
                                    val mController = XposedHelpers.getObjectField(mVolumeDialogPlugin, "mController")
                                    if (isInCall) {
                                        XposedHelpers.callMethod(mController, "setActiveStream", 0)
                                        XposedHelpers.setBooleanField(miuiVolumeDialog, "mNeedReInit", true)
                                    } else if (am.isMusicActive()) {
                                        XposedHelpers.callMethod(mController, "setActiveStream", 3)
                                        XposedHelpers.setBooleanField(miuiVolumeDialog, "mNeedReInit", true)
                                    }
                                    XposedHelpers.callMethod(miuiVolumeDialog, "showH", 1)
                                }
                            }
                        }
                    }
                    ACTION_PREFIX + "ToggleHotspot", ACTION_PREFIX + "ToggleGPS" -> {
                        val label = ModuleHelper.guarded(0) {
                            if (action == ACTION_PREFIX + "ToggleGPS") requestLocationChange(context)
                            else requestHotspotChange(context)
                        }
                        reportControllerToggle(this, context, label)
                        return
                    }
                    ACTION_PREFIX + "ToggleZenMode" -> {
                        val available = ModuleHelper.guarded(false) {
                            val controller = ModuleHelper.getDepInstance(context.classLoader,
                                "com.android.systemui.statusbar.policy.ZenModeController")
                            controller != null && XposedHelpers.callMethod(controller, "isZenAvailable") == true
                        }
                        if (available) dispatchServiceToggle(context, action)
                        else reportControllerToggle(this, context, 0)
                        return
                    }
                    ACTION_PREFIX + "ToggleFlashlight" -> {
                        XposedHelpers.callStaticMethod(XposedHelpers.findClass("com.miui.systemui.util.CommonUtil", context.classLoader), "toggleTorch")
                    }
                    ACTION_PREFIX + "ToggleNightMode" -> {
                        val accepted = ModuleHelper.guarded(false) { requestNightModeChange(context) }
                        if (isOrderedBroadcast) resultCode = if (accepted) ACTION_HANDLED else ACTION_FAILED
                        if (!accepted) showToggleFeedback(context, 0)
                        return
                    }
                    ACTION_PREFIX + "ToggleWiFi", ACTION_PREFIX + "ToggleBluetooth", ACTION_PREFIX + "ToggleNFC",
                    ACTION_PREFIX + "ToggleAutoRotation", ACTION_PREFIX + "ToggleSoundProfile",
                    ACTION_PREFIX + "ToggleMobileData" -> {
                        dispatchServiceToggle(context, action)
                        return
                    }
                    ACTION_PREFIX + "WakeUp" -> {
                        XposedHelpers.callMethod(context.getSystemService(Context.POWER_SERVICE), "wakeUp", SystemClock.uptimeMillis())
                    }
                    ACTION_PREFIX + "GoToSleep" -> {
                        XposedHelpers.callMethod(context.getSystemService(Context.POWER_SERVICE), "goToSleep", SystemClock.uptimeMillis(), 4, 0)
                    }
                    ACTION_PREFIX + "LockDevice" -> {
                        XposedHelpers.callMethod(context.getSystemService(Context.POWER_SERVICE), "goToSleep", SystemClock.uptimeMillis(), 7, 0)
                    }
                    ACTION_PREFIX + "TakeScreenshot" -> {
                        context.sendBroadcast(Intent("android.intent.action.CAPTURE_SCREENSHOT"))
                    }
                    ACTION_PREFIX + "GoBack" -> {
                        Thread {
                            ModuleHelper.guarded {
                                Instrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                            }
                        }.start()
                    }
                    ACTION_PREFIX + "VolumeUp" -> {
                        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        audioManager.adjustVolume(AudioManager.ADJUST_RAISE, 1 shl 12 /* FLAG_FROM_KEY */ or AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_ALLOW_RINGER_MODES or AudioManager.FLAG_PLAY_SOUND or AudioManager.FLAG_VIBRATE)
                    }
                    ACTION_PREFIX + "VolumeDown" -> {
                        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        audioManager.adjustVolume(AudioManager.ADJUST_LOWER, 1 shl 12 /* FLAG_FROM_KEY */ or AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_ALLOW_RINGER_MODES or AudioManager.FLAG_PLAY_SOUND or AudioManager.FLAG_VIBRATE)
                    }
                    ACTION_PREFIX + "OpenPowerMenu" -> {
                        val mCommandQueue = ModuleHelper.getDepInstance(context.classLoader, "com.android.systemui.statusbar.CommandQueue")
                        XposedHelpers.callMethod(mCommandQueue, "showGlobalActionsMenu")
                    }
                    ACTION_PREFIX + "LaunchIntent" -> {
                        val launchIntent = intent.getParcelableExtra("intent", Intent::class.java)
                        if (launchIntent != null) {
                            var user = 0
                            if (launchIntent.hasExtra("user")) {
                                user = launchIntent.getIntExtra("user", 0)
                                launchIntent.removeExtra("user")
                            }
                            if (user != 0) {
                                XposedHelpers.callMethod(context, "startActivityAsUser", launchIntent, XposedHelpers.newInstance(UserHandle::class.java, user))
                            } else {
                                context.startActivity(launchIntent)
                            }
                        }
                    }
                    ACTION_PREFIX + "SaveLastMusicPausedTime" -> {
                        Settings.System.putLong(context.contentResolver, "last_music_paused_time", java.lang.System.currentTimeMillis())
                    }
                }
                if (isOrderedBroadcast) resultCode = ACTION_HANDLED
            }
        }
    }

    @JvmStatic
    fun miuizerSettingsHook(lpparam: PackageReadyParam, hideUpdater: Boolean, hideEnterprise: Boolean) {
        refreshGlobalActionsSnapshot()
        if (settingsIconPos > 0) installGlobalActionsSnapshot()
        if (hideUpdater || hideEnterprise) SettingsEntryHooks.hideSearchEntries(lpparam)
        if (hideEnterprise) SettingsEntryHooks.hideEnterpriseMode(lpparam)
        if (settingsIconPos <= 0 && !hideUpdater) return
        val settingsIconResId = if (settingsIconPos > 0) MainModule.getResourceHooks().addFakeResource("ic_miuizer_settings", R.drawable.ic_miuizer_settings, "drawable") else 0
        ModuleHelper.findAndHookMethod("com.android.settings.MiuiSettings", lpparam.classLoader, "updateHeaderList", List::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    if (throwable != null) return XposedHelpers.throwOrReturn(throwable, result)
                    val headers = chain.getArg(0) as? MutableList<*> ?: return result
                    if (hideUpdater && SettingsEntryHooks.hideUpdater) {
                        SettingsEntryHooks.removeSystemAppUpdaterHeaders(headers)
                    }

                    val mContext = (chain.getThisObject() as Activity).baseContext
                    val opt = settingsIconPos
                    if (opt <= 0 || settingsIconResId == 0) return result

                    val headerCls = XposedHelpers.findClassIfExists("com.android.settingslib.miuisettings.preference.PreferenceActivity\$Header", lpparam.classLoader)
                    if (headerCls == null) return XposedHelpers.throwOrReturn(throwable, result)

                    val modRes = ModuleHelper.getModuleRes(mContext)
                    val header = XposedHelpers.newInstance(headerCls)
                    XposedHelpers.setLongField(header, "id", 666L)
                    val intent = Intent()
                    intent.setClassName(Helpers.modulePkg, "tv.withaibuild.customiuizer.MainActivity")
                    intent.putExtra("from.settings", true)
                    XposedHelpers.setObjectField(header, "intent", intent)
                    XposedHelpers.setIntField(header, "iconRes", settingsIconResId)
                    XposedHelpers.setObjectField(header, "title", modRes.getString(R.string.app_name))
                    val bundle = Bundle()
                    val users = ArrayList<UserHandle>()
                    users.add(XposedHelpers.newInstance(UserHandle::class.java, 0) as UserHandle)
                    bundle.putParcelableArrayList("header_user", users)
                    XposedHelpers.setObjectField(header, "extras", bundle)

                    val themes = mContext.resources.getIdentifier("launcher_settings", "id", mContext.packageName)
                    val special = mContext.resources.getIdentifier("other_special_feature_settings", "id", mContext.packageName)

                    @Suppress("UNCHECKED_CAST")
                    val iconHeaders = headers as MutableList<Any>
                    var position = 0
                    for (head in headers) {
                        position++
                        val id = XposedHelpers.getLongField(head, "id")
                        if (opt == 1 && id == -1L) {
                            iconHeaders.add(position - 1, header)
                            return XposedHelpers.throwOrReturn(throwable, result)
                        }
                        if (opt == 2 && id == themes.toLong()) {
                            iconHeaders.add(position, header)
                            return XposedHelpers.throwOrReturn(throwable, result)
                        }
                        if (opt == 3 && id == special.toLong()) {
                            iconHeaders.add(position, header)
                            return XposedHelpers.throwOrReturn(throwable, result)
                        }
                    }
                    if (headers.size > 25) iconHeaders.add(25, header) else iconHeaders.add(header)
                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
        if (settingsIconResId == 0) return
        ModuleHelper.hookAllMethods("com.android.settings.MiuiSettings\$HeaderAdapter", lpparam.classLoader, "setIcon", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val args = chain.getArgs()
                    val iconRes = XposedHelpers.getIntField(args[1], "iconRes")
                    if (iconRes == settingsIconResId) {
                        val icon = XposedHelpers.getObjectField(args[0], "icon") as ImageView
                        val iconSize = XposedHelpers.getIntField(XposedHelpers.getSurroundingThis(chain.getThisObject()!!), "mNormalIconSize")
                        icon.layoutParams.height = iconSize
                    }
                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun setupForegroundMonitor(lpparam: PackageReadyParam): FeatureInstallResult {
        val surfaces = lpparam.classLoader.loadClass("com.android.systemui.statusbar.phone.CentralSurfacesImpl")
        val listener = XposedHelpers.findField(surfaces, "mStateListener")
        val executor = XposedHelpers.findField(surfaces, "mUiBgExecutor")
        val context = XposedHelpers.findField(surfaces, "mContext")
        val start = surfaces.getDeclaredMethod("start")
        val changed = listener.type.getDeclaredMethod("onFullscreenStateChanged", Boolean::class.javaPrimitiveType)
        val monitor = object : ModuleHelper.PreferenceObserver, Runnable {
            @Volatile var owner = WeakReference<Any>(null)
            @Volatile var fullscreen = false
            @Volatile var enabled = false
            private var published: Boolean? = null

            override fun onChange(key: String?) {
                if (key != null && key != "various_showcallui") return
                val active = MainModule.mPrefs.getStringAsInt("various_showcallui", 0) == 1
                if (enabled == active) return
                enabled = active
                if (active) owner.get()?.let { submit(it) }
            }

            fun submit(host: Any) {
                if (enabled) (executor.get(host) as Executor).execute(this)
            }

            // The host executor need not be serial. Publish the latest state, never a queued stale edge.
            @Synchronized
            override fun run() = ModuleHelper.guarded {
                val host = owner.get() ?: return@guarded
                val value = fullscreen
                if (!enabled || published == value) return@guarded
                val resolver = (context.get(host) as Context).contentResolver
                if (Settings.Global.putInt(resolver, Various.CALL_FULLSCREEN, if (value) 1 else 0)) published = value
            }
        }
        val result = PreparedHookBatch().install(listOf(
            start to object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    val host = callback.getThisObject() ?: return
                    val controller = XposedHelpers.getObjectField(host, "mStatusBarStateController")
                    val current = XposedHelpers.getBooleanField(controller, "mIsFullscreen")
                    if (monitor.owner.get() === host && monitor.fullscreen == current) return
                    monitor.fullscreen = current
                    monitor.owner = WeakReference(host)
                    monitor.submit(host)
                }
            },
            changed to object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    val host = monitor.owner.get() ?: return
                    if (listener.get(host) !== callback.getThisObject()) return
                    val value = callback.getArg(0) as Boolean
                    if (monitor.fullscreen == value) return
                    monitor.fullscreen = value
                    monitor.submit(host)
                }
            },
        ))
        if (result == FeatureInstallResult.INSTALLED) {
            ModuleHelper.observePreferenceChange(monitor)
            monitor.onChange(null)
        }
        return result
    }

    private fun showSidebar(context: Context, bundle: Bundle?): Boolean {
        return ModuleHelper.guarded(false) {
            val showIntent = Intent(ACTION_PREFIX + "ShowSideBar")
            showIntent.setPackage("com.miui.securitycenter")
            if (bundle != null) {
                showIntent.putExtra("actionInfo", bundle)
            }
            ModuleHelper.sendBroadcastWithIdentity(context, showIntent)
            true
        }
    }

    @JvmStatic
    fun commonSendAction(context: Context, action: String): Boolean {
        return ModuleHelper.guarded(false) {
            ModuleHelper.sendBroadcastWithIdentity(context, Intent(ACTION_PREFIX + action))
            true
        }
    }

    private fun toggleThis(context: Context, what: Int): Boolean {
        val action = GlobalActionToggles.broadcastAction(what) ?: return false
        return commonSendAction(context, action)
    }

    @JvmStatic
    fun isMediaActionsAllowed(mContext: Context): Boolean {
        val am = mContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val isMusicActive = am.isMusicActive
        val isMusicActiveRemotely = XposedHelpers.callMethod(am, "isMusicActiveRemotely") as Boolean
        var isAllowed = isMusicActive || isMusicActiveRemotely
        if (!isAllowed) {
            val mCurrentTime = java.lang.System.currentTimeMillis()
            val mLastPauseTime = Settings.System.getLong(mContext.contentResolver, "last_music_paused_time", mCurrentTime)
            if (mCurrentTime - mLastPauseTime < 10 * 60 * 1000) isAllowed = true
        }
        return isAllowed
    }

    @JvmStatic
    fun sendDownUpKeyEvent(mContext: Context, keyCode: Int, vibrate: Boolean) {
        val am = mContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))

        if (vibrate && MainModule.mPrefs.getBoolean("controls_volumemedia_vibrate", true)) {
            HookUtils.performStrongVibration(mContext, MainModule.mPrefs.getBoolean("controls_volumemedia_vibrate_ignore"))
        }
    }
}
