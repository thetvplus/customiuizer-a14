package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.app.Application
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.reflect.Executable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AdbInstallFailureHooksTest {
    open class Installer : Activity() {
        var allowFinish = true
        var finishes = 0
        override fun finish() {
            finishes++
            if (allowFinish) super.finish()
        }
    }
    class OtherPage : Installer()

    private val prefs = PrefMap().apply { put(AdbInstallFailureHooks.KEY, true) }
    private val hook = AdbInstallFailureHooks.afterCreate(Installer::class.java, prefs)

    private fun failure(method: String = "j0", authority: String = "guard", owner: String = Installer::class.java.name) =
        IllegalArgumentException("Unknown authority $authority").apply {
            stackTrace = arrayOf(
                StackTraceElement("android.content.ContentResolver", "call", null, 1),
                StackTraceElement("android.content.ContentResolver", "call", null, 2),
                StackTraceElement(owner, method, null, 3),
            )
        }

    @Test fun aMissingProviderEndsTheNativePageOnlyOnceForBothRomVariants() {
        for (method in listOf("j0", "k0")) {
            val controller = Robolectric.buildActivity(Installer::class.java).setup()
            val page = controller.get()
            val chain = Call(page, failure(method))
            assertNull(hook.intercept(chain))
            assertEquals(1, chain.calls)
            assertEquals(1, page.finishes)
            assertTrue(page.isFinishing)
            assertEquals(Activity.RESULT_CANCELED, org.robolectric.Shadows.shadowOf(page).resultCode)
            controller.pause().stop().destroy()
        }
    }

    @Test fun normalConfirmationAndUnrelatedFailuresRetainTheOriginalOutcome() {
        val controller = Robolectric.buildActivity(Installer::class.java).setup()
        val page = controller.get()
        val success = Call(page)
        assertNull(hook.intercept(success))
        assertEquals(1, success.calls)
        for (error in listOf(
            failure(authority = "other"), failure(method = "other"), failure(owner = "other.Page"),
            failure().apply { stackTrace = stackTrace.drop(2).toTypedArray() },
            SecurityException("Unknown authority guard"), OutOfMemoryError(),
        )) assertPropagates(page, error)
        val other = Robolectric.buildActivity(OtherPage::class.java).setup()
        assertPropagates(other.get(), failure())
        assertEquals(0, other.get().finishes)
        other.pause().stop().destroy()
        prefs.put(AdbInstallFailureHooks.KEY, false)
        assertPropagates(page, failure())
        assertEquals(0, page.finishes)
        assertFalse(page.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test fun aFailedFinishCannotHideTheOriginalException() {
        val controller = Robolectric.buildActivity(Installer::class.java).setup()
        val page = controller.get().apply { allowFinish = false }
        assertPropagates(page, failure())
        assertEquals(1, page.finishes)
        assertFalse(page.isFinishing)
        controller.pause().stop().destroy()
    }

    private fun assertPropagates(owner: Any, error: Throwable) {
        val chain = Call(owner, error)
        assertSame(error, assertThrows(Throwable::class.java) { hook.intercept(chain) })
        assertEquals(1, chain.calls)
    }

    private class Call(private val page: Any, private val error: Throwable? = null) : XposedInterface.Chain {
        var calls = 0
        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject() = page
        override fun getArgs(): List<Any?> = error("must not copy arguments")
        override fun getArg(index: Int): Any? = error("unused")
        override fun proceed(): Any? { calls++; error?.let { throw it }; return null }
        override fun proceed(args: Array<Any?>): Any? = error("unused")
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
