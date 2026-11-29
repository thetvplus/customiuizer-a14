package tv.withaibuild.customiuizer.mods

import tv.withaibuild.customiuizer.mods.networkspeed.NetworkSpeedControllerHooks
import tv.withaibuild.customiuizer.mods.statusicons.MOBILE_ICON_STATE_CLASS
import tv.withaibuild.customiuizer.mods.statusicons.MobileDataIndicators
import tv.withaibuild.customiuizer.mods.statusicons.MOBILE_VIEW_CLASS
import android.content.Context
import android.content.res.Resources
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telephony.CellInfo
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.util.Pair
import android.util.SparseIntArray
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isGone
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.CustomTextIconTintRoute
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.statusbariconvisibility.StatusBarIconVisibilityEffect
import tv.withaibuild.customiuizer.mods.statusbariconvisibility.StatusBarIconVisibilityResolver
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookInstallStateMachine
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.OwnedRegistrations
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.StatusBarDisplayRegistry
import tv.withaibuild.customiuizer.mods.utils.StatusBarDisplayState
import tv.withaibuild.customiuizer.mods.utils.StatusBarNetworkSpeedDispatcher
import tv.withaibuild.customiuizer.mods.utils.releaseRegistrationSilently
import tv.withaibuild.customiuizer.mods.utils.StatusBarTextFit
import tv.withaibuild.customiuizer.mods.utils.StatusbarViewMaths
import tv.withaibuild.customiuizer.mods.utils.resolveDeviceInfoPlacement
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.HookUtils
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.util.ArrayList
import java.util.HashSet
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal fun resolveDigitalSignalCustomTextSizeDp(rawValue: Int): Float? =
    rawValue.takeIf { it > 0 }?.coerceIn(14, 40)?.times(0.5f)

internal fun resolveDigitalSignalLineSpacing(textSizeDp: Float): Float =
    if (textSizeDp > 8.5f) 0.85f else 0.9f

/**
 * Immutable snapshot of the status-bar icon visibility hide configuration.
 *
 * Contains one [Boolean] per `system_statusbaricons_*` key that is read in the three
 * hide-icon hot paths (`checkSlot`, `HideIconsSignalHook`, `HideIconsFromSystemManager`).
 * It holds no View, Context, Resources or controller.
 */
internal data class StatusBarIconVisibilitySnapshot(
    val id: Long,
    val hideHeadset: Boolean,
    val hideSound: Boolean,
    val hideDnd: Boolean,
    val hideAlarm: Boolean,
    val hideProfile: Boolean,
    val hideVpn: Boolean,
    val hideAirplane: Boolean,
    val hideNfc: Boolean,
    val hideSecondSpace: Boolean,
    val hideGps: Boolean,
    val hideWifi: Boolean,
    val hideHotspot: Boolean,
    val hideNoSims: Boolean,
    val hideBtBattery: Boolean,
    val hideBleUnlock: Boolean,
    val hideBluetoothIcn: Boolean,
    val hideVolte: Boolean,
    val hideSignal: Boolean,
    val hideSignalWifiConnected: Boolean,
    val hideSim1: Boolean,
    val hideSim2: Boolean,
    val hideSimNoData: Boolean,
    val hideRoaming: Boolean,
    val hidePrivacy: Boolean,
    val hideMute: Boolean,
    val hideSpeaker: Boolean,
    val hideRecord: Boolean,
    val hideWirelessHeadset: Boolean,
)

/**
 * Immutable snapshot of remaining status-bar layout flags that still lived in MethodHook bodies.
 *
 * Dual-row inflation, digital-signal ticks, network-type labels, mobile-type layout, horizontal
 * insets and the mobile-indicator hide path read only this object. Preference changes rebuild it;
 * they do not reinstall hooks.
 */
internal data class StatusBarLayoutSnapshot(
    val id: Long,
    val firstRowLeftPadding: Int,
    val firstRowRightPadding: Int,
    val clockSpan2Rows: Boolean,
    val showBatteryDetail: Boolean,
    val showDeviceTemp: Boolean,
    val batteryAtRight: Boolean,
    val tempAtRight: Boolean,
    val netspeedAtSecondRow: Boolean,
    val dualRowsLeftRatio: Int,
    val digitalSignalDualRows: Boolean,
    val digitalSignalHideUnit: Boolean,
    val netSpeedIntervalMs: Long,
    val convert4gToLte: Boolean,
    val mobileShownName: String,
    val mobileTypeSingleAtLeft: Boolean,
    val mobileTypeSingleLeftMargin: Int,
    val mobileTypeSingleRightMargin: Int,
    val mobileTypeSingleVerticalOffset: Int,
    val mobileTypeSingleFontSize: Int,
    val mobileTypeSingleBold: Boolean,
    val horizMarginLeft: Int,
    val horizMarginRight: Int,
    val mobileTypeIconOpt: Int,
    val hideMobileNetworkIndicator: Boolean,
    val mobileTypeSingle: Boolean,
    val mobileTypeShowOnWifi: Boolean,
)

internal fun resolveMobileTypeDisplayName(romName: String, snapshot: StatusBarLayoutSnapshot): String {
    if (snapshot.convert4gToLte) {
        return when (romName) {
            "4G" -> "LTE"
            "4G+" -> "LTE+"
            else -> romName
        }
    }
    return snapshot.mobileShownName
}

internal fun formatDigitalSignalLabel(level: Int, hideUnit: Boolean): String =
    if (level == CellInfo.UNAVAILABLE) "—"
    else if (hideUnit) level.toString() else level.toString() + "dBm"

/** Owns per-display layout, including second-row network speed delivery and custom text icons. */
object SystemUIStatusBarHooks {

    private val StatusBarCls = "com.android.systemui.statusbar.phone.CentralSurfacesImpl"

    val textIconTagId = ResourceHooks.getFakeResId("text_icon_tag")

    /** Nullable B3 icon-visibility runtime-state holder. Only created when a B3 feature is installed. */
    private var iconVisibilityRuntimeState: StatusBarIconVisibilityRuntimeState? = null

    /** Nullable layout-snapshot holder. Created when a remaining layout/type hook is installed. */
    private var layoutRuntimeState: StatusBarLayoutRuntimeState? = null

    /** Runtime state for B3 status-bar icon-visibility features. */
    private class StatusBarIconVisibilityRuntimeState {
        /** Process-scoped, atomically published snapshot for the status-bar icon visibility hot path. */
        val currentSnapshot = AtomicReference<StatusBarIconVisibilitySnapshot?>(null)

        /** Monotonic id generator for [StatusBarIconVisibilitySnapshot]. */
        val idGenerator = AtomicLong(0L)

        /** Keys whose changes require the status-bar icon visibility snapshot to be rebuilt. */
        val relevantKeys = setOf(
            "system_statusbaricons_headset",
            "system_statusbaricons_sound",
            "system_statusbaricons_dnd",
            "system_statusbaricons_alarm",
            "system_statusbaricons_profile",
            "system_statusbaricons_vpn",
            "system_statusbaricons_airplane",
            "system_statusbaricons_nfc",
            "system_statusbaricons_secondspace",
            "system_statusbaricons_gps",
            "system_statusbaricons_wifi",
            "system_statusbaricons_hotspot",
            "system_statusbaricons_nosims",
            "system_statusbaricons_btbattery",
            "system_statusbaricons_ble_unlock",
            "system_statusbaricons_bluetoothicn",
            "system_statusbaricons_volte",
            "system_statusbaricons_signal",
            "system_statusbaricons_signal_wificonnected",
            "system_statusbaricons_sim1",
            "system_statusbaricons_sim2",
            "system_statusbaricons_sim_nodata",
            "system_statusbaricons_roaming",
            "system_statusbaricons_privacy",
            "system_statusbaricons_mute",
            "system_statusbaricons_speaker",
            "system_statusbaricons_record",
            "system_statusbaricons_wireless_headset",
        )

        /** Preference observer that rebuilds the snapshot when a B3 icon-visibility key changes. */
        val observer = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                val state = this@StatusBarIconVisibilityRuntimeState
                if (key != null && key !in state.relevantKeys) return
                val built = buildStatusBarIconVisibilitySnapshot(MainModule.mPrefs, state.idGenerator)
                state.currentSnapshot.set(built)
            }
        }
    }

    /** Runtime state for remaining status-bar layout MethodHook bodies. */
    private class StatusBarLayoutRuntimeState {
        val currentSnapshot = AtomicReference<StatusBarLayoutSnapshot?>(null)
        val idGenerator = AtomicLong(0L)
        val relevantKeys = setOf(
            "system_statusbar_dualrows_firstrow_horizmargin",
            "system_statusbar_dualrows_firstrow_horizmargin_left",
            "system_statusbar_dualrows_firstrow_horizmargin_right",
            "system_statusbar_dualrows_clock_span2rows",
            "system_statusbar_batterytempandcurrent",
            "system_statusbar_showdevicetemperature",
            "system_statusbar_batterytempandcurrent_atright",
            "system_statusbar_showdevicetemperature_atright",
            "system_statusbar_netspeed_atsecondrow",
            "system_statusbar_dualrows_left_ratio",
            "system_statusbar_mobile_digital_signal_in2rows",
            "system_statusbar_mobile_digital_signal_hideunit",
            "system_netspeedinterval",
            "system_4gtolte",
            "system_statusbar_mobile_showname",
            "system_statusbar_mobiletype_single_atleft",
            "system_statusbar_mobiletype_single_leftmargin",
            "system_statusbar_mobiletype_single_rightmargin",
            "system_statusbar_mobiletype_single_verticaloffset",
            "system_statusbar_mobiletype_single_fontsize",
            "system_statusbar_mobiletype_single_bold",
            "system_statusbar_horizmargin_left",
            "system_statusbar_horizmargin_right",
            "system_mobiletypeicon",
            "system_networkindicator_mobile",
            "system_statusbar_mobiletype_single",
            "system_statusbar_mobiletype_show_wificonnected",
        )
        val observer = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                val state = this@StatusBarLayoutRuntimeState
                if (key != null && key !in state.relevantKeys) return@guarded
                state.currentSnapshot.set(buildStatusBarLayoutSnapshot(MainModule.mPrefs, state.idGenerator))
            }
        }
    }

    /** Ensures the B3 runtime-state holder exists, creating it and registering its observer on first use. */
    private fun ensureStatusBarIconVisibilityRuntimeState(): StatusBarIconVisibilityRuntimeState {
        return iconVisibilityRuntimeState ?: StatusBarIconVisibilityRuntimeState().also { created ->
            iconVisibilityRuntimeState = created
            ModuleHelper.observePreferenceChange(created.observer, created)
        }
    }

    private fun ensureStatusBarLayoutRuntimeState(): StatusBarLayoutRuntimeState {
        return layoutRuntimeState ?: StatusBarLayoutRuntimeState().also { created ->
            layoutRuntimeState = created
            ModuleHelper.observePreferenceChange(created.observer, created)
        }
    }

    internal fun installStatusBarLayoutSnapshot() {
        ensureStatusBarLayoutRuntimeState()
    }

    @JvmStatic
    fun getSlotNameByType(mIconType: Int): String {
        var slotName = ""
        if (mIconType == 91) {
            slotName = "battery_info"
        } else if (mIconType == 92) {
            slotName = "device_temp"
        }
        return slotName
    }

    @JvmStatic
    fun MonitorDeviceInfoHook(lpparam: PackageReadyParam, mPrefs: PrefMap) {
        SystemUIMonitorAndTileHooks.MonitorDeviceInfoHook(lpparam, mPrefs)
    }

    private fun getIconTextView(iconView: View): TextView? {
        return try {
            XposedHelpers.getObjectField(iconView, "mNetworkSpeedNumberText") as? TextView
                ?: iconView.findViewWithTag<View>("network_speed_number") as? TextView
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            iconView.findViewWithTag<View>("network_speed_number") as? TextView
        }
    }

    @JvmStatic
    fun initStatusbarTextIcon(mContext: Context, iconType: Int, iconView: View, fromController: Boolean) {
        if (!fromController) {
            try {
                XposedHelpers.callMethod(iconView, "setBlocked", false)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
            }
        }
        val iconTextView = getIconTextView(iconView)
        if (iconTextView == null) {
            XposedHelpers.log("SystemUIStatusBarHooks: no number TextView for text icon $iconType; skipping style init")
            return
        }
        val res = mContext.resources
        val styleId = res.getIdentifier("TextAppearance.StatusBar.Clock", "style", "com.android.systemui")
        if (styleId != 0) iconTextView.setTextAppearance(styleId)
        iconTextView.ellipsize = null
        var subKey = ""
        if (iconType == 91) {
            subKey = "batterytempandcurrent"
        } else if (iconType == 92) {
            subKey = "showdevicetemperature"
        }
        val customSizeDp = StatusbarViewMaths.resolveCustomTextSizeDp(
            MainModule.mPrefs.getInt("system_statusbar_${subKey}_fontsize", 0)
        )
        if (customSizeDp != null) {
            iconTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, customSizeDp)
        }
        val dualRows = (optIsDualContent(MainModule.mPrefs.getStringAsInt("system_statusbar_${subKey}_content", 1))
            && !MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_singlerow"))
        val lineCount = if (dualRows) 2 else 1
        iconTextView.includeFontPadding = false
        iconTextView.setSingleLine(false)
        iconTextView.maxLines = lineCount
        if (dualRows) {
            val textSizeDp = iconTextView.textSize / res.displayMetrics.density
            iconTextView.setLineSpacing(0f, if (textSizeDp > 8.5f) 0.85f else 0.9f)
        }
        StatusBarTextFit.applyBoldPreservingFamily(
            iconTextView,
            MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_bold")
        )
        var leftMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_leftmargin", 8)
        leftMargin = HookUtils.dp2px(leftMargin * 0.5f).toInt()
        var rightMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_rightmargin", 8)
        rightMargin = HookUtils.dp2px(rightMargin * 0.5f).toInt()
        iconTextView.setPaddingRelative(leftMargin, 0, rightMargin, 0)
        val verticalOffset = MainModule.mPrefs.getInt("system_statusbar_${subKey}_verticaloffset", 8)
        val offsetPx = if (verticalOffset != 8) {
            HookUtils.dp2px((verticalOffset - 8) * 0.5f)
        } else {
            0f
        }
        val fixedWidth = MainModule.mPrefs.getInt("system_statusbar_${subKey}_fixedcontent_width", 10)
        if (fixedWidth > 10) {
            val lp = iconTextView.layoutParams as LinearLayout.LayoutParams
            lp.width = HookUtils.dp2px(fixedWidth.toFloat()).toInt()
            iconTextView.layoutParams = lp
        }

        val align = MainModule.mPrefs.getStringAsInt("system_statusbar_${subKey}_align", 1)
        if (align == 2) {
            iconTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        } else if (align == 3) {
            iconTextView.textAlignment = View.TEXT_ALIGNMENT_CENTER
        } else if (align == 4) {
            iconTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_END
        }
        StatusBarTextFit.enableShrinkToFit(
            iconTextView,
            lineCount,
            iconTextView.lineSpacingMultiplier,
        )
        StatusBarTextFit.applyVerticalOffset(iconTextView, offsetPx)
    }

    private fun optIsDualContent(opt: Int): Boolean = opt == 1 || opt == 4 || opt == 5

    @JvmStatic
    fun createStatusbarTextIcon(mContext: Context, lp: LinearLayout.LayoutParams, iconType: Int, fromController: Boolean): View {
        // The host owns this native view. Compose remains confined to the settings process.
        val type = XposedHelpers.findClass("com.android.systemui.statusbar.views.NetworkSpeedView", mContext.classLoader)
        val iconView = XposedHelpers.newInstance(type, mContext) as LinearLayout
        iconView.tag = "slot_text_icon"
        val number = TextView(mContext).apply {
            tag = "network_speed_number"
            gravity = android.view.Gravity.CENTER_VERTICAL
            textDirection = View.TEXT_DIRECTION_LOCALE
            setSingleLine(false)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            }
        }
        val unit = TextView(mContext).apply {
            tag = "network_speed_unit"
            visibility = View.GONE
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(-2, 0).apply { gravity = android.view.Gravity.START }
        }
        iconView.addView(number)
        iconView.addView(unit)
        iconView.setTag(textIconTagId, iconType)
        if (lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        iconView.layoutParams = lp
        val mNumber = iconView.findViewWithTag<View>("network_speed_number")
        val mUnit = iconView.findViewWithTag<View>("network_speed_unit")
        if (mNumber != null) {
            try {
                XposedHelpers.setObjectField(iconView, "mNetworkSpeedNumberText", mNumber)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
            }
        }
        if (mUnit != null) {
            try {
                XposedHelpers.setObjectField(iconView, "mNetworkSpeedUnitText", mUnit)
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
            }
        }
        initStatusbarTextIcon(mContext, iconType, iconView, fromController)
        return iconView
    }

    /**
     * Battery detail / device temperature text icons created by this module inside SystemUI.
     *
     * SystemUI re-inflates the status bar on theme, density, display and fold changes, so a strong
     * static list keeps every dead View (and its Context) alive for the whole process lifetime and
     * makes the 2 s monitor tick walk detached views. References are weak and dead entries are
     * dropped on every register/update. All access happens on the SystemUI main thread.
     */
    private val statusbarTextIcons = ArrayList<WeakReference<View>>(4)
    private val firstType92UpdateLog = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * DarkIconDispatcher receivers and StatusBarIconController icon groups registered by this
     * module, keyed by the MiuiPhoneStatusBarView generation they belong to.
     *
     * The weak [statusbarTextIcons] registry alone is not enough: addDarkReceiver makes the
     * dispatcher singleton hold a strong reference to every module View, so a dead status bar
     * generation is never collected and keeps receiving dark callbacks. Registrations from a
     * previous generation are removed (removeDarkReceiver / removeIconGroup) whenever a newer
     * generation appears. All access is on the SystemUI main thread.
     */
    /**
     * Per-display status bar state. SystemUI may host multiple status bars (fold cover,
     * external display, etc.); each display has its own generation, second row and
     * registration list so a new generation on display 0 cannot clean a live status bar
     * on display 1.
     *
     * The registry is given a scheduler that posts a single pending-prune runnable to the
     * SystemUI main looper. This bounds the cleanup of never-bound pending owners and avoids
     * a permanent background thread.
     */
    private val statusBarDisplayRegistry: StatusBarDisplayRegistry<View, LinearLayout>

    private val statusBarMainHandler = Handler(Looper.getMainLooper())
    private var statusBarPendingPruneScheduled = false
    private val statusBarPendingPruneRunnable = Runnable {
        statusBarPendingPruneScheduled = false
        statusBarDisplayRegistry.prune()
    }

    init {
        statusBarDisplayRegistry = StatusBarDisplayRegistry(
            onPendingChanged = { hasPending ->
                if (hasPending) {
                    if (!statusBarPendingPruneScheduled) {
                        statusBarPendingPruneScheduled = true
                        statusBarMainHandler.postDelayed(statusBarPendingPruneRunnable, STATUS_BAR_PENDING_PRUNE_DELAY_MS)
                    }
                } else {
                    statusBarMainHandler.removeCallbacks(statusBarPendingPruneRunnable)
                    statusBarPendingPruneScheduled = false
                }
            }
        )
    }

    /** Process-level once-guard for the status bar view onDetachedFromWindow hook. */
    private val statusBarViewDetachHookInstaller = HookInstallStateMachine()

    /** Tag on the module-inflated second-row network speed view, used to find it again per generation. */
    private const val NETSPEED_ROW2_TAG = "customiuizer_netspeed_row2"

    /** Process-level once-guarded hook installer for the network speed second row. */
    private val netSpeedSecondRowHookInstaller = HookInstallStateMachine()

    /** ClassLoader captured when the network speed hook is installed; used by the callback. */
    private var netSpeedSecondRowClassLoader: ClassLoader? = null

    /**
     * Resolve the display id for a status bar view. [View.getDisplay] is preferred; before
     * attach it may be null, in which case we fall back to the view's context. A null result
     * means the view is not yet associated with a display and should use the temporary
     * identity-scoped pending bucket.
     */
    private fun resolveDisplayId(view: View): Int? {
        val display = view.display
        if (display != null) return display.displayId
        // A14's adjusted-display lookup can return null despite the SDK annotation.
        val contextDisplay: android.view.Display? = view.context.display
        return contextDisplay?.displayId
    }

    private const val STATUS_BAR_PENDING_PRUNE_DELAY_MS = 250L

    private val netSpeedMainHandler = Handler(Looper.getMainLooper())
    private val netSpeedSequence = AtomicLong(0)
    private val netSpeedLastAppliedSequence = AtomicLong(0)
    private val netSpeedDelivery by lazy {
        StatusBarNetworkSpeedDispatcher.LatestDelivery(
            post = { netSpeedMainHandler.post(it) },
            deliver = { payload, sequence ->
                ModuleHelper.guarded {
                    StatusBarNetworkSpeedDispatcher.dispatch(
                        payload, sequence, netSpeedLastAppliedSequence,
                        statusBarDisplayRegistry, ::applyNetworkSpeedToRow,
                    )
                }
            },
        )
    }

    private fun installNetSpeedSecondRowHook(lpparam: PackageReadyParam) {
        netSpeedSecondRowClassLoader = lpparam.classLoader
        netSpeedSecondRowHookInstaller.install {
            ModuleHelper.findAndHookMethodSilently(
                "com.android.systemui.statusbar.phone.StatusBarIconControllerImpl",
                lpparam.classLoader,
                "setNetworkSpeedIcon",
                "com.android.systemui.statusbar.policy.NetworkSpeedState",
                netSpeedSecondRowHookCallback,
            )
        }
    }

    /**
     * Install a process-level once-guarded hook on [MiuiPhoneStatusBarView.onDetachedFromWindow].
     *
     * When a status bar view is detached, release the exact owner from the per-display registry
     * and run a prune. This is the primary lifecycle boundary for displays that never re-attach
     * (for example on display removal or process recreation).
     */
    private fun installStatusBarViewLifecycleHook(lpparam: PackageReadyParam) {
        statusBarViewDetachHookInstaller.install {
            ModuleHelper.findAndHookMethod(
                "com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView",
                lpparam.classLoader,
                "onDetachedFromWindow",
                object : MethodHook() {
                    override fun after(callback: AfterHookCallback) {
                        val sbView = callback.getThisObject() as View
                        statusBarMainHandler.post {
                            statusBarDisplayRegistry.detach(sbView)
                            statusBarDisplayRegistry.prune()
                        }
                    }
                },
            )
            true
        }
    }

    /**
     * Shared hook callback for the network speed second row.
     *
     * The hook may run on the NetworkSpeedController background handler. It therefore does not
     * read the registry or touch any View directly. It only copies the payload, assigns a
     * monotonic sequence, and submits to the process-owned latest-value slot. The main task
     * reads the current registry only when delivering; no View, owner or snapshot is captured.
     */
    private val netSpeedSecondRowHookCallback by lazy { createNetSpeedSecondRowHook(netSpeedDelivery) }

    internal fun createNetSpeedSecondRowHook(
        delivery: StatusBarNetworkSpeedDispatcher.LatestDelivery,
    ) = object : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null) return
            val networkSpeedState = callback.getArg(0)
            val number = XposedHelpers.getObjectField(networkSpeedState, "networkSpeedNumber")
            val unit = XposedHelpers.getObjectField(networkSpeedState, "networkSpeedUnit")
            val visible = XposedHelpers.getObjectField(networkSpeedState, "visible")
            val payload = StatusBarNetworkSpeedDispatcher.NetworkSpeedPayload(number, unit, visible)
            delivery.submit(payload, netSpeedSequence.incrementAndGet())
        }
    }

    private fun applyNetworkSpeedToRow(
        state: StatusBarDisplayState<View, LinearLayout>,
        payload: StatusBarNetworkSpeedDispatcher.NetworkSpeedPayload,
    ) {
        val row = state.secondRow?.get() ?: return
        val owner = state.generation?.get() ?: return

        if (!row.isAttachedToWindow) return
        if (state.generation?.get() !== owner) return
        if (state.secondRow?.get() !== row) return

        var networkSpeedView: View? = row.findViewWithTag(NETSPEED_ROW2_TAG)
        if (networkSpeedView == null) {
            val ctx = row.context
            val layoutResId = ctx.resources.getIdentifier("network_speed", "layout", "com.android.systemui")
            if (layoutResId == 0) return
            val created = LayoutInflater.from(ctx).inflate(layoutResId, null) ?: return
            created.tag = NETSPEED_ROW2_TAG
            row.addView(created, 0, LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.MATCH_PARENT))

            val classLoader = netSpeedSecondRowClassLoader ?: return
            val DarkIconDispatcher = ModuleHelper.getDepInstance(classLoader, "com.android.systemui.plugins.DarkIconDispatcher")
            if (DarkIconDispatcher == null) return

            val added = try {
                XposedHelpers.callMethod(DarkIconDispatcher, "addDarkReceiver", created)
                true
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                false
            }
            if (added) {
                state.registrations.register(owner) {
                    releaseRegistrationSilently(DarkIconDispatcher, "removeDarkReceiver", created, "network-speed-row2")
                }
            }
            networkSpeedView = created
        }

        XposedHelpers.callMethod(networkSpeedView, "setBlocked", false)
        XposedHelpers.callMethod(networkSpeedView, "setNetworkSpeed", payload.number, payload.unit)
        XposedHelpers.callMethod(networkSpeedView, "setVisibilityByController", payload.visible)
    }

    @JvmStatic
    fun registerStatusbarTextIcon(iconView: View) {
        for (i in statusbarTextIcons.indices.reversed()) {
            val existing = statusbarTextIcons[i].get()
            if (existing == null || existing === iconView) statusbarTextIcons.removeAt(i)
        }
        statusbarTextIcons.add(WeakReference(iconView))
    }

    @JvmStatic
    fun updateStatusbarTextIcons(iconType: Int, show: Boolean, text: String) {
        for (i in statusbarTextIcons.indices.reversed()) {
            val iconView = statusbarTextIcons[i].get()
            if (iconView == null || !iconView.isAttachedToWindow) {
                statusbarTextIcons.removeAt(i)
                continue
            }
            if (iconView.getTag(textIconTagId) != iconType) continue
            try {
                XposedHelpers.callMethod(iconView, "setVisibilityByController", show)
                if (show) XposedHelpers.callMethod(iconView, "setNetworkSpeed", text, "")
                if (iconType == 92 && firstType92UpdateLog.compareAndSet(false, true)) {
                    XposedHelpers.log("DeviceInfoMonitor: ICON_UPDATE_92 show=$show text=$text matchCount=${statusbarTextIcons.size}")
                }
            } catch (t: Throwable) {
                FatalErrors.unwrapAndRethrowIfFatal(t)
                // If the custom NetworkSpeedView does not have the expected methods, fall back to
                // a plain View visibility/text update so the icon degrades rather than crashing.
                try {
                    iconView.visibility = if (show) View.VISIBLE else View.GONE
                    val numberView = iconView.findViewWithTag<View>("network_speed_number")
                    if (show && numberView is TextView) {
                        numberView.text = text
                    }
                } catch (t2: Throwable) {
                    FatalErrors.unwrapAndRethrowIfFatal(t2)
                }
                XposedHelpers.log("updateStatusbarTextIcons fallback for $iconType: ${t.javaClass.simpleName}")
            }
        }
    }

    private fun addDualRowsDeviceInfoIcons(
        parent: ViewGroup,
        types: List<Int>,
        insertAtStart: Boolean,
        side: String,
        classLoader: ClassLoader,
        sbView: View,
        state: StatusBarDisplayState<View, LinearLayout>,
    ) {
        if (types.isEmpty()) return
        for (iconType in types) {
            val iconView = createStatusbarTextIcon(
                parent.context,
                LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.MATCH_PARENT),
                iconType,
                false,
            )
            if (insertAtStart) parent.addView(iconView, 0) else parent.addView(iconView)
            registerStatusbarTextIcon(iconView)
            if (iconType == 92) {
                XposedHelpers.log("DeviceInfoMonitor: TYPE92_VIEW_CREATED fromController=false side=$side")
            }
            val handle = CustomTextIconTintRoute.register(iconView, classLoader, side)
            state.registrations.register(sbView) {
                handle.release("generation-replaced")
            }
        }
    }

    @JvmStatic
    fun DualRowsStatusbarHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", lpparam.classLoader, "onFinishInflate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val sbView = callback.getThisObject() as FrameLayout
                if (XposedHelpers.getAdditionalInstanceField(sbView, "dualRowsLayoutAdded") != null) return
                // A new inflation is a generation boundary for this display. Resolve the display
                // now if possible; otherwise the view stays in the identity-scoped pending bucket
                // until onAttachedToWindow provides a real displayId.
                val displayId = resolveDisplayId(sbView)
                val state = if (displayId != null) {
                    statusBarDisplayRegistry.bind(sbView, displayId)
                } else {
                    statusBarDisplayRegistry.getOrCreatePending(sbView)
                }
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val firstRowLeftPadding = layout.firstRowLeftPadding
                val firstRowRightPadding = layout.firstRowRightPadding
                val clock2Rows = layout.clockSpan2Rows
                val mContext = sbView.context
                val leftContainer = XposedHelpers.getObjectField(sbView, "mStatusBarLeftContainer") as LinearLayout
                leftContainer.setTag("mStatusBarLeftContainer")
                val statusBarcontents = leftContainer.parent as LinearLayout
                val leftLayout = LinearLayout(mContext)
                val rightLayout = LinearLayout(mContext)
                statusBarcontents.addView(leftLayout, 0)
                statusBarcontents.addView(rightLayout)
                leftLayout.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                rightLayout.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                val leftGroup: LinearLayout

                if (clock2Rows) {
                    val mMiuiClock = XposedHelpers.getObjectField(sbView, "mClock") as TextView
                    leftContainer.removeView(mMiuiClock)
                    leftGroup = LinearLayout(mContext)
                    leftLayout.addView(mMiuiClock)
                    leftLayout.addView(leftGroup)
                    leftLayout.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    val groupLp = LinearLayout.LayoutParams(0, -1, 1f)
                    leftGroup.layoutParams = groupLp
                } else {
                    leftGroup = leftLayout
                    if (firstRowLeftPadding > 0) {
                        leftContainer.setPaddingRelative(firstRowLeftPadding, 0, 0, 0)
                    }
                }
                leftGroup.orientation = LinearLayout.VERTICAL
                statusBarcontents.removeView(leftContainer)
                leftGroup.addView(leftContainer)
                val secondLeft = LinearLayout(mContext)
                leftGroup.addView(secondLeft)
                leftLayout.id = leftContainer.id
                leftContainer.id = View.NO_ID
                XposedHelpers.setObjectField(sbView, "mStatusBarLeftContainer", leftLayout)

                val rightContainer = XposedHelpers.getObjectField(callback.getThisObject(), "mSystemIconArea") as ViewGroup
                val mFullscreenStatusBarNotificationIconArea = XposedHelpers.getObjectField(callback.getThisObject(), "mFullscreenStatusBarNotificationIconArea") as View
                rightContainer.removeView(mFullscreenStatusBarNotificationIconArea)
                secondLeft.addView(mFullscreenStatusBarNotificationIconArea)
                val mDripStatusBarNotificationIconArea = XposedHelpers.getObjectField(callback.getThisObject(), "mDripStatusBarNotificationIconArea") as View
                leftContainer.removeView(mDripStatusBarNotificationIconArea)
                secondLeft.addView(mDripStatusBarNotificationIconArea)
                secondLeft.orientation = LinearLayout.VERTICAL
                val leftLp = LinearLayout.LayoutParams(-1, 0, 1f)
                leftContainer.layoutParams = leftLp
                secondLeft.layoutParams = leftLp
                secondLeft.gravity = Gravity.START or Gravity.CENTER_VERTICAL

                XposedHelpers.setObjectField(callback.getThisObject(), "mSystemIconArea", rightLayout)
                val firstRight = LinearLayout(mContext)
                rightLayout.addView(firstRight)
                firstRight.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                if (firstRowRightPadding > 0) {
                    firstRight.setPaddingRelative(0, 0, firstRowRightPadding, 0)
                }
                val secondRight = LinearLayout(mContext)
                rightLayout.addView(secondRight)
                secondRight.gravity = Gravity.END or Gravity.CENTER_VERTICAL

                rightLayout.orientation = LinearLayout.VERTICAL
                val rightLp = LinearLayout.LayoutParams(-1, 0, 1f)
                firstRight.layoutParams = rightLp
                secondRight.layoutParams = rightLp

                val rightChildCount = rightContainer.childCount
                for (i in rightChildCount - 1 downTo 0) {
                    val child = rightContainer.getChildAt(i)
                    rightContainer.removeView(child)
                    firstRight.addView(child, 0)
                }

                val resSystemIconsId = sbView.resources.getIdentifier("system_icons", "id", lpparam.packageName)
                rightLayout.id = resSystemIconsId

                val showBatteryDetail = layout.showBatteryDetail
                val showDeviceTemp = layout.showDeviceTemp
                val batteryAtRight = layout.batteryAtRight
                val tempAtRight = layout.tempAtRight
                val leftIconTypes = ArrayList<Int>()
                val rightIconTypes = ArrayList<Int>()
                if (showBatteryDetail) {
                    if (batteryAtRight) rightIconTypes.add(91) else leftIconTypes.add(91)
                }
                if (showDeviceTemp) {
                    if (tempAtRight) rightIconTypes.add(92) else leftIconTypes.add(92)
                }
                addDualRowsDeviceInfoIcons(
                    parent = leftContainer,
                    types = leftIconTypes,
                    insertAtStart = false,
                    side = "left",
                    classLoader = lpparam.classLoader,
                    sbView = sbView,
                    state = state,
                )
                addDualRowsDeviceInfoIcons(
                    parent = secondRight,
                    types = rightIconTypes,
                    insertAtStart = true,
                    side = "right",
                    classLoader = lpparam.classLoader,
                    sbView = sbView,
                    state = state,
                )

                statusBarcontents.removeView(rightContainer)

                XposedHelpers.setAdditionalInstanceField(callback.getThisObject(), "leftLayout", leftLayout)
                XposedHelpers.setAdditionalInstanceField(callback.getThisObject(), "rightLayout", rightLayout)
                XposedHelpers.setAdditionalInstanceField(callback.getThisObject(), "dualRowsLayoutAdded", true)

                if (layout.netspeedAtSecondRow) {
                    // The second row for this display is where the network speed view lives.
                    // The hook itself is installed at most once per process via a state machine.
                    state.secondRow = WeakReference(secondRight)
                    installNetSpeedSecondRowHook(lpparam)
                }
            }
        })

        installStatusBarViewLifecycleHook(lpparam)

        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", lpparam.classLoader, "updateCutoutLocation", object : MethodHook(-1000) {
            override fun after(callback: AfterHookCallback) {
                val mCurrentStatusBarType = XposedHelpers.getObjectField(callback.getThisObject(), "mCurrentStatusBarType") as Int
                val leftLayout = XposedHelpers.getAdditionalInstanceField(callback.getThisObject(), "leftLayout") as LinearLayout?
                val rightLayout = XposedHelpers.getAdditionalInstanceField(callback.getThisObject(), "rightLayout") as LinearLayout?

                if (leftLayout != null && rightLayout != null) {
                    if (mCurrentStatusBarType == 0) {
                        val leftWidth = currentOrBuildStatusBarLayoutSnapshot().dualRowsLeftRatio
                        val leftLayoutLp = LinearLayout.LayoutParams(0, -1, leftWidth.toFloat())
                        leftLayout.layoutParams = leftLayoutLp
                        val rightLayoutLp = LinearLayout.LayoutParams(0, -1, (10 - leftWidth).toFloat())
                        rightLayout.layoutParams = rightLayoutLp
                    } else {
                        val leftLayoutLp = LinearLayout.LayoutParams(0, -1, 1f)
                        leftLayout.layoutParams = leftLayoutLp
                        val rightLayoutLp = LinearLayout.LayoutParams(0, -1, 1f)
                        rightLayout.layoutParams = rightLayoutLp
                    }
                }
            }
        })
    }

    private fun initDigitalSignalView(mContext: Context, digitalTextView: TextView) {
        val res = mContext.resources
        val styleId = res.getIdentifier("TextAppearance.StatusBar.Clock", "style", "com.android.systemui")
        if (styleId != 0) digitalTextView.setTextAppearance(styleId)
        val subKey = "mobile_digital_signal"
        val customTextSizeDp = resolveDigitalSignalCustomTextSizeDp(
            MainModule.mPrefs.getInt("system_statusbar_${subKey}_fontsize", 0)
        )
        if (customTextSizeDp != null) {
            digitalTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, customTextSizeDp)
        }
        val dualRows = MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_in2rows")
        digitalTextView.ellipsize = null
        digitalTextView.gravity = Gravity.CENTER_VERTICAL
        digitalTextView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER_VERTICAL
        )
        val lineCount = if (dualRows) 2 else 1
        if (dualRows) {
            digitalTextView.maxLines = 2
            val textSizeDp = digitalTextView.textSize / res.displayMetrics.density
            digitalTextView.setLineSpacing(0f, resolveDigitalSignalLineSpacing(textSizeDp))
        } else {
            digitalTextView.maxLines = 1
        }
        StatusBarTextFit.applyBoldPreservingFamily(
            digitalTextView,
            MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_bold")
        )
        var leftMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_leftmargin", 8)
        leftMargin = HookUtils.dp2px(leftMargin * 0.5f).toInt()
        var rightMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_rightmargin", 8)
        rightMargin = HookUtils.dp2px(rightMargin * 0.5f).toInt()
        digitalTextView.setPaddingRelative(leftMargin, 0, rightMargin, 0)
        val verticalOffset = MainModule.mPrefs.getInt("system_statusbar_${subKey}_verticaloffset", 8)
        val offsetPx = if (verticalOffset != 8) {
            HookUtils.dp2px((verticalOffset - 8) * 0.5f)
        } else {
            0f
        }
        val align = MainModule.mPrefs.getStringAsInt("system_statusbar_${subKey}_align", 1)
        if (align == 2) {
            digitalTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        } else if (align == 3) {
            digitalTextView.textAlignment = View.TEXT_ALIGNMENT_CENTER
        } else if (align == 4) {
            digitalTextView.textAlignment = View.TEXT_ALIGNMENT_TEXT_END
        }
        StatusBarTextFit.enableShrinkToFit(
            digitalTextView,
            lineCount,
            digitalTextView.lineSpacingMultiplier,
        )
        StatusBarTextFit.applyVerticalOffset(digitalTextView, offsetPx)
    }

    @JvmStatic
    fun StatusBarDigitalSignalHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        val dataIndicators = if (currentOrBuildStatusBarLayoutSnapshot().digitalSignalDualRows) {
            MobileDataIndicators(XposedHelpers.findClass(MOBILE_ICON_STATE_CLASS, lpparam.classLoader))
        } else null
        val signalLevelMap = SparseIntArray()
        val MobileStatusTrackerClass = XposedHelpers.findClass("com.android.systemui.statusbar.mobile.MobileStatusTracker", lpparam.classLoader)
        val mCallback = XposedHelpers.findField(MobileStatusTrackerClass, "mCallback")
        ModuleHelper.findAndHookMethod(mCallback.type, "onMobileStatusChanged", Boolean::class.javaPrimitiveType!!, "com.android.systemui.statusbar.mobile.MobileStatusTracker\$MobileStatus", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val mobileStatus = callback.getArg(1)
                val mobileSignalController = XposedHelpers.getSurroundingThis(callback.getThisObject())
                val subscriptionInfo = XposedHelpers.getObjectField(mobileSignalController, "mSubscriptionInfo") as SubscriptionInfo
                val sid = subscriptionInfo.subscriptionId
                val signalStrength = XposedHelpers.getObjectField(mobileStatus, "signalStrength")
                if (signalStrength != null) {
                    val dbm = XposedHelpers.callMethod(signalStrength, "getDbm") as Int
                    signalLevelMap.put(sid, dbm)
                } else {
                    signalLevelMap.delete(sid)
                }
            }
        })
        val stateUpdateHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mMobile = XposedHelpers.getObjectField(callback.getThisObject(), "mMobile") as View
                val signalImageContainer = mMobile.parent as FrameLayout
                var digitalView = signalImageContainer.findViewWithTag<TextView>("digitalSignalView")
                val mobileIconState = if (callback.getMember().name == "setDripEnd") {
                    XposedHelpers.getObjectField(callback.getThisObject(), "mState")
                } else callback.getArg(0)
                if (mobileIconState == null) {
                    digitalView?.visibility = View.GONE
                    return
                }
                val visible = XposedHelpers.getBooleanField(mobileIconState, "visible") &&
                    !XposedHelpers.getBooleanField(mobileIconState, "airplane")
                if (!visible) {
                    digitalView?.visibility = View.GONE
                    return
                }
                if (digitalView == null) {
                    digitalView = TextView(signalImageContainer.context)
                    initDigitalSignalView(signalImageContainer.context, digitalView)
                    val nativeText = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                    digitalView.setTextColor(nativeText.currentTextColor)
                    digitalView.setTag("digitalSignalView")
                    signalImageContainer.addView(digitalView)
                }
                mMobile.visibility = View.GONE
                digitalView.visibility = View.VISIBLE
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val subId = XposedHelpers.getObjectField(mobileIconState, "subId") as Int
                val hideUnit = layout.digitalSignalHideUnit
                val mainLabel = formatDigitalSignalLabel(signalLevelMap.get(subId, CellInfo.UNAVAILABLE), hideUnit)
                val secondSubId = if (layout.digitalSignalDualRows && SubscriptionManager.getSlotIndex(subId) == 0) {
                    SubscriptionManager.getSubscriptionId(1)
                } else {
                    SubscriptionManager.INVALID_SUBSCRIPTION_ID
                }
                digitalView.text = if (SubscriptionManager.isValidSubscriptionId(secondSubId)) {
                    mainLabel + "\n" + formatDigitalSignalLabel(signalLevelMap.get(secondSubId, CellInfo.UNAVAILABLE), hideUnit)
                } else mainLabel
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyMobileState", MOBILE_ICON_STATE_CLASS, stateUpdateHook)
        // Both fuxi ROMs call updateState from these two entry points. Refresh once after the
        // caller finishes, including the initial-state branch that never calls updateState.
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "setDripEnd", Boolean::class.javaPrimitiveType!!, stateUpdateHook)
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyDarknessInternal", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                val digitalView = (callback.getThisObject() as LinearLayout).findViewWithTag<TextView>("digitalSignalView")
                if (digitalView != null) {
                    digitalView.setTextColor(mMobileTypeSingle.currentTextColor)
                }
            }
        })
        if (dataIndicators != null) {
            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.StatusBarIconControllerImpl", lpparam.classLoader, "setMobileIcons", String::class.java, List::class.java, object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    val iconStates = callback.getArg(1) as List<*>
                    if (iconStates.size == 2) {
                        val iconState0 = iconStates[0]
                        val iconState1 = iconStates[1]
                        val mainIconState: Any
                        val subIconState: Any
                        val subId = XposedHelpers.getObjectField(iconState0, "subId") as Int
                        val slotId = SubscriptionManager.getSlotIndex(subId)
                        if (slotId == 0) {
                            mainIconState = iconState0!!
                            subIconState = iconState1!!
                        } else {
                            mainIconState = iconState1!!
                            subIconState = iconState0!!
                        }
                        XposedHelpers.setObjectField(subIconState, "visible", false)
                        dataIndicators.copyIfConnected(subIconState, mainIconState)
                    }
                }
            })
        }
    }

    @JvmStatic
    fun StatusBarIconsPositionAdjustHook(lpparam: PackageReadyParam, moveLeft: Boolean) {
        val mPrefs = MainModule.mPrefs
        val dualRows = mPrefs.getBoolean("system_statusbar_dualrows")
        val swapWifiSignal = mPrefs.getBoolean("system_statusbaricons_swap_wifi_mobile")
        val moveSignalLeft = mPrefs.getBoolean("system_statusbaricons_wifi_mobile_atleft")
        val leftIconScale = if (moveSignalLeft) mPrefs.getInt("system_statusbar_lefticons_scale", 100) else 100
        val leftIconOffset = if (moveSignalLeft) mPrefs.getInt("system_statusbar_lefticons_verticaloffset", 12) else 12
        val netspeedAtRow2 = dualRows && mPrefs.getBoolean("system_statusbar_netspeed_atsecondrow")
        val placement = resolveDeviceInfoPlacement(
            showBatteryDetail = mPrefs.getBoolean("system_statusbar_batterytempandcurrent"),
            showDeviceTemp = mPrefs.getBoolean("system_statusbar_showdevicetemperature"),
            dualRows = dualRows,
            batteryAtRightPref = mPrefs.getBoolean("system_statusbar_batterytempandcurrent_atright"),
            tempAtRightPref = mPrefs.getBoolean("system_statusbar_showdevicetemperature_atright"),
        )
        val batteryAtRight = placement.batteryAtRight
        val tempAtRight = placement.tempAtRight
        val batteryAtLeft = placement.batteryAtLeft
        val tempAtLeft = placement.tempAtLeft

        val leftIcons = HashSet<String>()
        if (!netspeedAtRow2 && mPrefs.getBoolean("system_statusbar_netspeed_atleft")) {
            leftIcons.add("network_speed")
        }
        if (mPrefs.getBoolean("system_statusbar_gps_atleft")) {
            leftIcons.add("location")
        }
        if (mPrefs.getBoolean("system_statusbar_alarm_atleft")) {
            leftIcons.add("alarm_clock")
        }
        if (mPrefs.getBoolean("system_statusbar_sound_atleft")) {
            leftIcons.add("volume")
        }
        if (mPrefs.getBoolean("system_statusbar_dnd_atleft")) {
            leftIcons.add("zen")
        }
        if (batteryAtLeft) {
            leftIcons.add("battery_info")
        }
        if (tempAtLeft) {
            leftIcons.add("device_temp")
        }

        val signalRelatedIcons: List<String>
        signalRelatedIcons = if (!swapWifiSignal) {
            listOf("no_sim", "hd", "mobile", "demo_mobile", "airplane", "hotspot", "wifi", "demo_wifi")
        } else {
            listOf("hotspot", "wifi", "demo_wifi", "no_sim", "hd", "mobile", "demo_mobile", "airplane")
        }
        if (moveSignalLeft) {
            leftIcons.addAll(signalRelatedIcons)
        }

        val leftBlockList = ArrayList<String>()
        val keyguardRightBlockList = ArrayList<String>()

        ModuleHelper.findAndHookConstructor("com.android.systemui.statusbar.phone.StatusBarIconList", lpparam.classLoader, Array<String>::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val nativeSlots = Array<String>::class.java.cast(callback.getArg(0)) ?: return
                val allStatusIcons = nativeSlots.toMutableList()
                val MiuiIconManagerUtils = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiIconManagerUtils", lpparam.classLoader)
                val rightBlockList = ModuleHelper.getStaticObjectFieldSilently(MiuiIconManagerUtils, "RIGHT_BLOCK_LIST") as? ArrayList<String> ?: ArrayList()
                val customIcons = ArrayList<String>()
                if (batteryAtLeft || batteryAtRight) {
                    customIcons.add("battery_info")
                }
                if (tempAtLeft || tempAtRight) {
                    customIcons.add("device_temp")
                }
                if (!customIcons.isEmpty()) {
                    val netspeedIndex = allStatusIcons.indexOf("network_speed") + 1
                    allStatusIcons.addAll(netspeedIndex, customIcons)
                }
                if (netspeedAtRow2) {
                    rightBlockList.add("network_speed")
                }
                if (mPrefs.getBoolean("system_statusbar_alarm_atright")) {
                    rightBlockList.remove("alarm_clock")
                }
                if (mPrefs.getBoolean("system_statusbar_btbattery_atright")) {
                    rightBlockList.remove("bluetooth_handsfree_battery")
                }
                if (mPrefs.getBoolean("system_statusbar_nfc_atright")) {
                    rightBlockList.remove("nfc")
                }
                if (mPrefs.getBoolean("system_statusbar_headset_atright")) {
                    rightBlockList.remove("headset")
                }
                if (mPrefs.getBoolean("system_statusbar_vpn_atright")) {
                    rightBlockList.remove("vpn")
                }
                if (moveLeft) {
                    keyguardRightBlockList.addAll(rightBlockList)
                    for (slotName in allStatusIcons) {
                        if (leftIcons.contains(slotName)) {
                            rightBlockList.add(slotName)
                        } else {
                            leftBlockList.add(slotName)
                        }
                    }
                }
                XposedHelpers.setStaticObjectField(MiuiIconManagerUtils, "RIGHT_BLOCK_LIST", rightBlockList)
                if (swapWifiSignal) {
                    val realSignalIcons = ArrayList<String>()
                    for (slotName in signalRelatedIcons) {
                        if (allStatusIcons.contains(slotName)) {
                            realSignalIcons.add(slotName)
                        }
                    }
                    allStatusIcons.removeAll(signalRelatedIcons)
                    allStatusIcons.addAll(realSignalIcons)
                }
                if (!customIcons.isEmpty() || swapWifiSignal) {
                    callback.getArgs()[0] = allStatusIcons.toTypedArray()
                }
            }
        })

        if (moveLeft) {
            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", lpparam.classLoader, "onAttachedToWindow", object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    val mStatusBar = callback.getThisObject() as FrameLayout
                    // Attach of the (possibly new) status bar view is a generation boundary for
                    // its display. Bind the view to a per-display state and drop any stale
                    // registrations that belonged to an older generation on the same display.
                    val displayId = resolveDisplayId(mStatusBar)
                    val state = if (displayId != null) {
                        statusBarDisplayRegistry.bind(mStatusBar, displayId)
                    } else {
                        statusBarDisplayRegistry.getOrCreatePending(mStatusBar)
                    }
                    state.registrations.cleanupWhere { it !== mStatusBar }
                    statusBarDisplayRegistry.prune()

                    val iconController = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.statusbar.phone.StatusBarIconController") ?: return
                    val existingContainer = XposedHelpers.getAdditionalInstanceField(mStatusBar, "leftIconContainer") as? LinearLayout
                    val oldHandle = XposedHelpers.getAdditionalInstanceField(mStatusBar, "leftIconRegistrationHandle") as? OwnedRegistrations.RegistrationHandle

                    if (existingContainer != null && existingContainer.parent != null) {
                        // The container is still attached. Make sure a registration handle exists
                        // so the next re-attach can remove the group exactly once.
                        if (oldHandle == null) {
                            val staleManager = XposedHelpers.getAdditionalInstanceField(mStatusBar, "leftIconManager")
                            if (staleManager != null) {
                                val handle = state.registrations.register(mStatusBar) {
                                    releaseRegistrationSilently(iconController, "removeIconGroup", staleManager, "left-icon-group")
                                }
                                XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconRegistrationHandle", handle)
                            }
                        }
                        return
                    }

                    // The container was removed or this is a new generation. Remove the old group
                    // exactly once, either through the saved handle or a direct cleanup.
                    if (oldHandle != null) {
                        oldHandle.cleanupNow()
                    } else {
                        val staleManager = XposedHelpers.getAdditionalInstanceField(mStatusBar, "leftIconManager")
                        if (staleManager != null) {
                            releaseRegistrationSilently(iconController, "removeIconGroup", staleManager, "left-icon-group")
                        }
                    }
                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconContainer", null)
                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconManager", null)
                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconRegistrationHandle", null)

                    val IconsContainer = XposedHelpers.findClass("com.android.systemui.statusbar.views.MiuiStatusIconContainer", lpparam.classLoader)
                    val iconContainer = try {
                        XposedHelpers.newInstance(IconsContainer, mStatusBar.context) as LinearLayout
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        return
                    }
                    iconContainer.layoutDirection = View.LAYOUT_DIRECTION_RTL
                    iconContainer.setTag("leftIconsContainer")
                    // The ROM's system_icons.xml uses MATCH_PARENT height and unclipped
                    // children. Default LinearLayout params depend on the parent's orientation.
                    iconContainer.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                    ).apply { gravity = Gravity.CENTER_VERTICAL }
                    iconContainer.clipChildren = false
                    val nativeContainer = XposedHelpers.getObjectField(mStatusBar, "mStatusBarStatusIcons") as View
                    iconContainer.setPaddingRelative(
                        nativeContainer.paddingStart, nativeContainer.paddingTop,
                        nativeContainer.paddingEnd, nativeContainer.paddingBottom,
                    )
                    iconContainer.translationY = HookUtils.dp2px(leftIconOffsetDp(leftIconOffset))

                    val leftNotifyContainer = if (dualRows) null else XposedHelpers.getObjectField(mStatusBar, "mDripStatusBarNotificationIconArea") as View
                    val leftContainer: LinearLayout = if (dualRows) {
                        mStatusBar.findViewWithTag<View>("mStatusBarLeftContainer") as LinearLayout
                    } else {
                        leftNotifyContainer!!.parent as LinearLayout
                    }
                    if (dualRows) {
                        leftContainer.addView(iconContainer)
                    } else {
                        leftContainer.addView(iconContainer, leftContainer.indexOfChild(leftNotifyContainer))
                    }

                    val miuiIconManagerFactory = ModuleHelper.getDepInstance(lpparam.classLoader, "com.android.systemui.statusbar.phone.MiuiIconManagerFactory") ?: return

                    val DarkIconManager = XposedHelpers.findClass("com.android.systemui.statusbar.phone.StatusBarIconController\$DarkIconManager", lpparam.classLoader)
                    val mDarkIconManager = try {
                        XposedHelpers.newInstance(DarkIconManager,
                            iconContainer,
                            XposedHelpers.getObjectField(miuiIconManagerFactory, "mStatusBarPipelineFlags"),
                            XposedHelpers.getObjectField(miuiIconManagerFactory, "mMobileContextProvider"),
                            XposedHelpers.getObjectField(miuiIconManagerFactory, "mDarkIconDispatcher")
                        )
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        return
                    }

                    val nativeManager = XposedHelpers.getObjectField(mStatusBar, "mDarkIconManager")
                    val nativeHeight = XposedHelpers.getIntField(nativeManager, "mIconSize")
                    XposedHelpers.setIntField(mDarkIconManager, "mIconSize", leftIconHeight(nativeHeight, leftIconScale))

                    val added = try {
                        XposedHelpers.callMethod(iconController, "addIconGroup", mDarkIconManager)
                        true
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        false
                    }
                    if (!added) return

                    try {
                        XposedHelpers.callMethod(iconContainer, "setIgnoredSlots", leftBlockList)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                    }

                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconContainer", iconContainer)
                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconManager", mDarkIconManager)
                    val handle = state.registrations.register(mStatusBar) {
                        releaseRegistrationSilently(iconController, "removeIconGroup", mDarkIconManager, "left-icon-group")
                    }
                    XposedHelpers.setAdditionalInstanceField(mStatusBar, "leftIconRegistrationHandle", handle)
                }
            })

            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiCollapsedStatusBarFragment", lpparam.classLoader, "updateStatusBarVisibilities", Boolean::class.javaPrimitiveType!!, object : MethodHook() {
                private var lastShowLeftIcons = -1
                override fun after(callback: AfterHookCallback) {
                    val mLastIsFocusedNotifPromptViewShowing = XposedHelpers.getBooleanField(callback.getThisObject(), "mLastIsFocusedNotifPromptViewShowing")
                    val mIsShowNotifPromptView = XposedHelpers.getBooleanField(callback.getThisObject(), "mIsShowNotifPromptView")
                    val mLastModifiedVisibility = XposedHelpers.getObjectField(callback.getThisObject(), "mLastModifiedVisibility")
                    val showSystemInfo = XposedHelpers.getBooleanField(mLastModifiedVisibility, "showSystemInfo")
                    val showLeftIcons = showSystemInfo && (!mIsShowNotifPromptView || !mLastIsFocusedNotifPromptViewShowing)
                    val showFlag = if (showLeftIcons) 1 else 0
                    if (showFlag == lastShowLeftIcons) return
                    lastShowLeftIcons = showFlag
                    val mStatusBar = XposedHelpers.getObjectField(callback.getThisObject(), "mStatusBar") as FrameLayout
                    val leftIconContainer = mStatusBar.findViewWithTag<View>("leftIconsContainer")
                    if (leftIconContainer != null) {
                        leftIconContainer.visibility = if (showLeftIcons) View.VISIBLE else View.INVISIBLE
                    }
                }
            })

            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiKeyguardStatusBarView", lpparam.classLoader, "miuiOnAttachedToWindow", object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    val mTintedIconManager = XposedHelpers.getObjectField(callback.getThisObject(), "mTintedIconManager")
                    val mBlockList = XposedHelpers.getObjectField(mTintedIconManager, "mBlockList") as ArrayList<Any>
                    mBlockList.clear()
                    mBlockList.addAll(keyguardRightBlockList)
                    val statusBarIconController = XposedHelpers.getObjectField(mTintedIconManager, "mController")
                    XposedHelpers.callMethod(statusBarIconController, "refreshIconGroup", mTintedIconManager)
                }
            })

            installStatusBarViewLifecycleHook(lpparam)
        }
    }

    internal fun leftIconHeight(nativeHeight: Int, scalePercent: Int): Int =
        Math.round(nativeHeight.coerceAtLeast(1) * scalePercent.coerceIn(75, 125) / 100.0f).coerceAtLeast(1)

    internal fun leftIconOffsetDp(storedOffset: Int): Float =
        (storedOffset.coerceIn(0, 24) - 12) * 0.5f

    @JvmStatic
    fun StatusBarClockPositionHook(lpparam: PackageReadyParam) {
        val pos = MainModule.mPrefs.getStringAsInt("system_statusbar_clock_position", 1)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", lpparam.classLoader, "onFinishInflate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val sbView = callback.getThisObject() as FrameLayout
                if (XposedHelpers.getAdditionalInstanceField(sbView, "clockPositionInitialized") != null) return
                val mContext = sbView.context
                val mClockView = XposedHelpers.getObjectField(callback.getThisObject(), "mClock") as TextView
                val leftIconsContainer = mClockView.parent as LinearLayout
                leftIconsContainer.removeView(mClockView)
                val spaceView = XposedHelpers.getObjectField(callback.getThisObject(), "mCutoutSpace") as View
                val mContentsContainer = spaceView.parent as LinearLayout
                val spaceIndex = mContentsContainer.indexOfChild(spaceView)
                val rightContainer = LinearLayout(mContext)
                val rightLp = LinearLayout.LayoutParams(0, -1, 1.0f)
                val mSystemIconArea = XposedHelpers.getObjectField(callback.getThisObject(), "mSystemIconArea") as View
                mContentsContainer.removeView(mSystemIconArea)
                mContentsContainer.addView(rightContainer, spaceIndex + 1, rightLp)
                rightContainer.addView(mSystemIconArea)

                val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
                if (pos == 2) {
                    lp.gravity = Gravity.CENTER
                    mContentsContainer.addView(mClockView, spaceIndex, lp)
                } else {
                    rightContainer.addView(mClockView, lp)
                }
                XposedHelpers.setAdditionalInstanceField(sbView, "clockPositionInitialized", true)
            }
        })
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.PhoneStatusBarView", lpparam.classLoader, "updateLayoutForCutout", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mCurrentStatusBarType = XposedHelpers.getObjectField(callback.getThisObject(), "mCurrentStatusBarType") as Int
                val mSystemIconArea = XposedHelpers.getObjectField(callback.getThisObject(), "mSystemIconArea") as View
                val mStatusBarLeftContainer = XposedHelpers.getObjectField(callback.getThisObject(), "mStatusBarLeftContainer") as View
                if (mCurrentStatusBarType == 0) {
                    val mSystemIconAreaLp = mSystemIconArea.layoutParams as LinearLayout.LayoutParams
                    mSystemIconAreaLp.width = 0
                    mSystemIconAreaLp.weight = 1.0f
                    if (pos == 2) {
                        val rightContainer = mSystemIconArea.parent as LinearLayout
                        val mDripStatusBarNotificationIconArea = XposedHelpers.getObjectField(callback.getThisObject(), "mDripStatusBarNotificationIconArea") as View
                        mDripStatusBarNotificationIconArea.visibility = View.VISIBLE
                        val mStatusBarLeftContainerLp = mStatusBarLeftContainer.layoutParams as LinearLayout.LayoutParams
                        mStatusBarLeftContainerLp.width = 0
                        mStatusBarLeftContainerLp.weight = 1.0f
                        val sbView = callback.getThisObject() as FrameLayout
                        val leftPadding = sbView.paddingStart
                        val rightPadding = sbView.paddingEnd
                        if (Math.abs(leftPadding - rightPadding) > 12) {
                            val topPadding = sbView.paddingTop
                            val bottomPadding = sbView.paddingBottom
                            mStatusBarLeftContainer.setPadding(leftPadding, 0, 0, 0)
                            rightContainer.setPadding(0, 0, rightPadding, 0)
                            sbView.setPadding(0, topPadding, 0, bottomPadding)
                            var focusedNotifView = sbView.findViewWithTag<View>("focused_notif_view")
                            if (focusedNotifView == null) {
                                val focusedNotifViewResId = sbView.resources.getIdentifier("focused_notif_view", "id", "com.android.systemui")
                                if (focusedNotifViewResId > 0) {
                                    focusedNotifView = sbView.findViewById<View>(focusedNotifViewResId)
                                    focusedNotifView.setTag("focused_notif_view")
                                }
                            }
                            focusedNotifView?.let {
                                it.setPaddingRelative(leftPadding, it.paddingTop, 0, 0)
                            }
                        }
                    }
                } else {
                    if (pos == 2) {
                        val mCutoutSpace = XposedHelpers.getObjectField(callback.getThisObject(), "mCutoutSpace") as View
                        mCutoutSpace.visibility = View.GONE
                        mStatusBarLeftContainer.setPadding(0, 0, 0, 0)
                        val rightContainer = mSystemIconArea.parent as LinearLayout
                        rightContainer.setPadding(0, 0, 0, 0)
                    }
                }
            }
        })
        if (pos == 2) {
            ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", lpparam.classLoader, "updateNotificationIconAreaInnnerParent", object : MethodHook() {
                private var originType = 0
                override fun before(callback: BeforeHookCallback) {
                    val mCurrentStatusBarType = XposedHelpers.getIntField(callback.getThisObject(), "mCurrentStatusBarType")
                    if (mCurrentStatusBarType == 0) {
                        XposedHelpers.setObjectField(callback.getThisObject(), "mCurrentStatusBarType", 1)
                    }
                    originType = mCurrentStatusBarType
                }
                override fun after(callback: AfterHookCallback) {
                    XposedHelpers.setObjectField(callback.getThisObject(), "mCurrentStatusBarType", originType)
                }
            })
        }
    }

    /**
     * Builds an immutable [StatusBarIconVisibilitySnapshot] from [prefs].
     *
     * This is the only place the `system_statusbaricons_*` keys are read for the three hide-icon
     * hot paths. The snapshot contains one [Boolean] per relevant key.
     */
    internal fun buildStatusBarIconVisibilitySnapshot(prefs: PrefMap): StatusBarIconVisibilitySnapshot {
        val state = iconVisibilityRuntimeState ?: error("Status bar icon visibility state not installed")
        return buildStatusBarIconVisibilitySnapshot(prefs, state.idGenerator)
    }

    private fun buildStatusBarIconVisibilitySnapshot(prefs: PrefMap, idGenerator: AtomicLong): StatusBarIconVisibilitySnapshot {
        return StatusBarIconVisibilitySnapshot(
            id = idGenerator.incrementAndGet(),
            hideHeadset = prefs.getBoolean("system_statusbaricons_headset"),
            hideSound = prefs.getBoolean("system_statusbaricons_sound"),
            hideDnd = prefs.getBoolean("system_statusbaricons_dnd"),
            hideAlarm = prefs.getBoolean("system_statusbaricons_alarm"),
            hideProfile = prefs.getBoolean("system_statusbaricons_profile"),
            hideVpn = prefs.getBoolean("system_statusbaricons_vpn"),
            hideAirplane = prefs.getBoolean("system_statusbaricons_airplane"),
            hideNfc = prefs.getBoolean("system_statusbaricons_nfc"),
            hideSecondSpace = prefs.getBoolean("system_statusbaricons_secondspace"),
            hideGps = prefs.getBoolean("system_statusbaricons_gps"),
            hideWifi = prefs.getBoolean("system_statusbaricons_wifi"),
            hideHotspot = prefs.getBoolean("system_statusbaricons_hotspot"),
            hideNoSims = prefs.getBoolean("system_statusbaricons_nosims"),
            hideBtBattery = prefs.getBoolean("system_statusbaricons_btbattery"),
            hideBleUnlock = prefs.getBoolean("system_statusbaricons_ble_unlock"),
            hideBluetoothIcn = prefs.getBoolean("system_statusbaricons_bluetoothicn"),
            hideVolte = prefs.getBoolean("system_statusbaricons_volte"),
            hideSignal = prefs.getBoolean("system_statusbaricons_signal"),
            hideSignalWifiConnected = prefs.getBoolean("system_statusbaricons_signal_wificonnected"),
            hideSim1 = prefs.getBoolean("system_statusbaricons_sim1"),
            hideSim2 = prefs.getBoolean("system_statusbaricons_sim2"),
            hideSimNoData = prefs.getBoolean("system_statusbaricons_sim_nodata"),
            hideRoaming = prefs.getBoolean("system_statusbaricons_roaming"),
            hidePrivacy = prefs.getBoolean("system_statusbaricons_privacy"),
            hideMute = prefs.getBoolean("system_statusbaricons_mute"),
            hideSpeaker = prefs.getBoolean("system_statusbaricons_speaker"),
            hideRecord = prefs.getBoolean("system_statusbaricons_record"),
            hideWirelessHeadset = prefs.getBoolean("system_statusbaricons_wireless_headset"),
        )
    }

    /** Returns the current snapshot, building it from [MainModule.mPrefs] if it does not yet exist. */
    private fun currentOrBuildStatusBarIconVisibilitySnapshot(): StatusBarIconVisibilitySnapshot {
        val state = iconVisibilityRuntimeState ?: error("Status bar icon visibility state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing

        val built = buildStatusBarIconVisibilitySnapshot(MainModule.mPrefs, state.idGenerator)
        state.currentSnapshot.set(built)
        return built
    }

    /**
     * Builds an immutable [StatusBarLayoutSnapshot] from [prefs].
     *
     * This is the only place the remaining layout/type keys are read for DualRows inflation,
     * digital-signal ticks, network-type labels, mobile-type layout, horizontal insets and
     * the mobile-indicator hide path.
     */
    internal fun buildStatusBarLayoutSnapshot(prefs: PrefMap): StatusBarLayoutSnapshot {
        val state = layoutRuntimeState ?: error("Status bar layout state not installed")
        return buildStatusBarLayoutSnapshot(prefs, state.idGenerator)
    }

    private fun buildStatusBarLayoutSnapshot(prefs: PrefMap, idGenerator: AtomicLong): StatusBarLayoutSnapshot {
        val showBatteryDetail = prefs.getBoolean("system_statusbar_batterytempandcurrent")
        val showDeviceTemp = prefs.getBoolean("system_statusbar_showdevicetemperature")
        val firstRowHorizMargin = prefs.getBoolean("system_statusbar_dualrows_firstrow_horizmargin")
        return StatusBarLayoutSnapshot(
            id = idGenerator.incrementAndGet(),
            firstRowLeftPadding = if (firstRowHorizMargin) prefs.getInt("system_statusbar_dualrows_firstrow_horizmargin_left", 0) else 0,
            firstRowRightPadding = if (firstRowHorizMargin) prefs.getInt("system_statusbar_dualrows_firstrow_horizmargin_right", 0) else 0,
            clockSpan2Rows = prefs.getBoolean("system_statusbar_dualrows_clock_span2rows"),
            showBatteryDetail = showBatteryDetail,
            showDeviceTemp = showDeviceTemp,
            batteryAtRight = showBatteryDetail && prefs.getBoolean("system_statusbar_batterytempandcurrent_atright"),
            tempAtRight = showDeviceTemp && prefs.getBoolean("system_statusbar_showdevicetemperature_atright"),
            netspeedAtSecondRow = prefs.getBoolean("system_statusbar_netspeed_atsecondrow"),
            dualRowsLeftRatio = prefs.getInt("system_statusbar_dualrows_left_ratio", 4),
            digitalSignalDualRows = prefs.getBoolean("system_statusbar_mobile_digital_signal_in2rows"),
            digitalSignalHideUnit = prefs.getBoolean("system_statusbar_mobile_digital_signal_hideunit"),
            netSpeedIntervalMs = prefs.getInt("system_netspeedinterval", 4) * 1000L,
            convert4gToLte = prefs.getBoolean("system_4gtolte"),
            mobileShownName = prefs.getString("system_statusbar_mobile_showname", ""),
            mobileTypeSingleAtLeft = prefs.getBoolean("system_statusbar_mobiletype_single_atleft"),
            mobileTypeSingleLeftMargin = prefs.getInt("system_statusbar_mobiletype_single_leftmargin", 4),
            mobileTypeSingleRightMargin = prefs.getInt("system_statusbar_mobiletype_single_rightmargin", 0),
            mobileTypeSingleVerticalOffset = prefs.getInt("system_statusbar_mobiletype_single_verticaloffset", 8),
            mobileTypeSingleFontSize = prefs.getInt("system_statusbar_mobiletype_single_fontsize", 27),
            mobileTypeSingleBold = prefs.getBoolean("system_statusbar_mobiletype_single_bold"),
            horizMarginLeft = prefs.getInt("system_statusbar_horizmargin_left", 16),
            horizMarginRight = prefs.getInt("system_statusbar_horizmargin_right", 16),
            mobileTypeIconOpt = prefs.getStringAsInt("system_mobiletypeicon", 1),
            hideMobileNetworkIndicator = prefs.getBoolean("system_networkindicator_mobile"),
            mobileTypeSingle = prefs.getBoolean("system_statusbar_mobiletype_single"),
            mobileTypeShowOnWifi = prefs.getBoolean("system_statusbar_mobiletype_show_wificonnected"),
        )
    }

    private fun currentOrBuildStatusBarLayoutSnapshot(): StatusBarLayoutSnapshot {
        val state = layoutRuntimeState ?: error("Status bar layout state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing
        val built = buildStatusBarLayoutSnapshot(MainModule.mPrefs, state.idGenerator)
        state.currentSnapshot.set(built)
        return built
    }

    @JvmStatic
    fun NetSpeedIntervalHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        NetworkSpeedControllerHooks.installInterval(lpparam) { currentOrBuildStatusBarLayoutSnapshot().netSpeedIntervalMs }
    }

    @JvmStatic
    fun MobileNetworkTypeHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.connectivity.MobileSignalController", lpparam.classLoader, "getMobileTypeName", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val net = callback.getResult() as String
                callback.setResult(resolveMobileTypeDisplayName(net, currentOrBuildStatusBarLayoutSnapshot()))
            }
        })
    }

    @JvmStatic
    fun DisableFakeClockAnimHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.android.systemui.shade.MiuiNotificationPanelViewController", lpparam.classLoader, "setMNCSwitching", Boolean::class.javaPrimitiveType!!, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mNCSwitching = callback.getArg(0) as Boolean
                if (!mNCSwitching) {
                    val mFakeClock = XposedHelpers.getObjectField(callback.getThisObject(), "fakeStatusBarClockController")
                    XposedHelpers.setObjectField(mFakeClock, "ncSwitching", true)
                }
            }
        })
    }

    @JvmStatic
    fun MobileTypeSingleHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "updateMobileTypeLayout", MOBILE_ICON_STATE_CLASS, HookerClassHelper.DO_NOTHING)
        val stateHook = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            private var initAction = false

            override fun before(callback: BeforeHookCallback) {
                XposedHelpers.setObjectField(callback.getArg(0), "showMobileDataTypeSingle", true)
                if (callback.getMember().name == "updateState") {
                    return
                }
                val mState = XposedHelpers.getObjectField(callback.getThisObject(), "mState")
                initAction = mState == null
            }

            override fun after(callback: AfterHookCallback) {
                val updateStateMethod = callback.getMember().name == "updateState"
                if (updateStateMethod || initAction) {
                    val mMobileLeftContainer = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileLeftContainer")
                    XposedHelpers.callMethod(mMobileLeftContainer, "setVisibility", View.GONE)
                }
                if (!updateStateMethod) {
                    initAction = false
                }
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyMobileState", MOBILE_ICON_STATE_CLASS, stateHook)
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "updateState", MOBILE_ICON_STATE_CLASS, stateHook)

        val initHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mobileView = callback.getThisObject() as View
                val inited = ModuleHelper.getViewInfo(mobileView, "mobileTypeHook")
                if (inited == null) {
                    ModuleHelper.setViewInfo(mobileView, "mobileTypeHook", true)
                } else {
                    return
                }
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val mMobileGroup = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileGroup") as LinearLayout
                val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                if (!layout.mobileTypeSingleAtLeft) {
                    mMobileGroup.removeView(mMobileTypeSingle)
                    mMobileGroup.addView(mMobileTypeSingle)
                }
                val mlp = mMobileTypeSingle.layoutParams as ViewGroup.MarginLayoutParams
                var leftMargin = layout.mobileTypeSingleLeftMargin
                mlp.leftMargin = HookUtils.dp2px(leftMargin * 0.5f).toInt()
                val rightMargin = layout.mobileTypeSingleRightMargin
                if (rightMargin > 0) {
                    mlp.rightMargin = HookUtils.dp2px(rightMargin * 0.5f).toInt()
                }
                val verticalOffset = layout.mobileTypeSingleVerticalOffset
                val offsetPx = if (verticalOffset != 8) {
                    HookUtils.dp2px((verticalOffset - 8) * 0.5f)
                } else {
                    0f
                }
                mlp.topMargin = StatusbarViewMaths.clampVerticalOffsetPx(
                    offsetPx,
                    mMobileGroup.height,
                    mMobileTypeSingle.textSize.toInt(),
                ).toInt()
                mMobileTypeSingle.layoutParams = mlp
                val fontSize = layout.mobileTypeSingleFontSize
                mMobileTypeSingle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize * 0.5f)
                StatusBarTextFit.applyBoldPreservingFamily(
                    mMobileTypeSingle,
                    layout.mobileTypeSingleBold
                )
                StatusBarTextFit.enableShrinkToFit(
                    mMobileTypeSingle,
                    1,
                    mMobileTypeSingle.lineSpacingMultiplier,
                )
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "setDripEnd", Boolean::class.javaPrimitiveType!!, initHook)
    }

    @JvmStatic
    fun HorizMarginHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        val horizHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val leftMarginPx = HookUtils.dp2px(layout.horizMarginLeft.toFloat()).toInt()
                val rightMarginPx = HookUtils.dp2px(layout.horizMarginRight.toFloat()).toInt()
                callback.returnAndSkip(Pair(leftMarginPx, rightMarginPx))
            }
        }
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.StatusBarContentInsetsProvider", lpparam.classLoader, "getStatusBarContentInsetsForCurrentRotation", horizHook)
    }

    @JvmStatic
    fun HideIconsVoWiFiHook(lpparam: PackageReadyParam) {
        ModuleHelper.hookAllConstructors("com.android.systemui.MiuiOperatorCustomizedPolicy\$MiuiOperatorConfig", lpparam.classLoader, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                callback.getArgs()[3] = true
            }
        })
    }

    /** Result of [computeSignalIconHiding] for applying to the [mobileIconState] object. */
    internal data class SignalIconHidingResult(
        val visible: Boolean? = null,
        val roaming: Boolean? = null,
        val volte: Boolean? = null,
        val speechHd: Boolean? = null,
    )

    /**
     * True when [HideIconsSignalHook] still has work after a runtime preference change.
     * The hook itself is not uninstalled; this is the disabled-feature hot-path gate.
     */
    internal fun hasMobileSignalHidingWork(snapshot: StatusBarIconVisibilitySnapshot): Boolean {
        return snapshot.hideSignal ||
            snapshot.hideSim1 ||
            snapshot.hideSim2 ||
            snapshot.hideSimNoData ||
            snapshot.hideRoaming ||
            snapshot.hideVolte
    }

    /**
     * SubscriptionManager lookups are only required for SIM-slot / data-sub hiding.
     */
    internal fun needsSubscriptionLookup(snapshot: StatusBarIconVisibilitySnapshot): Boolean {
        return snapshot.hideSim1 || snapshot.hideSim2 || snapshot.hideSimNoData
    }

    /**
     * Computes the visibility/roaming/volte changes for [HideIconsSignalHook].
     *
     * Pure function: it reads only the supplied primitives and the [snapshot]. It does not
     * access [MainModule.mPrefs], [View] or reflection.
     */
    internal fun computeSignalIconHiding(
        wifiAvailable: Boolean,
        subId: Int,
        dataSubId: Int,
        slotId: Int,
        snapshot: StatusBarIconVisibilitySnapshot,
    ): SignalIconHidingResult {
        if (snapshot.hideSignal) {
            if (!snapshot.hideSignalWifiConnected || wifiAvailable) {
                return SignalIconHidingResult(visible = false)
            }
        }
        if ((snapshot.hideSim1 && slotId == 0)
            || (snapshot.hideSim2 && slotId == 1)
            || (snapshot.hideSimNoData && subId != dataSubId)
        ) {
            return SignalIconHidingResult(visible = false)
        }
        return SignalIconHidingResult(
            roaming = if (snapshot.hideRoaming) false else null,
            volte = if (snapshot.hideVolte) false else null,
            speechHd = if (snapshot.hideVolte) false else null,
        )
    }

    /**
     * Determines whether a status-bar icon should be hidden for [HideIconsHook].
     *
     * Pure function: it matches the [slotName] against the fixed slot set using [when] and
     * reads only the [snapshot]. It does not touch [MainModule.mPrefs].
     */
    internal fun checkSlot(slotName: String?, snapshot: StatusBarIconVisibilitySnapshot): Boolean {
        return when (slotName) {
            "headset" -> snapshot.hideHeadset
            "volume" -> snapshot.hideSound
            "zen" -> snapshot.hideDnd
            "alarm_clock" -> snapshot.hideAlarm
            "managed_profile" -> snapshot.hideProfile
            "vpn" -> snapshot.hideVpn
            "airplane" -> snapshot.hideAirplane
            "nfc" -> snapshot.hideNfc
            "second_space" -> snapshot.hideSecondSpace
            "location" -> snapshot.hideGps
            "wifi" -> snapshot.hideWifi
            "hotspot" -> snapshot.hideHotspot
            "no_sim" -> snapshot.hideNoSims
            "bluetooth_handsfree_battery" -> snapshot.hideBtBattery
            "ble_unlock_mode" -> snapshot.hideBleUnlock
            "bluetooth" -> snapshot.hideBluetoothIcn
            "hd" -> snapshot.hideVolte
            else -> false
        }
    }

    /**
     * Determines whether a system-manager icon should be hidden.
     *
     * Pure function: it matches the fixed slot set with [when] and reads only the [snapshot].
     */
    internal fun shouldHideSystemManagerIcon(slotName: String, snapshot: StatusBarIconVisibilitySnapshot): Boolean {
        return when (slotName) {
            "stealth" -> snapshot.hidePrivacy
            "mute" -> snapshot.hideMute
            "speakerphone" -> snapshot.hideSpeaker
            "call_record" -> snapshot.hideRecord
            "wireless_headset" -> snapshot.hideWirelessHeadset
            else -> false
        }
    }

    @JvmStatic
    fun HideIconsSignalHook(lpparam: PackageReadyParam) {
        ensureStatusBarIconVisibilityRuntimeState()

        val abi = StatusBarIconVisibilityResolver.resolve(lpparam.classLoader)
        val effect = StatusBarIconVisibilityEffect(abi) { currentOrBuildStatusBarIconVisibilitySnapshot() }

        val stateHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                effect.before(callback)
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyMobileState", MOBILE_ICON_STATE_CLASS, stateHook)
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "updateState", MOBILE_ICON_STATE_CLASS, stateHook)
    }

    @JvmStatic
    fun HideIconsHook(lpparam: PackageReadyParam) {
        ensureStatusBarIconVisibilityRuntimeState()

        val iconHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val slotName = callback.getArg(0) as? String
                val snapshot = currentOrBuildStatusBarIconVisibilitySnapshot()
                if (checkSlot(slotName, snapshot)) {
                    callback.getArgs()[1] = false
                }
            }
        }
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.StatusBarIconControllerImpl", lpparam.classLoader, "setIconVisibility", String::class.java, Boolean::class.javaPrimitiveType!!, iconHook)
    }

    @JvmStatic
    fun HideIconsFromSystemManager(lpparam: PackageReadyParam) {
        ensureStatusBarIconVisibilityRuntimeState()

        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.CommandQueue", lpparam.classLoader, "setIcon", String::class.java, "com.android.internal.statusbar.StatusBarIcon", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val slotName = callback.getArg(0) as String
                val snapshot = currentOrBuildStatusBarIconVisibilitySnapshot()
                if (shouldHideSystemManagerIcon(slotName, snapshot)) {
                    XposedHelpers.setObjectField(callback.getArg(1), "visible", false)
                }
            }
        })
    }

    @JvmStatic
    fun BatteryIndicatorHook(lpparam: PackageReadyParam) {
        SystemUIBatteryHooks.BatteryIndicatorHook(lpparam)
    }

    @JvmStatic
    fun StatusBarStyleBatteryIconHook(lpparam: PackageReadyParam) {
        SystemUIBatteryHooks.StatusBarStyleBatteryIconHook(lpparam)
    }

    @JvmStatic
    fun ForceClockUseSystemFontsHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.miui.clock.MiuiBaseClock", lpparam.classLoader, "updateViewsTextSize", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mTimeText = XposedHelpers.getObjectField(callback.getThisObject(), "mTimeText") as TextView
                mTimeText.typeface = Typeface.DEFAULT
            }
        })
        ModuleHelper.findAndHookMethod("com.miui.clock.MiuiLeftTopLargeClock", lpparam.classLoader, "onLanguageChanged", String::class.java, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mTimeText = XposedHelpers.getObjectField(callback.getThisObject(), "mCurrentDateLarge") as TextView
                mTimeText.typeface = Typeface.DEFAULT
            }
        })
    }

    @JvmStatic
    fun HideMobileNetworkIndicatorHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        val mobileView = XposedHelpers.findClass(MOBILE_VIEW_CLASS, lpparam.classLoader)
        val smallHd = optionalMobileIcon(mobileView, "mSmallHd")
        val hideMobileActivity = object : MethodHook() {
            private var initAction = false
            override fun before(callback: BeforeHookCallback) {
                if ("updateState" == callback.getMember().name) {
                    return
                }
                val mState = XposedHelpers.getObjectField(callback.getThisObject(), "mState")
                initAction = mState == null
            }
            override fun after(callback: AfterHookCallback) {
                val updateStateMethod = "updateState" == callback.getMember().name
                if (updateStateMethod || initAction) {
                    val layout = currentOrBuildStatusBarLayoutSnapshot()
                    val opt = layout.mobileTypeIconOpt
                    val hideIndicator = layout.hideMobileNetworkIndicator
                    val singleMobileType = layout.mobileTypeSingle
                    val showOnWifi = layout.mobileTypeShowOnWifi
                    val mMobileType = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileType") as View
                    val dataConnected = XposedHelpers.getBooleanField(callback.getArg(0), "dataConnected")
                    val wifiAvailable = XposedHelpers.getObjectField(callback.getArg(0), "wifiAvailable") as Boolean
                    if (opt == 3) {
                        if (singleMobileType) {
                            val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                            mMobileTypeSingle.visibility = View.GONE
                        } else {
                            mMobileType.visibility = View.GONE
                        }
                    } else if (opt == 1) {
                        val viz = if (dataConnected && (!wifiAvailable || showOnWifi)) View.VISIBLE else View.GONE
                        if (singleMobileType) {
                            val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                            mMobileTypeSingle.visibility = viz
                        } else {
                            mMobileType.visibility = viz
                        }
                    } else if (opt == 2) {
                        val viz = if (!wifiAvailable || showOnWifi) View.VISIBLE else View.GONE
                        if (singleMobileType) {
                            val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                            mMobileTypeSingle.visibility = viz
                        } else {
                            mMobileType.visibility = viz
                        }
                    }
                    val mLeftInOut = XposedHelpers.getObjectField(callback.getThisObject(), "mLeftInOut") as View
                    if (hideIndicator) {
                        val mRightInOut = XposedHelpers.getObjectField(callback.getThisObject(), "mRightInOut") as View
                        mLeftInOut.visibility = View.GONE
                        mRightInOut.visibility = View.GONE
                    }
                    if (wifiAvailable && showOnWifi && (dataConnected || opt == 2)) {
                        (smallHd?.get(callback.getThisObject()) as? View)?.visibility = View.GONE
                        if (opt != 2) {
                            val viz = View.VISIBLE
                            if (singleMobileType) {
                                val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                                mMobileTypeSingle.visibility = viz
                            } else {
                                mMobileType.visibility = viz
                            }
                        }
                    }
                    if (!singleMobileType) {
                        val mMobileLeftContainer = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileLeftContainer") as View
                        mMobileLeftContainer.isGone = mMobileType.isGone && mLeftInOut.isGone
                    }
                }
                if (!updateStateMethod) {
                    initAction = false
                }
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyMobileState", MOBILE_ICON_STATE_CLASS, hideMobileActivity)
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "updateState", MOBILE_ICON_STATE_CLASS, hideMobileActivity)
    }

    private fun optionalMobileIcon(type: Class<*>, name: String): java.lang.reflect.Field? =
        XposedHelpers.findFieldIfExists(type, name)?.takeIf {
            View::class.java.isAssignableFrom(it.type) && !java.lang.reflect.Modifier.isStatic(it.modifiers)
        }

    @JvmStatic
    fun HidePrivacyIndicatorHook(lpparam: PackageReadyParam) {
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.privacy.MiuiPrivacyControllerImpl", lpparam.classLoader, "setStatus", Int::class.javaPrimitiveType!!, String::class.java, Bundle::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                callback.returnAndSkip(null)
            }
        })
    }

}
