package tv.withaibuild.customiuizer.mods

import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.concurrent.FutureTask
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DrawerBlurScopeTest {
    class Blur {
        fun applyBlur(view: View, ratio: Float, opaque: Boolean) = Unit
        fun applyBlur(view: View, ratio: Float) = Unit
    }

    class Depth(var blurUtilsExt: Blur, var root: View?) {
        val blurUtils = Any()
    }

    class Frame(val `this$0`: Depth) {
        fun doFrame(nanos: Long) = Unit
    }

    class Switch(val depthController: Depth?) {
        fun changePanelState(progress: Float) = Unit
    }

    fun interface Window {
        fun asView(): View
    }

    class Panel(val blurUtils: Blur, var windowView: Window?) {
        fun setBlurRatio(progress: Float, animate: Boolean) = Unit
    }

    private fun hostTypes(switch: Class<*>? = Switch::class.java): (String) -> Class<*>? = { name ->
        when (name) {
            "com.android.systemui.statusbar.NotificationShadeDepthController" -> Depth::class.java
            "com.android.systemui.statusbar.NotificationShadeDepthController\$updateBlurCallback\$1" -> Frame::class.java
            "com.android.systemui.controlcenter.policy.NCSwitchController" -> switch
            "com.android.systemui.controlcenter.phone.ControlPanelWindowManager" -> Panel::class.java
            "com.android.systemui.plugins.miui.controlcenter.ControlCenterWindowView" -> Window::class.java
            "com.android.systemui.statusbar.policy.BlurUtilsExt" -> Blur::class.java
            else -> error("unexpected host class $name")
        }
    }

    private val key = "system_drawer_blur"
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val observers = PreferenceObserverRegistry.observers.toSet()
    private val hooks = SystemDisplayHooks.drawerBlurHooks(hostTypes()).associate { it.first.name to it.second }
    private val target = Blur()
    private val shade = View(RuntimeEnvironment.getApplication())
    private val control = View(RuntimeEnvironment.getApplication())
    private val modal = View(RuntimeEnvironment.getApplication())
    private val depth = Depth(target, shade)
    private val frame = Frame(depth)
    private val switch = Switch(depth)
    private val panel = Panel(target) { control }

    @Before fun setUp() {
        prefs.replaceSnapshot(mapOf(key to 50))
        SystemDisplayHooks.installDisplaySnapshot()
    }

    @After fun tearDown() {
        PreferenceObserverRegistry.observers.retainAll(observers)
        prefs.replaceSnapshot(saved)
        SystemDisplayHooks.refreshDisplaySnapshot()
    }

    private fun update(value: Any?, notify: String? = key) {
        if (value == null) prefs.remove(key) else prefs.put(key, value)
        ModuleHelper.handlePreferenceChanged(notify)
    }

    @Test fun noStandaloneSwitchKeepsBothDirectDrawPaths() {
        val methods = SystemDisplayHooks.drawerBlurHooks(hostTypes(null)).map { it.first.name }
        assertEquals(setOf("doFrame", "setBlurRatio", "applyBlur"), methods.toSet())
    }

    @Test fun resolvesOnlyTheVerifiedInstanceSignatures() {
        val methods = SystemDisplayHooks.drawerBlurHooks(hostTypes()).map { it.first }
        assertEquals(setOf("doFrame", "setBlurRatio", "changePanelState", "applyBlur"), methods.map { it.name }.toSet())
        assertEquals(4, methods.size)
        assertEquals(3, methods.single { it.name == "applyBlur" }.parameterCount)
        assertThrows(NoSuchFieldError::class.java) { SystemDisplayHooks.drawerBlurHooks(hostTypes(Any::class.java)) }
    }

    @Test fun applyBlurOutsideScopeDoesNotAdjustRatio() {
        blur(shade, 1f)
        blur(control, 1f)
    }

    @Test fun doFrameChecksBothTheControllerAndItsCurrentRoot() {
        inside(frame) {
            blur(shade, 0.5f)
            blur(shade, 1f, receiver = Blur())
            blur(modal, 1f)
            blur(control, 1f)
            blur(null, 1f)
        }
        blur(shade, 1f)
    }

    @Test fun noStaleReferencesAfterWindowOrControllerReplacement() {
        inside(frame) { blur(shade, 0.5f) }
        val replacement = Blur()
        depth.blurUtilsExt = replacement
        depth.root = control
        inside(frame) {
            blur(shade, 1f)
            blur(shade, 1f, receiver = replacement)
            blur(control, 0.5f, receiver = replacement)
        }
        depth.root = null
        inside(frame) { blur(control, 1f, receiver = replacement) }
    }

    @Test fun controlPanelPreservesProgressAndTracksThePluginWindow() {
        for (pct in listOf(0, 44, 100)) {
            update(pct)
            inside(panel) {
                blur(control, 0.5f * pct / 100f, ratio = 0.5f)
                blur(control, 1f, receiver = Blur())
                blur(modal, 1f)
                blur(shade, 1f)
            }
        }
        update(50)
        panel.windowView = Window { shade }
        inside(panel) {
            blur(control, 1f)
            blur(shade, 0.5f)
        }
        panel.windowView = null
        inside(panel) { blur(control, 1f) }
    }

    @Test fun standaloneSwitchAndResetUseTheShadeRoot() {
        inside(switch) {
            blur(shade, 0.375f, ratio = 0.75f, opaque = false)
            blur(control, 1f)
            blur(modal, 1f)
        }
        blur(shade, 1f)
    }

    @Test fun nestedSwitchShadowsThePanelAndRestoresItEvenIfTheOwnerIsMissing() {
        inside(panel) {
            inside(switch) {
                blur(control, 1f)
                inside(frame) { blur(shade, 0.5f) }
                blur(shade, 0.5f)
            }
            inside(Switch(null)) { blur(control, 1f) }
            blur(shade, 1f)
            blur(control, 0.5f)
        }
    }

    @Test fun scopeIsThreadLocal() {
        inside(frame) {
            val other = FutureTask { blur(shade, 1f) }
            Thread(other).start()
            other.get()
            blur(shade, 0.5f)
        }
    }

    @Test fun restoringDefaultDoesNotRewriteEvenAnActiveTarget() {
        inside(frame) {
            blur(shade, 0.5f)
            update(100)
            blur(shade, 0.69f, ratio = 0.69f)
        }
        for (value in listOf(100, -50, 200, null, "30")) {
            update(value)
            inside(panel) { blur(control, 0.69f, ratio = 0.69f) }
        }
    }

    @Test fun disabledPanelNeverLooksUpTheWindow() {
        var reads = 0
        panel.windowView = Window { reads++; control }
        update(100)
        inside(panel) { blur(control, 1f) }
        assertEquals(0, reads)
        update(0)
        inside(panel) { blur(control, 0f) }
        assertEquals(1, reads)
    }

    @Test fun unrelatedKeysKeepSnapshotAndFullRefreshIncludesDeletion() {
        update(25, "system_some_other_key")
        inside(frame) { blur(shade, 0.5f) }
        ModuleHelper.handlePreferenceChanged(null)
        inside(frame) { blur(shade, 0.25f) }
        update(null, null)
        inside(frame) { blur(shade, 1f) }
        update(33, "pref_key_$key")
        inside(frame) { blur(shade, 0.33f) }
    }

    @Test fun matchingScopePreservesFloatBitsAndOriginalArguments() {
        val bits = intArrayOf(0, Int.MIN_VALUE, 0x3eaaaaab, 1, 0x7f7fffff, 0x7f800000, 0xff800000.toInt(), 0x7fc00001)
        for (pct in listOf(-50, 0, 50, 99, 100, 200)) {
            update(pct)
            inside(frame) {
                for (raw in bits) {
                    val ratio = Float.fromBits(raw)
                    val scaled = ratio * pct / 100f
                    val expected = if (pct in 0..99 && scaled.isFinite()) scaled else ratio
                    blur(shade, expected, ratio)
                }
            }
        }
    }

    @Test fun panelGetterFailureLeavesNativeCallAndOuterScopeIntact() {
        panel.windowView = Window { error("removed") }
        inside(frame) {
            inside(panel) { blur(control, 1f) }
            blur(shade, 0.5f)
        }
    }

    @Test fun nativeExceptionsEscapeOnceAndAlwaysRestoreTheOuterScope() {
        for (failure in listOf(RuntimeException(), OutOfMemoryError(), ThreadDeath(), InternalError())) {
            inside(panel) {
                for (owner in listOf(frame, switch)) {
                    val caught = assertThrows(Throwable::class.java) {
                        inside(owner) {
                            blur(shade, 0.5f)
                            throw failure
                        }
                    }
                    assertSame(failure, caught)
                    blur(control, 0.5f)
                    blur(shade, 1f)
                }
            }
            blur(control, 1f)
        }
    }

    @Test fun applyBlurPropagatesOriginalExceptionsWithoutRetrying() {
        for (failure in listOf(RuntimeException(), OutOfMemoryError(), ThreadDeath(), InternalError())) {
            fun checkFailure(owner: Blur, replaced: Boolean) {
                val chain = Call(owner, arrayOf(shade, 0.5f, true)) { throw failure }
                val caught = assertThrows(Throwable::class.java) { hooks.getValue("applyBlur").intercept(chain) }
                assertSame(failure, caught)
                assertEquals(1, chain.calls)
                assertEquals(replaced, chain.replacement != null)
            }
            checkFailure(target, false)
            inside(frame) {
                checkFailure(Blur(), false)
                checkFailure(target, true)
            }
        }
    }

    private fun inside(owner: Any, draw: () -> Unit) {
        val name = when (owner) {
            is Frame -> "doFrame"
            is Panel -> "setBlurRatio"
            is Switch -> "changePanelState"
            else -> error("unexpected owner")
        }
        val chain = Call(owner, emptyArray(), draw)
        try {
            assertEquals("ok", hooks.getValue(name).intercept(chain))
        } finally {
            assertEquals(1, chain.calls)
            assertNull("keep native progress, timing and flags", chain.replacement)
        }
    }

    private fun blur(view: View?, expected: Float, ratio: Float = 1f, receiver: Blur = target, opaque: Boolean = true) {
        val args = arrayOf<Any?>(view, ratio, opaque)
        val chain = Call(receiver, args)
        assertEquals("ok", hooks.getValue("applyBlur").intercept(chain))
        assertEquals(1, chain.calls)
        assertEquals(ratio.toRawBits(), (args[1] as Float).toRawBits())
        if (expected.toRawBits() == ratio.toRawBits()) assertNull(chain.replacement)
        val outgoing = chain.replacement ?: args
        assertSame(view, outgoing[0])
        assertEquals(expected.toRawBits(), (outgoing[1] as Float).toRawBits())
        assertEquals(opaque, outgoing[2])
    }

    private class Call(
        private val receiver: Any,
        private val args: Array<Any?>,
        private val draw: () -> Unit = {}
    ) : XposedInterface.Chain {
        var calls = 0
        var replacement: Array<Any?>? = null
        override fun getExecutable(): Executable = error("not used")
        override fun getThisObject() = receiver
        override fun getArgs(): List<Any?> = error("do not materialize the argument list")
        override fun getArg(index: Int): Any? = args[index]
        override fun proceed(): Any? {
            calls++
            draw()
            return "ok"
        }
        override fun proceed(args: Array<Any?>): Any? {
            replacement = args
            return proceed()
        }
        override fun proceedWith(p0: Any): Any? = error("not used")
        override fun proceedWith(p0: Any, p1: Array<Any>): Any? = error("not used")
    }
}
