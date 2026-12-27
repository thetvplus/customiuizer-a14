package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NotificationShadeBindingTest {
    private val context = RuntimeEnvironment.getApplication()

    class Header {
        @JvmField var mShortCut: View? = null
        fun updateShortCutVisibility() = Unit
        fun updateShortCutVisibility(enabled: Boolean) = enabled
    }

    open class Decor(context: Context) : View(context) {
        var requested: Pair<Boolean, Boolean>? = null
        fun setVisible(visible: Boolean, animate: Boolean) { requested = visible to animate }
    }

    class Empty(context: Context) : Decor(context)
    class Stack {
        @JvmField var mEmptyShadeView: Empty? = null
        fun updateEmptyShadeView(text: Int, footer: Int, icon: Int) = Unit
    }
    class Controller { fun updateShowEmptyShadeView() = Unit }

    @Test fun missingOwnerDataFallsThroughAndReplacedViewIsReadFromHost() {
        val entry = SystemUINotificationHooks.hiddenViewHook(Header::class.java, "updateShortCutVisibility", "mShortCut")!!
        assertEquals(0, entry.first.parameterCount)
        val owner = Header()
        val native = LauncherGestureChain(owner)
        assertSame(native.result, entry.second.intercept(native))
        repeat(2) {
            val view = object : View(context) {
                var writes = 0
                override fun setVisibility(visibility: Int) { writes++; super.setVisibility(visibility) }
            }
            owner.mShortCut = view
            val chain = LauncherGestureChain(owner)
            repeat(2) { entry.second.intercept(chain) }
            assertEquals(0, chain.calls)
            assertEquals(View.GONE, view.visibility)
            assertEquals(1, view.writes)
        }
        assertNull(SystemUINotificationHooks.hiddenViewHook(Header::class.java, "missing", "mShortCut"))
    }

    @Test fun inflationHidesWithoutRewritingArgumentsAndControllerDoesNotStartAnAnimation() {
        val entries = SystemUINotificationHooks.emptyShadeHooks(Stack::class.java, Controller::class.java)
        val stack = Stack()
        val view = Empty(context)
        view.setOnClickListener { fail("empty shade click") }
        stack.mEmptyShadeView = view
        val chain = LauncherGestureChain(stack)
        entries.single { it.first.name == "updateEmptyShadeView" }.second.intercept(chain)
        assertEquals(false to false, view.requested)
        assertFalse(view.hasOnClickListeners())
        assertEquals(0, chain.calls)
        val show = LauncherGestureChain()
        entries.single { it.first.name == "updateShowEmptyShadeView" }.second.intercept(show)
        assertEquals(0, show.calls)
        assertEquals(1, SystemUINotificationHooks.emptyShadeHooks(Stack::class.java, null).size)
    }
}
