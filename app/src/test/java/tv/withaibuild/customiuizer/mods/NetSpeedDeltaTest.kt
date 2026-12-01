package tv.withaibuild.customiuizer.mods

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.withaibuild.customiuizer.mods.netspeed.trafficSpeedSample

/**
 * Covers the traffic-sample -> speed conversion used by the detailed network speed
 * feature's background sampler.
 *
 * The regression these tests lock down: a sample that could not be accounted for
 * (`TrafficStats.UNSUPPORTED`, i.e. a negative value) must never be stored as the
 * baseline for the next sample. If it were, the following successful sample would
 * subtract a negative total and publish the whole cumulative byte counter as a
 * single interval of traffic, showing an absurd spike in the status bar.
 */
class NetSpeedDeltaTest {

    private val interfaces = listOf("wlan0")
    private val oneSecond = 1_000_000_000L

    @Test
    fun firstBytesAfterAnIdleCounterAreMeasuredInBothDirections() {
        val idle = trafficSpeedSample(0, 0, 0, interfaces, null)
        val upload = trafficSpeedSample(120, 0, oneSecond, interfaces, idle)
        val download = trafficSpeedSample(120, 300, 2 * oneSecond, interfaces, upload)
        assertEquals(120L, upload.txSpeed)
        assertEquals(0L, upload.rxSpeed)
        assertEquals(0L, download.txSpeed)
        assertEquals(300L, download.rxSpeed)
    }

    // 1. 首个样本（基线为 0）报告 0，并记录新基线
    @Test
    fun firstSample_reportsZeroAndStoresBaseline() {
        val delta = trafficSpeedSample(
            5_000L, 9_000L, oneSecond, interfaces,
            null,
        )

        assertEquals(0L, delta.txSpeed)
        assertEquals(0L, delta.rxSpeed)
        assertEquals(5_000L, delta.txTotal)
        assertEquals(9_000L, delta.rxTotal)
    }

    // 2. 常规增量按经过时间换算为每秒速度
    @Test
    fun steadySample_computesPerSecondSpeed() {
        val delta = trafficSpeedSample(
            3_000L, 11_000L, 2 * oneSecond, interfaces,
            trafficSpeedSample(1_000L, 1_000L, 0L, interfaces, null),
        )

        assertEquals(1_000L, delta.txSpeed)
        assertEquals(5_000L, delta.rxSpeed)
        assertEquals(3_000L, delta.txTotal)
        assertEquals(11_000L, delta.rxTotal)
    }

    // 3. 计数器回绕/重置产生负增量时报告 0，但仍记录新基线
    @Test
    fun counterReset_reportsZeroButRebaselines() {
        val delta = trafficSpeedSample(
            10L, 10L, oneSecond, interfaces,
            trafficSpeedSample(9_999L, 9_999L, 0L, interfaces, null),
        )

        assertEquals(0L, delta.txSpeed)
        assertEquals(0L, delta.rxSpeed)
        assertEquals(10L, delta.txTotal)
        assertEquals(10L, delta.rxTotal)
    }

    // 4. 不可用样本（负值）报告 0 且不得写入负基线
    @Test
    fun unavailableSample_doesNotStoreNegativeBaseline() {
        val delta = trafficSpeedSample(
            -1L, -1L, oneSecond, interfaces,
            trafficSpeedSample(500_000L, 500_000L, 0L, interfaces, null),
        )

        assertEquals(0L, delta.txSpeed)
        assertEquals(0L, delta.rxSpeed)
        assertEquals(0L, delta.txTotal)
        assertEquals(0L, delta.rxTotal)
    }

    // 5. 单侧不可用同样触发重新基线，避免另一侧被污染
    @Test
    fun partiallyUnavailableSample_rebaselinesBothDirections() {
        val delta = trafficSpeedSample(
            700_000L, -1L, oneSecond, interfaces,
            trafficSpeedSample(500_000L, 500_000L, 0L, interfaces, null),
        )

        assertEquals(0L, delta.txSpeed)
        assertEquals(0L, delta.rxSpeed)
        assertEquals(0L, delta.txTotal)
        assertEquals(0L, delta.rxTotal)
    }

    // 6. 回归核心：不可用样本之后的正常样本不得被当成一整秒的累计流量
    @Test
    fun sampleAfterUnavailableSample_doesNotReportCumulativeSpike() {
        val unavailable = trafficSpeedSample(
            -1L, -1L, oneSecond, interfaces,
            trafficSpeedSample(4_000_000_000L, 4_000_000_000L, 0L, interfaces, null),
        )

        val next = trafficSpeedSample(
            4_000_001_000L, 4_000_002_000L, 2 * oneSecond, interfaces,
            unavailable,
        )

        // With a -1 baseline this would have been ~4 GB/s instead of a re-baseline.
        assertEquals(0L, next.txSpeed)
        assertEquals(0L, next.rxSpeed)
        assertEquals(4_000_001_000L, next.txTotal)
        assertEquals(4_000_002_000L, next.rxTotal)
    }

    // 7. 重新基线后的下一次样本恢复正常速度计算
    @Test
    fun sampleAfterRebaseline_resumesNormalSpeed() {
        val delta = trafficSpeedSample(
            4_000_003_000L, 4_000_005_000L, oneSecond, interfaces,
            trafficSpeedSample(4_000_001_000L, 4_000_002_000L, 0L, interfaces, null),
        )

        assertEquals(2_000L, delta.txSpeed)
        assertEquals(3_000L, delta.rxSpeed)
    }

    @Test
    fun delayedTickUsesActualElapsedTime() {
        val baseline = trafficSpeedSample(1_000, 1_000, 0, interfaces, null)
        val sample = trafficSpeedSample(16_000, 31_000, 15 * oneSecond, interfaces, baseline)
        assertEquals(1_000L, sample.txSpeed)
        assertEquals(2_000L, sample.rxSpeed)
    }

    @Test
    fun switchingCounterSourceRebaselinesInBothDirections() {
        val initial = trafficSpeedSample(100, 200, 0, interfaces, null)
        val device = trafficSpeedSample(200_000, 300_000, oneSecond, emptyList(), initial)
        val steady = trafficSpeedSample(201_000, 302_000, 2 * oneSecond, emptyList(), device)
        val back = trafficSpeedSample(400_000, 500_000, 3 * oneSecond, interfaces, steady)
        for (changed in listOf(device, back)) {
            assertEquals(0L, changed.txSpeed)
            assertEquals(0L, changed.rxSpeed)
        }
        assertEquals(1_000L, steady.txSpeed)
        assertEquals(2_000L, steady.rxSpeed)
    }

    @Test
    fun changedInterfaceMembershipRebaselinesButReorderingKeepsTheRate() {
        val scratch = mutableListOf("wifi", "cell")
        val baseline = trafficSpeedSample(1_000, 2_000, 0, scratch, null)
        scratch.reverse()
        val reordered = trafficSpeedSample(1_500, 3_000, oneSecond, scratch, baseline)
        assertEquals(500L, reordered.txSpeed)
        assertEquals(1_000L, reordered.rxSpeed)

        scratch[0] = "new-cell"
        val replaced = trafficSpeedSample(80_000, 90_000, 2 * oneSecond, scratch, reordered)
        assertEquals(0L, replaced.txSpeed)
        assertEquals(0L, replaced.rxSpeed)
        assertEquals(listOf("wifi", "cell"), baseline.interfaces)
    }
}
