package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assert.assertSame
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import java.lang.reflect.Executable

class AutoBrightnessClampChainTest {
    class Controller {
        @JvmField var mDisplayPolicy = 3
        @JvmField val mScreenBrightnessRangeMinimum = 0.1f
        @JvmField val mScreenBrightnessRangeMaximum = 0.9f
        @JvmField val mBrighteningLightDebounceConfig = 400L
        @JvmField val mDarkeningLightDebounceConfig = 2500L
    }

    private val owner = Controller()
    private val sensor = SystemDisplayHooks.AutoBrightnessHook()
    private val automatic = SystemDisplayHooks.AutoBrightnessHook(Controller::class.java)
    private var saved = emptyMap<String, Any>()

    @Before fun setUp() {
        saved = MainModule.mPrefs.getAll()
        MainModule.mPrefs.replaceSnapshot(mapOf(
            "system_autobrightness" to true,
            "system_autobrightness_limitmin" to true,
            "system_autobrightness_limitmax" to true
        ))
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()
    }

    @After fun tearDown() {
        MainModule.mPrefs.replaceSnapshot(saved)
        SystemDisplayHooks.refreshAutoBrightnessRangeSnapshot()
    }

    @Test fun onlyInteractiveSuggestionsAndValidSensorEstimatesAreConstrained() {
        val chain = FakeClampChain(0f, owner = owner)
        val min = sensor.intercept(FakeClampChain(0f)) as Float
        assertTrue(min > 0f)
        assertEquals(0.1f + 0.8f * min, automatic.intercept(chain) as Float, 0.0001f)
        assertEquals(1, chain.proceedCount)
        assertEquals(0f, automatic.intercept(FakeClampChain(0f, event = null)))
        owner.mDisplayPolicy = 1
        assertEquals(0f, automatic.intercept(chain))
        for (value in listOf(-1f, Float.NaN, 1.5f, Float.POSITIVE_INFINITY)) {
            assertEquals(value, sensor.intercept(FakeClampChain(value)))
        }
    }

    @Test fun debounceTracksTheOriginalCrossingAndReleasesWithoutRecreatingTheController() {
        val up = SystemDisplayHooks.AmbientTransitionHook(Controller::class.java, "mBrighteningLightDebounceConfig", 1000L)
        val down = SystemDisplayHooks.AmbientTransitionHook(Controller::class.java, "mDarkeningLightDebounceConfig", 1200L)
        val light = FakeClampChain(8400L, owner = owner)
        val dark = FakeClampChain(10500L, owner = owner)
        assertEquals(9000L, up.intercept(light))
        assertEquals(9200L, down.intercept(dark))
        assertEquals(Long.MAX_VALUE, up.intercept(FakeClampChain(Long.MAX_VALUE)))
        assertEquals(400L, owner.mBrighteningLightDebounceConfig)
        assertEquals(2500L, owner.mDarkeningLightDebounceConfig)
        MainModule.mPrefs.put("system_autobrightness", false)
        SystemDisplayHooks.onAutoBrightnessRangePreferenceChanged("system_autobrightness")
        assertEquals(8400L, up.intercept(light))
        assertEquals(10500L, down.intercept(dark))
        assertEquals(0f, automatic.intercept(FakeClampChain(0f)))
        assertEquals(1f, sensor.intercept(FakeClampChain(1f)))
    }

    @Test fun originalFailuresArePreservedExactlyOnce() {
        for (hook in listOf(automatic, sensor)) {
            for (error in listOf(RuntimeException("native"), OutOfMemoryError("fatal"))) {
                val chain = FakeClampChain(proceedThrow = error)
                assertSame(error, assertThrows(Throwable::class.java) { hook.intercept(chain) })
                assertEquals(1, chain.proceedCount)
            }
        }
    }

    private class FakeClampChain(
        val proceedValue: Any? = null,
        val owner: Any? = null,
        val event: Any? = Any(),
        val proceedThrow: Throwable? = null,
    ) : XposedInterface.Chain {

        var proceedCount = 0

        override fun getExecutable(): Executable = error("not used")
        override fun getThisObject(): Any = owner ?: error("unexpected controller read")
        override fun getArgs(): List<Any?> = error("do not copy arguments")
        override fun getArg(index: Int): Any? = if (index == 0) event else error("unknown argument")

        override fun proceed(): Any? {
            proceedCount++
            proceedThrow?.let { throw it }
            return proceedValue
        }

        override fun proceed(args: Array<Any?>): Any? = error("not used")
        override fun proceedWith(p0: Any): Any? = error("not used")
        override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used")
    }
}
