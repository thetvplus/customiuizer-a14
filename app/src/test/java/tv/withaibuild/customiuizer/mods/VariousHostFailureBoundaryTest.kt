package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Message
import android.provider.Settings
import com.android.incallui.InCallPresenter as Presenter
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.testsupport.repositorySource
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VariousHostFailureBoundaryTest {
    private val saved = Various.variousConfig

    @Before fun enableCallbacks() {
        Various.variousConfig = saved.copy(showCallUi = 2, callUiBrightType = 3, callUiBrightVal = 45)
    }

    @After fun restore() { Various.variousConfig = saved }

    private fun hooks(): List<MethodHook> = listOf(Various.batteryTemperatureHook("owner"),
        Various.CallUiHook(), Various.inCallBrightnessHook(javaClass.classLoader!!))

    @Test fun nativeFailureDoesNotReadIncompleteOwners() {
        for (hook in hooks()) {
            val error = IllegalStateException("native failure")
            val chain = Chain(nativeFailure = error)
            assertSame(error, assertThrows(IllegalStateException::class.java) { hook.intercept(chain) })
            assertEquals(1, chain.calls); assertEquals(0, chain.ownerReads); assertEquals(0, chain.argReads)
        }
    }
    @Test fun nativeFatalRetainsIdentityWithoutModuleWork() {
        for (hook in hooks()) {
            val error = OutOfMemoryError("native fatal"); val chain = Chain(nativeFailure = error)
            assertSame(error, assertThrows(OutOfMemoryError::class.java) { hook.intercept(chain) })
            assertEquals(1, chain.calls); assertEquals(0, chain.ownerReads)
        }
    }
    @Test fun ordinaryModuleFailureRetainsNativeResult() {
        for (hook in hooks()) {
            val chain = Chain(ownerFailure = IllegalStateException("owner unavailable"))
            assertSame(chain.result, hook.intercept(chain)); assertEquals(1, chain.calls)
        }
    }
    @Test fun moduleFatalEscapes() {
        for (hook in hooks()) {
            val error = OutOfMemoryError("module fatal"); val chain = Chain(ownerFailure = error)
            assertSame(error, assertThrows(OutOfMemoryError::class.java) { hook.intercept(chain) })
            assertEquals(1, chain.calls)
        }
    }
    @Test fun wrappedModuleFatalEscapesUnwrapped() {
        for (hook in hooks()) {
            val error = OutOfMemoryError("wrapped fatal")
            val chain = Chain(ownerFailure = InvocationTargetException(error))
            assertSame(error, assertThrows(OutOfMemoryError::class.java) { hook.intercept(chain) })
            assertEquals(1, chain.calls)
        }
    }
    private fun withCallUi(test: (XposedInterface.Hooker, XposedInterface.Hooker) -> Unit) {
        val previous = MainModule.mPrefs.getAll()
        try {
            MainModule.mPrefs.replaceSnapshot(mapOf("various_showcallui" to "2"))
            withPackageHooks(javaClass.classLoader!!, install = {
                assertTrue(Various.ShowCallUIHook(it).isActive)
            }) { installed ->
                val start = Presenter::class.java.getDeclaredMethod("startUi", Presenter.InCallState::class.java)
                val show = Presenter::class.java.getDeclaredMethod("showInCall", Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType)
                assertEquals(setOf(start, show), installed.keys)
                test(installed.getValue(start), installed.getValue(show))
            }
        } finally { MainModule.mPrefs.replaceSnapshot(previous) }
    }

    @Test fun onlyNativeStateOverloadIsHookedAndDefaultStopsTheInstalledCallback() = withCallUi { hook, _ ->
        for (mode in listOf("2", "0", "2")) {
            MainModule.mPrefs.replaceSnapshot(mapOf("various_showcallui" to mode))
            ModuleHelper.handlePreferenceChanged("pref_key_various_showcallui")
            val owner = Presenter(RuntimeEnvironment.getApplication())
            val chain = Chain(owner = owner)
            assertEquals(true, hook.intercept(chain))
            assertEquals(1, chain.calls)
            assertEquals(if (mode == "2") 1 else 0, owner.shows)
            assertEquals(owner.shows, owner.mStatusBarNotifier.cancels)
        }
    }

    @Test fun nativeLaunchOnlyConsumesItsOwnStartAndDoesNotCancelTheNativeNotification() = withCallUi { start, show ->
        val owner = Presenter(RuntimeEnvironment.getApplication())
        val other = Presenter(owner.mContext)
        fun nativeShow(presenter: Presenter) {
            val call = Chain(owner = presenter, result = null, native = { presenter.showInCall(false, false) })
            show.intercept(call)
            assertEquals(1, call.calls)
        }
        val incoming = Chain(owner = owner, native = { nativeShow(owner) })
        assertEquals(true, start.intercept(incoming))
        assertEquals(1, incoming.calls)
        assertEquals(1, owner.shows)
        assertEquals(0, owner.mStatusBarNotifier.cancels)
        // An independent launch, including one inside another presenter's call, must not mask the next notification.
        nativeShow(owner)
        assertEquals(true, start.intercept(Chain(owner = owner, native = { nativeShow(other) })))
        assertEquals(3, owner.shows)
        assertEquals(1, owner.mStatusBarNotifier.cancels)
        assertEquals(1, other.shows)
        val failure = IllegalStateException("native start")
        val failed = Chain(owner = owner, native = { nativeShow(owner); throw failure })
        assertSame(failure, assertThrows(IllegalStateException::class.java) { start.intercept(failed) })
        assertEquals(1, failed.calls)
        assertEquals(true, start.intercept(Chain(owner = owner)))
        assertEquals(5, owner.shows)
        assertEquals(2, owner.mStatusBarNotifier.cancels)
    }

    @Test fun onlyDesktopModeReadsForegroundAndUnknownForegroundLeavesNativeUiAlone() {
        val app = RuntimeEnvironment.getApplication()
        var queries = 0
        var top: String? = null
        val hook = Various.CallUiHook { queries++; top }
        fun checkCall(mode: Int, expected: Int, state: Presenter.InCallState = Presenter.InCallState.INCOMING) {
            Various.variousConfig = saved.copy(showCallUi = mode)
            val owner = Presenter(app)
            val chain = Chain(owner = owner, state = state)
            assertEquals(true, hook.intercept(chain))
            assertEquals(1, chain.calls)
            assertEquals(expected, owner.shows)
            assertEquals(expected, owner.mStatusBarNotifier.cancels)
        }
        checkCall(2, 1)
        checkCall(3, 0, Presenter.InCallState.OUTGOING)
        val key = "tv.withaibuild.customiuizer.r14.foreground.fullscreen"
        val previous = Settings.Global.getString(app.contentResolver, key)
        try {
            Settings.Global.putInt(app.contentResolver, key, 1)
            checkCall(1, 0)
            Settings.Global.putInt(app.contentResolver, key, 0)
            checkCall(1, 1)
        } finally { Settings.Global.putString(app.contentResolver, key, previous) }
        assertEquals(0, queries)
        checkCall(3, 0)
        top = "example.app"
        checkCall(3, 0)
        top = "com.miui.home"
        checkCall(3, 1)
        top = "com.mi.android.globallauncher"
        checkCall(3, 1)
        assertEquals(4, queries)
    }
    @Test fun unsuccessfulNativeStartCannotShowCallUi() {
        val owner = Presenter(RuntimeEnvironment.getApplication()); val chain = Chain(owner = owner, result = false)
        assertEquals(false, Various.CallUiHook().intercept(chain)); assertEquals(0, owner.shows)
        assertEquals(0, owner.mStatusBarNotifier.cancels); assertEquals(1, chain.calls)
    }
    @Test fun successfulCreationStillAppliesConfiguredBrightness() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val chain = Chain(owner = controller.get(), result = null)
            assertNull(Various.inCallBrightnessHook(javaClass.classLoader!!).intercept(chain))
            assertEquals(.45f, controller.get().window.attributes.screenBrightness, .001f); assertEquals(1, chain.calls)
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun successfulBatteryMessageUpdatesTheCurrentWeakOwner() {
        Robolectric.buildActivity(SecurityCenterViewLifecycleTest.BatteryActivity::class.java).setup().use { activity ->
            activity.get().reading = Intent(Intent.ACTION_BATTERY_CHANGED).putExtra("temperature", 235)
            val fragment = Fragment(activity.get())
            val owner = BatteryOwner(fragment)
            val chain = Chain(owner = owner, result = null)
            assertNull(Various.batteryTemperatureHook("owner").intercept(chain))
            assertEquals("23℃", fragment.preference.text); assertEquals(1, chain.calls)
        }
    }
    @Test fun installedBindingsUseTheTestedCallbacks() {
        val path = "app/src/main/java/tv/withaibuild/customiuizer/mods/Various.kt"
        val source = repositorySource(path)
        assertTrue(source.contains("Message::class.java, batteryTemperatureHook(finalFieldName))"))
        assertTrue(source.contains("Bundle::class.java, inCallBrightnessHook(lpparam.classLoader))"))
        assertTrue(source.contains("Boolean::class.javaPrimitiveType!!, answerCallInHeadUpHook())"))
    }
    class Preference { var text = ""; fun setText(value: CharSequence) { text = value.toString() } }
    class Fragment(private val activity: Activity) {
        val preference = Preference()
        fun getActivity() = activity
        fun findPreference(key: String): Preference { assertEquals("reference_current_temp", key); return preference }
    }
    class BatteryOwner(fragment: Fragment) { @JvmField val owner = java.lang.ref.WeakReference(fragment) }
    private class Chain(val owner: Any = Any(), val result: Any? = true, val state: Presenter.InCallState = Presenter.InCallState.INCOMING,
        val nativeFailure: Throwable? = null, val ownerFailure: Throwable? = null,
        val native: (() -> Unit)? = null) : XposedInterface.Chain {
        var calls = 0; var ownerReads = 0; var argReads = 0
        override fun getExecutable(): Executable = error("No reflective chain access")
        override fun getThisObject(): Any { ownerReads++; ownerFailure?.let { throw it }; return owner }
        override fun getArgs(): List<Any?> = error("No argument copies")
        override fun getArg(index: Int): Any? { argReads++; return if (owner is BatteryOwner) Message.obtain().apply { what = 1 } else state }
        override fun proceed(): Any? { calls++; nativeFailure?.let { throw it }; native?.invoke(); return result }
        override fun proceed(args: Array<Any?>): Any? = error("No rewriting")
        override fun proceedWith(receiver: Any): Any? = error("No receiver rewriting")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("No receiver rewriting")
    }
}
