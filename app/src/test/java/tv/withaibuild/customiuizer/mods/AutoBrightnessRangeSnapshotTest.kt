package tv.withaibuild.customiuizer.mods

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.utils.HookUtils

/**
 * Behavioral tests for the auto-brightness range snapshot.
 */
class AutoBrightnessRangeSnapshotTest {

    private val limitMinKey = "system_autobrightness_limitmin"
    private val limitMaxKey = "system_autobrightness_limitmax"
    private val minKey = "system_autobrightness_min"
    private val maxKey = "system_autobrightness_max"

    private var savedPrefs: Map<String, Any> = emptyMap()

    @Before
    fun setUp() {
        savedPrefs = MainModule.mPrefs.getAll()

        MainModule.mPrefs.clear()
        MainModule.mPrefs.put("system_autobrightness", true)
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()
    }

    @After
    fun tearDown() {
        MainModule.mPrefs.replaceSnapshot(savedPrefs)
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()
    }

    @Test
    fun masterOffReleasesLimitsAndKeepsTheirValuesForNextEnable() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)
        MainModule.mPrefs.put("system_autobrightness", false)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged("system_autobrightness")
        assertEquals(0f, SystemDisplayHooks.brightnessRange.constrain(0f), 0f)
        assertEquals(1f, SystemDisplayHooks.brightnessRange.constrain(1f), 0f)
        MainModule.mPrefs.put("system_autobrightness", true)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged(null)
        assertEquals(computeExpected(25), SystemDisplayHooks.brightnessRange.constrain(0f), 0.0001f)
    }

    @Test
    fun uninitializedReturnsOriginalValue() {
        assertEquals(0.5f, SystemDisplayHooks.brightnessRange.constrain(0.5f), 0.0001f)
    }

    @Test
    fun negativeValueReturnsOriginalEvenWhenInitialized() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        assertEquals(-0.5f, SystemDisplayHooks.brightnessRange.constrain(-0.5f), 0.0001f)
    }

    @Test
    fun initializedClampsBelowMin() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        val expectedMin = computeExpected(25)
        assertEquals(expectedMin, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
    }

    @Test
    fun initializedClampsAboveMax() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        val expectedMax = computeExpected(75)
        assertEquals(expectedMax, SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun valueInsideRangeIsNotClamped() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        val expectedMin = computeExpected(25)
        val expectedMax = computeExpected(75)
        val inside = (expectedMin + expectedMax) / 2f

        assertEquals(inside, SystemDisplayHooks.brightnessRange.constrain(inside), 0.0001f)
    }

    @Test
    fun onlyLimitMinApplies() {
        setRangePrefs(limitMin = true, limitMax = false, minPct = 25, maxPct = 75)

        val expectedMin = computeExpected(25)
        assertEquals(expectedMin, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
        assertEquals(1.0f, SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun onlyLimitMaxApplies() {
        setRangePrefs(limitMin = false, limitMax = true, minPct = 25, maxPct = 75)

        val expectedMax = computeExpected(75)
        assertEquals(0.0f, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
        assertEquals(expectedMax, SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun preferenceChangeRefreshesSnapshot() {
        setRangePrefs(limitMin = true, limitMax = false, minPct = 25, maxPct = 75)

        val min25 = computeExpected(25)
        assertEquals(min25, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)

        MainModule.mPrefs.put(minKey, 50)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged(minKey)

        val min50 = computeExpected(50)
        assertTrue("refreshed min must be larger", min50 > min25)
        assertEquals(min50, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
    }

    @Test
    fun unrelatedPreferenceKeyDoesNotRefreshSnapshot() {
        setRangePrefs(limitMin = true, limitMax = false, minPct = 25, maxPct = 75)

        MainModule.mPrefs.put(minKey, 50)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged("system_some_other_key")

        val min25 = computeExpected(25)
        assertEquals(min25, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
    }

    @Test
    fun nullKeyRefreshesSnapshot() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        MainModule.mPrefs.put(minKey, 40)
        MainModule.mPrefs.put(maxKey, 80)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged(null)

        assertEquals(computeExpected(40), SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
        assertEquals(computeExpected(80), SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun rawMinBelowZeroIsCoercedToZero() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = -10, maxPct = 75)

        assertEquals(0.0f, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
    }

    @Test
    fun rawMaxAbove100IsCoercedTo100() {
        setRangePrefs(limitMin = false, limitMax = true, minPct = 25, maxPct = 150)

        assertEquals(1.0f, SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun equalMinMaxIsFailClosed() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 50, maxPct = 50)

        assertEquals(0.3f, SystemDisplayHooks.brightnessRange.constrain(0.3f), 0.0001f)
    }

    @Test
    fun minGreaterThanMaxIsFailClosed() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 80, maxPct = 20)

        assertEquals(0.3f, SystemDisplayHooks.brightnessRange.constrain(0.3f), 0.0001f)
    }

    @Test
    fun validMinOnlyStillClamps() {
        setRangePrefs(limitMin = true, limitMax = false, minPct = 30, maxPct = 75)

        assertEquals(computeExpected(30), SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
        assertEquals(1.0f, SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun validMaxOnlyStillClamps() {
        setRangePrefs(limitMin = false, limitMax = true, minPct = 25, maxPct = 60)

        assertEquals(0.0f, SystemDisplayHooks.brightnessRange.constrain(0.0f), 0.0001f)
        assertEquals(computeExpected(60), SystemDisplayHooks.brightnessRange.constrain(1.0f), 0.0001f)
    }

    @Test
    fun invalidDualRangeReturnsOriginal() {
        MainModule.mPrefs.put(limitMinKey, true)
        MainModule.mPrefs.put(limitMaxKey, true)
        MainModule.mPrefs.put(minKey, 80)
        MainModule.mPrefs.put(maxKey, 20)
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()

        assertEquals(0.3f, SystemDisplayHooks.brightnessRange.constrain(0.3f), 0.0001f)
    }

    @Test
    fun unavailableCalibrationReturnsOriginal() {
        setRangePrefs(limitMin = true, limitMax = true, minPct = 25, maxPct = 75)

        val active = SystemDisplayHooks.brightnessRange
        assertEquals(0f, active.constrain(0f, 0f, 0f), 0f)
        assertEquals(1f, active.constrain(1f, Float.NaN, 1f), 0f)
        assertEquals(0.1f + 0.8f * computeExpected(25), active.constrain(0f, 0.1f, 0.9f), 0.0001f)
    }

    private fun setRangePrefs(limitMin: Boolean, limitMax: Boolean, minPct: Int, maxPct: Int) {
        MainModule.mPrefs.put(limitMinKey, limitMin)
        MainModule.mPrefs.put(limitMaxKey, limitMax)
        MainModule.mPrefs.put(minKey, minPct)
        MainModule.mPrefs.put(maxKey, maxPct)
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()
    }

    private fun computeExpected(percent: Int): Float {
        return HookUtils.convertGammaToLinearFloat(percent / 100f * 4095, 4095, 0f, 1f)
    }
}
