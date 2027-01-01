package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.telephony.CellInfo
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.text.TextUtils
import android.util.Pair
import android.util.SparseIntArray
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.netspeed.TrafficSpeedSampler
import tv.withaibuild.customiuizer.mods.utils.CustomTextIconTintRoute
import tv.withaibuild.customiuizer.mods.utils.DeviceInfoMonitor
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.statusbariconvisibility.StatusBarIconVisibilityEffect
import tv.withaibuild.customiuizer.mods.statusbariconvisibility.StatusBarIconVisibilityResolver
import tv.withaibuild.customiuizer.mods.statusicons.BatteryReadingText
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookInstallStateMachine
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.OwnedRegistrations
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.StatusBarHeightConfig
import tv.withaibuild.customiuizer.mods.utils.StatusBarContentGeometry
import tv.withaibuild.customiuizer.mods.utils.StatusBarDisplayRegistry
import tv.withaibuild.customiuizer.mods.utils.StatusBarDisplayState
import tv.withaibuild.customiuizer.mods.utils.StatusBarNetworkSpeedDispatcher
import tv.withaibuild.customiuizer.mods.utils.releaseRegistrationSilently
import tv.withaibuild.customiuizer.mods.utils.StatusBarTextFit
import tv.withaibuild.customiuizer.mods.utils.StatusbarViewMaths
import tv.withaibuild.customiuizer.mods.utils.resolveDeviceInfoPlacement
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.HookUtils
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.util.ArrayList
import java.util.HashSet
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Status bar content hooks.
 * Owns the custom text-icon registry that DeviceInfoMonitor writes battery and
 * temperature readings into, plus the signal, network speed, clock position and
 * icon visibility hooks that share it.
 */
internal fun resolveNetSpeedLineSpacing(
    fontSize: Int,
    adjustmentPercent: Int
): Float {
    val baseSpacing =
        if (fontSize > 17) 0.85f
        else 0.90f

    val adjustment = adjustmentPercent.coerceIn(70, 130)

    return baseSpacing * adjustment / 100f
}

internal fun resolveDigitalSignalCustomTextSizeDp(rawValue: Int): Float? =
    rawValue.takeIf { it > 0 }?.coerceIn(14, 40)?.times(0.5f)

internal fun resolveDigitalSignalLineSpacing(textSizeDp: Float): Float =
    if (textSizeDp > 8.5f) 0.85f else 0.9f

internal fun resolveNetSpeedTypefaceStyle(baseStyle: Int, bold: Boolean): Int =
    if (bold) baseStyle or Typeface.BOLD else baseStyle and Typeface.BOLD.inv()

internal fun formatNetSpeedValue(value: Float): String {
    if (value >= 100.0f) return Math.round(value).toString()

    val tenths = Math.round(value * 10.0f)
    return "${tenths / 10}.${tenths % 10}"
}

/**
 * Immutable snapshot of the network-speed text-style configuration.
 *
 * Stores logical (dp/sp/enum) values, not physical px, so density, fontScale and configuration
 * changes do not require snapshot reconstruction; the hot path converts to px on demand using the
 * current View resources.  The [id] is a per-process monotonic value used by each NetworkSpeedView
 * to skip redundant style setters when the same snapshot is applied repeatedly.
 */
internal data class NetSpeedTextStyleSnapshot(
    val id: Long,
    val speedStyle: Int,
    val bold: Boolean,
    val fontSize: Int,
    val fixedWidth: Int,
    val leftMargin: Int,
    val rightMargin: Int,
    val verticalOffset: Int,
    val align: Int,
    val adjustment: Int,
)

/**
 * Immutable snapshot of the detailed network-speed text-format configuration.
 *
 * Contains only the logical format flags used by [DetailedNetSpeedHook.updateText]; the module
 * resource unit strings are read from the provided [Resources] each tick because they may depend
 * on the current configuration. The snapshot itself holds no View, Context or controller.
 */
internal data class DetailedNetSpeedFormatSnapshot(
    val id: Long,
    val hideLow: Boolean,
    val lowLevelBytes: Int,
    val speedStyle: Int,
    val icons: Int,
    val hideSecUnit: Boolean,
)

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

/** Converts [dp] to physical pixels using the current [Resources] display metrics. */
private fun Resources.dp2px(dp: Float): Float =
    dp * getDisplayMetrics().density

object SystemUIStatusBarHooks {

    private val StatusBarCls = "com.android.systemui.statusbar.phone.CentralSurfacesImpl"

    val textIconTagId = ResourceHooks.getFakeResId("text_icon_tag")

    private const val MOBILE_VIEW_CLASS = "com.android.systemui.statusbar.StatusBarMobileView"
    private const val MOBILE_ICON_STATE_CLASS = "com.android.systemui.statusbar.phone.StatusBarSignalPolicy\$MobileIconState"

    private val viewInitedTag = ResourceHooks.getFakeResId("view_inited_tag")

    /** Additional instance field key for the last full [NetSpeedTextStyleSnapshot] id applied to a view. */
    private const val NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID = "netspeed_last_full_style_snapshot_id"

    /** Nullable B1/B2 runtime-state holder. Only created when a net-speed feature is installed. */
    private var netSpeedRuntimeState: NetSpeedRuntimeState? = null

    /** Nullable B3 icon-visibility runtime-state holder. Only created when a B3 feature is installed. */
    private var iconVisibilityRuntimeState: StatusBarIconVisibilityRuntimeState? = null

    /** Nullable layout-snapshot holder. Created when a remaining layout/type hook is installed. */
    private var layoutRuntimeState: StatusBarLayoutRuntimeState? = null

    /** Runtime state for the B1 network-speed text-style feature. */
    private class NetSpeedStyleRuntimeState {
        /** Process-scoped, atomically published snapshot for the network-speed text-style hot path. */
        val currentSnapshot = AtomicReference<NetSpeedTextStyleSnapshot?>(null)

        /** Monotonic id generator for [NetSpeedTextStyleSnapshot]. */
        val idGenerator = AtomicLong(0L)

        /** Keys whose changes require the network-speed style snapshot to be rebuilt. */
        val relevantKeys = setOf(
            "system_detailednetspeed_style",
            "system_netspeed_boldfont",
            "system_netspeed_fontsize",
            "system_netspeed_fixedcontent_width",
            "system_netspeed_leftmargin",
            "system_netspeed_rightmargin",
            "system_netspeed_verticaloffset",
            "system_detailednetspeed_align",
            "system_netspeed_rowspacing",
        )

        /** Fake-resource tag IDs used only by B1. Generated once when B1 is installed. */
        val numberViewTag = ResourceHooks.getFakeResId("netspeed_number_view")
        val unitViewTag = ResourceHooks.getFakeResId("netspeed_unit_view")
        val typefaceStateTag = ResourceHooks.getFakeResId("netspeed_typeface_state")
        val originalStyleStateTag = ResourceHooks.getFakeResId("netspeed_original_style_state")
    }

    /** Runtime state for the B2 detailed network-speed text-format feature. */
    private class DetailedNetSpeedRuntimeState {
        /** Process-scoped, atomically published snapshot for the detailed network-speed text hot path. */
        val currentSnapshot = AtomicReference<DetailedNetSpeedFormatSnapshot?>(null)

        @Synchronized
        fun invalidate() = currentSnapshot.set(null)

        /** Monotonic id generator for [DetailedNetSpeedFormatSnapshot]. */
        val idGenerator = AtomicLong(0L)

        /** Keys whose changes require the detailed network-speed format snapshot to be rebuilt. */
        val relevantKeys = setOf(
            "system_detailednetspeed_low",
            "system_detailednetspeed_lowlevel",
            "system_detailednetspeed_style",
            "system_detailednetspeed_icon",
            "system_detailednetspeed_secunit",
        )
    }

    /** Combined B1/B2 runtime state holding a single shared preference observer. */
    private class NetSpeedRuntimeState {
        /** B1 text-style substate, present only when [NetSpeedStyleHook] is installed. */
        var styleState: NetSpeedStyleRuntimeState? = null

        /** B2 detailed-format substate, present only when [DetailedNetSpeedHook] is installed. */
        var detailedState: DetailedNetSpeedRuntimeState? = null

        /** Shared preference observer for B1/B2. Only active while the holder exists. */
        val observer = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                if (key != null) {
                    styleState?.takeIf { key in it.relevantKeys }?.let {
                        it.currentSnapshot.set(buildNetSpeedTextStyleSnapshot(MainModule.mPrefs, it.idGenerator))
                    }
                    detailedState?.takeIf { key in it.relevantKeys }?.invalidate()
                } else {
                    styleState?.let { it.currentSnapshot.set(buildNetSpeedTextStyleSnapshot(MainModule.mPrefs, it.idGenerator)) }
                    detailedState?.invalidate()
                }
            }
        }
    }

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

    /** Ensures the B1/B2 runtime-state holder exists, creating it and registering a shared observer on first use. */
    private fun ensureNetSpeedRuntimeState(): NetSpeedRuntimeState {
        return netSpeedRuntimeState ?: NetSpeedRuntimeState().also { created ->
            netSpeedRuntimeState = created
            ModuleHelper.observePreferenceChange(created.observer, SystemUIStatusBarHooks)
        }
    }

    /** Ensures the B1 text-style substate exists. */
    private fun NetSpeedRuntimeState.ensureStyleState(): NetSpeedStyleRuntimeState {
        return styleState ?: NetSpeedStyleRuntimeState().also { styleState = it }
    }

    /** Ensures the B2 detailed-format substate exists. */
    private fun NetSpeedRuntimeState.ensureDetailedState(): DetailedNetSpeedRuntimeState {
        return detailedState ?: DetailedNetSpeedRuntimeState().also { detailedState = it }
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
        val oneLinePerLane = !fromController && MainModule.mPrefs.getBoolean(StatusBarContentGeometry.DUAL_ROWS_PREF)
        val customSizeDp = StatusbarViewMaths.resolveCustomTextSizeDp(
            MainModule.mPrefs.getInt("system_statusbar_${subKey}_fontsize", 0)
        )
        val sizeDp = customSizeDp ?: if (oneLinePerLane) when (iconType) {
            91 -> 12f
            92 -> 10.5f
            else -> null
        } else null
        if (sizeDp != null) {
            iconTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
        }
        if (oneLinePerLane && iconType == 91) {
            iconTextView.typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL)
        }
        val dualRows = (!oneLinePerLane && optIsDualContent(MainModule.mPrefs.getStringAsInt("system_statusbar_${subKey}_content", 1))
            && !MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_singlerow"))
        val lineCount = if (dualRows) 2 else 1
        iconTextView.includeFontPadding = false
        iconTextView.setSingleLine(false)
        if (oneLinePerLane) iconTextView.setHorizontallyScrolling(false)
        if (oneLinePerLane) iconTextView.ellipsize = android.text.TextUtils.TruncateAt.END
        iconTextView.maxLines = lineCount
        if (dualRows) {
            val textSizeDp = iconTextView.textSize / res.displayMetrics.density
            iconTextView.setLineSpacing(0f, if (textSizeDp > 8.5f) 0.85f else 0.9f)
        }
        StatusBarTextFit.applyBoldPreservingFamily(
            iconTextView,
            MainModule.mPrefs.getBoolean("system_statusbar_${subKey}_bold")
        )
        val defaultMargin = if (iconType == 91) 4 else 8
        var leftMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_leftmargin", defaultMargin)
        leftMargin = HookUtils.dp2px(leftMargin * 0.5f).toInt()
        var rightMargin = MainModule.mPrefs.getInt("system_statusbar_${subKey}_rightmargin", defaultMargin)
        rightMargin = HookUtils.dp2px(rightMargin * 0.5f).toInt()
        if (iconTextView is BatteryReadingText) iconTextView.setNeighborSpacing(leftMargin, rightMargin)
        else iconTextView.setPaddingRelative(leftMargin, 0, rightMargin, 0)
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
        if (oneLinePerLane && iconTextView is BatteryReadingText) {
            iconTextView.fitToLane(
                iconTextView.textSize,
                StatusBarTextFit.MIN_TEXT_SIZE_DP * res.displayMetrics.density,
            )
        } else if (oneLinePerLane) {
            val requested = iconTextView.textSize.toInt().coerceAtLeast(1)
            val minimum = (StatusBarTextFit.MIN_TEXT_SIZE_DP * res.displayMetrics.density).toInt().coerceAtLeast(1)
            if (requested > minimum) {
                iconTextView.setAutoSizeTextTypeUniformWithConfiguration(minimum, requested, 1, TypedValue.COMPLEX_UNIT_PX)
            }
        } else {
            StatusBarTextFit.enableShrinkToFit(iconTextView, lineCount, iconTextView.lineSpacingMultiplier)
        }
        StatusBarTextFit.applyVerticalOffset(iconTextView, offsetPx)
    }

    private fun optIsDualContent(opt: Int): Boolean = opt == 1 || opt == 4 || opt == 5 || opt == 7

    @JvmStatic
    fun createStatusbarTextIcon(mContext: Context, lp: LinearLayout.LayoutParams, iconType: Int, fromController: Boolean): View? {
        // The host owns this native view. Compose remains confined to the settings process.
        val type = DeviceInfoMonitor.resolveNetworkSpeedViewClass(mContext.classLoader) ?: return null
        val iconView = XposedHelpers.newInstance(type, mContext) as LinearLayout
        iconView.tag = "slot_text_icon"
        val number = (if (iconType == 91) BatteryReadingText(mContext) else TextView(mContext)).apply {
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
     * static list would retain obsolete hosts. Only attached views receive updates; each
     * attachment replays the monitor's last published reading on the SystemUI main thread.
     */
    private val statusbarTextIcons = ArrayList<WeakReference<View>>(4)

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

    internal val statusBarMainHandler = Handler(Looper.getMainLooper())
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
                            if (!sbView.isAttachedToWindow) {
                                statusBarDisplayRegistry.detach(sbView)
                                statusBarDisplayRegistry.prune()
                            }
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
            if (payload.visible != true) return
            val classLoader = netSpeedSecondRowClassLoader ?: return
            val ctx = row.context
            val layoutResId = ctx.resources.getIdentifier("network_speed", "layout", "com.android.systemui")
            if (layoutResId == 0) return
            val created = LayoutInflater.from(ctx).inflate(layoutResId, null) ?: return
            created.tag = NETSPEED_ROW2_TAG
            row.addView(created, 0, LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.MATCH_PARENT))

            CustomTextIconTintRoute.register(created, classLoader, "network-speed-row2")
            networkSpeedView = created
        }

        XposedHelpers.callMethod(networkSpeedView, "setBlocked", false)
        XposedHelpers.callMethod(networkSpeedView, "setNetworkSpeed", payload.number, payload.unit)
        XposedHelpers.callMethod(networkSpeedView, "setVisibilityByController", payload.visible)
    }

    private val textIconAttachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            val type = view.getTag(textIconTagId) as? Int ?: return
            if (statusbarTextIcons.any { it.get() === view }) return
            statusbarTextIcons.add(WeakReference(view))
            val (show, text) = DeviceInfoMonitor.lastPublishedIcon(type)
            applyStatusbarTextIcon(view, type, show, text)
            DeviceInfoMonitor.requestRefresh()
        }

        override fun onViewDetachedFromWindow(view: View) {
            for (i in statusbarTextIcons.indices.reversed()) {
                val icon = statusbarTextIcons[i].get()
                if (icon == null || icon === view) statusbarTextIcons.removeAt(i)
            }
            DeviceInfoMonitor.requestRefresh()
        }
    }

    @JvmStatic
    fun registerStatusbarTextIcon(iconView: View) {
        iconView.removeOnAttachStateChangeListener(textIconAttachment)
        iconView.addOnAttachStateChangeListener(textIconAttachment)
        if (iconView.isAttachedToWindow) textIconAttachment.onViewAttachedToWindow(iconView)
    }

    internal fun hasStatusbarTextIcon(type: Int) = statusbarTextIcons.any {
        it.get()?.getTag(textIconTagId) == type
    }

    @JvmStatic
    fun updateStatusbarTextIcons(iconType: Int, show: Boolean, text: String, visibilityChanged: Boolean) {
        for (i in statusbarTextIcons.indices.reversed()) {
            val iconView = statusbarTextIcons[i].get()
            if (iconView == null) {
                statusbarTextIcons.removeAt(i)
            } else if (iconView.getTag(textIconTagId) == iconType) {
                if (visibilityChanged) CustomTextIconTintRoute.setReadingVisible(iconView, show)
                applyStatusbarTextIcon(iconView, iconType, show, text, visibilityChanged)
            }
        }
    }

    private fun applyStatusbarTextIcon(iconView: View, iconType: Int, show: Boolean, text: String,
        visibilityChanged: Boolean = true) {
        try {
            if (visibilityChanged) XposedHelpers.callMethod(iconView, "setVisibilityByController", show)
            if (show) XposedHelpers.callMethod(iconView, "setNetworkSpeed", text, "")
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            // If the custom NetworkSpeedView does not have the expected methods, fall back to
            // a plain View visibility/text update so the icon degrades rather than crashing.
            try {
                if (visibilityChanged) iconView.visibility = if (show) View.VISIBLE else View.GONE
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

    private fun addDualRowsDeviceInfoIcons(
        parent: LinearLayout,
        iconType: Int,
        atRight: Boolean,
        classLoader: ClassLoader,
        before: View? = null,
    ): BatteryReadingText? {
        val iconView = createStatusbarTextIcon(
            parent.context,
            LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.MATCH_PARENT),
            iconType,
            false,
        ) ?: return null
        val index = when {
            atRight -> 0
            before?.parent === parent -> parent.indexOfChild(before)
            else -> -1
        }
        parent.addView(iconView, index)
        registerStatusbarTextIcon(iconView)
        val side = if (atRight) "right" else "left"
        CustomTextIconTintRoute.register(iconView, classLoader, side)
        return iconView.findViewWithTag("network_speed_number") as? BatteryReadingText
    }

    private fun bindSecondRowOnAttach(owner: View, secondRight: LinearLayout) {
        val attachment = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = ModuleHelper.guarded {
                val state = resolveDisplayId(owner)?.let { statusBarDisplayRegistry.bind(owner, it) }
                    ?: statusBarDisplayRegistry.getOrCreatePending(owner)
                state.secondRow = WeakReference(secondRight)
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        secondRight.addOnAttachStateChangeListener(attachment)
        if (secondRight.isAttachedToWindow) attachment.onViewAttachedToWindow(secondRight)
    }

    internal fun addDualRowNotificationArea(row: FrameLayout, area: View) {
        // The cutout host received width from a weight in its original horizontal row.
        row.addView(area, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    @JvmStatic
    fun DualRowsStatusbarHook(lpparam: PackageReadyParam, prefs: PrefMap) {
        val height = DualStatusBarHeight.read(prefs)
        val offset = StatusBarContentGeometry.resolveOffsetDp(StatusBarContentGeometry.readDualOffset(prefs))
        fun lower(component: String, default: Boolean) =
            when (prefs.getStringAsInt("system_statusbar_dualrows_${component}_row", 0)) {
                1 -> false
                2 -> true
                else -> default
            }
        val clockLower = lower("clock", false)
        val notificationsLower = lower("notifications", true)
        val iconsLower = lower("icons", false)
        val batteryInfoLower = prefs.getStringAsInt("system_statusbar_dualrows_battery_info_row", 0)
        val loader = lpparam.classLoader
        val host = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView", loader)
        val inflate = host.getDeclaredMethod("onFinishInflate")
        ensureStatusBarLayoutRuntimeState()
        val mountRows = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val sbView = callback.getThisObject() as FrameLayout
                if (XposedHelpers.getAdditionalInstanceField(sbView, "dualRowsLayoutAdded") != null) return
                val left = XposedHelpers.getObjectField(sbView, "mStatusBarLeftContainer") as? LinearLayout ?: return
                val upper = left.parent as? LinearLayout ?: return
                val parent = upper.parent as? FrameLayout ?: return
                val right = XposedHelpers.getObjectField(sbView, "mSystemIconArea") as? ViewGroup ?: return
                if (right.parent !== upper) return
                val clock = XposedHelpers.getObjectField(sbView, "mClock") as? TextView ?: return
                val fullscreen = XposedHelpers.getObjectField(sbView, "mFullscreenStatusBarNotificationIconArea") as View
                val cutout = XposedHelpers.getObjectField(sbView, "mDripStatusBarNotificationIconArea") as View

                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val context = sbView.context
                val rightIndex = upper.indexOfChild(right)
                val lower = LinearLayout(context)
                val lowerLeft = LinearLayout(context).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    tag = BatteryReadingText.LANE
                }
                val secondRight = LinearLayout(context).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    tag = BatteryReadingText.LANE
                }
                val leftWeight = layout.dualRowsLeftRatio.coerceIn(3, 7).toFloat()
                lower.addView(lowerLeft, LinearLayout.LayoutParams(0, -1, leftWeight))
                lower.addView(secondRight, LinearLayout.LayoutParams(0, -1, 10f - leftWeight))
                val upperRight = LinearLayout(context).apply {
                    id = right.id
                    tag = BatteryReadingText.LANE
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    clipChildren = false
                }
                left.setTag("mStatusBarLeftContainer")
                left.gravity = (left.gravity and Gravity.VERTICAL_GRAVITY_MASK.inv()) or Gravity.CENTER_VERTICAL
                val rightParams = right.layoutParams
                upper.removeView(right)
                upper.addView(upperRight, rightIndex, rightParams)
                XposedHelpers.setObjectField(sbView, "mSystemIconArea", upperRight)
                val lowerNotifications = if (notificationsLower) {
                    (fullscreen.parent as? ViewGroup)?.removeView(fullscreen)
                    (cutout.parent as? ViewGroup)?.removeView(cutout)
                    val notifications = FrameLayout(context)
                    addDualRowNotificationArea(notifications, fullscreen)
                    addDualRowNotificationArea(notifications, cutout)
                    lowerLeft.addView(notifications, LinearLayout.LayoutParams(0, -1, 1f))
                    notifications
                } else null
                while (right.childCount > 0) {
                    val child = right.getChildAt(0)
                    right.removeViewAt(0)
                    val target = if (iconsLower && child !== fullscreen) secondRight else upperRight
                    target.addView(child)
                }
                val density = context.resources.displayMetrics
                left.setPaddingRelative(
                    left.paddingStart + StatusBarHeightConfig.dpToPx(layout.firstRowLeftPadding, density), left.paddingTop,
                    left.paddingEnd, left.paddingBottom,
                )
                upperRight.setPaddingRelative(0, 0,
                    StatusBarHeightConfig.dpToPx(layout.firstRowRightPadding, density), 0)

                val index = parent.indexOfChild(upper)
                val params = upper.layoutParams
                parent.removeView(upper)
                val cutoutSpace = XposedHelpers.getObjectField(sbView, "mCutoutSpace") as? View
                val rows = DualStatusBarRows(context, height, upper, lower, left, upperRight, cutoutSpace, offset).apply {
                    id = upper.id
                    setPaddingRelative(upper.paddingStart, upper.paddingTop, upper.paddingEnd, upper.paddingBottom)
                }
                upper.id = View.NO_ID
                upper.setPadding(0, 0, 0, 0)
                parent.addView(rows, index, params)
                if (clockLower && clock.parent === left) {
                    left.removeView(clock)
                    lowerLeft.addView(clock, 0)
                }

                if (layout.showBatteryDetail) {
                    val onLower = if (batteryInfoLower == 0) layout.batteryAtRight else batteryInfoLower == 2
                    val group = if (layout.batteryAtRight) {
                        if (onLower) secondRight else upperRight
                    } else if (onLower) lowerLeft else left
                    // The flexible notification host consumes remaining width after the readings.
                    val reading = addDualRowsDeviceInfoIcons(group, 91, layout.batteryAtRight, loader, lowerNotifications)
                    if (group === lowerLeft && lowerNotifications != null && reading != null) {
                        reading.notificationHost = lowerNotifications
                        rows.readingBesideNotifications = reading
                    }
                }
                if (layout.showDeviceTemp) {
                    addDualRowsDeviceInfoIcons(if (layout.tempAtRight) secondRight else left, 92, layout.tempAtRight, loader)
                }
                XposedHelpers.setAdditionalInstanceField(sbView, "dualRowsLayoutAdded", true)
                if (layout.netspeedAtSecondRow) {
                    bindSecondRowOnAttach(sbView, secondRight)
                    installNetSpeedSecondRowHook(lpparam)
                }
            }
        }
        check(ModuleHelper.hookMethod(inflate, mountRows) != null)
        installStatusBarViewLifecycleHook(lpparam)
    }

    private fun setDigitalSignalLines(view: TextView, lines: Int) {
        view.maxLines = lines
        val spacing = if (lines == 2) resolveDigitalSignalLineSpacing(view.textSize / view.resources.displayMetrics.density) else 1f
        view.setLineSpacing(0f, spacing)
    }

    private fun initDigitalSignalView(mContext: Context, digitalTextView: TextView, lineCount: Int) {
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
        digitalTextView.ellipsize = null
        digitalTextView.gravity = Gravity.CENTER_VERTICAL
        digitalTextView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER_VERTICAL
        )
        setDigitalSignalLines(digitalTextView, lineCount)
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
        // Telephony callbacks run on the receiver handler. Only the view thread owns the pair.
        val signalLevelMap = SparseIntArray(2)
        fun level(id: Int) = synchronized(signalLevelMap) { signalLevelMap.get(id, CellInfo.UNAVAILABLE) }
        var primaryId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        var secondaryId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        val MobileStatusTrackerClass = XposedHelpers.findClass("com.android.systemui.statusbar.mobile.MobileStatusTracker", lpparam.classLoader)
        val mCallback = XposedHelpers.findField(MobileStatusTrackerClass, "mCallback")
        ModuleHelper.findAndHookMethod(mCallback.type, "onMobileStatusChanged", Boolean::class.javaPrimitiveType!!, "com.android.systemui.statusbar.mobile.MobileStatusTracker\$MobileStatus", object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val mobileStatus = callback.getArg(1)
                val mobileSignalController = XposedHelpers.getSurroundingThis(callback.getThisObject())
                val subscriptionInfo = XposedHelpers.getObjectField(mobileSignalController, "mSubscriptionInfo") as SubscriptionInfo
                val sid = subscriptionInfo.subscriptionId
                val signalStrength = XposedHelpers.getObjectField(mobileStatus, "signalStrength")
                val dbm = if (signalStrength != null) XposedHelpers.callMethod(signalStrength, "getDbm") as Int
                    else CellInfo.UNAVAILABLE
                synchronized(signalLevelMap) {
                    if (dbm == CellInfo.UNAVAILABLE) signalLevelMap.delete(sid)
                    else signalLevelMap.put(sid, dbm)
                }
            }
        })
        val stateUpdateHook = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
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
                val subId = XposedHelpers.getIntField(mobileIconState, "subId")
                val lines = if (subId == primaryId && secondaryId >= 0) 2 else 1
                if (digitalView == null) {
                    digitalView = TextView(signalImageContainer.context)
                    initDigitalSignalView(signalImageContainer.context, digitalView, lines)
                    val nativeText = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                    digitalView.setTextColor(nativeText.currentTextColor)
                    digitalView.setTag("digitalSignalView")
                    signalImageContainer.addView(digitalView)
                } else if (digitalView.maxLines != lines) {
                    setDigitalSignalLines(digitalView, lines)
                    StatusBarTextFit.updateShrinkLines(digitalView, lines, digitalView.lineSpacingMultiplier)
                }
                mMobile.visibility = View.GONE
                digitalView.visibility = View.VISIBLE
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val hideUnit = layout.digitalSignalHideUnit
                val mainLabel = formatDigitalSignalLabel(level(subId), hideUnit)
                val text = if (lines == 2) {
                    mainLabel + "\n" + formatDigitalSignalLabel(level(secondaryId), hideUnit)
                } else mainLabel
                if (!TextUtils.equals(digitalView.text, text)) digitalView.text = text
            }
        }
        ModuleHelper.findAndHookMethod(MOBILE_VIEW_CLASS, lpparam.classLoader, "applyMobileState", MOBILE_ICON_STATE_CLASS, stateUpdateHook)
        // Both fuxi ROMs call updateState from these two entry points. Refresh once after the
        // caller finishes, including the initial-state branch that never calls updateState.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.StatusBarMobileView", lpparam.classLoader, "setDripEnd", Boolean::class.javaPrimitiveType!!, stateUpdateHook)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.StatusBarMobileView", lpparam.classLoader, "applyDarknessInternal", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val mMobileTypeSingle = XposedHelpers.getObjectField(callback.getThisObject(), "mMobileTypeSingle") as TextView
                val digitalView = (callback.getThisObject() as LinearLayout).findViewWithTag<TextView>("digitalSignalView")
                if (digitalView != null) {
                    digitalView.setTextColor(mMobileTypeSingle.currentTextColor)
                }
            }
        })
        // The policy passes fresh copies and the controller reverses them. Only hide a
        // secondary icon when the matching primary will render both current subscriptions.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.StatusBarIconControllerImpl", lpparam.classLoader,
            "setMobileIcons", String::class.java, List::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                primaryId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
                secondaryId = SubscriptionManager.INVALID_SUBSCRIPTION_ID
                val states = callback.getArg(1) as List<*>
                if (states.size != 2 || !currentOrBuildStatusBarLayoutSnapshot().digitalSignalDualRows) return
                val first = states[0] ?: return
                val second = states[1] ?: return
                if (!XposedHelpers.getBooleanField(first, "visible") || !XposedHelpers.getBooleanField(second, "visible") ||
                    XposedHelpers.getBooleanField(first, "airplane") || XposedHelpers.getBooleanField(second, "airplane")) return
                val a = XposedHelpers.getIntField(first, "subId")
                val b = XposedHelpers.getIntField(second, "subId")
                if (a == b || !SubscriptionManager.isUsableSubscriptionId(a) || !SubscriptionManager.isUsableSubscriptionId(b)) return
                val slot = SubscriptionManager.getSlotIndex(a)
                if (slot !in 0..1 || SubscriptionManager.getSlotIndex(b) != 1 - slot) return
                val mainIcon = if (slot == 0) first else second
                val otherIcon = if (slot == 0) second else first
                if (XposedHelpers.getBooleanField(otherIcon, "dataConnected")) {
                    for (field in MOBILE_STATE_SYNC_FIELDS) {
                        XposedHelpers.setObjectField(mainIcon, field, XposedHelpers.getObjectField(otherIcon, field))
                    }
                }
                primaryId = if (slot == 0) a else b
                secondaryId = if (slot == 0) b else a
                XposedHelpers.setBooleanField(otherIcon, "visible", false)
            }
        })
    }

    private fun getSignalLevel(res: Resources, resId: Int, cache: SparseIntArray): Int {
        if (resId == 0) return 0
        val idx = cache.indexOfKey(resId)
        if (idx >= 0) return cache.valueAt(idx)
        var level = 0
        try {
            val name = res.getResourceName(resId)
            if (!name.contains("null")) {
                val marker = name.lastIndexOf("signal_")
                if (marker >= 0) {
                    val start = marker + "signal_".length
                    var end = start
                    while (end < name.length && Character.isDigit(name[end])) end++
                    level = name.substring(start, end).toIntOrNull()?.takeIf { it in 0..5 } ?: 0
                }
            }
        } catch (_: Resources.NotFoundException) {
        }
        cache.put(resId, level)
        return level
    }

    private val DUAL_SIGNAL_WHITE_TINT by lazy { ColorStateList.valueOf(Color.WHITE) }

    private val DUAL_SIGNAL_BLACK_TINT by lazy { ColorStateList.valueOf(Color.BLACK) }

    private val MOBILE_STATE_SYNC_FIELDS = arrayOf("showName", "activityIn", "activityOut", "dataConnected")
    private val dualSignalPairTag = ResourceHooks.getFakeResId("dual_signal_pair")

    internal class DualRowSignalBinding(
        controllerClass: Class<*>,
        viewClass: Class<*>,
        stateClass: Class<*>,
        private val drawables: Array<Array<IntArray>>,
        private val hasTintAssets: Boolean,
    ) {
        private val context = XposedHelpers.findField(controllerClass, "mContext")
        private val currentState = XposedHelpers.findField(viewClass, "mState")
        private val primaryImage = XposedHelpers.findField(viewClass, "mMobile")
        private val secondaryImage = XposedHelpers.findField(viewClass, "mSmallRoaming")
        private val roamingImage = XposedHelpers.findField(viewClass, "mMobileRoaming")
        private val hdImage = XposedHelpers.findField(viewClass, "mSmallHd")
        private val light = XposedHelpers.findField(viewClass, "mLight")
        private val useTint = XposedHelpers.findField(viewClass, "mUseTint")
        private val strength = XposedHelpers.findField(stateClass, "strengthId")
        private val subId = XposedHelpers.findField(stateClass, "subId")
        private val visible = XposedHelpers.findField(stateClass, "visible")
        private val airplane = XposedHelpers.findField(stateClass, "airplane")
        private val dataConnected = XposedHelpers.findField(stateClass, "dataConnected")
        private val syncFields = MOBILE_STATE_SYNC_FIELDS.map { XposedHelpers.findField(stateClass, it) }.toTypedArray()
        private val levels = SparseIntArray()
        private var resources: Resources? = null
        private var primarySubId = -1
        private var secondarySubId = -1
        private var secondaryLevel = 0

        private fun ready(row: Int, level: Int): Boolean {
            val modes = drawables[row][level]
            return modes[0] != 0 && modes[1] != 0 && (!hasTintAssets || modes[2] != 0)
        }

        private fun shown(state: Any) = visible.getBoolean(state) && !airplane.getBoolean(state)

        val capturePair = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                primarySubId = -1
                val states = callback.getArg(1) as List<*>
                if (states.size != 2) return
                val primary = states[0] ?: return
                val secondary = states[1] ?: return
                if (!shown(primary) || !shown(secondary)) return
                val first = subId.getInt(primary)
                val second = subId.getInt(secondary)
                if (first == second || !SubscriptionManager.isUsableSubscriptionId(first) ||
                    !SubscriptionManager.isUsableSubscriptionId(second)) return
                val res = resources ?: (context.get(callback.getThisObject()) as Context).resources.also { res ->
                    for (level in 0..5) {
                        levels.put(res.getIdentifier("stat_sys_signal_$level", "drawable", "com.android.systemui"), level)
                    }
                    levels.put(res.getIdentifier("stat_sys_signal_null", "drawable", "com.android.systemui"), 0)
                    resources = res
                }
                secondaryLevel = getSignalLevel(res, strength.getInt(secondary), levels)
                if (!ready(0, getSignalLevel(res, strength.getInt(primary), levels)) || !ready(1, secondaryLevel)) return
                if (dataConnected.getBoolean(secondary)) {
                    for (field in syncFields) field.set(primary, field.get(secondary))
                }
                visible.setBoolean(secondary, false)
                primarySubId = first
                secondarySubId = second
            }
        }

        val afterSubscriptionsChanged = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (primarySubId == -1 || callback.getThrowable() != null) return
                // setSubs may publish the old list before removing its views, then return without publishing another list.
                val subscriptions = callback.getArg(0) as List<*>
                if (subscriptions.size != 2 ||
                    (subscriptions[0] as? SubscriptionInfo)?.subscriptionId != primarySubId ||
                    (subscriptions[1] as? SubscriptionInfo)?.subscriptionId != secondarySubId) primarySubId = -1
            }
        }

        private fun isPrimary(state: Any?): Boolean =
            primarySubId != -1 && state != null && subId.getInt(state) == primarySubId && shown(state)

        // The native update skips an unchanged strength. Keep the last native image
        // on its own view and only undo values still owned by this drawing.
        private class Row(val image: ImageView) {
            private var original = image.drawable
            private var originalTint = image.imageTintList
            private var applied = original
            private var appliedTint = originalTint

            fun draw(resource: Int, tint: ColorStateList) {
                if (image.drawable !== applied) original = image.drawable
                if (image.imageTintList !== appliedTint) originalTint = image.imageTintList
                image.setImageResource(resource)
                if (image.imageTintList !== tint) image.imageTintList = tint
                applied = image.drawable
                appliedTint = tint
            }

            fun restore() {
                if (image.drawable === applied) image.setImageDrawable(original)
                if (image.imageTintList === appliedTint) image.imageTintList = originalTint
            }
        }

        private class PairDrawing(primary: ImageView, secondary: ImageView, private val hd: ImageView?) {
            val upper = Row(primary)
            val lower = Row(secondary)
            var level = -1
            private var rowsShown = false
            private var lowerVisibility = View.VISIBLE
            private var hdVisibility = View.GONE

            fun showRows(nativeUpdate: Boolean) {
                if (rowsShown && !nativeUpdate) return
                lowerVisibility = lower.image.visibility
                hdVisibility = hd?.visibility ?: View.GONE
                rowsShown = true
                lower.image.visibility = View.VISIBLE
                hd?.visibility = View.GONE
            }

            fun restore() {
                upper.restore()
                lower.restore()
                if (!rowsShown) return
                if (lower.image.visibility == View.VISIBLE) lower.image.visibility = lowerVisibility
                if (hd?.visibility == View.GONE) hd.visibility = hdVisibility
            }
        }

        private fun release(view: View) {
            val pair = view.getTag(dualSignalPairTag) as? PairDrawing ?: return
            view.setTag(dualSignalPairTag, null)
            pair.restore()
        }

        val stateUpdate = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                if (!isPrimary(callback.getArg(0))) release(callback.getThisObject() as View)
            }

            override fun after(callback: AfterHookCallback) {
                if (primarySubId == -1 || callback.getThrowable() != null || callback.getArg(0) == null) return
                val view = callback.getThisObject() as View
                val state = currentState.get(view) ?: return
                if (!isPrimary(state)) return
                // An unchanged primary bypasses both updateState and applyDarknessInternal.
                val pair = view.getTag(dualSignalPairTag) as? PairDrawing ?: drawPair(view, state) ?: return
                pair.showRows(callback.getMember().name == "updateState")
                if (pair.level != secondaryLevel) drawLower(view, pair)
            }
        }

        private fun colorMode(view: View, isLight: Boolean): Int = when {
            hasTintAssets && useTint.getBoolean(view) -> 2
            isLight -> 0
            else -> 1
        }

        private fun tint(view: View, isLight: Boolean): ColorStateList =
            (roamingImage.get(view) as ImageView?)?.imageTintList
                ?: if (isLight) DUAL_SIGNAL_WHITE_TINT else DUAL_SIGNAL_BLACK_TINT

        private fun drawLower(view: View, pair: PairDrawing) {
            val isLight = light.getBoolean(view)
            val drawable = drawables[1][secondaryLevel][colorMode(view, isLight)]
            if (drawable == 0) return
            pair.lower.draw(drawable, tint(view, isLight))
            pair.level = secondaryLevel
        }

        private fun drawPair(view: View, state: Any): PairDrawing? {
            val res = resources ?: return null
            val isLight = light.getBoolean(view)
            val mode = colorMode(view, isLight)
            val primaryLevel = getSignalLevel(res, strength.getInt(state), levels)
            val primaryDrawable = drawables[0][primaryLevel][mode]
            val secondaryDrawable = drawables[1][secondaryLevel][mode]
            if (primaryDrawable == 0 || secondaryDrawable == 0) return null
            val pair = view.getTag(dualSignalPairTag) as? PairDrawing ?: PairDrawing(
                primaryImage.get(view) as? ImageView ?: return null,
                secondaryImage.get(view) as? ImageView ?: return null,
                hdImage.get(view) as? ImageView
            ).also { view.setTag(dualSignalPairTag, it) }
            val tint = tint(view, isLight)
            pair.upper.draw(primaryDrawable, tint)
            pair.lower.draw(secondaryDrawable, tint)
            pair.level = secondaryLevel
            return pair
        }

        // Preserve the final drawable write for paired SIMs when the dots style also hooks this method.
        val drawAfterDarkness = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val view = callback.getThisObject() as View
                val state = currentState.get(view)
                if (state != null && isPrimary(state)) drawPair(view, state)
                else release(view)
            }
        }
    }

    @JvmStatic
    fun DualRowSignalHook(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val mobileView = XposedHelpers.findClass(MOBILE_VIEW_CLASS, loader)
        val mobileState = XposedHelpers.findClass(MOBILE_ICON_STATE_CLASS, loader)
        val iconController = XposedHelpers.findClass("com.android.systemui.statusbar.phone.StatusBarIconControllerImpl", loader)
        val signalPolicy = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiStatusBarSignalPolicy", loader)
        val application = XposedHelpers.findClass("com.android.systemui.SystemUIApplication", loader)

        val colorModeList = arrayOf("", "dark", "tint")
        val dualSignalResIds = Array(2) { Array(6) { IntArray(colorModeList.size) } }
        val selectedIconStyle = MainModule.mPrefs.getString("system_statusbar_dualsimin2rows_style", "")
        val hasTintAssets = selectedIconStyle != "theme"
        val binding = DualRowSignalBinding(iconController, mobileView, mobileState, dualSignalResIds, hasTintAssets)

        val prepareAssets = object : MethodHook() {
            private var isHooked = false
            override fun after(callback: AfterHookCallback) {
                if (!isHooked && callback.getThrowable() == null) {
                    isHooked = true
                    val mContext = (callback.getThisObject() as Context).applicationContext
                    val modRes = ModuleHelper.getModuleRes(mContext)
                    for (slotIndex in 0..1) {
                        val slot = slotIndex + 1
                        for (lvl in 0..5) {
                            for ((colorModeIndex, colorMode) in colorModeList.withIndex()) {
                                if (hasTintAssets || colorMode != "tint") {
                                    val dualIconResName = "statusbar_signal_${slot}_${lvl}" + (if (colorMode.isNotEmpty()) "_$colorMode" else "") + (if (selectedIconStyle.isNotEmpty()) "_$selectedIconStyle" else "")
                                    val iconResId = modRes.getIdentifier(dualIconResName, "drawable", Helpers.modulePkg)
                                    if (iconResId == 0) continue
                                    dualSignalResIds[slotIndex][lvl][colorModeIndex] =
                                        MainModule.getResourceHooks().addFakeResource(dualIconResName, iconResId, "drawable")
                                }
                            }
                        }
                    }
                }
            }
        }

        val entries = mutableListOf(
            application.getDeclaredMethod("onCreate") to prepareAssets,
            iconController.getDeclaredMethod("setMobileIcons", String::class.java, List::class.java) to binding.capturePair,
            signalPolicy.getDeclaredMethod("setSubs", List::class.java) to binding.afterSubscriptionsChanged,
            mobileView.getDeclaredMethod("applyMobileState", mobileState) to binding.stateUpdate,
            mobileView.getDeclaredMethod("updateState", mobileState) to binding.stateUpdate,
            // The ROM's onDarkChanged ends here after writing the native tint and drawables.
            mobileView.getDeclaredMethod("applyDarknessInternal") to binding.drawAfterDarkness,
        )

        val rightMargin = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_rightmargin", 0)
        val leftMargin = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_leftmargin", 0)
        val iconScale = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_scale", 10)
        val verticalOffset = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_verticaloffset", 8)
        if (rightMargin > 0 || leftMargin > 0 || iconScale != 10 || verticalOffset != 8) {
            val initHook = object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    val mobileView = callback.getThisObject() as LinearLayout
                    val inited = mobileView.getTag(viewInitedTag)
                    if (inited == null) {
                        mobileView.setTag(viewInitedTag, true)
                    } else {
                        return
                    }
                    val rightSpacing = HookUtils.dp2px(rightMargin * 0.5f).toInt()
                    val leftSpacing = HookUtils.dp2px(leftMargin * 0.5f).toInt()
                    mobileView.setPadding(leftSpacing, 0, rightSpacing, 0)
                    val mMobile = XposedHelpers.getObjectField(callback.getThisObject(), "mMobile") as View
                    if (verticalOffset != 8) {
                        val marginTop = HookUtils.dp2px((verticalOffset - 8) * 0.5f)
                        val mobileIcon = mMobile.parent as FrameLayout
                        mobileIcon.translationY = marginTop
                    }
                    if (iconScale != 10) {
                        val mSmallRoaming = XposedHelpers.getObjectField(callback.getThisObject(), "mSmallRoaming") as View
                        val layoutParams = mMobile.layoutParams as FrameLayout.LayoutParams?
                            ?: FrameLayout.LayoutParams(-2, HookUtils.dp2px(2.0f * iconScale).toInt())
                        layoutParams.height = HookUtils.dp2px(2.0f * iconScale).toInt()
                        layoutParams.gravity = Gravity.CENTER
                        mMobile.layoutParams = layoutParams
                        mSmallRoaming.layoutParams = layoutParams
                    }
                }
            }
            entries += mobileView.getDeclaredMethod("setDripEnd", Boolean::class.javaPrimitiveType) to initHook
        }
        check(PreparedHookBatch().install(entries).isActive)

        if (!MainModule.mPrefs.getBoolean("system_statusbar_mobiletype_single")) {
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_type_half_to_top_distance", 3)
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_left_inout_over_strength", 0)
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_type_middle_to_strength_start", -0.4f)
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

        val blockedForLeft = HashSet<String>()

        ModuleHelper.findAndHookConstructor("com.android.systemui.statusbar.phone.StatusBarIconList", lpparam.classLoader, Array<String>::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val nativeSlots = Array<String>::class.java.cast(callback.getArg(0)) ?: return
                val allStatusIcons = ArrayList(nativeSlots.asList())
                val MiuiIconManagerUtils = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiIconManagerUtils", lpparam.classLoader)
                adjustRightIconBlocks(ModuleHelper.getStaticObjectFieldSilently(MiuiIconManagerUtils, "RIGHT_BLOCK_LIST"),
                    mPrefs, netspeedAtRow2, if (moveLeft) leftIcons else emptySet(), blockedForLeft)
                val customIcons = ArrayList<String>()
                if ((batteryAtLeft || batteryAtRight) && "battery_info" !in nativeSlots) {
                    customIcons.add("battery_info")
                }
                if ((tempAtLeft || tempAtRight) && "device_temp" !in nativeSlots) {
                    customIcons.add("device_temp")
                }
                if (!customIcons.isEmpty()) {
                    val netspeedIndex = allStatusIcons.indexOf("network_speed") + 1
                    allStatusIcons.addAll(netspeedIndex, customIcons)
                }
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

                    @Suppress("UNCHECKED_CAST")
                    val ignoredSlots = XposedHelpers.getObjectField(iconContainer, "mIgnoredSlots") as ArrayList<String>
                    filterLeftStatusBarIcons(iconContainer, leftIcons, ignoredSlots)
                    val insertionIndex = if (dualRows) -1 else leftContainer.indexOfChild(leftNotifyContainer)
                    leftContainer.addView(iconContainer, insertionIndex)
                    try {
                        XposedHelpers.callMethod(iconController, "addIconGroup", mDarkIconManager)
                    } catch (t: Throwable) {
                        FatalErrors.unwrapAndRethrowIfFatal(t)
                        releaseRegistrationSilently(iconController, "removeIconGroup", mDarkIconManager, "left-icon-group")
                        leftContainer.removeView(iconContainer)
                        return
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
                    if (callback.getThrowable() != null || blockedForLeft.isEmpty()) return
                    val mTintedIconManager = XposedHelpers.getObjectField(callback.getThisObject(), "mTintedIconManager")
                    // Keyguard copies RIGHT_BLOCK_LIST on attach. Keep its native and per-view entries.
                    val blocks = XposedHelpers.getObjectField(mTintedIconManager, "mBlockList") as? ArrayList<*> ?: return
                    if (!blocks.removeAll(blockedForLeft)) return
                    val statusBarIconController = XposedHelpers.getObjectField(mTintedIconManager, "mController")
                    XposedHelpers.callMethod(statusBarIconController, "refreshIconGroup", mTintedIconManager)
                }
            })

            installStatusBarViewLifecycleHook(lpparam)
        }
    }

    internal fun adjustRightIconBlocks(
        raw: Any?, prefs: PrefMap, networkOnSecondRow: Boolean, leftIcons: Set<String>, blockedForLeft: MutableSet<String>,
    ) {
        // The host shares this static final ArrayList across StatusBarIconList instances.
        if (raw !is ArrayList<*> || raw.any { it !is String }) return
        @Suppress("UNCHECKED_CAST")
        val blocks = raw as ArrayList<String>
        if (networkOnSecondRow && "network_speed" !in blocks) blocks.add("network_speed")
        if (prefs.getBoolean("system_statusbar_alarm_atright")) blocks.remove("alarm_clock")
        if (prefs.getBoolean("system_statusbar_btbattery_atright")) blocks.remove("bluetooth_handsfree_battery")
        if (prefs.getBoolean("system_statusbar_nfc_atright")) blocks.remove("nfc")
        if (prefs.getBoolean("system_statusbar_headset_atright")) blocks.remove("headset")
        if (prefs.getBoolean("system_statusbar_vpn_atright")) blocks.remove("vpn")
        for (slot in leftIcons) {
            if (slot in blocks) continue
            blocks.add(slot)
            blockedForLeft.add(slot)
        }
    }

    internal fun filterLeftStatusBarIcons(
        container: ViewGroup,
        leftIcons: Set<String>,
        ignoredSlots: MutableList<String>,
    ) {
        // SystemUI can add slots after StatusBarIconList is constructed. Apply the same
        // selection to the initial children and to later additions before native layout.
        container.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) {
                ModuleHelper.guarded {
                    val slot = XposedHelpers.callMethod(child, "getSlot") as? String ?: return@guarded
                    if (slot !in leftIcons && slot !in ignoredSlots) ignoredSlots.add(slot)
                }
            }

            override fun onChildViewRemoved(parent: View, child: View) = Unit
        })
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

    private const val NETWORK_SPEED_CONTROLLER = "com.android.systemui.statusbar.policy.NetworkSpeedController"
    private const val NETWORK_SPEED_TICK = 200001
    private const val NATIVE_NETWORK_SPEED_INTERVAL_MS = 4000L
    private const val DETAILED_SPEED_SAMPLE = "customiuizer_detailed_speed_sample"

    internal class NetSpeedTickAccess private constructor(
        private val backgroundHandler: Field,
        private val handlerOwner: Field,
        private val nativeState: Field,
        private val visible: Field,
    ) {
        val handlerType: Class<*> get() = backgroundHandler.type

        fun controller(handler: Any): Any? {
            val owner = handlerOwner.get(handler) ?: return null
            return owner.takeIf { backgroundHandler.get(it) === handler }
        }

        fun isVisible(owner: Any): Boolean = visible.getBoolean(nativeState.get(owner))

        companion object {
            fun resolve(controller: Class<*>): NetSpeedTickAccess? {
                val handler = XposedHelpers.findFieldIfExists(controller, "mBgHandler") ?: return null
                val owner = XposedHelpers.findFieldIfExists(handler.type, "this\$0") ?: return null
                val nativeState = XposedHelpers.findFieldIfExists(controller, "mNetworkSpeedState") ?: return null
                val visible = XposedHelpers.findFieldIfExists(nativeState.type, "visible") ?: return null
                return NetSpeedTickAccess(handler, owner, nativeState, visible)
            }
        }
    }

    /**
     * Formats [bytes] as a human-readable network speed string.
     *
     * Pure function: it reads only [bytes], the format [snapshot] and the module [modRes]. It does
     * not access [MainModule.mPrefs], [Context], [View] or reflection. The original implementation
     * only ever divided once by 1024 (KB -> MB), so this preserves the same unit boundaries.
     */
    internal fun humanReadableByteCount(bytes: Long, snapshot: DetailedNetSpeedFormatSnapshot, modRes: Resources): String {
        try {
            val unitSuffix = if (snapshot.hideSecUnit) "" else modRes.getString(R.string.Bs)
            var f = bytes / 1024.0f
            var expIndex = 0
            if (f > 999.0f) {
                expIndex = 1
                f /= 1024.0f
            }
            val pre = modRes.getString(R.string.speedunits)[expIndex]
            val number = formatNetSpeedValue(f)
            return StringBuilder().append(number).append(pre).append(unitSuffix).toString()
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log(t)
            return ""
        }
    }

    /**
     * Builds the detailed network speed text for [updateText].
     *
     * All formatting uses the [snapshot]; [modRes] is only used to resolve module unit strings.
     */
    internal fun formatDetailedNetSpeedText(
        txSpeed: Long,
        rxSpeed: Long,
        snapshot: DetailedNetSpeedFormatSnapshot,
        modRes: Resources,
    ): Array<String?> {
        val txarrow: String
        val rxarrow: String
        if (snapshot.speedStyle == 2) {
            when (snapshot.icons) {
                2 -> {
                    txarrow = if (txSpeed < snapshot.lowLevelBytes) "△" else "▲"
                    rxarrow = if (rxSpeed < snapshot.lowLevelBytes) "▽" else "▼"
                }
                3 -> {
                    txarrow = if (txSpeed < snapshot.lowLevelBytes) " ☖" else " ☗"
                    rxarrow = if (rxSpeed < snapshot.lowLevelBytes) " ⛉" else " ⛊"
                }
                else -> {
                    txarrow = ""
                    rxarrow = ""
                }
            }
        } else {
            txarrow = ""
            rxarrow = ""
        }

        val rx = if (snapshot.hideLow && rxSpeed < snapshot.lowLevelBytes) "" else humanReadableByteCount(rxSpeed, snapshot, modRes) + rxarrow
        val text = if (snapshot.speedStyle == 2) {
            val tx = if (snapshot.hideLow && txSpeed < snapshot.lowLevelBytes) "" else humanReadableByteCount(txSpeed, snapshot, modRes) + txarrow
            "$tx\n$rx"
        } else {
            rx
        }
        return arrayOf<String?>(text, "")
    }

    @JvmStatic
    fun DetailedNetSpeedHook(lpparam: PackageReadyParam) {
        ensureNetSpeedRuntimeState().ensureDetailedState()

        val controller = XposedHelpers.findClassIfExists(NETWORK_SPEED_CONTROLLER, lpparam.classLoader) ?: return
        val tick = NetSpeedTickAccess.resolve(controller) ?: return
        val context = XposedHelpers.findField(controller, "mContext")
        val lastNativeTime = XposedHelpers.findField(controller, "mLastTime")
        val emptyText = XposedHelpers.findField(controller, "EMPTY")

        val snapshot = ::currentOrBuildDetailedNetSpeedFormatSnapshot
        val sampleHook = ModuleHelper.findAndHookMethod(
            tick.handlerType, "handleMessage", Message::class.java,
            createDetailedNetSpeedSampleHook(tick, lastNativeTime, snapshot) { owner, reset ->
                sampleDetailedNetSpeed(owner, context.get(owner) as Context, reset)
            },
        ) ?: return

        val formatHook = ModuleHelper.findAndHookMethod(
            controller, "updateText", Array<String>::class.java,
            createDetailedNetSpeedTextHook(emptyText, tick, snapshot) { owner, config ->
                val hostContext = context.get(owner) as Context
                val sample = trafficSpeedSampler(owner)?.latest
                formatDetailedNetSpeedText(
                    sample?.txSpeed ?: 0L, sample?.rxSpeed ?: 0L,
                    config, ModuleHelper.getModuleRes(hostContext),
                )
            },
        )
        if (formatHook == null) ModuleHelper.guarded { sampleHook.unhook() }
    }

    internal fun createDetailedNetSpeedSampleHook(
        tick: NetSpeedTickAccess,
        lastNativeTime: Field,
        snapshot: () -> DetailedNetSpeedFormatSnapshot,
        sample: (Any, Boolean) -> Unit,
    ) = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) {
            if ((callback.getArg(0) as Message).what != NETWORK_SPEED_TICK) return
            val owner = tick.controller(callback.getThisObject() ?: return) ?: return
            // Minimalism mode or restoring the default style can leave the stock tick running.
            if (!tick.isVisible(owner) || snapshot().speedStyle !in 2..3) {
                trafficSpeedSampler(owner)?.reset()
                return
            }
            sample(owner, lastNativeTime.getLong(owner) == 0L)
        }
    }

    internal fun createDetailedNetSpeedTextHook(
        emptyText: Field,
        tick: NetSpeedTickAccess,
        snapshot: () -> DetailedNetSpeedFormatSnapshot,
        format: (Any, DetailedNetSpeedFormatSnapshot) -> Array<String?>,
    ) = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) {
            val owner = callback.getThisObject() ?: return
            // updateVisibility passes its own EMPTY array when clearing the hidden icon.
            if (callback.getArg(0) === emptyText.get(owner) || !tick.isVisible(owner)) return
            val config = snapshot()
            if (config.speedStyle !in 2..3) return
            val text = format(owner, config)
            callback.getArgs()[0] = text
        }
    }

    private fun trafficSpeedSampler(owner: Any): TrafficSpeedSampler? =
        XposedHelpers.getAdditionalInstanceField(owner, DETAILED_SPEED_SAMPLE) as? TrafficSpeedSampler

    private fun sampleDetailedNetSpeed(owner: Any, context: Context, nativeBaselineReset: Boolean) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val existing = trafficSpeedSampler(owner)
        if (capabilities == null ||
            (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
        ) {
            existing?.reset()
            return
        }

        val state = existing ?: TrafficSpeedSampler().also {
            XposedHelpers.setAdditionalInstanceField(owner, DETAILED_SPEED_SAMPLE, it)
        }
        state.sample(nativeBaselineReset)
    }

    internal class NetSpeedTypefaceState(var base: Typeface? = null, var target: Typeface? = null) {
        var refreshedSizePx = 0f
    }

    private fun TextView.netSpeedSizePx(initial: Float): Float {
        val style = netSpeedRuntimeState?.styleState ?: return initial
        val state = getTag(style.typefaceStateTag) as? NetSpeedTypefaceState ?: return initial
        return state.refreshedSizePx.takeIf { it > 0f } ?: initial
    }

    /**
     * Immutable snapshot of the original, system-provided style state of a
     * NetworkSpeedView and its number/unit TextViews. It deliberately holds no
     * strong references to any View, Context, Resources, controller, parent or
     * LayoutParams instance; only the primitive/value fields required to restore
     * the original appearance are kept.
     */
    internal data class NetSpeedOriginalStyleState(
        val parentTranslationY: Float,
        val parentPaddingStart: Int,
        val parentPaddingTop: Int,
        val parentPaddingEnd: Int,
        val parentPaddingBottom: Int,
        val numberTextSizePx: Float,
        val numberGravity: Int,
        val numberTextAlignment: Int,
        val numberSingleLine: Boolean,
        val numberMaxLines: Int,
        val numberLineSpacingExtra: Float,
        val numberLineSpacingMultiplier: Float,
        val numberLpWidth: Int,
        val numberLpHeight: Int,
        val numberLpWeight: Float,
        val numberLpGravity: Int,
        val numberLpLeftMargin: Int,
        val numberLpRightMargin: Int,
        val numberLpTopMargin: Int,
        val numberLpBottomMargin: Int,
        val numberLpMarginStart: Int,
        val numberLpMarginEnd: Int,
        val unitVisibility: Int,
        val unitTextSizePx: Float,
        val unitTextAlignment: Int,
    ) {
        companion object {
            fun capture(speedView: LinearLayout, numberText: TextView, unitText: TextView?): NetSpeedOriginalStyleState {
                val numberLp = numberText.layoutParams as? LinearLayout.LayoutParams
                return NetSpeedOriginalStyleState(
                    parentTranslationY = speedView.translationY,
                    parentPaddingStart = speedView.paddingStart,
                    parentPaddingTop = speedView.paddingTop,
                    parentPaddingEnd = speedView.paddingEnd,
                    parentPaddingBottom = speedView.paddingBottom,
                    numberTextSizePx = numberText.textSize,
                    numberGravity = numberText.gravity,
                    numberTextAlignment = numberText.textAlignment,
                    numberSingleLine = numberText.isSingleLine,
                    numberMaxLines = numberText.maxLines,
                    numberLineSpacingExtra = numberText.lineSpacingExtra,
                    numberLineSpacingMultiplier = numberText.lineSpacingMultiplier,
                    numberLpWidth = numberLp?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    numberLpHeight = numberLp?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    numberLpWeight = numberLp?.weight ?: 0f,
                    numberLpGravity = numberLp?.gravity ?: 0,
                    numberLpLeftMargin = numberLp?.leftMargin ?: 0,
                    numberLpRightMargin = numberLp?.rightMargin ?: 0,
                    numberLpTopMargin = numberLp?.topMargin ?: 0,
                    numberLpBottomMargin = numberLp?.bottomMargin ?: 0,
                    numberLpMarginStart = numberLp?.marginStart ?: 0,
                    numberLpMarginEnd = numberLp?.marginEnd ?: 0,
                    unitVisibility = unitText?.visibility ?: View.GONE,
                    unitTextSizePx = unitText?.textSize ?: 0f,
                    unitTextAlignment = unitText?.textAlignment ?: View.TEXT_ALIGNMENT_GRAVITY,
                )
            }
        }
    }

    private fun getNetSpeedOriginalStyleState(
        speedView: LinearLayout,
        numberText: TextView,
        unitText: TextView?,
    ): NetSpeedOriginalStyleState {
        val styleState = netSpeedRuntimeState?.styleState ?: error("Net speed style state not installed")
        val existing = speedView.getTag(styleState.originalStyleStateTag) as? NetSpeedOriginalStyleState
        if (existing != null) return existing
        val state = NetSpeedOriginalStyleState.capture(speedView, numberText, unitText)
        speedView.setTag(styleState.originalStyleStateTag, state)
        return state
    }

    private fun getNetSpeedNumberView(speedView: LinearLayout): TextView? {
        val styleState = netSpeedRuntimeState?.styleState ?: return null
        val cached = speedView.getTag(styleState.numberViewTag) as? TextView
        if (cached != null) return cached
        val numberText = XposedHelpers.getObjectField(speedView, "mNetworkSpeedNumberText") as? TextView ?: return null
        speedView.setTag(styleState.numberViewTag, numberText)
        return numberText
    }

    private fun getNetSpeedUnitView(speedView: LinearLayout): TextView? {
        val styleState = netSpeedRuntimeState?.styleState ?: return null
        val cached = speedView.getTag(styleState.unitViewTag) as? TextView
        if (cached != null) return cached
        val unitText = XposedHelpers.getObjectField(speedView, "mNetworkSpeedUnitText") as? TextView ?: return null
        speedView.setTag(styleState.unitViewTag, unitText)
        return unitText
    }

    private fun ensureNetSpeedTypeface(textView: TextView, bold: Boolean) {
        val styleState = netSpeedRuntimeState?.styleState ?: return
        val state = textView.getTag(styleState.typefaceStateTag) as? NetSpeedTypefaceState
            ?: NetSpeedTypefaceState().also { textView.setTag(styleState.typefaceStateTag, it) }

        val current = textView.typeface
        if (state.target != null && current === state.target && textView.paint.isFakeBoldText == bold) return

        if (state.target != null && current !== state.target) {
            state.base = current
            state.target = null
        }

        if (state.base == null) state.base = current

        val base = state.base
        val targetStyle = resolveNetSpeedTypefaceStyle(base?.style ?: 0, bold)
        val target = Typeface.create(base, targetStyle)
        textView.typeface = target
        textView.paint.isFakeBoldText = bold
        state.target = target
    }

    /**
     * Builds an immutable [NetSpeedTextStyleSnapshot] from [prefs].
     *
     * This is the only place these preference keys are read for the per-second network speed
     * styling hot path. The snapshot is published atomically, so hot-path readers never see a
     * partially-constructed snapshot.
     */
    internal fun buildNetSpeedTextStyleSnapshot(prefs: PrefMap): NetSpeedTextStyleSnapshot {
        val state = netSpeedRuntimeState?.styleState ?: error("Net speed style state not installed")
        return buildNetSpeedTextStyleSnapshot(prefs, state.idGenerator)
    }

    private fun netSpeedStyle(prefs: PrefMap): Int =
        prefs.getStringAsInt("system_detailednetspeed_style", 1).takeIf { it in 2..3 } ?: 1

    private fun buildNetSpeedTextStyleSnapshot(prefs: PrefMap, idGenerator: AtomicLong): NetSpeedTextStyleSnapshot {
        return NetSpeedTextStyleSnapshot(
            id = idGenerator.incrementAndGet(),
            speedStyle = netSpeedStyle(prefs),
            bold = prefs.getBoolean("system_netspeed_boldfont"),
            fontSize = prefs.getInt("system_netspeed_fontsize", 13),
            fixedWidth = prefs.getInt("system_netspeed_fixedcontent_width", 10),
            leftMargin = prefs.getInt("system_netspeed_leftmargin", 0),
            rightMargin = prefs.getInt("system_netspeed_rightmargin", 0),
            verticalOffset = prefs.getInt("system_netspeed_verticaloffset", 8),
            align = prefs.getStringAsInt("system_detailednetspeed_align", 1),
            adjustment = prefs.getInt("system_netspeed_rowspacing", 100),
        )
    }

    /** Returns the current snapshot, building it from [MainModule.mPrefs] if it does not yet exist. */
    private fun currentOrBuildNetSpeedTextStyleSnapshot(): NetSpeedTextStyleSnapshot {
        val state = netSpeedRuntimeState?.styleState ?: error("Net speed style state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing

        val built = buildNetSpeedTextStyleSnapshot(MainModule.mPrefs, state.idGenerator)
        return state.currentSnapshot.compareAndExchange(null, built) ?: built
    }

    /**
     * Builds an immutable [DetailedNetSpeedFormatSnapshot] from [prefs].
     *
     * This is the only place these preference keys are read for the per-second detailed network
     * speed text hot path.  The [lowLevelBytes] value is pre-multiplied by 1024 to match the
     * threshold used in [updateText].
     */
    internal fun buildDetailedNetSpeedFormatSnapshot(prefs: PrefMap): DetailedNetSpeedFormatSnapshot {
        val state = netSpeedRuntimeState?.detailedState ?: error("Detailed net speed state not installed")
        return buildDetailedNetSpeedFormatSnapshot(prefs, state.idGenerator)
    }

    private fun buildDetailedNetSpeedFormatSnapshot(prefs: PrefMap, idGenerator: AtomicLong): DetailedNetSpeedFormatSnapshot {
        return DetailedNetSpeedFormatSnapshot(
            id = idGenerator.incrementAndGet(),
            hideLow = prefs.getBoolean("system_detailednetspeed_low"),
            lowLevelBytes = prefs.getInt("system_detailednetspeed_lowlevel", 1) * 1024,
            speedStyle = netSpeedStyle(prefs),
            icons = prefs.getStringAsInt("system_detailednetspeed_icon", 2),
            hideSecUnit = prefs.getBoolean("system_detailednetspeed_secunit"),
        )
    }

    /** Returns the current snapshot, building it from [MainModule.mPrefs] if it does not yet exist. */
    private fun currentOrBuildDetailedNetSpeedFormatSnapshot(): DetailedNetSpeedFormatSnapshot {
        val state = netSpeedRuntimeState?.detailedState ?: error("Detailed net speed state not installed")
        val existing = state.currentSnapshot.get()
        if (existing != null) return existing

        // The background sampler and UI formatter may both miss just as preferences change.
        return synchronized(state) {
            state.currentSnapshot.get() ?: buildDetailedNetSpeedFormatSnapshot(MainModule.mPrefs, state.idGenerator)
                .also { state.currentSnapshot.set(it) }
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
        return state.currentSnapshot.compareAndExchange(null, built) ?: built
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
        return state.currentSnapshot.compareAndExchange(null, built) ?: built
    }

    /**
     * Applies the network-speed text style to [speedView].
     *
     * The native baseline is captured once per view. A failed apply leaves the snapshot
     * incomplete so the next native update can retry. Steady text updates with the same
     * snapshot return before reading the children or calling setters.
     */
    internal fun applyNetSpeedTextStyle(speedView: LinearLayout, snapshot: NetSpeedTextStyleSnapshot) {
        if (speedView.tag as? String == "slot_text_icon") return

        val lastFullId = XposedHelpers.getAdditionalInstanceField(speedView, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID) as? Long
        if (lastFullId == snapshot.id) return

        val numberText = getNetSpeedNumberView(speedView) ?: return
        val unitText = getNetSpeedUnitView(speedView)
        val speedStyle = snapshot.speedStyle
        val bold = snapshot.bold

        // Guard: the original baseline cannot be captured before the framework has attached a real
        // LinearLayout.LayoutParams to the number view.  Creating a guessed LP here would poison
        // the per-view baseline and prevent correct custom->default reversibility.
        if (numberText.layoutParams == null) return

        val resources = speedView.resources
        val original = getNetSpeedOriginalStyleState(speedView, numberText, unitText)
        val fontSize = snapshot.fontSize
        val defaultSizePx = when {
            speedStyle == 2 -> resources.dp2px(8.5f)
            speedStyle == 3 || MainModule.mPrefs.getBoolean(StatusBarContentGeometry.DUAL_ROWS_PREF) -> resources.dp2px(10.5f)
            else -> Float.MAX_VALUE
        }
        val fixedWidth = snapshot.fixedWidth
        val singleOrDual = speedStyle == 2 || speedStyle == 3
        var layoutParamsReady = true

        try {
            // Parent (speedView)
            val translationY = if (snapshot.verticalOffset == 8) {
                original.parentTranslationY
            } else {
                resources.dp2px((snapshot.verticalOffset - 8) * 0.5f)
            }
            speedView.translationY = translationY

            val start = if (snapshot.leftMargin != 0) {
                resources.dp2px(snapshot.leftMargin * 0.5f).toInt()
            } else {
                original.parentPaddingStart
            }
            val end = if (snapshot.rightMargin != 0) {
                resources.dp2px(snapshot.rightMargin * 0.5f).toInt()
            } else {
                original.parentPaddingEnd
            }
            speedView.setPaddingRelative(start, original.parentPaddingTop, end, original.parentPaddingBottom)

            // Number TextView
            if (fontSize > 13) {
                numberText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize * 0.5f)
            } else {
                val size = if (singleOrDual) defaultSizePx else minOf(numberText.netSpeedSizePx(original.numberTextSizePx), defaultSizePx)
                numberText.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            }

            numberText.textAlignment = if (snapshot.align > 1) {
                when (snapshot.align) {
                    3 -> View.TEXT_ALIGNMENT_CENTER
                    4 -> View.TEXT_ALIGNMENT_TEXT_END
                    else -> View.TEXT_ALIGNMENT_TEXT_START
                }
            } else {
                original.numberTextAlignment
            }

            numberText.gravity = if (singleOrDual) {
                Gravity.CENTER_VERTICAL or Gravity.START
            } else {
                original.numberGravity
            }

            when (speedStyle) {
                2 -> {
                    numberText.setSingleLine(false)
                    numberText.maxLines = 2
                    numberText.setLineSpacing(0f, resolveNetSpeedLineSpacing(fontSize, snapshot.adjustment))
                }
                else -> {
                    numberText.setSingleLine(original.numberSingleLine)
                    numberText.maxLines = original.numberMaxLines
                    numberText.setLineSpacing(original.numberLineSpacingExtra, original.numberLineSpacingMultiplier)
                }
            }

            // Number LayoutParams
            val currentNumberLp = numberText.layoutParams
            val lpRequired = singleOrDual || fixedWidth > 10
            val canSetLp = currentNumberLp == null || currentNumberLp is LinearLayout.LayoutParams
            if (canSetLp) {
                val numberLp = LinearLayout.LayoutParams(
                    if (fixedWidth > 10) numberText.resources.dp2px(fixedWidth.toFloat()).toInt() else original.numberLpWidth,
                    if (singleOrDual) ViewGroup.LayoutParams.MATCH_PARENT else original.numberLpHeight
                )
                // Explicitly set width/height in case the stub LayoutParams constructor is a no-op
                // in unit tests; the real Android constructor also sets them, so this is harmless.
                numberLp.width = if (fixedWidth > 10) numberText.resources.dp2px(fixedWidth.toFloat()).toInt() else original.numberLpWidth
                numberLp.height = if (singleOrDual) ViewGroup.LayoutParams.MATCH_PARENT else original.numberLpHeight
                numberLp.weight = original.numberLpWeight
                numberLp.gravity = original.numberLpGravity
                numberLp.leftMargin = original.numberLpLeftMargin
                numberLp.rightMargin = original.numberLpRightMargin
                numberLp.topMargin = if (singleOrDual) 0 else original.numberLpTopMargin
                numberLp.bottomMargin = if (singleOrDual) 0 else original.numberLpBottomMargin
                numberLp.marginStart = original.numberLpMarginStart
                numberLp.marginEnd = original.numberLpMarginEnd
                numberText.layoutParams = numberLp
            } else if (lpRequired) {
                layoutParamsReady = false
            }

            // Unit TextView
            unitText?.let { unit ->
                if (speedStyle == 1) {
                    unit.visibility = original.unitVisibility
                    if (fontSize > 13) {
                        unit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize * 0.5f)
                    } else {
                        unit.setTextSize(TypedValue.COMPLEX_UNIT_PX, minOf(unit.netSpeedSizePx(original.unitTextSizePx), defaultSizePx))
                    }
                    unit.textAlignment = if (snapshot.align > 1) {
                        when (snapshot.align) {
                            3 -> View.TEXT_ALIGNMENT_CENTER
                            4 -> View.TEXT_ALIGNMENT_TEXT_END
                            else -> View.TEXT_ALIGNMENT_TEXT_START
                        }
                    } else {
                        original.unitTextAlignment
                    }
                } else {
                    unit.visibility = View.GONE
                }
            }

            ensureNetSpeedTypeface(numberText, bold)
            if (speedStyle == 1) {
                unitText?.let { ensureNetSpeedTypeface(it, bold) }
            }

            if (speedView.height > 0) {
                val netSpeedLines = if (speedStyle == 2) 2 else 1
                StatusBarTextFit.enableShrinkToFit(
                    numberText,
                    netSpeedLines,
                    numberText.lineSpacingMultiplier,
                )
                val clamped = StatusbarViewMaths.clampVerticalOffsetPx(
                    speedView.translationY,
                    speedView.height,
                    numberText.height,
                )
                if (clamped != speedView.translationY) {
                    speedView.translationY = clamped
                }
            }

            if (layoutParamsReady) {
                speedView.setTag(viewInitedTag, true)
                XposedHelpers.setAdditionalInstanceField(speedView, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID, snapshot.id)
            }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log("applyNetSpeedTextStyle", "Non-fatal error applying snapshot ${snapshot.id}: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /**
     * Handles `NetworkSpeedView.setNetworkSpeed` per tick. Always requests a full style apply;
     * [applyNetSpeedTextStyle] short-circuits when the same snapshot is already applied, so the
     * common per-second path performs zero full-style setters and never touches the text content.
     */
    private fun onNetworkSpeedValueSet(speedView: LinearLayout) {
        if (speedView.tag as? String == "slot_text_icon") return
        val snapshot = currentOrBuildNetSpeedTextStyleSnapshot()
        applyNetSpeedTextStyle(speedView, snapshot)
    }

    /**
     * Reconciles the typeface after the native font/density update or the clock style is applied.
     *
     * Records the new base typeface, restores the network-speed typeface and fake-bold state,
     * and invalidates the cached full-style snapshot id on the parent.  The original style
     * baseline is intentionally left in place: it was captured once for this NetworkSpeedView
     * and must survive for the lifetime of the view.  This ensures the next full apply re-applies
     * the custom NetworkSpeed style while still being able to restore the true stock baseline.
     */
    internal fun onNetworkSpeedTextAppearanceChanged(
        textView: TextView,
        parentLayout: LinearLayout? = textView.parent as? LinearLayout,
    ) {
        val styleState = netSpeedRuntimeState?.styleState ?: return
        val state = textView.getTag(styleState.typefaceStateTag) as? NetSpeedTypefaceState ?: return
        val parent = parentLayout ?: return

        state.base = textView.typeface
        state.target = null
        val snapshot = currentOrBuildNetSpeedTextStyleSnapshot()
        ensureNetSpeedTypeface(textView, snapshot.bold)

        XposedHelpers.removeAdditionalInstanceField(parent, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID)
    }

    /**
     * Handles `NetworkSpeedView.onFinishInflate`. Creates the typeface state tags and either
     * applies the full custom style directly or first applies a system clock-style text appearance
     * and reconciles the typeface. In the useClockStyle path the full
     * NetworkSpeed custom style is still applied afterwards, so the captured baseline is the
     * clock-styled appearance while the final visible state is the custom NetworkSpeed style.
     */
    internal fun onNetworkSpeedViewInflated(speedView: LinearLayout) {
        if (speedView.tag as? String == "slot_text_icon") return
        if (speedView.getTag(viewInitedTag) != null) return

        val styleState = netSpeedRuntimeState?.styleState ?: return
        val numberText = getNetSpeedNumberView(speedView) ?: return
        val unitText = getNetSpeedUnitView(speedView)

        numberText.getTag(styleState.typefaceStateTag) as? NetSpeedTypefaceState
            ?: NetSpeedTypefaceState().also { numberText.setTag(styleState.typefaceStateTag, it) }
        unitText?.let { view ->
            view.getTag(styleState.typefaceStateTag) as? NetSpeedTypefaceState
                ?: NetSpeedTypefaceState().also { view.setTag(styleState.typefaceStateTag, it) }
        }

        val snapshot = currentOrBuildNetSpeedTextStyleSnapshot()
        val styleId = netSpeedClockStyle(speedView)
        if (styleId != 0) {
            numberText.setTextAppearance(styleId)
            onNetworkSpeedTextAppearanceChanged(numberText, speedView)
            if (unitText != null) {
                unitText.setTextAppearance(styleId)
                onNetworkSpeedTextAppearanceChanged(unitText, speedView)
            }
        }

        applyNetSpeedTextStyle(speedView, snapshot)
    }

    private fun netSpeedClockStyle(speedView: LinearLayout): Int {
        if (!MainModule.mPrefs.getBoolean("system_netspeed_use_clock_style")) return 0
        return speedView.resources.getIdentifier("TextAppearance.StatusBar.Clock", "style", "com.android.systemui")
    }

    internal fun restoreNetSpeedClockAppearance(text: TextView, style: Int) {
        // The host has already applied onDarkChanged after both native appearances.
        val tint = text.textColors
        text.setTextAppearance(style)
        if (tint != null && text.textColors !== tint) text.setTextColor(tint)
    }

    internal fun onNetworkSpeedDensityChanged(speedView: LinearLayout) {
        val state = netSpeedRuntimeState?.styleState ?: return
        // The tagged children were prepared during inflation. Other NetworkSpeedView uses
        // (including the synthetic status icons) have no style state to restore.
        val number = speedView.getTag(state.numberViewTag) as? TextView ?: return
        val style = netSpeedClockStyle(speedView)
        fun refresh(text: TextView) {
            val face = text.getTag(state.typefaceStateTag) as? NetSpeedTypefaceState ?: return
            if (style != 0) restoreNetSpeedClockAppearance(text, style)
            // Only the appearance size changes here. Keep the original layout and visibility.
            face.refreshedSizePx = text.textSize
            onNetworkSpeedTextAppearanceChanged(text, speedView)
        }
        refresh(number)
        (speedView.getTag(state.unitViewTag) as? TextView)?.let { refresh(it) }
    }

    @JvmStatic
    fun NetSpeedStyleHook(lpparam: PackageReadyParam) {
        // Ensure the shared B1/B2 runtime-state holder and the B1 text-style substate exist. The
        // observer is bound to the module singleton and is registered only on first use.
        ensureNetSpeedRuntimeState().ensureStyleState()

        val viewClass = "com.android.systemui.statusbar.views.NetworkSpeedView"
        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "onDensityOrFontScaleChanged", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val networkLayout = callback.getThisObject() as LinearLayout
                onNetworkSpeedDensityChanged(networkLayout)
            }
        })

        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "setNetworkSpeed",
            String::class.java, String::class.java, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val networkLayout = callback.getThisObject() as? LinearLayout ?: return
                onNetworkSpeedValueSet(networkLayout)
            }
        })

        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "onFinishInflate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val networkLayout = callback.getThisObject() as? LinearLayout ?: return
                onNetworkSpeedViewInflated(networkLayout)
            }
        })
    }

    @JvmStatic
    fun NetSpeedIntervalHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        val controller = XposedHelpers.findClass(NETWORK_SPEED_CONTROLLER, lpparam.classLoader)
        val tick = NetSpeedTickAccess.resolve(controller) ?: return
        ModuleHelper.findAndHookMethod(
            tick.handlerType, "handleMessage", Message::class.java,
            createNetSpeedIntervalHook(tick) { currentOrBuildStatusBarLayoutSnapshot().netSpeedIntervalMs },
        )
    }

    internal fun createNetSpeedIntervalHook(tick: NetSpeedTickAccess, intervalMs: () -> Long) = object : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null || (callback.getArg(0) as Message).what != NETWORK_SPEED_TICK) return
            val delay = intervalMs()
            if (delay !in 1000L..10_000L || delay == NATIVE_NETWORK_SPEED_INTERVAL_MS) return
            val handler = callback.getThisObject() as Handler
            val owner = tick.controller(handler) ?: return
            if (!tick.isVisible(owner) || !handler.hasMessages(NETWORK_SPEED_TICK)) return

            // Only retime an existing successor. Visibility changes can cancel it.
            handler.removeMessages(NETWORK_SPEED_TICK)
            handler.sendEmptyMessageDelayed(NETWORK_SPEED_TICK, delay)
        }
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
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.StatusBarMobileView", lpparam.classLoader, "setDripEnd", Boolean::class.javaPrimitiveType!!, initHook)
    }

    @JvmStatic
    fun HorizMarginHook(lpparam: PackageReadyParam) {
        ensureStatusBarLayoutRuntimeState()
        val provider = XposedHelpers.findClass("com.android.systemui.statusbar.phone.StatusBarContentInsetsProvider", lpparam.classLoader)
        val dualRows = MainModule.mPrefs.getBoolean(StatusBarContentGeometry.DUAL_ROWS_PREF)
        val contextField = if (dualRows) XposedHelpers.findField(provider, "context") else null
        val horizHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val layout = currentOrBuildStatusBarLayoutSnapshot()
                val context = contextField?.get(callback.getThisObject()) as? Context
                val density = context?.resources?.displayMetrics?.density
                val leftMarginPx = density?.let { (layout.horizMarginLeft * it).toInt() }
                    ?: HookUtils.dp2px(layout.horizMarginLeft.toFloat()).toInt()
                val rightMarginPx = density?.let { (layout.horizMarginRight * it).toInt() }
                    ?: HookUtils.dp2px(layout.horizMarginRight.toFloat()).toInt()
                val cutout = context?.display?.cutout
                if (cutout == null) {
                    callback.returnAndSkip(Pair(leftMarginPx, rightMarginPx))
                    return
                }
                val bounds = cutout.boundingRectTop
                val screenWidth = context.resources.displayMetrics.widthPixels
                val cornerLeft = if (bounds.left == 0) bounds.right else 0
                val cornerRight = if (bounds.right == screenWidth) screenWidth - bounds.left else 0
                callback.returnAndSkip(Pair(
                    maxOf(leftMarginPx, cutout.safeInsetLeft, cornerLeft),
                    maxOf(rightMarginPx, cutout.safeInsetRight, cornerRight),
                ))
            }
        }
        ModuleHelper.findAndHookMethod(provider, "getStatusBarContentInsetsForCurrentRotation", horizHook)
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
        val mobileView = XposedHelpers.findClass("com.android.systemui.statusbar.StatusBarMobileView", lpparam.classLoader)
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
                        mMobileLeftContainer.visibility = if (mMobileType.visibility == View.GONE && mLeftInOut.visibility == View.GONE) View.GONE else View.VISIBLE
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
