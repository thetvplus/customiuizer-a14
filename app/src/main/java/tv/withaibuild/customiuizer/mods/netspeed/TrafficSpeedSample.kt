package tv.withaibuild.customiuizer.mods.netspeed

import android.net.TrafficStats
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.net.NetworkInterface

internal class TrafficSpeedSample(
    val txTotal: Long,
    val rxTotal: Long,
    val timeNanos: Long,
    val interfaces: List<String>,
    val txSpeed: Long,
    val rxSpeed: Long,
    val countersAvailable: Boolean = true,
)

private const val NANOS_PER_SECOND = 1_000_000_000.0

internal fun trafficSpeedSample(
    txBytes: Long,
    rxBytes: Long,
    timeNanos: Long,
    interfaces: List<String>,
    previous: TrafficSpeedSample?,
): TrafficSpeedSample {
    // NetworkInterface enumeration order is unspecified. Copy names only when the counter set changes.
    val matchingCounters = previous?.interfaces?.takeIf {
        it.size == interfaces.size && (it == interfaces || it.containsAll(interfaces))
    }
    val counters = matchingCounters ?: interfaces.toList()
    if (txBytes < 0 || rxBytes < 0) return TrafficSpeedSample(0, 0, timeNanos, counters, 0, 0, countersAvailable = false)
    val elapsed = if (previous == null) 0L else timeNanos - previous.timeNanos
    if (previous == null || !previous.countersAvailable || matchingCounters == null || elapsed <= 0) {
        return TrafficSpeedSample(txBytes, rxBytes, timeNanos, counters, 0, 0)
    }
    val seconds = elapsed / NANOS_PER_SECOND
    return TrafficSpeedSample(
        txBytes, rxBytes, timeNanos, counters,
        bytesPerSecond(txBytes, previous.txTotal, seconds),
        bytesPerSecond(rxBytes, previous.rxTotal, seconds),
    )
}

private fun bytesPerSecond(total: Long, previous: Long, seconds: Double): Long =
    if (total <= previous) 0L else Math.round((total - previous) / seconds)

internal class TrafficSpeedSampler {
    // Only the controller's native background handler mutates the scratch list.
    private val interfaces = ArrayList<String>()
    @Volatile var latest: TrafficSpeedSample? = null
        private set

    fun reset() {
        latest = null
        interfaces.clear()
    }

    fun sample(resetBaseline: Boolean) {
        val time = System.nanoTime()
        var tx = 0L
        var rx = 0L
        interfaces.clear()

        try {
            val list = NetworkInterface.getNetworkInterfaces()
            while (list != null && list.hasMoreElements()) {
                val iface = list.nextElement()
                if (iface.isUp && !iface.isVirtual && !iface.isLoopback && !iface.isPointToPoint && iface.name.isNotEmpty()) {
                    val ifaceTx = TrafficStats.getTxBytes(iface.name)
                    val ifaceRx = TrafficStats.getRxBytes(iface.name)
                    // TrafficStats returns UNSUPPORTED (-1) for interfaces it cannot account
                    // for. Accumulating that would silently corrupt the running total.
                    if (ifaceTx < 0 || ifaceRx < 0) continue
                    tx += ifaceTx
                    rx += ifaceRx
                    interfaces.add(iface.name)
                }
            }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log(t)
            interfaces.clear()
        }

        if (interfaces.isEmpty()) {
            // No interface could be accounted for individually; fall back to the
            // device-wide counters. Their baseline is separate from the interface sum.
            tx = TrafficStats.getTotalTxBytes()
            rx = TrafficStats.getTotalRxBytes()
        }

        latest = trafficSpeedSample(tx, rx, time, interfaces, if (resetBaseline) null else latest)
    }
}
