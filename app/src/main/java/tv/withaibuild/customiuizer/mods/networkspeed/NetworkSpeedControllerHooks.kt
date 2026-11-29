package tv.withaibuild.customiuizer.mods.networkspeed

import android.content.Context
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Handler
import android.os.Message
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Field
import java.net.NetworkInterface
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

internal fun formatNetSpeedValue(value: Float): String {
    if (value >= 100.0f) return Math.round(value).toString()

    val tenths = Math.round(value * 10.0f)
    return "${tenths / 10}.${tenths % 10}"
}

internal object NetworkSpeedControllerHooks {
    private const val NETWORK_SPEED_CONTROLLER = "com.android.systemui.statusbar.policy.NetworkSpeedController"
    private const val NETWORK_SPEED_TICK = 200001
    private const val NATIVE_NETWORK_SPEED_INTERVAL_MS = 4000L
    private const val NATIVE_INTERVAL_NANOS = NATIVE_NETWORK_SPEED_INTERVAL_MS * 1_000_000L
    private const val MAX_SAMPLE_GAP_NANOS = 3 * NATIVE_INTERVAL_NANOS
    private const val DETAILED_SPEED_SAMPLE = "customiuizer_detailed_speed_sample"

    internal class NetSpeedTickAccess private constructor(
        private val backgroundHandler: Field,
        private val handlerOwner: Field,
    ) {
        val handlerType: Class<*> get() = backgroundHandler.type

        fun controller(handler: Any): Any? {
            val owner = handlerOwner.get(handler) ?: return null
            return owner.takeIf { backgroundHandler.get(it) === handler }
        }

        companion object {
            fun resolve(controller: Class<*>): NetSpeedTickAccess? {
                val handler = XposedHelpers.findFieldIfExists(controller, "mBgHandler") ?: return null
                val owner = XposedHelpers.findFieldIfExists(handler.type, "this\$0") ?: return null
                return NetSpeedTickAccess(handler, owner)
            }
        }
    }

    private class DetailedSpeedSample {
        // The native background Handler writes the sample; the display path reads one pair.
        var measureTime = 0L
        @Volatile var delta: NetSpeedDelta? = null
    }

    private fun sampleTrafficDelta(previous: NetSpeedDelta?, elapsedNanos: Long): NetSpeedDelta {
        var tx = 0L
        var rx = 0L
        var sampled = false

        try {
            val list = NetworkInterface.getNetworkInterfaces()
            while (list != null && list.hasMoreElements()) {
                val iface = list.nextElement()
                if (iface.isUp && !iface.isVirtual && !iface.isLoopback && !iface.isPointToPoint && "" != iface.name) {
                    val ifaceTx = TrafficStats.getTxBytes(iface.name)
                    val ifaceRx = TrafficStats.getRxBytes(iface.name)
                    // TrafficStats returns UNSUPPORTED (-1) for interfaces it cannot account
                    // for. Accumulating that would silently corrupt the running total.
                    if (ifaceTx < 0 || ifaceRx < 0) continue
                    tx += ifaceTx
                    rx += ifaceRx
                    sampled = true
                }
            }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log(t)
            sampled = false
        }

        if (!sampled) {
            // No interface could be accounted for individually; fall back to the
            // process-wide counters rather than publishing a synthetic total.
            tx = TrafficStats.getTotalTxBytes()
            rx = TrafficStats.getTotalRxBytes()
        }

        return computeNetSpeedDelta(tx, rx, previous?.txTotal ?: 0L, previous?.rxTotal ?: 0L, elapsedNanos)
    }

    /** Result of turning one traffic sample into a speed plus the next baseline. */
    internal data class NetSpeedDelta(
        val txSpeed: Long,
        val rxSpeed: Long,
        val txTotal: Long,
        val rxTotal: Long,
    )

    /**
     * Converts a cumulative traffic sample into per-second speeds and the baseline for the
     * next sample.
     *
     * An unavailable sample (`TrafficStats.UNSUPPORTED`) must never be stored as a baseline:
     * the following successful sample would subtract a negative total and report the entire
     * cumulative byte counter as a single interval of traffic. Such a sample re-baselines
     * instead, which the existing zero-baseline rule already reports as 0.
     */
    internal fun computeNetSpeedDelta(
        newTxBytes: Long,
        newRxBytes: Long,
        prevTxTotal: Long,
        prevRxTotal: Long,
        elapsedNanos: Long,
    ): NetSpeedDelta {
        if (newTxBytes < 0 || newRxBytes < 0) return NetSpeedDelta(0L, 0L, 0L, 0L)

        var txDelta = newTxBytes - prevTxTotal
        var rxDelta = newRxBytes - prevRxTotal
        if (txDelta < 0 || prevTxTotal == 0L) txDelta = 0
        if (rxDelta < 0 || prevRxTotal == 0L) rxDelta = 0

        val elapsedSeconds = elapsedNanos / 1_000_000_000.0
        return NetSpeedDelta(
            txSpeed = Math.round(txDelta / elapsedSeconds),
            rxSpeed = Math.round(rxDelta / elapsedSeconds),
            txTotal = newTxBytes,
            rxTotal = newRxBytes,
        )
    }

    /**
     * Formats [bytes] as a human-readable network speed string.
     *
     * Pure function: it reads only [bytes], the format [snapshot] and the module [modRes]. It does
     * not access preferences, context, views or reflection. The original implementation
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
        if (snapshot.speedStyle == NetworkSpeedMode.UPLOAD_AND_DOWNLOAD) {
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
        val text = if (snapshot.speedStyle == NetworkSpeedMode.UPLOAD_AND_DOWNLOAD) {
            val tx = if (snapshot.hideLow && txSpeed < snapshot.lowLevelBytes) "" else humanReadableByteCount(txSpeed, snapshot, modRes) + txarrow
            "$tx\n$rx"
        } else {
            rx
        }
        return arrayOf<String?>(text, "")
    }

    fun installDetailed(lpparam: PackageReadyParam) {
        NetworkSpeedPreferences.installDetailed()

        val controller = XposedHelpers.findClassIfExists(NETWORK_SPEED_CONTROLLER, lpparam.classLoader) ?: return
        val tick = NetSpeedTickAccess.resolve(controller) ?: return
        val context = XposedHelpers.findField(controller, "mContext")
        val nativeState = XposedHelpers.findField(controller, "mNetworkSpeedState")
        val visible = XposedHelpers.findField(nativeState.type, "visible")
        val lastNativeTime = XposedHelpers.findField(controller, "mLastTime")
        val emptyText = XposedHelpers.findField(controller, "EMPTY")

        val sampleHook = ModuleHelper.findAndHookMethod(tick.handlerType, "handleMessage", Message::class.java, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                if ((callback.getArg(0) as Message).what != NETWORK_SPEED_TICK) return
                val handler = callback.getThisObject() ?: return
                val owner = tick.controller(handler) ?: return
                if (!visible.getBoolean(nativeState.get(owner))) {
                    // Minimalism mode can leave the stock tick running while the icon is hidden.
                    detailedSpeedSample(owner)?.delta = null
                    return
                }
                val hostContext = context.get(owner) as Context
                sampleDetailedNetSpeed(owner, hostContext, lastNativeTime.getLong(owner) == 0L)
            }
        }) ?: return

        val formatHook = ModuleHelper.findAndHookMethod(
            controller, "updateText", Array<String>::class.java,
            createDetailedNetSpeedTextHook(emptyText, nativeState, visible) { owner ->
                val hostContext = context.get(owner) as Context
                val sample = detailedSpeedSample(owner)?.delta
                formatDetailedNetSpeedText(
                    sample?.txSpeed ?: 0L, sample?.rxSpeed ?: 0L,
                    NetworkSpeedPreferences.formatSnapshot(), ModuleHelper.getModuleRes(hostContext),
                )
            },
        )
        if (formatHook == null) ModuleHelper.guarded { sampleHook.unhook() }
    }

    internal fun createDetailedNetSpeedTextHook(
        emptyText: Field,
        nativeState: Field,
        visible: Field,
        format: (Any) -> Array<String?>,
    ) = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) {
            val owner = callback.getThisObject() ?: return
            // updateVisibility passes its own EMPTY array when clearing the hidden icon.
            if (callback.getArg(0) === emptyText.get(owner) || !visible.getBoolean(nativeState.get(owner))) return
            callback.getArgs()[0] = format(owner)
        }
    }

    private fun detailedSpeedSample(owner: Any): DetailedSpeedSample? =
        XposedHelpers.getAdditionalInstanceField(owner, DETAILED_SPEED_SAMPLE) as? DetailedSpeedSample

    private fun sampleDetailedNetSpeed(owner: Any, context: Context, nativeBaselineReset: Boolean) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
        val existing = detailedSpeedSample(owner)
        if (capabilities == null ||
            (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
        ) {
            existing?.delta = null
            return
        }

        val state = existing ?: DetailedSpeedSample().also {
            XposedHelpers.setAdditionalInstanceField(owner, DETAILED_SPEED_SAMPLE, it)
        }
        val time = java.lang.System.nanoTime()
        val elapsed = time - state.measureTime
        val previous = if (nativeBaselineReset) null else state.delta
        val duration = if (elapsed in 1..MAX_SAMPLE_GAP_NANOS) elapsed else NATIVE_INTERVAL_NANOS
        state.delta = sampleTrafficDelta(previous, duration)
        state.measureTime = time
    }

    fun installInterval(lpparam: PackageReadyParam, intervalMs: () -> Long) {
        val controller = XposedHelpers.findClass(NETWORK_SPEED_CONTROLLER, lpparam.classLoader)
        val tick = NetSpeedTickAccess.resolve(controller) ?: return
        ModuleHelper.findAndHookMethod(
            tick.handlerType, "handleMessage", Message::class.java,
            createNetSpeedIntervalHook(tick, intervalMs),
        )
    }

    internal fun createNetSpeedIntervalHook(tick: NetSpeedTickAccess, intervalMs: () -> Long) = object : MethodHook() {
        override fun after(callback: AfterHookCallback) {
            if (callback.getThrowable() != null || (callback.getArg(0) as Message).what != NETWORK_SPEED_TICK) return
            val delay = intervalMs()
            if (delay <= 0L || delay == NATIVE_NETWORK_SPEED_INTERVAL_MS) return
            val handler = callback.getThisObject() as Handler
            if (tick.controller(handler) == null) return

            // The native tick has already queued its successor.
            handler.removeMessages(NETWORK_SPEED_TICK)
            handler.sendEmptyMessageDelayed(NETWORK_SPEED_TICK, delay)
        }
    }
}
