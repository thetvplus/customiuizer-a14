package tv.withaibuild.customiuizer.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.feature.NoLightUpOnChargeFeature
import tv.withaibuild.customiuizer.mods.utils.feature.NoLightUpOnChargeSystemUiFeature
import tv.withaibuild.customiuizer.utils.PrefMap

class NoLightUpOnChargeContractTest {
    private var saved = emptyMap<String, Any>()
    @Before fun setUp() { saved = MainModule.mPrefs.getAll(); MainModule.mPrefs.clear(); SystemDisplayHooks.refreshDisplaySnapshot() }
    @After fun tearDown() { MainModule.mPrefs.replaceSnapshot(saved); SystemDisplayHooks.refreshDisplaySnapshot() }

    private fun displayPref(key: String, value: Any) {
        MainModule.mPrefs.put(key, value)
        SystemDisplayHooks.refreshDisplaySnapshot()
    }

    @Test fun installedHooksFollowTheSameLiveOptionsAndPreserveUnrelatedWakeEvents() {
        val show = SystemUI.chargeAnimationHook()
        val wake = SystemDisplayHooks.chargeWakeHook()
        val animation = ChargeChain()
        val plug = ChargeChain(detail = "android.server.power:PLUGGED:true")
        val rapid = ChargeChain(reason = 0, detail = "com.android.systemui:RAPID_CHARGE")
        val key = "system_nolightuponcharges"
        displayPref(key, "2")
        assertEquals(null, show.intercept(animation))
        assertEquals(null, wake.intercept(plug))
        assertEquals(null, wake.intercept(rapid))
        assertEquals(0, animation.calls + plug.calls + rapid.calls)
        for (other in listOf(
            ChargeChain(1, plug.detail), ChargeChain(3, null), ChargeChain(3, "android.server.power:DREAM"),
            ChargeChain(3, "android.server.power:PLUGGED_OTHER"), ChargeChain(3, rapid.detail), ChargeChain(0, plug.detail)
        )) {
            wake.intercept(other)
            assertEquals(1, other.calls)
        }
        displayPref(key, "3")
        show.intercept(animation)
        assertEquals(0, animation.calls)
        wake.intercept(plug)
        assertEquals(1, plug.calls)
        for (option in listOf("1", "99")) {
            displayPref(key, option)
            show.intercept(animation)
            wake.intercept(plug)
        }
        assertEquals(2, animation.calls)
        assertEquals(3, plug.calls)
        for (hook in listOf(show, wake, SystemDisplayHooks.chargeDurationHook())) {
            val error = IllegalStateException("native charge")
            val failed = ChargeChain(error = error)
            assertSame(error, org.junit.Assert.assertThrows(IllegalStateException::class.java) { hook.intercept(failed) })
            assertEquals(1, failed.calls)
        }
    }

    @Test fun chargeTimeoutReturnsToTheCurrentNativeDurationOnDefault() {
        val hook = SystemDisplayHooks.chargeDurationHook()
        displayPref("system_chargeanimtime", 6)
        assertEquals(6000, hook.intercept(ChargeChain(result = 20_000)))
        assertEquals(-1, hook.intercept(ChargeChain(result = -1)))
        displayPref("system_chargeanimtime", 20)
        for (ms in listOf(5000, 10_000, 20_000)) {
            val chain = ChargeChain(result = ms)
            assertEquals(ms, hook.intercept(chain))
            assertEquals(1, chain.calls)
        }
    }

    private class ChargeChain(
        val reason: Int = 3,
        val detail: String? = null,
        val result: Any? = null,
        val error: Throwable? = null,
    ) : io.github.libxposed.api.XposedInterface.Chain {
        var calls = 0
        override fun getExecutable(): java.lang.reflect.Executable = error("unused")
        override fun getThisObject(): Any = error("unused")
        override fun getArgs(): List<Any?> = error("must not allocate arguments")
        override fun getArg(index: Int): Any? = when (index) {
            2 -> reason
            3 -> detail
            else -> error("unrelated argument")
        }
        override fun proceed(): Any? { calls++; error?.let { throw it }; return result }
        override fun proceed(args: Array<Any?>): Any? = error("unused")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }

    @Test
    fun installGatesFollowA14ProductOptions() {
        assertFalse(NoLightUpOnChargeFeature.evaluateEnabled(prefs(1)))
        assertFalse(NoLightUpOnChargeSystemUiFeature.evaluateEnabled(prefs(1)))

        assertTrue(NoLightUpOnChargeFeature.evaluateEnabled(prefs(2)))
        assertTrue(NoLightUpOnChargeSystemUiFeature.evaluateEnabled(prefs(2)))

        assertFalse(NoLightUpOnChargeFeature.evaluateEnabled(prefs(3)))
        assertTrue(NoLightUpOnChargeSystemUiFeature.evaluateEnabled(prefs(3)))
        assertFalse(NoLightUpOnChargeSystemUiFeature.evaluateEnabled(prefs(99)))
    }

    @Test
    fun onlyOptionTwoSuppressesKnownPowerAndSystemUiChargingWakes() {
        val wake = SystemDisplayHooks.chargeWakeHook()
        val reasons = listOf(
            3 to "android.server.power:POWER",
            3 to "android.server.power:PLUGGED:USB",
            3 to "android.server.power:PLUGGED:true",
            3 to "android.server.power:PLUGGED:false",
            0 to "com.android.systemui:RAPID_CHARGE",
            0 to "com.android.systemui:WIRELESS_CHARGE",
            0 to "com.android.systemui:WIRELESS_RAPID_CHARGE",
        )
        for (option in intArrayOf(2, 3, 1)) {
            displayPref("system_nolightuponcharges", option)
            for ((reason, detail) in reasons) {
                val event = ChargeChain(reason, detail)
                wake.intercept(event)
                assertEquals("option $option, $detail", if (option == 2) 0 else 1, event.calls)
            }
        }
    }

    private fun prefs(option: Int): PrefMap =
        PrefMap().apply { put("system_nolightuponcharges", option) }
}
