package tv.withaibuild.customiuizer.mods

import tv.withaibuild.customiuizer.testsupport.interfaceProxy
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.telephony.CellInfo
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.android.systemui.controlcenter.phone.ControlPanelWindowManager
import com.android.systemui.statusbar.phone.MiuiPhoneStatusBarView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Executable
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SystemUiStateLifecycleTest {
    private val hooks = LinkedHashMap<Executable, MethodHook>()
    private var previousModule: XposedInterface? = null
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val ready: PackageReadyParam get() = interfaceProxy(PackageReadyParam::class.java) { name, _ ->
        when (name) {
            "getClassLoader" -> javaClass.classLoader
            "getPackageName" -> "com.android.systemui"
            else -> error(name)
        }
    }

    @Before
    fun bindFramework() {
        MainModule.mPrefs.clear()
        previousModule = XposedHelpers.moduleInst
        XposedHelpers.moduleInst = interfaceProxy(XposedInterface::class.java) { name, args ->
            when (name) {
                "hook" -> builder(args!![0] as Executable)
                "log" -> null
                else -> error(name)
            }
        }
    }

    @After
    fun releaseFramework() {
        XposedHelpers.moduleInst = previousModule
        MainModule.mPrefs.clear()
        val field = SystemUIStatusBarHooks::class.java.getDeclaredField("layoutRuntimeState").apply {
            isAccessible = true
        }
        field.get(SystemUIStatusBarHooks)?.let { PreferenceObserverRegistry.unregisterPreferenceObserver(it) }
        field.set(SystemUIStatusBarHooks, null)
    }

    @Test
    fun swappedShadeRoutingUsesTheOriginalTouchSideForTheEntireGesture() {
        SystemUIControlCenterHooks.SwitchCCAndNotificationHook(ready)
        val manager = ControlPanelWindowManager()
        val bar = MiuiPhoneStatusBarView(context).apply { layout(0, 0, 200, 40) }
        val (dispatchMember, dispatchHook) = installed("dispatchToControlPanel")
        val (barMember, barHook) = installed("handleEvent")
        fun dispatch(event: MotionEvent, width: Float): Boolean =
            dispatchHook.intercept(interfaceProxy(XposedInterface.Chain::class.java) { name, args ->
                when (name) {
                    "getExecutable" -> dispatchMember
                    "getThisObject" -> manager
                    "getArg" -> if (args!![0] == 0) event else width
                    "proceed" -> error("Native right-side dispatch must be replaced when swapping sides")
                    else -> error(name)
                }
            }) as Boolean
        bar.dispatchToControlPanel = { event, width -> dispatch(event, width) }
        fun handle(action: Int, x: Float): Boolean {
            val event = MotionEvent.obtain(0, 0, action, x, 5f, 0)
            return try {
                barHook.intercept(interfaceProxy(XposedInterface.Chain::class.java) { name, args ->
                    when (name) {
                        "getExecutable" -> barMember
                        "getThisObject" -> bar
                        "getArg" -> event
                        "proceed" -> {
                            assertNull(args)
                            bar.handleEvent(event)
                        }
                        else -> error(name)
                    }
                }) as Boolean
            } finally { event.recycle() }
        }
        assertTrue(handle(MotionEvent.ACTION_DOWN, 30f))
        assertEquals(30f, manager.downX, 0f)
        assertTrue(handle(MotionEvent.ACTION_MOVE, 170f))
        assertTrue(handle(MotionEvent.ACTION_CANCEL, 170f))
        assertFalse(bar.mMotionToControlCenter)
        assertFalse(handle(MotionEvent.ACTION_DOWN, 170f))
        assertFalse(handle(MotionEvent.ACTION_MOVE, 30f))
        assertFalse(handle(MotionEvent.ACTION_UP, 30f))
        assertEquals(3, manager.windowView!!.dispatches)
        bar.mUseControlCenter = false
        assertFalse(handle(MotionEvent.ACTION_DOWN, 30f))
        val window = requireNotNull(manager.windowView)
        assertEquals(3, window.dispatches)
        assertEquals(7, bar.nativeEvents)
        bar.mUseControlCenter = true

        fun assertShadeReceivesGesture(reason: String) {
            val before = bar.nativeEvents
            assertFalse(reason, handle(MotionEvent.ACTION_DOWN, 30f))
            assertFalse(bar.mMotionToControlCenter)
            assertFalse(handle(MotionEvent.ACTION_MOVE, 170f))
            assertFalse(handle(MotionEvent.ACTION_UP, 170f))
            assertEquals(before + 3, bar.nativeEvents)
        }

        manager.added = false
        assertShadeReceivesGesture("Window not added")
        assertEquals(3, window.dispatches)
        manager.added = true
        window.acceptsMotion = false
        assertShadeReceivesGesture("Plugin declines the down event")
        assertEquals(4, window.dispatches)
        manager.windowView = null
        assertShadeReceivesGesture("Plugin window unavailable")
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 30f, 5f, 0)
        try {
            assertFalse(dispatch(down, 200f))
        } finally { down.recycle() }

        manager.windowView = window
        window.acceptsMotion = true
        assertTrue(handle(MotionEvent.ACTION_DOWN, 30f))
        assertTrue(handle(MotionEvent.ACTION_UP, 170f))
        assertFalse(bar.mMotionToControlCenter)
        assertEquals(6, window.dispatches)
    }

    @Test
    fun clearingAnEmptyMobileStateDoesNotAllocateADigitalView() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val owner = MobileView(context)
        applyMobileState(owner, null)
        assertEquals(1, owner.signalContainer.childCount)
        assertNull(owner.findViewWithTag<TextView>("digitalSignalView"))
    }

    @Test
    fun clearingAndRestoringMobileStateReusesItsDigitalView() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val owner = MobileView(context)
        applyMobileState(owner, MobileState())
        val original = requireNotNull(owner.findViewWithTag<TextView>("digitalSignalView"))
        applyMobileState(owner, null)
        assertEquals(View.GONE, original.visibility)
        repeat(3) { applyMobileState(owner, MobileState()) }
        assertSame(original, owner.findViewWithTag("digitalSignalView"))
        assertEquals(2, owner.signalContainer.childCount)
        assertEquals(View.VISIBLE, original.visibility)
    }

    @Test
    fun nestedMobileViewUpdatesDoNotShareInitializationState() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val first = MobileView(context)
        val second = MobileView(context)
        applyMobileState(first, MobileState()) { applyMobileState(second, MobileState()) }
        assertNotNull(first.findViewWithTag<TextView>("digitalSignalView"))
        assertNotNull(second.findViewWithTag<TextView>("digitalSignalView"))
        assertEquals(2, first.signalContainer.childCount)
        assertEquals(2, second.signalContainer.childCount)
    }

    @Test
    fun anUnmeasuredSignalDoesNotDisplayAFabricatedZeroDbm() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val owner = MobileView(context)
        applyMobileState(owner, MobileState())
        assertEquals("—", owner.findViewWithTag<TextView>("digitalSignalView").text.toString())
        assertEquals("—", formatDigitalSignalLabel(CellInfo.UNAVAILABLE, false))
        assertEquals("-93dBm", formatDigitalSignalLabel(-93, false))
    }

    @Test
    fun digitalSignalCombinesOnlyTheVisibleMappedPairAndReflowsOnPreferenceChanges() {
        val key = "system_statusbar_mobile_digital_signal_in2rows"
        MainModule.mPrefs.put(key, true)
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val (member, hook) = installed("setMobileIcons")
        val subscriptions = shadowOf(context.getSystemService(SubscriptionManager::class.java)!!)
        val first = MobileState().apply { subId = 20 }
        val second = MobileState().apply { subId = 31 }
        val owner = MobileView(context)
        fun bind(vararg states: MobileState) {
            hook.beforeHook(before(member, this, arrayOf("mobile", states.toList())))
            applyMobileState(owner, first)
        }
        try {
            subscriptions.setActiveSubscriptionInfos()
            bind(first, second)
            assertTrue(first.visible && second.visible)
            val view = requireNotNull(owner.findViewWithTag<TextView>("digitalSignalView"))
            assertEquals(1, view.maxLines)
            subscriptions.setActiveSubscriptionInfos(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(20).setSimSlotIndex(0).buildSubscriptionInfo(),
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(31).setSimSlotIndex(1).buildSubscriptionInfo()
            )
            first.visible = false
            bind(first, second)
            assertTrue(second.visible)
            first.visible = true
            bind(second, first)
            assertTrue(first.visible)
            assertFalse(second.visible)
            assertEquals("—\n—", view.text.toString())
            assertEquals(2, view.maxLines)

            val (status, sample) = installed("onMobileStatusChanged")
            fun update(id: Int, dbm: Int?) {
                val info = ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(id).buildSubscriptionInfo()
                val listener = SignalController(info).Callback()
                sample.beforeHook(before(status, listener, arrayOf(true, SignalStatus(dbm?.let(::Strength)))))
            }
            update(second.subId, -101)
            update(first.subId, -83)
            applyMobileState(owner, first)
            assertEquals("-83dBm\n-101dBm", view.text.toString())
            update(first.subId, null)
            applyMobileState(owner, first)
            assertEquals("—\n-101dBm", view.text.toString())

            second.visible = true
            MainModule.mPrefs.put(key, false)
            PreferenceObserverRegistry.handlePreferenceChanged(key)
            bind(first, second)
            assertTrue(second.visible)
            assertEquals("—", view.text.toString())
            assertEquals(1, view.maxLines)
            MainModule.mPrefs.put(key, true)
            PreferenceObserverRegistry.handlePreferenceChanged(key)
            bind(first, second)
            assertEquals(2, view.maxLines)
            bind(first)
            assertEquals(1, view.maxLines)
            assertEquals("—", view.text.toString())
            assertSame(view, owner.findViewWithTag("digitalSignalView"))
        } finally {
            subscriptions.setActiveSubscriptionInfos()
        }
    }

    @Test
    fun digitalSignalCanStartInSingleRowModeAndEnablePairingLater() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val (member, hook) = installed("setMobileIcons")
        val subscriptions = shadowOf(context.getSystemService(SubscriptionManager::class.java)!!)
        val first = MobileState().apply { subId = 20 }
        val second = MobileState().apply { subId = 31; dataConnected = true; activityIn = true; showName = "5G" }
        fun bind() = hook.beforeHook(before(member, this, arrayOf("mobile", listOf(first, second))))
        try {
            subscriptions.setActiveSubscriptionInfos(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(20).setSimSlotIndex(0).buildSubscriptionInfo(),
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(31).setSimSlotIndex(1).buildSubscriptionInfo()
            )
            bind()
            assertTrue(second.visible)
            assertFalse(first.dataConnected)
            val key = "system_statusbar_mobile_digital_signal_in2rows"
            MainModule.mPrefs.put(key, true)
            PreferenceObserverRegistry.handlePreferenceChanged(key)
            bind()
            assertFalse(second.visible)
            assertTrue(first.dataConnected && first.activityIn)
            assertEquals("5G", first.showName)
        } finally {
            subscriptions.setActiveSubscriptionInfos()
        }
    }

    @Test
    fun cutoutPlacementAndDarknessChangesKeepOneNativeTintedDigitalView() {
        SystemUIStatusBarHooks.StatusBarDigitalSignalHook(ready)
        val owner = MobileView(context)
        owner.mMobileTypeSingle.setTextColor(Color.RED)
        applyMobileState(owner, MobileState())
        val digital = requireNotNull(owner.findViewWithTag<TextView>("digitalSignalView"))
        assertEquals(Color.RED, digital.currentTextColor)
        val (dripMember, dripHook) = installed("setDripEnd")
        repeat(3) {
            owner.mMobile.visibility = View.VISIBLE
            dripHook.afterHook(before(dripMember, owner, arrayOf(true)))
            assertEquals(View.GONE, owner.mMobile.visibility)
        }
        owner.mMobileTypeSingle.setTextColor(Color.BLUE)
        val (darkMember, darkHook) = installed("applyDarknessInternal")
        darkHook.afterHook(before(darkMember, owner, emptyArray()))
        assertEquals(Color.BLUE, digital.currentTextColor)
        assertEquals(2, owner.signalContainer.childCount)
    }

    @Test
    fun actionBarColorIsOwnedByItsWindow() {
        val first = Robolectric.buildActivity(Activity::class.java).setup()
        val second = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val firstWindow = first.get().window
            val secondWindow = second.get().window
            val expected = XposedHelpers.callMethod(SystemStatusBarBackgroundHooks,
                "getActionBarColor", secondWindow, Color.BLUE)
            assertNotEquals(Color.RED, expected)
            SystemStatusBarBackgroundHooks.hookWindowDecor(
                WindowDecor(first.get()), ColorDrawable(Color.RED))
            assertEquals(Color.RED, XposedHelpers.callMethod(SystemStatusBarBackgroundHooks,
                "getActionBarColor", firstWindow, Color.BLUE))
            assertEquals(expected, XposedHelpers.callMethod(SystemStatusBarBackgroundHooks,
                "getActionBarColor", secondWindow, Color.BLUE))
        } finally {
            first.pause().stop().destroy()
            second.pause().stop().destroy()
        }
    }

    @Test
    fun fatalWindowThemeFailuresPropagateAfterExactlyOneOriginalCall() {
        SystemStatusBarBackgroundHooks.StatusBarBackgroundHook(ready)
        val (member, hook) = installed("generateLayout")
        val fatal = InternalError("window theme")
        val failingContext = object : ContextWrapper(context) {
            var fail = false
            override fun getTheme(): Resources.Theme = if (fail) throw fatal else super.getTheme()
        }
        val window = member.declaringClass.getConstructor(Context::class.java).newInstance(failingContext)
        XposedHelpers.setIntField(window, "mStatusBarColor", Color.BLUE)
        failingContext.fail = true
        var originalCalls = 0
        val chain = interfaceProxy(XposedInterface.Chain::class.java) { name, _ ->
            when (name) {
                "getThisObject" -> window
                "proceed" -> { originalCalls++; null }
                else -> error(name)
            }
        }
        assertSame(fatal, assertThrows(InternalError::class.java) { hook.intercept(chain) })
        assertEquals(1, originalCalls)
    }

    private fun applyMobileState(owner: MobileView, state: MobileState?, nested: () -> Unit = {}) {
        val (member, hook) = installed("applyMobileState")
        val callback = before(member, owner, arrayOf(state))
        hook.beforeHook(callback)
        owner.mState = state
        nested()
        hook.afterHook(callback)
    }

    private fun installed(name: String): Map.Entry<Executable, MethodHook> =
        hooks.entries.single { it.key.name == name }

    private fun before(member: Executable, owner: Any, args: Array<Any?>): BeforeHookCallback =
        BeforeHookCallback(interfaceProxy(XposedInterface.Chain::class.java) { name, values ->
            when (name) {
                "getExecutable" -> member
                "getThisObject" -> owner
                "getArgs" -> args.toList()
                "getArg" -> args[values!![0] as Int]
                else -> error(name)
            }
        })

    private fun builder(member: Executable) = object : XposedInterface.HookBuilder {
        override fun setPriority(priority: Int): XposedInterface.HookBuilder = this
        override fun setExceptionMode(mode: XposedInterface.ExceptionMode): XposedInterface.HookBuilder = this
        override fun setId(id: String?): XposedInterface.HookBuilder = this
        override fun intercept(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
            hooks[member] = hooker as MethodHook
            return interfaceProxy(XposedInterface.HookHandle::class.java) { _, _ -> null }
        }
    }


    private class SignalController(@JvmField val mSubscriptionInfo: SubscriptionInfo) {
        inner class Callback
    }

    private class SignalStatus(@JvmField val signalStrength: Strength?)
    private class Strength(val dbm: Int)

    private class MobileState {
        @JvmField var visible = true
        @JvmField var airplane = false
        @JvmField var subId = 1
        @JvmField var dataConnected = false
        @JvmField var showName = ""
        @JvmField var activityIn = false
        @JvmField var activityOut = false
    }

    private class WindowDecor(@JvmField val mActivity: Activity)

    private class MobileView(context: Context) : LinearLayout(context) {
        @JvmField var mState: MobileState? = null
        @JvmField val mMobile = ImageView(context)
        @JvmField val mMobileTypeSingle = TextView(context)
        val signalContainer = FrameLayout(context).apply { addView(mMobile) }
        init { addView(signalContainer) }
    }
}
