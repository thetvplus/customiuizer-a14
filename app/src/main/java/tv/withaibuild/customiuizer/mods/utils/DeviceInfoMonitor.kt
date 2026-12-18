package tv.withaibuild.customiuizer.mods.utils

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.SystemUIStatusBarHooks
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.utils.PrefMap
import java.util.Properties
import java.lang.reflect.Field
import java.lang.ref.WeakReference

/**
 * Battery / device-temperature status bar text icon monitor.
 *
 * Goals: screen off pauses the ticker; screen on resumes immediately; no
 * message is sent to the main thread when the computed text has not changed;
 * sysfs reads back off on repeated failures; all user preferences are captured
 * in an immutable snapshot that is refreshed when a relevant preference key
 * changes.
 *
 * activeContext is the SystemUI application context, captured in the hook and
 * released in [stopMonitoring]. It is used to register/unregister the screen receiver
 * and schedule monitor ticks. Lint cannot see the explicit ownership/receiver
 * lifecycle, so the static-Context warning is suppressed at the object level.
 */
@SuppressLint("StaticFieldLeak")
object DeviceInfoMonitor {

    private const val MONITOR_MESSAGE = 200021
    private const val UPDATE_MESSAGE = 100021
    private const val BASE_MONITOR_DELAY_MS = 2000L
    private const val MAX_MONITOR_DELAY_MS = 60000L

    private val NETWORK_SPEED_VIEW_CANDIDATES = listOf(
        "com.android.systemui.statusbar.views.NetworkSpeedView",
        "com.miui.systemui.statusbar.views.NetworkSpeedView"
    )

    private data class DeviceData(val batteryText: String, val tempText: String)

    // The main handler consumes the latest complete sample under monitorLock.
    private var pendingReadings: DeviceData? = null

    private val monitorState = DeviceInfoMonitorState()

    private val monitorLock = Any()

    @Volatile
    private var config: DeviceInfoConfig? = null

    private var activeContext: Context? = null
    private var controller: WeakReference<Any>? = null
    private var activeMainHandler: Handler? = null
    private var activeBgHandler: Handler? = null
    private var screenReceiver: BroadcastReceiver? = null

    @Volatile private var batteryBroadcast: Intent? = null
    private var lpClassLoader: ClassLoader? = null

    private val preferenceObserver = object : ModuleHelper.PreferenceObserver {
        override fun onChange(key: String?) {
            if (key == null ||
                key.startsWith("system_statusbar_batterytempandcurrent") ||
                key.startsWith("system_statusbar_showdevicetemperature")
            ) {
                requestRefresh()
            }
        }
    }

    @JvmStatic
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun hook(lpparam: PackageReadyParam, mPrefs: PrefMap) {
        ModuleHelper.observePreferenceChange(preferenceObserver)

        val cfg = buildConfig(mPrefs)
        config = cfg
        if (!cfg.hasDeviceInfoWork) return
        val placement = resolveDeviceInfoPlacement(
            cfg.showBatteryDetail, cfg.showDeviceTemp, mPrefs.getBoolean("system_statusbar_dualrows"),
            mPrefs.getBoolean("system_statusbar_batterytempandcurrent_atright"),
            mPrefs.getBoolean("system_statusbar_showdevicetemperature_atright"),
        )
        lpClassLoader = lpparam.classLoader

        val networkSpeedViewClass = resolveNetworkSpeedViewClass(lpparam.classLoader)?.name
        if (networkSpeedViewClass == null) {
            XposedHelpers.log("DeviceInfoMonitor: NetworkSpeedView not available, skipping icon slots")
        } else {
            if (placement.controllerManagedIconTypes.isNotEmpty()) {
                hookIconSlots(lpparam, placement)
            }
            hookNetworkSpeedView(lpparam, networkSpeedViewClass)
        }

        // Dual-row layouts create their own views but use the same sampler.
        hookMonitor(lpparam)
    }

    /**
     * Resolves the actual NetworkSpeedView class for this ROM, trying the known
     * candidates in order. Returns null if neither exists.
     *
     * The [probe] parameter is normally [XposedHelpers.findClassIfExists]; it is exposed so
     * unit tests can verify the resolution strategy without requiring a real ROM class loader.
     */
    @JvmStatic
    internal fun resolveNetworkSpeedViewClass(
        classLoader: ClassLoader,
        probe: (String, ClassLoader) -> Class<*>? = { name, loader -> XposedHelpers.findClassIfExists(name, loader) }
    ): Class<*>? {
        for (name in NETWORK_SPEED_VIEW_CANDIDATES) {
            val found = try {
                probe(name, classLoader)
            } catch (oom: OutOfMemoryError) {
                throw oom
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                null
            }
            if (found != null) return found
        }
        return null
    }

    internal fun lastPublishedIcon(type: Int): Pair<Boolean, String> = monitorState.getLastPublished(type)

    internal fun isReadingVisible(type: Int) = monitorState.isVisible(type)

    private fun buildConfig(mPrefs: PrefMap): DeviceInfoConfig {
        val dualRows = mPrefs.getBoolean("system_statusbar_dualrows")
        return DeviceInfoConfig(
            showBatteryDetail = mPrefs.getBoolean("system_statusbar_batterytempandcurrent"),
            showDeviceTemp = mPrefs.getBoolean("system_statusbar_showdevicetemperature"),
            batteryInCharge = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_incharge"),
            batteryTempDecimal = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_temp_decimal"),
            batteryFixCurrentRatio = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_fixcurrentratio"),
            batteryPositive = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_positive"),
            batterySingleRow = dualRows || mPrefs.getBoolean("system_statusbar_batterytempandcurrent_singlerow"),
            batteryReverseOrder = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_reverseorder"),
            batteryHideUnit = mPrefs.getStringAsInt("system_statusbar_batterytempandcurrent_hideunit", 0),
            deviceTempSingleRow = dualRows || mPrefs.getBoolean("system_statusbar_showdevicetemperature_singlerow"),
            deviceTempReverseOrder = mPrefs.getBoolean("system_statusbar_showdevicetemperature_reverseorder"),
            deviceTempHideUnit = mPrefs.getBoolean("system_statusbar_showdevicetemperature_hideunit"),
            batteryContentOpt = mPrefs.getStringAsInt("system_statusbar_batterytempandcurrent_content", 1),
            deviceTempContentOpt = mPrefs.getStringAsInt("system_statusbar_showdevicetemperature_content", 1)
        )
    }

    // The controller can predate its views or outlive all of them. Collapse a row rebuild
    // into one check against the attached views, after all attach/detach callbacks finish.
    private val refresh = Runnable { ModuleHelper.guarded { onConfigMayHaveChanged() } }

    internal fun requestRefresh() {
        val main = SystemUIStatusBarHooks.statusBarMainHandler
        if (!main.hasCallbacks(refresh)) main.post(refresh)
    }

    internal fun bindController(owner: Any) {
        val main = SystemUIStatusBarHooks.statusBarMainHandler
        if (Looper.myLooper() !== main.looper) {
            main.post { ModuleHelper.guarded { bindController(owner) } }
            return
        }
        if (controller?.get() === owner) return
        controller = WeakReference(owner)
        if (activeBgHandler != null) stopMonitoring()
        requestRefresh()
    }

    private fun onConfigMayHaveChanged() {
        val source = controller ?: return
        val owner = source.get() ?: return stopMonitoring()
        val mPrefs = MainModule.mPrefs ?: return
        val requested = buildConfig(mPrefs)
        val newConfig = requested.copy(
            showBatteryDetail = requested.showBatteryDetail && SystemUIStatusBarHooks.hasStatusbarTextIcon(91),
            showDeviceTemp = requested.showDeviceTemp && SystemUIStatusBarHooks.hasStatusbarTextIcon(92),
        )
        synchronized(monitorLock) {
            if (config == newConfig && activeBgHandler != null) return
            config = newConfig
            if (!newConfig.hasDeviceInfoWork) {
                if (activeBgHandler != null) stopMonitoring()
                return
            }
            if (activeBgHandler == null) {
                val context = XposedHelpers.getObjectField(owner, "mContext") as Context
                val handler = XposedHelpers.getObjectField(owner, "mBgHandler") as Handler
                startMonitoring(context, handler.looper)
                return
            }
            clearPendingReadingsLocked()
            if (!newConfig.showBatteryDetail) hideReading(91)
            if (!newConfig.showDeviceTemp) hideReading(92)
            requestImmediateTickLocked()
        }
    }

    private fun hookIconSlots(lpparam: PackageReadyParam, placement: DeviceInfoPlacement) {
        val StatusBarIconHolder = XposedHelpers.findClass(
            "com.android.systemui.statusbar.phone.StatusBarIconHolder",
            lpparam.classLoader
        )

        val typeField = XposedHelpers.findFieldIfExists(StatusBarIconHolder, "mType") ?: return
        val addHolder = ModuleHelper.findAndHookMethod(
            "com.android.systemui.statusbar.phone.StatusBarIconController\$IconManager",
            lpparam.classLoader,
            "addHolder",
            Int::class.javaPrimitiveType!!, String::class.java, Boolean::class.javaPrimitiveType!!,
            StatusBarIconHolder, createIconHolderHook(typeField),
        )
        if (addHolder == null) return

        hookNetworkSpeedConstructor(
            lpparam.classLoader,
            object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    if (callback.getThrowable() != null) return
                    val iconController = XposedHelpers.getObjectField(
                        callback.getThisObject(),
                        "mStatusBarIconController"
                    ) ?: return
                    val iconList = XposedHelpers.getObjectField(iconController, "mStatusBarIconList") ?: return
                    for (iconType in placement.controllerManagedIconTypes) {
                        val slot = SystemUIStatusBarHooks.getSlotNameByType(iconType)
                        var iconHolder = XposedHelpers.callMethod(iconList, "getIconHolder", 0, slot)
                        if (iconHolder == null) {
                            iconHolder = XposedHelpers.newInstance(StatusBarIconHolder)
                            XposedHelpers.setObjectField(iconHolder, "mType", iconType)
                            XposedHelpers.callMethod(iconController, "setIcon", slot, iconHolder)
                        }
                    }
                }
            }
        )
    }

    internal fun createIconHolderHook(typeField: Field) = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) = interceptAddHolder(callback, typeField)
    }

    private fun interceptAddHolder(param: BeforeHookCallback, typeField: Field) {
        val iconHolder = param.getArg(3) ?: return
        val type = typeField.getInt(iconHolder)
        if (type != 91 && type != 92) return

        // Confirmed custom type. The whole custom handling path is in a fatal-aware boundary;
        // any non-fatal failure returns null so SystemUI does not crash on an unknown icon type.
        try {
            val thisObj = param.getThisObject() ?: run {
                param.returnAndSkip(null)
                return
            }

            val group = findIconManagerGroup(thisObj) ?: run {
                param.returnAndSkip(null)
                return
            }

            val requestedIndex = param.getArg(0) as Int

            // If a custom icon with the same type already lives in this group, reuse it.
            for (j in 0 until group.childCount) {
                val child = group.getChildAt(j)
                if (child != null && child.getTag(SystemUIStatusBarHooks.textIconTagId) == type) {
                    param.returnAndSkip(child)
                    return
                }
            }

            val context = findIconManagerContext(thisObj, group) ?: run {
                param.returnAndSkip(null)
                return
            }

            val lp = try {
                XposedHelpers.callMethod(thisObj, "onCreateLayoutParams") as? LinearLayout.LayoutParams
                    ?: LinearLayout.LayoutParams(-2, -2)
            } catch (oom: OutOfMemoryError) {
                throw oom
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                LinearLayout.LayoutParams(-2, -2)
            }

            val iconView = try {
                SystemUIStatusBarHooks.createStatusbarTextIcon(context, lp, type, true) ?: run {
                    param.returnAndSkip(null)
                    return
                }
            } catch (oom: OutOfMemoryError) {
                throw oom
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                XposedHelpers.log("DeviceInfoMonitor: failed to create custom icon view for type $type: ${t.javaClass.simpleName}")
                param.returnAndSkip(null)
                return
            }

            val safeIndex = StatusbarViewMaths.clampStatusIconInsertIndex(requestedIndex, group.childCount)
            group.addView(iconView, safeIndex)
            SystemUIStatusBarHooks.registerStatusbarTextIcon(iconView)

            val classLoader = lpClassLoader
            if (classLoader != null) {
                CustomTextIconTintRoute.registerForIconManager(iconView, thisObj, classLoader, "left")
            } else {
                XposedHelpers.log("DeviceInfoMonitor: cannot register dark receiver, class loader not captured")
            }

            param.returnAndSkip(iconView)
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log("DeviceInfoMonitor: addHolder custom path failed: ${t.javaClass.simpleName}")
            param.returnAndSkip(null)
        }
    }

    private fun findIconManagerGroup(iconManager: Any): ViewGroup? {
        return FieldCandidateResolver.resolve(iconManager, listOf("mGroup", "mIcons", "iconGroup"))
    }

    private fun findIconManagerContext(iconManager: Any, fallbackGroup: ViewGroup): Context? {
        val context = try {
            XposedHelpers.getObjectField(iconManager, "mContext")
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
        return (context as? Context) ?: fallbackGroup.context
    }

    private fun hookNetworkSpeedView(lpparam: PackageReadyParam, className: String) {
        ModuleHelper.findAndHookMethod(
            className,
            lpparam.classLoader,
            "getSlot",
            object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    val nsView = callback.getThisObject() as? View ?: return
                    val tagData = nsView.getTag(SystemUIStatusBarHooks.textIconTagId)
                    if (tagData != null) {
                        callback.returnAndSkip(SystemUIStatusBarHooks.getSlotNameByType(tagData as Int))
                    }
                }
            }
        )
    }

    /**
     * Installs the ticker.
     *
     * Deliberately takes no [DeviceInfoConfig]. It used to capture the one built at hook time
     * in the constructor hook's closure and hand it to every tick for the life of the
     * process, so [onConfigMayHaveChanged] refreshed a `config` field that the ticker never
     * read: changing the temperature format, the hide-unit option or the in-charge
     * condition had no effect until SystemUI restarted, while the preference screen behaved as
     * though it had. Each tick now takes one snapshot of the volatile field and uses that.
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun hookMonitor(lpparam: PackageReadyParam) {
        hookNetworkSpeedConstructor(lpparam.classLoader, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                bindController(callback.getThisObject() ?: return)
            }
        })
    }

    private fun hookNetworkSpeedConstructor(loader: ClassLoader, hook: MethodHook) =
        ModuleHelper.findAndHookConstructor(
            "com.android.systemui.statusbar.policy.NetworkSpeedController", loader,
            Context::class.java, Looper::class.java,
            "com.android.systemui.statusbar.phone.StatusBarIconController",
            java.util.concurrent.Executor::class.java,
            "com.android.systemui.settings.UserTracker", ConnectivityManager::class.java,
            "com.android.systemui.statusbar.policy.MinimalismModeController",
            "com.android.systemui.dump.DumpManager", hook,
        )

    private fun startMonitoring(mContext: Context, looper: Looper) {
        synchronized(monitorLock) {
            if (config?.hasDeviceInfoWork != true) return
            activeBgHandler?.removeMessages(MONITOR_MESSAGE)
            clearPendingReadingsLocked()
            stopScreenReceiverLocked()

            val handlerId = monitorState.startNewGeneration()
            monitorState.screenOn = (mContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
            monitorState.resetFailCount()
            activeMainHandler = object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) = ModuleHelper.guarded {
                    synchronized(monitorLock) {
                        if (!monitorState.screenOn || !monitorState.isActiveMain(handlerId)) return@guarded
                        if (msg.what != UPDATE_MESSAGE) return@guarded
                        val data = pendingReadings ?: return@guarded
                        pendingReadings = null
                        applyReading(handlerId, 91, data.batteryText)
                        applyReading(handlerId, 92, data.tempText)
                    }
                }
            }
            activeBgHandler = object : Handler(looper) {
                override fun handleMessage(msg: Message) = ModuleHelper.guarded {
                    if (!monitorState.isActiveBg(handlerId)) return@guarded
                    if (msg.what == MONITOR_MESSAGE) {
                        val current = config ?: return@guarded
                        doMonitorTick(mContext, current, handlerId)
                    }
                }
            }
            activeContext = mContext
            try {
                startScreenReceiverLocked(mContext)
                requestImmediateTickLocked()
            } catch (oom: OutOfMemoryError) {
                val cleanup = CleanupActions(oom)
                cleanup.run { stopMonitoring() }
                cleanup.finish()
                throw oom
            } catch (error: Throwable) {
                val cleanup = CleanupActions(error)
                cleanup.run { stopMonitoring() }
                cleanup.finish()
            }
        }
    }

    private fun requestImmediateTickLocked() {
        if (!monitorState.screenOn || config?.hasDeviceInfoWork != true) return
        val handler = activeBgHandler ?: return
        handler.removeMessages(MONITOR_MESSAGE)
        handler.sendEmptyMessage(MONITOR_MESSAGE)
    }

    private fun startScreenReceiverLocked(context: Context) {
        if (screenReceiver != null) return
        screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
                synchronized(monitorLock) {
                    if (screenReceiver !== this) return@guarded
                    when (intent.action) {
                        Intent.ACTION_BATTERY_CHANGED -> {
                            val previous = batteryBroadcast
                            batteryBroadcast = intent
                            val cfg = config ?: return@guarded
                            if (monitorState.screenOn && cfg.readingsChanged(previous, intent)) {
                                requestImmediateTickLocked()
                            }
                        }
                        Intent.ACTION_SCREEN_ON -> {
                            monitorState.screenOn = true
                            requestImmediateTickLocked()
                        }
                        Intent.ACTION_SCREEN_OFF -> {
                            monitorState.screenOn = false
                            activeBgHandler?.removeMessages(MONITOR_MESSAGE)
                            clearPendingReadingsLocked()
                        }
                    }
                }
            }
        }.also { receiver ->
            batteryBroadcast = context.registerReceiver(
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_BATTERY_CHANGED)
                },
                Context.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun stopScreenReceiverLocked() {
        val receiver = screenReceiver ?: return
        screenReceiver = null
        batteryBroadcast = null
        try {
            activeContext?.unregisterReceiver(receiver)
        } catch (oom: OutOfMemoryError) {
            throw oom
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
        }
    }

    private fun stopMonitoring() {
        synchronized(monitorLock) {
            hideReading(91)
            hideReading(92)
            monitorState.stop()
            monitorState.resetFailCount()
            activeBgHandler?.removeMessages(MONITOR_MESSAGE)
            clearPendingReadingsLocked()
            try { stopScreenReceiverLocked() }
            finally {
                activeMainHandler = null
                activeBgHandler = null
                activeContext = null
            }
        }
    }

    private fun hideReading(type: Int) {
        if (monitorState.isVisible(type)) applyReading(monitorState.activeMainHandlerId, type, "")
    }

    /**
     * One monitor pass on the NetworkSpeedController background thread.
     *
     * The next tick is scheduled from `finally`: a sysfs read that returns an unexpected shape
     * must degrade to "no reading this round", never to a ticker that stops for the rest of the
     * process lifetime.
     */
    private fun doMonitorTick(mContext: Context, cfg: DeviceInfoConfig, handlerId: Long) {
        if (!monitorState.screenOn || !cfg.hasDeviceInfoWork || cfg !== config) return
        if (!monitorState.isActiveBg(handlerId)) return

        try {
            val data = readDeviceData(mContext, cfg, handlerId)
            if (data != null) publishReadings(cfg, data, handlerId)
        } finally {
            scheduleNextTick(handlerId)
        }
    }

    private fun publishReadings(cfg: DeviceInfoConfig, data: DeviceData, handlerId: Long) {
        synchronized(monitorLock) {
            if (!monitorState.screenOn || cfg !== config || !monitorState.isActiveBg(handlerId) || !monitorState.isActiveMain(handlerId)) return

            val handler = activeMainHandler ?: return
            if (data.batteryText.isNotEmpty() || data.tempText.isNotEmpty()) monitorState.resetFailCount()
            else if (cfg.showDeviceTemp || cfg.showsBattery(batteryBroadcast)) monitorState.bumpFailCount()

            if (pendingReadings == null) {
                if (!monitorState.shouldPublish(handlerId, 91, data.batteryText.isNotEmpty(), data.batteryText) &&
                    !monitorState.shouldPublish(handlerId, 92, data.tempText.isNotEmpty(), data.tempText)) return
                if (!handler.sendEmptyMessage(UPDATE_MESSAGE)) return
            }
            pendingReadings = data
        }
    }

    private fun applyReading(handlerId: Long, type: Int, text: String) {
        val show = text.isNotEmpty()
        if (!monitorState.shouldPublish(handlerId, type, show, text)) return
        val visibilityChanged = monitorState.isVisible(type) != show
        monitorState.commitPublished(handlerId, type, show, text)
        SystemUIStatusBarHooks.updateStatusbarTextIcons(type, show, text, visibilityChanged)
    }

    private fun clearPendingReadingsLocked() {
        pendingReadings = null
        activeMainHandler?.removeMessages(UPDATE_MESSAGE)
    }

    private fun scheduleNextTick(handlerId: Long) {
        synchronized(monitorLock) {
            val cfg = config ?: return
            if (!monitorState.screenOn || !monitorState.isActiveBg(handlerId)) return
            if (!cfg.needsPolling(batteryBroadcast)) return
            val handler = activeBgHandler ?: return
            // A refresh queued during this read wins. Do not delay it or start
            // another recurring chain when the old tick's finally block runs.
            if (handler.hasMessages(MONITOR_MESSAGE)) return
            val delay = monitorState.calculateDelay(BASE_MONITOR_DELAY_MS, MAX_MONITOR_DELAY_MS)
            handler.sendEmptyMessageDelayed(MONITOR_MESSAGE, delay)
        }
    }

    private fun DeviceInfoConfig.showsBattery(battery: Intent?): Boolean =
        showBatteryDetail && (!batteryInCharge || charging(battery))

    private fun Intent?.temperature() = this?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE

    private fun Intent?.millivolts() = this?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        ?.takeIf { it in 1..Int.MAX_VALUE / 1000 } ?: 0

    // BatteryService compares both fields before publishing BATTERY_CHANGED. Only current,
    // CPU temperature and missing broadcast values require our own sampling interval.
    private fun DeviceInfoConfig.needsPolling(battery: Intent?): Boolean =
        (showDeviceTemp && (deviceTempContentOpt != 2 || battery.temperature() == Int.MIN_VALUE)) ||
            (showsBattery(battery) && (batteryContentOpt != 6 || battery.millivolts() == 0))

    private fun DeviceInfoConfig.readingsChanged(old: Intent?, new: Intent): Boolean {
        val battery = showsBattery(new)
        if (battery != showsBattery(old)) return true
        if ((showDeviceTemp && deviceTempContentOpt != 2) || (battery && batteryContentOpt != 6)) return false
        return (showDeviceTemp && old.temperature() != new.temperature()) ||
            (battery && old.millivolts() != new.millivolts())
    }

    private fun readDeviceData(mContext: Context, cfg: DeviceInfoConfig, handlerId: Long): DeviceData? {
        if (!monitorState.isActiveBg(handlerId)) return null

        val battery = batteryBroadcast
        val shouldShowBattery = cfg.showsBattery(battery)
        val shouldShowTemp = cfg.showDeviceTemp
        val needBatteryTemp = shouldShowTemp && DeviceInfoFormatter.needsBatteryTemperature(cfg.deviceTempContentOpt)
        val needCpuTemp = shouldShowTemp && DeviceInfoFormatter.needsCpuTemperature(cfg.deviceTempContentOpt)

        if (!shouldShowBattery && !shouldShowTemp) return DeviceData("", "")
        if (!cfg.needsPolling(battery)) return DeviceData(
            if (shouldShowBattery) DeviceInfoFormatter.formatVoltage(cfg, battery.millivolts() / 1000f) else "",
            if (shouldShowTemp) DeviceInfoFormatter.formatBatteryTemperature(cfg, battery.temperature()) else "",
        )

        val props = if (shouldShowBattery || needBatteryTemp) {
            readBatteryProps(mContext, battery, cfg, shouldShowBattery, needBatteryTemp)
        } else null
        val cpuProps: String? = if (needCpuTemp) DeviceInfoFormatter.readCpuTemp(ModuleHelper.getCPUThermalId()) else null

        val batteryText = if (shouldShowBattery && props != null) DeviceInfoFormatter.formatBatteryInfo(cfg, props) else ""
        val deviceText = if (shouldShowTemp) DeviceInfoFormatter.formatDeviceInfo(cfg, props, cpuProps) else ""
        return DeviceData(batteryText, deviceText)
    }

    private fun readBatteryProps(
        context: Context,
        battery: Intent?,
        cfg: DeviceInfoConfig,
        showBattery: Boolean,
        needDeviceTemp: Boolean,
    ): Properties? {
        val props = DeviceInfoFormatter.readBatteryProps() ?: Properties()
        val content = cfg.batteryContentOpt
        fun fill(key: String, valid: (Int) -> Boolean = { true }, value: () -> Int?) {
            if (props.getProperty(key)?.trim()?.toIntOrNull()?.let(valid) != true) {
                value()?.let { props.setProperty(key, it.toString()) }
            }
        }
        if (showBattery && content != 6) {
            fill("POWER_SUPPLY_CURRENT_NOW") {
                val current = context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                    ?.takeUnless { it == Int.MIN_VALUE }
                if (cfg.batteryFixCurrentRatio) current?.div(1000) else current
            }
        }
        if (showBattery && content in 2..7 && content != 3) {
            fill("POWER_SUPPLY_VOLTAGE_NOW", valid = { it > 0 }) {
                battery.millivolts().takeIf { it > 0 }?.times(1000)
            }
        }
        if (needDeviceTemp || showBattery && (content == 1 || content == 4)) {
            fill("POWER_SUPPLY_TEMP") {
                battery.temperature().takeUnless { it == Int.MIN_VALUE }
            }
        }
        return props.takeUnless { it.isEmpty }
    }
}

internal fun charging(battery: Intent?): Boolean =
    battery?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN) ==
        BatteryManager.BATTERY_STATUS_CHARGING

internal data class DeviceInfoPlacement(
    val hasDeviceInfoWork: Boolean,
    val dualRows: Boolean,
    val batteryAtRight: Boolean,
    val tempAtRight: Boolean,
    val batteryAtLeft: Boolean,
    val tempAtLeft: Boolean,
) {
    val controllerManagedIconTypes: List<Int> = buildList {
        if (batteryAtLeft || batteryAtRight) add(91)
        if (tempAtLeft || tempAtRight) add(92)
    }
}

internal fun resolveDeviceInfoPlacement(
    showBatteryDetail: Boolean,
    showDeviceTemp: Boolean,
    dualRows: Boolean,
    batteryAtRightPref: Boolean,
    tempAtRightPref: Boolean,
): DeviceInfoPlacement {
    // Dual-row owns both left and right custom text views itself. Controller
    // slots are only the single-row StatusBarIconController path.
    val controllerLeftRight = !dualRows
    return DeviceInfoPlacement(
        hasDeviceInfoWork = showBatteryDetail || showDeviceTemp,
        dualRows = dualRows,
        batteryAtRight = showBatteryDetail && controllerLeftRight && batteryAtRightPref,
        tempAtRight = showDeviceTemp && controllerLeftRight && tempAtRightPref,
        batteryAtLeft = showBatteryDetail && controllerLeftRight && !batteryAtRightPref,
        tempAtLeft = showDeviceTemp && controllerLeftRight && !tempAtRightPref,
    )
}
