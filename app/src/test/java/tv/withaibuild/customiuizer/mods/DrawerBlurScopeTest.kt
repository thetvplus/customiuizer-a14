package tv.withaibuild.customiuizer.mods

import android.view.View
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.ref.WeakReference
import java.lang.reflect.Executable

/**
 * Behavioral tests for the drawer blur per-frame scope and snapshot.
 */
class DrawerBlurScopeTest {

    private val blurKey = "system_drawer_blur"
    private var savedPrefs: Map<String, Any> = emptyMap()

    @Before
    fun setUp() {
        savedPrefs = MainModule.mPrefs.getAll()
        MainModule.mPrefs.clear()
        MainModule.mPrefs.put(blurKey, 100)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()
    }

    @After
    fun tearDown() {
        while (SystemDisplayHooks.DrawerBlurScope.isActive()) {
            SystemDisplayHooks.DrawerBlurScope.exit()
        }
        MainModule.mPrefs.clear()
        if (savedPrefs.isNotEmpty()) {
            (MainModule.mPrefs).replaceSnapshot(savedPrefs)
        }
        SystemDisplayHooks.refreshDrawerBlurSnapshot()
    }

    @Test
    fun applyBlurOutsideScopeDoesNotAdjustRatio() {
        val chain = FakeApplyBlurChain(originalRatio = 0.5f)
        val result = SystemDisplayHooks.onApplyBlur(chain)

        assertEquals("ok", result)
        assertEquals(1, chain.proceedCount)
        assertEquals(0.5f, chain.lastProceedArgs[1])
        assertEquals(0, chain.argumentListReads)
        assertEquals(1, chain.originalProceedCount)
        assertNull(chain.replacementArgs)
    }

    @Test
    fun applyBlurInsideScopeAdjustsRatioBySnapshot() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = target)
        SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(target))
        val result = try {
            SystemDisplayHooks.onApplyBlur(chain)
        } finally {
            SystemDisplayHooks.DrawerBlurScope.exit()
        }

        assertEquals("ok", result)
        assertEquals(1, chain.proceedCount)
        assertEquals(0.25f, chain.lastProceedArgs[1])
        assertEquals(1, chain.argumentListReads)
        assertEquals(0, chain.originalProceedCount)
        assertEquals(0.5f, chain.getArg(1))
    }

    @Test
    fun nestedScopeDoesNotDoubleAdjust() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = target)
        SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(target))
        SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(target))
        try {
            SystemDisplayHooks.onApplyBlur(chain)
        } finally {
            SystemDisplayHooks.DrawerBlurScope.exit()
            SystemDisplayHooks.DrawerBlurScope.exit()
        }

        assertEquals(0.25f, chain.lastProceedArgs[1])
    }

    @Test
    fun doFrameEntersAndExitsScopeAndCleansUpOnException() {
        MainModule.mPrefs.put(blurKey, 75)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val error = OutOfMemoryError("doFrame OOM")
        val innerChain = FakeDoFrameChain(
            callbackThisObject = Any(),
            targetRef = WeakReference(target),
            proceedResult = "inner",
            proceedThrow = error,
            onProceed = {
                assertTrue("scope must be active inside doFrame", SystemDisplayHooks.DrawerBlurScope.isActive())
                assertEquals(75, SystemDisplayHooks.DrawerBlurScope.getModifier())
                assertSame(target, SystemDisplayHooks.DrawerBlurScope.getTargetRef()?.get())
            }
        )

        try {
            SystemDisplayHooks.onDoFrame(innerChain)
            assertTrue("expected exception", false)
        } catch (t: Throwable) {
            assertSame(error, t)
        }

        assertFalse("scope must be cleaned up after exception", SystemDisplayHooks.DrawerBlurScope.isActive())
        assertEquals(100, SystemDisplayHooks.DrawerBlurScope.getModifier())
        assertNull(SystemDisplayHooks.DrawerBlurScope.getTargetRef()?.get())
        assertEquals(1, innerChain.proceedCount)
    }

    @Test
    fun doFrameProceedsAndExitsCleanly() {
        MainModule.mPrefs.put(blurKey, 60)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeDoFrameChain(callbackThisObject = Any(), targetRef = WeakReference(target), proceedResult = "done")
        val result = SystemDisplayHooks.onDoFrame(chain)

        assertEquals("done", result)
        assertFalse(SystemDisplayHooks.DrawerBlurScope.isActive())
        assertNull(SystemDisplayHooks.DrawerBlurScope.getTargetRef()?.get())
        assertEquals(1, chain.proceedCount)
    }

    @Test
    fun scopeIsThreadLocal() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = target)
        val otherThread = Thread {
            SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(target))
        }
        otherThread.start()
        otherThread.join()

        // Main thread should remain unaffected by the other thread's scope.
        val result = SystemDisplayHooks.onApplyBlur(chain)

        assertEquals("ok", result)
        assertEquals(0.5f, chain.lastProceedArgs[1])
    }

    @Test
    fun controlPanelScalesOnlyTheBoundWindowBlur() {
        val panel = SystemDisplayHooks.ControlPanelBlurBinding()
        val receiver = Any()
        val owner = Any()
        val window = Any()
        panel.bind(owner, receiver, window)

        for (percent in listOf(0, 44, 100)) {
            MainModule.mPrefs.put(blurKey, percent)
            SystemDisplayHooks.onDrawerBlurPreferenceChanged(blurKey)
            val blur = FakeApplyBlurChain(1f, receiver, view = window)
            val otherWindow = FakeApplyBlurChain(1f, receiver, view = Any())
            val otherReceiver = FakeApplyBlurChain(1f, Any(), view = window)

            assertEquals("ok", SystemDisplayHooks.onApplyBlur(blur, panel))
            assertEquals(percent / 100f, blur.lastProceedArgs[1])
            assertEquals(1f, blur.getArg(1))
            assertEquals(1, blur.proceedCount)
            assertEquals(if (percent == 100) 0 else 1, blur.argumentListReads)

            for (unrelated in listOf(otherWindow, otherReceiver)) {
                SystemDisplayHooks.onApplyBlur(unrelated, panel)
                assertEquals(1f, unrelated.lastProceedArgs[1])
                assertEquals(0, unrelated.argumentListReads)
            }
        }
    }

    @Test
    fun switchingShadeKeepsNativeProgressAndScalesTheBlurOnce() {
        MainModule.mPrefs.put(blurKey, 44)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()
        val panel = SystemDisplayHooks.ControlPanelBlurBinding()
        val owner = Any()
        val receiver = Any()
        val window = Any()
        panel.bind(owner, receiver, window)
        val controlPanelBlur = FakeApplyBlurChain(0.5f, receiver, view = window)
        val shadeBlur = FakeApplyBlurChain(0.5f, receiver, view = Any())
        val switch = FakeShadeSwitchChain(0.5f) { progress ->
            assertEquals(0.5f, progress)
            SystemDisplayHooks.onApplyBlur(shadeBlur, panel)
            SystemDisplayHooks.onApplyBlur(controlPanelBlur, panel)
        }

        assertEquals("ok", SystemDisplayHooks.proceedWithShadeBlur(switch, 44, WeakReference(receiver)))
        assertEquals(1, switch.proceedCount)
        for (blur in listOf(shadeBlur, controlPanelBlur)) {
            assertEquals(0.22f, blur.lastProceedArgs[1])
            assertEquals(1, blur.proceedCount)
        }

        val after = FakeApplyBlurChain(0.5f, receiver)
        SystemDisplayHooks.onApplyBlur(after, panel)
        assertEquals(0.5f, after.lastProceedArgs[1])
    }

    @Test
    fun controlPanelRebindingIgnoresLateRemovalOfThePreviousOwner() {
        MainModule.mPrefs.put(blurKey, 0)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()
        val panel = SystemDisplayHooks.ControlPanelBlurBinding()
        val oldOwner = Any()
        val oldWindow = Any()
        val newOwner = Any()
        val newWindow = Any()
        val receiver = Any()
        panel.bind(oldOwner, receiver, oldWindow)
        panel.bind(newOwner, receiver, newWindow)
        panel.clear(oldOwner)

        val old = FakeApplyBlurChain(1f, receiver, view = oldWindow)
        val active = FakeApplyBlurChain(1f, receiver, view = newWindow)
        SystemDisplayHooks.onApplyBlur(old, panel)
        SystemDisplayHooks.onApplyBlur(active, panel)
        assertEquals(1f, old.lastProceedArgs[1])
        assertEquals(0f, active.lastProceedArgs[1])

        panel.clear(newOwner)
        val closed = FakeApplyBlurChain(1f, receiver, view = newWindow)
        SystemDisplayHooks.onApplyBlur(closed, panel)
        assertEquals(1f, closed.lastProceedArgs[1])
    }

    @Test
    fun unrelatedPreferenceKeyDoesNotRefreshSnapshot() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        // Change the preference but notify with an unrelated key.
        MainModule.mPrefs.put(blurKey, 200)
        SystemDisplayHooks.onDrawerBlurPreferenceChanged("system_some_other_key")

        // doFrame must still use the old (50) snapshot for applyBlur.
        val target = Any()
        val applyChain = FakeApplyBlurChain(originalRatio = 1.0f, target = target)
        val doFrameChain = FakeDoFrameChain(
            callbackThisObject = Any(),
            targetRef = WeakReference(target),
            proceedResult = "done",
            onProceed = {
                SystemDisplayHooks.onApplyBlur(applyChain)
            }
        )

        SystemDisplayHooks.onDoFrame(doFrameChain)

        assertEquals(0.5f, applyChain.lastProceedArgs[1])
    }

    @Test
    fun nullPreferenceKeyRefreshesSnapshot() {
        MainModule.mPrefs.put(blurKey, 100)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        MainModule.mPrefs.put(blurKey, 25)
        SystemDisplayHooks.onDrawerBlurPreferenceChanged(null)

        val target = Any()
        val chain = FakeApplyBlurChain(originalRatio = 1.0f, target = target)
        SystemDisplayHooks.DrawerBlurScope.enter(25, WeakReference(target))
        try {
            SystemDisplayHooks.onApplyBlur(chain)
        } finally {
            SystemDisplayHooks.DrawerBlurScope.exit()
        }

        assertEquals(0.25f, chain.lastProceedArgs[1])
    }

    @Test
    fun inactiveScopeWithTargetLeavesRatioUnchanged() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = target)
        val result = SystemDisplayHooks.onApplyBlur(chain)

        assertEquals("ok", result)
        assertEquals(1, chain.proceedCount)
        assertEquals(0.5f, chain.lastProceedArgs[1])
    }

    @Test
    fun activeScopeWithNonTargetLeavesRatioUnchanged() {
        MainModule.mPrefs.put(blurKey, 50)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val scopeTarget = Any()
        val otherTarget = Any()
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = otherTarget)
        SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(scopeTarget))
        try {
            SystemDisplayHooks.onApplyBlur(chain)
        } finally {
            SystemDisplayHooks.DrawerBlurScope.exit()
        }

        assertEquals(0.5f, chain.lastProceedArgs[1])
        assertEquals(1, chain.proceedCount)
        assertEquals(0, chain.argumentListReads)
        assertEquals(1, chain.originalProceedCount)
        assertNull(chain.replacementArgs)
    }

    @Test
    fun clearedTargetReferenceDoesNotMaterializeArguments() {
        val target = Any()
        val reference = WeakReference<Any>(target).apply { clear() }
        val chain = FakeApplyBlurChain(originalRatio = 0.5f, target = target)
        SystemDisplayHooks.DrawerBlurScope.enter(50, reference)
        try {
            assertEquals("ok", SystemDisplayHooks.onApplyBlur(chain))
        } finally {
            SystemDisplayHooks.DrawerBlurScope.exit()
        }

        assertEquals(0.5f, chain.lastProceedArgs[1])
        assertEquals(1, chain.proceedCount)
        assertEquals(0, chain.argumentListReads)
        assertNull(chain.replacementArgs)
    }

    @Test
    fun matchingScopePreservesFloatBitsAndOriginalArguments() {
        val target = Any()
        val ratios = intArrayOf(0, Int.MIN_VALUE, 0x3eaaaaab, 0x7f7fffff, 1,
            0x7f800000, 0xff800000.toInt(), 0x7fc00001)
        for (modifier in intArrayOf(-50, 0, 50, 100, 200)) {
            SystemDisplayHooks.DrawerBlurScope.enter(modifier, WeakReference(target))
            try {
                for (bits in ratios) {
                    val ratio = Float.fromBits(bits)
                    val chain = FakeApplyBlurChain(ratio, target)
                    assertEquals("ok", SystemDisplayHooks.onApplyBlur(chain))
                    val expected = ratio * modifier / 100f
                    assertEquals(expected.toRawBits(), (chain.lastProceedArgs[1] as Float).toRawBits())
                    assertEquals(bits, (chain.getArg(1) as Float).toRawBits())
                    assertEquals(1, chain.proceedCount)
                    assertEquals(1, chain.argumentListReads)
                }
            } finally {
                SystemDisplayHooks.DrawerBlurScope.exit()
            }
        }
    }

    @Test
    fun applyBlurPropagatesOriginalExceptionsWithoutRetrying() {
        val scopeTarget = Any()
        val failures = listOf(RuntimeException("blur failure"), OutOfMemoryError("blur OOM"),
            ThreadDeath(), InternalError("blur VM error"))
        for (active in listOf(false, true)) {
            if (active) SystemDisplayHooks.DrawerBlurScope.enter(50, WeakReference(scopeTarget))
            try {
                for (target in listOf(scopeTarget, Any())) {
                    for (failure in failures) {
                        val chain = FakeApplyBlurChain(0.5f, target, failure)
                        try {
                            SystemDisplayHooks.onApplyBlur(chain)
                            fail("Expected the original exception")
                        } catch (actual: Throwable) {
                            assertSame(failure, actual)
                        }
                        assertEquals(1, chain.proceedCount)
                        assertEquals(if (active && target === scopeTarget) 1 else 0, chain.argumentListReads)
                    }
                }
            } finally {
                if (active) SystemDisplayHooks.DrawerBlurScope.exit()
            }
        }
    }

    @Test
    fun targetClearedAfterScopeExit() {
        val target = Any()
        SystemDisplayHooks.DrawerBlurScope.enter(75, WeakReference(target))
        assertSame(target, SystemDisplayHooks.DrawerBlurScope.getTargetRef()?.get())

        SystemDisplayHooks.DrawerBlurScope.exit()
        assertNull(SystemDisplayHooks.DrawerBlurScope.getTargetRef()?.get())
    }

    @Test
    fun doFrameCallsProceedExactlyOnce() {
        MainModule.mPrefs.put(blurKey, 80)
        SystemDisplayHooks.refreshDrawerBlurSnapshot()

        val target = Any()
        val chain = FakeDoFrameChain(
            callbackThisObject = Any(),
            targetRef = WeakReference(target),
            proceedResult = "ok"
        )

        SystemDisplayHooks.onDoFrame(chain)
        assertEquals(1, chain.proceedCount)
    }

    private class FakeApplyBlurChain(
        val originalRatio: Float,
        val target: Any? = null,
        private val failure: Throwable? = null,
        view: Any? = null,
    ) : XposedInterface.Chain {

        var proceedCount = 0
        var originalProceedCount = 0
        var argumentListReads = 0
        var replacementArgs: Array<Any?>? = null
        private val originalArgs: List<Any?> = listOf(view, originalRatio, true)
        lateinit var lastProceedArgs: List<Any?>

        override fun getExecutable(): Executable = error("not used")
        override fun getThisObject(): Any? = target
        override fun getArgs(): List<Any?> {
            argumentListReads++
            return originalArgs
        }
        override fun getArg(index: Int): Any? = originalArgs[index]

        override fun proceed(): Any? {
            originalProceedCount++
            return complete(originalArgs)
        }

        override fun proceed(args: Array<Any?>): Any? {
            replacementArgs = args
            return complete(args.asList())
        }

        private fun complete(args: List<Any?>): Any? {
            proceedCount++
            lastProceedArgs = args
            failure?.let { throw it }
            return "ok"
        }

        override fun proceedWith(p0: Any): Any? = error("not used")
        override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used")
    }

    private class FakeDoFrameChain(
        private val callbackThisObject: Any?,
        val targetRef: WeakReference<Any?>?,
        private val proceedResult: Any?,
        private val proceedThrow: Throwable? = null,
        private val onProceed: () -> Unit = {},
    ) : XposedInterface.Chain {

        var proceedCount = 0

        init {
            if (callbackThisObject != null && targetRef != null) {
                XposedHelpers.setAdditionalInstanceField(callbackThisObject, SystemDisplayHooks.DRAWER_BLUR_TARGET_KEY, targetRef)
            }
        }

        override fun getExecutable(): Executable = error("not used")
        override fun getThisObject(): Any? = callbackThisObject
        override fun getArgs(): List<Any?> = listOf(0L)
        override fun getArg(index: Int): Any? = getArgs()[index]

        override fun proceed(): Any? {
            proceedCount++
            onProceed()
            proceedThrow?.let { throw it }
            return proceedResult
        }

        override fun proceed(args: Array<Any?>): Any? = error("must use proceed()")
        override fun proceedWith(p0: Any): Any? = error("not used")
        override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used")
    }

    private class FakeShadeSwitchChain(
        val originalRatio: Float, private val onProceed: (Float) -> Unit
    ) : XposedInterface.Chain {

        var proceedCount = 0
        override fun getExecutable(): Executable = error("not used")
        override fun getThisObject(): Any? = null
        override fun getArgs(): List<Any?> = listOf(originalRatio)
        override fun getArg(index: Int): Any? = getArgs()[index]

        override fun proceed(): Any? {
            proceedCount++
            onProceed(originalRatio)
            return "ok"
        }

        override fun proceed(args: Array<Any?>): Any? = error("must use proceed()")
        override fun proceedWith(p0: Any): Any? = error("not used")
        override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used")
    }
}
