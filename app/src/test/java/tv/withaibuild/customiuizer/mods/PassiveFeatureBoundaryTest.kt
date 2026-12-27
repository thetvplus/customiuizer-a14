package tv.withaibuild.customiuizer.mods

import android.animation.ObjectAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.util.TypedValue
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PassiveFeatureBoundaryTest {
    private var saved = emptyMap<String, Any>()
    @Before fun setUp() { saved = MainModule.mPrefs.getAll(); MainModule.mPrefs.clear(); refresh() }
    @After fun tearDown() { MainModule.mPrefs.replaceSnapshot(saved); refresh() }
    private fun refresh() {
        LauncherLayoutHooks.refreshLayoutSnapshot()
        SystemDisplayHooks.refreshDisplaySnapshot()
        SystemLockScreenHooks.refreshNoScreenLockSnapshot()
        Launcher.refreshRecentsBlurPreferences()
        LauncherIconHooks.refreshIconStyleSnapshot()
    }
    private fun margin(value: Int) { MainModule.mPrefs.put("launcher_horizwidgetmargin", value); refresh() }
    private fun spec(width: Int, height: Int) = (width.toLong() shl 32) or (height.toLong() and 0xffffffffL)
    @Test fun gridOptionsAreOrderedAndOwnedByEachCaller() {
        val hook = LauncherLayoutHooks.GridOptions
        val first = hook.intercept(Chain())
        assertEquals(42, first.toSet().size)
        assertEquals("3x4", first.first())
        assertEquals("4x4", first[7])
        assertEquals("8x10", first.last())
        first.clear()
        assertEquals(42, hook.intercept(Chain()).size)
    }

    class Profile
    object WidgetHost {
        @JvmStatic fun getMiuiWidgetSizeSpec(x: Int, y: Int, mode: Boolean) = 0L
        @JvmStatic fun getMiuiWidgetSizeSpec(p: Profile, x: Int, y: Int, mode: Boolean) = 0L
        @JvmStatic fun getMiuiWidgetSizeSpec(p: Any, x: Int, y: Int, mode: Boolean) = 0
    }

    @Test fun onlyThePackedProfileOverloadCanAdjustWidth() {
        val host = WidgetHost::class.java
        val method = requireNotNull(LauncherLayoutHooks.widgetSizeMethod(host, Profile::class.java))
        assertEquals(4, method.parameterCount)
        assertEquals(Profile::class.java, method.parameterTypes.first())
        assertNull(LauncherLayoutHooks.widgetSizeMethod(host, Any::class.java))
        assertNull(LauncherLayoutHooks.widgetSizeMethod(host, String::class.java))
    }

    @Test fun widgetDefaultRestoresBothNativeGeometryAndPaddingAfterAnOverride() {
        val size = LauncherLayoutHooks.horizontalWidgetSizeHook()
        val padding = LauncherLayoutHooks.horizontalWidgetPaddingHook()
        val original = spec(400, 137)
        val nativePadding = Rect(8, 4, 9, 5)
        margin(31)
        val inset = Math.round(10 * Resources.getSystem().displayMetrics.density) * 2
        assertEquals(spec(400 - inset, 137), size.intercept(Chain(result = original)))
        assertEquals(Rect(), padding.intercept(Chain(result = nativePadding)))
        margin(0)
        assertEquals(original, size.intercept(Chain(result = original)))
        assertSame(nativePadding, padding.intercept(Chain(result = nativePadding)))
        assertEquals(Rect(8, 4, 9, 5), nativePadding)
    }
    @Test fun widgetBoundsKeepThePackedHeightAndNeverProduceNonpositiveWidths() {
        margin(41)
        assertEquals(spec(1, Int.MIN_VALUE), LauncherLayoutHooks.horizontalWidgetSizeHook().intercept(Chain(result = spec(1, Int.MIN_VALUE))))
        margin(1)
        assertEquals(spec(Int.MAX_VALUE, 800), LauncherLayoutHooks.horizontalWidgetSizeHook().intercept(Chain(result = spec(Int.MAX_VALUE, 800))))
        margin(21)
        val unchanged = Chain(result = spec(100, 200))
        assertSame(unchanged.result, LauncherLayoutHooks.horizontalWidgetSizeHook().intercept(unchanged))
        val zero = Rect()
        assertSame(zero, LauncherLayoutHooks.horizontalWidgetPaddingHook().intercept(Chain(result = zero)))
    }
    @Test fun nativeWidgetFailuresCannotBeReplacedWithSuccessfulPaddingOrDimensions() {
        margin(31)
        for (hook in listOf(LauncherLayoutHooks.horizontalWidgetSizeHook(), LauncherLayoutHooks.horizontalWidgetPaddingHook())) {
            for (failure in listOf(IllegalStateException("native"), OutOfMemoryError("fatal"))) {
                val chain = Chain(failure = failure)
                assertSame(failure, assertThrows(Throwable::class.java) { hook.intercept(chain) })
                assertEquals(1, chain.calls)
            }
        }
    }
    private fun displayPref(key: String, value: Any) {
        MainModule.mPrefs.put(key, value)
        SystemDisplayHooks.refreshDisplaySnapshot()
    }
    @Test fun wallpaperScaleIsAnEndpointAndDefaultReleasesTheCurrentRomValue() {
        val key = "system_other_wallpaper_scale"
        val hook = SystemDisplayHooks.wallpaperScaleHook()
        displayPref(key, 16)
        for ((zoom, expected) in listOf(0f to 1.6f, .5f to 1.3f, 1f to 1f)) {
            val chain = Chain(args = listOf(zoom), result = 1.04f)
            assertEquals(expected, hook.intercept(chain) as Float, 0.00001f)
            assertEquals(1, chain.calls)
            assertEquals(0, chain.ownerReads)
        }
        displayPref(key, 7)
        assertEquals(.7f, hook.intercept(Chain(args = listOf(0f), result = 1.11f)))
        for (zoom in listOf(-1f, Float.NaN, 2f)) {
            assertEquals(1.07f, hook.intercept(Chain(args = listOf(zoom), result = 1.07f)))
        }
        val error = IllegalStateException("native wallpaper")
        assertSame(error, assertThrows(IllegalStateException::class.java) { hook.intercept(Chain(failure = error)) })
        for (default in listOf(6, 0, 31)) {
            displayPref(key, default)
            val chain = Chain(result = 1.08f)
            assertEquals(chain.result, hook.intercept(chain))
            assertEquals(0, chain.argReads)
        }
    }
    @Test fun screenOffDurationReturnsEachAnimatorToItsOwnLatestNativeValue() {
        val key = "system_screenanim_duration"
        // ObjectAnimator holds a weak target and cancels itself if the View is collected.
        val target = View(RuntimeEnvironment.getApplication())
        val animator = ObjectAnimator.ofFloat(target, View.ALPHA, 1f, 0f)
        animator.duration = 100L
        animator.addListener(SystemDisplayHooks.ScreenOffDuration())
        displayPref(key, 350)
        animator.start()
        assertEquals(350L, animator.duration)
        displayPref(key, 0)
        animator.cancel()
        assertEquals(100L, animator.duration)
        animator.duration = 185L
        animator.start()
        assertEquals(185L, animator.duration)
        animator.end()
        displayPref(key, 500)
        animator.start()
        assertEquals(500L, animator.duration)
        animator.duration = 240L
        animator.end()
        assertEquals(240L, animator.duration)
        assertSame(target, animator.target)
    }
    class PowerState(@JvmField var mScreenState: Int = 2)
    class DisplayOwner {
        @JvmField var mUseAutoBrightness = true
        @JvmField var mPowerState = PowerState()
        @JvmField var mHandler = Handler(Looper.getMainLooper())
        companion object { const val MSG_RESET_SHORT_MODEL = 271 }
    }
    @Test fun nestedScreenCallsKeepTheirOwnEligibilityAndController() {
        displayPref("system_autobrightness_reset_when_screenoff", true)
        val hook = SystemDisplayHooks.ScreenOffReset(DisplayOwner::class.java)
        val outer = DisplayOwner(); val inner = DisplayOwner()
        val outerCall = Chain(outer, listOf(1, false), true, native = {
            hook.intercept(Chain(inner, listOf(2, false), true))
            outer.mPowerState.mScreenState = 1
        })
        assertEquals(true, hook.intercept(outerCall))
        assertEquals(1, outerCall.calls)
        assertTrue(outer.mHandler.hasMessages(271)); assertFalse(inner.mHandler.hasMessages(271))
        outer.mHandler.removeMessages(271)
    }
    @Test fun unrelatedScreenEventsAndNativeFailuresDoNotRequestAnExtraUpdate() {
        displayPref("system_autobrightness_reset_when_screenoff", true)
        val hook = SystemDisplayHooks.ScreenOffReset(DisplayOwner::class.java)
        for ((state, report) in listOf(2 to false, 1 to true)) {
            val chain = Chain(args = listOf(state, report), result = false)
            assertEquals(false, hook.intercept(chain)); assertEquals(0, chain.ownerReads)
        }
        val owner = DisplayOwner()
        val failure = IllegalStateException("native transition rejected")
        val chain = Chain(owner, listOf(1, false), failure = failure)
        assertSame(failure, assertThrows(IllegalStateException::class.java) { hook.intercept(chain) })
        assertEquals(1, chain.calls); assertFalse(owner.mHandler.hasMessages(271))
    }
    @Test fun onlyCompletedOffTransitionsWithResetStillEnabledCanPost() {
        val key = "system_autobrightness_reset_when_screenoff"
        val hook = SystemDisplayHooks.ScreenOffReset(DisplayOwner::class.java)
        val owner = DisplayOwner()
        val off = listOf(1, false)
        val disabled = Chain(owner, off, true)
        hook.intercept(disabled)
        assertEquals(0, disabled.ownerReads)
        displayPref(key, true)
        hook.intercept(Chain(owner, off, true))
        assertFalse(owner.mHandler.hasMessages(271))
        owner.mUseAutoBrightness = false
        hook.intercept(Chain(owner, off, true, native = { owner.mPowerState.mScreenState = 1 }))
        owner.mUseAutoBrightness = true
        hook.intercept(Chain(owner, off, true))
        owner.mPowerState = PowerState()
        hook.intercept(Chain(owner, off, true, native = { owner.mPowerState = PowerState(1) }))
        assertFalse(owner.mHandler.hasMessages(271))
        owner.mPowerState = PowerState()
        hook.intercept(Chain(owner, off, true, native = {
            owner.mPowerState.mScreenState = 1
            displayPref(key, false)
        }))
        assertFalse(owner.mHandler.hasMessages(271))
    }
    @Test fun dimDefaultsUseTheCurrentNativeConfigurationAndFailuresDoNotMutateIt() {
        val hook = SystemDisplayHooks.screenDimDurationHook()
        displayPref("system_dimtime", 80)
        val timed = Chain(args = listOf(30_000L), result = 6_000L)
        assertEquals(24_000L, hook.intercept(timed))
        assertEquals(1, timed.calls)
        assertEquals(0, timed.ownerReads)
        assertEquals(600_000L, hook.intercept(Chain(args = listOf(Long.MAX_VALUE), result = 7_000L)))
        assertEquals(7_000L, hook.intercept(Chain(args = listOf(-1L), result = 7_000L)))
        displayPref("system_dimtime", 0)
        val native = Chain(result = 9_000L)
        assertEquals(9_000L, hook.intercept(native))
        assertEquals(0, native.argReads)
        displayPref("system_dimtime", 90)
        val failure = SecurityException("native")
        val failed = Chain(failure = failure)
        assertSame(failure, assertThrows(SecurityException::class.java) { hook.intercept(failed) })
        assertEquals(1, failed.calls)
    }
    @Test fun appLockSkipsOnlyTheSelectedComponentAfterASuccessfulNativeDecision() {
        SystemLockScreenHooks.noScreenLockConfig = SystemLockScreenHooks.noScreenLockConfig.copy(skipActivities = setOf("example.app|example.app.Selected"))
        val hook = SystemLockScreenHooks.skipAppLockResultHook()
        for ((activity, expected) in listOf("Selected" to true, "Other" to false)) {
            val intent = Intent().setComponent(ComponentName("example.app", "example.app.$activity"))
            val chain = Chain(args = listOf(intent), result = false)
            assertEquals(expected, hook.intercept(chain)); assertEquals(1, chain.calls)
            val failure = SecurityException("native")
            val failed = Chain(args = listOf(intent), failure = failure)
            assertSame(failure, assertThrows(SecurityException::class.java) { hook.intercept(failed) })
            assertEquals(0, failed.argReads)
        }
        val nativeAllowed = Chain(result = true)
        assertEquals(true, hook.intercept(nativeAllowed)); assertEquals(0, nativeAllowed.argReads)
    }
    class Task(@JvmField val topActivity: ComponentName?, @JvmField val baseIntent: Intent?)
    class Group(@JvmField val mMainTaskInfo: Task)
    @Test fun recentsHideSelectionPreservesNativeDecisionsAndUsesTheNativeFallbackComponent() {
        MainModule.mPrefs.put("system_hidefromrecents_apps", setOf("example.app")); refresh()
        val hook = Launcher.hideFromRecentsResultHook()
        for (top in listOf<ComponentName?>(null, ComponentName("example.app", "Main"))) {
            val group = Group(Task(top, Intent().setComponent(ComponentName("example.app", "Main"))))
            assertEquals(true, hook.intercept(Chain(args = listOf(group), result = false)))
        }
        val failure = SecurityException("native task query rejected")
        val failed = Chain(failure = failure)
        assertSame(failure, assertThrows(SecurityException::class.java) { hook.intercept(failed) })
        assertEquals(0, failed.argReads)
        val allowed = Chain(result = true)
        assertEquals(true, hook.intercept(allowed)); assertEquals(0, allowed.argReads)
    }
    @Test fun clearAllOverrideCannotTurnANativeFailureIntoACleanupApproval() {
        val hook = System.clearAllPerceptibleResultHook()
        val chain = Chain(result = listOf("app"))
        assertNull(hook.intercept(chain)); assertEquals(1, chain.calls)
        for (failure in listOf(SecurityException("native"), OutOfMemoryError("fatal"))) {
            val failed = Chain(failure = failure)
            assertSame(failure, assertThrows(Throwable::class.java) { hook.intercept(failed) }); assertEquals(1, failed.calls)
        }
    }
    class LabelOwner(@JvmField val mTitleContainer: FrameLayout)
    @Test fun wallpaperTitleWithoutTheNativeResourceCannotStyleAnUnidentifiedView() {
        val title = TextView(RuntimeEnvironment.getApplication()).apply { id = 0 }
        val reference = TextView(title.context)
        reference.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        MainModule.mPrefs.put("launcher_titlefontsize", 12); refresh()
        val hook = LauncherIconHooks.wallpaperTitleFontHook("com.miui.home")
        val chain = Chain(args = listOf(null, title), native = { title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
        repeat(100) { hook.intercept(chain) }
        assertEquals(100, chain.calls)
        assertEquals(reference.textSize, title.textSize)
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) { hook.intercept(Chain(failure = failure)) })
    }

    @Test fun stableTitleSizeSkipsTheSetterAndNativeSizeChangesAreReconciled() {
        val title = object : TextView(RuntimeEnvironment.getApplication()) {
            var sizeWrites = 0
            override fun setTextSize(unit: Int, size: Float) {
                sizeWrites++
                super.setTextSize(unit, size)
            }
        }
        MainModule.mPrefs.put("launcher_titlefontsize", 12); refresh()
        val hook = LauncherIconHooks.titleFontHook { _, _ -> title }
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        title.sizeWrites = 0
        val chain = Chain()
        hook.intercept(chain)
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, title.resources.displayMetrics)
        assertEquals(px, title.textSize, 0f)
        hook.intercept(chain)
        assertEquals(1, title.sizeWrites)
        assertEquals(2, chain.calls)

        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        hook.intercept(chain)
        assertEquals(px, title.textSize, 0f)
        assertEquals(3, title.sizeWrites)
    }

    @Test fun folderWidthAndIconLayoutOnlyWriteWhenNeeded() {
        val context: Context = RuntimeEnvironment.getApplication()
        val content = object : View(context) {
            var writes = 0
            override fun setLayoutParams(params: ViewGroup.LayoutParams?) {
                writes++
                super.setLayoutParams(params)
            }
        }
        val icon = object : View(context) {
            var layouts = 0
            override fun layout(left: Int, top: Int, right: Int, bottom: Int) {
                layouts++
                super.layout(left, top, right, bottom)
            }
        }
        content.layoutParams = ViewGroup.LayoutParams(320, 200)
        content.writes = 0
        repeat(2) { LauncherFolderHooks.applyFolderWidth(content) }
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, content.layoutParams.width)
        assertEquals(1, content.writes)

        content.layout(10, 20, 330, 220)
        repeat(2) { LauncherFolderHooks.layoutFolderFakeIcon(content, icon) }
        assertEquals(1, icon.layouts)
        assertEquals(listOf(10, 20, 330, 340), listOf(icon.left, icon.top, icon.right, icon.bottom))
        icon.requestLayout()
        LauncherFolderHooks.layoutFolderFakeIcon(content, icon)
        assertEquals(2, icon.layouts)

        content.layout(20, 30, 340, 230)
        LauncherFolderHooks.layoutFolderFakeIcon(content, icon)
        assertEquals(3, icon.layouts)
        assertEquals(350, icon.bottom)
    }

    @Test fun titleDefaultsKeepNativeFontAndMarginAndSuccessfulOverridesStayInsideTheirRange() {
        val title = TextView(RuntimeEnvironment.getApplication())
        var resolutions = 0
        val font = LauncherIconHooks.titleFontHook { _, _ -> resolutions++; title }
        val reference = TextView(title.context)
        val fontCall = Chain(native = { title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f) })
        reference.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        font.intercept(fontCall)
        assertEquals(reference.textSize, title.textSize); assertEquals(0, resolutions)
        MainModule.mPrefs.put("launcher_titlefontsize", 12); refresh()
        font.intercept(fontCall); reference.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        assertEquals(reference.textSize, title.textSize); assertEquals(1, resolutions)
        MainModule.mPrefs.put("launcher_titlefontsize", 5); refresh()
        font.intercept(fontCall); reference.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        assertEquals(reference.textSize, title.textSize); assertEquals(1, resolutions)
        val container = FrameLayout(title.context).apply { layoutParams = RelativeLayout.LayoutParams(100, 50).apply { topMargin = 17 } }
        val owner = LabelOwner(container); val hook = LauncherIconHooks.titleTopMarginHook()
        MainModule.mPrefs.put("launcher_titletopmargin", 14); refresh()
        hook.intercept(Chain(owner))
        assertEquals(Math.round(3 * container.resources.displayMetrics.density), (container.layoutParams as RelativeLayout.LayoutParams).topMargin)
        MainModule.mPrefs.put("launcher_titletopmargin", 0); refresh()
        val default = Chain(owner, native = { (container.layoutParams as RelativeLayout.LayoutParams).topMargin = 19 })
        hook.intercept(default)
        assertEquals(19, (container.layoutParams as RelativeLayout.LayoutParams).topMargin); assertEquals(0, default.ownerReads)
        val failure = IllegalStateException("native")
        assertSame(failure, assertThrows(IllegalStateException::class.java) { font.intercept(Chain(failure = failure)) })
        assertEquals(1, resolutions)
    }
    private class Chain(
        private val owner: Any? = null,
        private val args: List<Any?> = emptyList(),
        val result: Any? = null,
        private val failure: Throwable? = null,
        private val native: () -> Unit = {},
    ) : XposedInterface.Chain {
        var calls = 0; var ownerReads = 0; var argReads = 0
        override fun getExecutable(): Executable = error("method lookup belongs to installation")
        override fun getThisObject(): Any { ownerReads++; return owner ?: error("unrelated event read owner") }
        override fun getArgs(): List<Any?> = error("must not copy arguments")
        override fun getArg(index: Int): Any? { argReads++; return args[index] }
        override fun proceed(): Any? { calls++; failure?.let { throw it }; native(); return result }
        override fun proceed(args: Array<Any?>): Any? = error("must preserve native arguments")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
