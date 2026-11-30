package tv.withaibuild.customiuizer.mods.volume

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.widget.FrameLayout
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SideVolumeWindowBlurTest {
    class WindowBackground(@JvmField var mBlurRadius: Int) : ColorDrawable() {
        fun setBlurRadius(radius: Int) { mBlurRadius = radius }
    }

    class Renderer {
        companion object {
            lateinit var method: Method
            var hook: MethodHook? = null

            @JvmStatic fun render(view: View, context: Context, expanded: Boolean, large: Boolean) {
                check(view.context === context && !expanded && !large)
                val chain = Call(method, null, listOf(view, context, expanded, large)) {
                    view.background = WindowBackground(100)
                    null
                }
                val installed = hook
                if (installed == null) chain.proceed() else installed.intercept(chain)
            }

            @JvmStatic fun blurOpened(context: Context) =
                context.getSharedPreferences("volume-test", Context.MODE_PRIVATE).getBoolean("miBlur", false)
        }
    }

    class Motion(context: Context) {
        @JvmField val mTempColumnContainer = FrameLayout(context)
        @JvmField val mDialogContentView = FrameLayout(context)
        @JvmField val mRingerButton = View(context)
        @JvmField val mDndButton = View(context)
        @JvmField var mTempColumnAttachListener: View.OnAttachStateChangeListener? =
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) = Unit
            }
        val targets = listOf(mTempColumnContainer, mDialogContentView, mRingerButton, mDndButton)
    }

    class DialogView(context: Context) : FrameLayout(context) {
        @JvmField val mMotion = Motion(context)
        init { mMotion.targets.forEach(::addView) }
    }

    class Dialog(context: Context) {
        @JvmField val mDialogView = DialogView(context)
        @JvmField var mExpanded = false

        fun updateExpandedH(expanded: Boolean, fromDismiss: Boolean, force: Boolean) {
            if (mExpanded == expanded && !force) return
            mExpanded = expanded
            val motion = mDialogView.mMotion
            motion.mTempColumnContainer.background = ColorDrawable(if (expanded) Color.BLUE else Color.DKGRAY)
            if (expanded) motion.mDialogContentView.background = ColorDrawable(Color.TRANSPARENT)
            motion.mRingerButton.background = ColorDrawable(Color.TRANSPARENT)
            motion.mDndButton.background = ColorDrawable(Color.TRANSPARENT)
        }
    }

    @Test fun middleAndBoundaryPercentagesSurviveRefolding() {
        for (percent in listOf(1, 50, 99)) checkRefolding(percent)
    }

    private fun checkRefolding(percent: Int) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val dialog = Dialog(activity)
            val panel = dialog.mDialogView
            val motion = panel.mMotion
            val temp = motion.mTempColumnContainer
            activity.setContentView(panel)
            assertTrue(temp.isAttachedToWindow)
            val bool = Boolean::class.javaPrimitiveType!!
            val render = Renderer::class.java.getDeclaredMethod("render", View::class.java, Context::class.java, bool, bool)
            val miBlur = Renderer::class.java.getDeclaredMethod("blurOpened", Context::class.java)
            val update = Dialog::class.java.getDeclaredMethod("updateExpandedH", bool, bool, bool)
            val entries = mutableListOf<Pair<Method, MethodHook>>()
            SideVolumeWindowBlur.prepare(render, WindowBackground::class.java, percent, Dialog::class.java, miBlur, entries)
            val hooks = entries.toMap()
            Renderer.method = render
            Renderer.hook = hooks.getValue(render)
            fun call(method: Method, owner: Any?, vararg args: Any?) {
                val chain = Call(method, owner, args.toList())
                val hook = hooks[method]
                if (hook == null) chain.proceed() else hook.intercept(chain)
                assertTrue(chain.called)
            }
            fun transition(expanded: Boolean, force: Boolean = false) =
                call(update, dialog, expanded, false, force)
            fun radius(view: View) = (view.background as? WindowBackground)?.mBlurRadius

            for (view in motion.targets) Renderer.render(view, activity, false, false)
            assertEquals(percent, radius(temp))
            transition(true)
            assertEquals(Color.BLUE, (temp.background as ColorDrawable).color)
            transition(false)
            assertEquals("temporary column after refolding", percent, radius(temp))
            for (view in motion.targets) assertEquals(percent, radius(view))
            val restored = temp.background
            transition(false)
            assertSame(restored, temp.background)
            val content = motion.mDialogContentView.background
            transition(false, force = true)
            assertSame("retain the correctly scaled drawable", content, motion.mDialogContentView.background)
            val failure = IllegalStateException("native transition failed")
            val beforeFailure = temp.background
            val failed = Call(update, dialog, listOf(false, false, true)) { throw failure }
            assertSame(failure, assertThrows(IllegalStateException::class.java) {
                hooks.getValue(update).intercept(failed)
            })
            assertSame(beforeFailure, temp.background)

            val prefs = activity.getSharedPreferences("volume-test", Context.MODE_PRIVATE)
            prefs.edit().putBoolean("miBlur", true).commit()
            transition(false, force = true)
            assertNull(radius(temp))
            prefs.edit().clear().commit()
            val registered = motion.mTempColumnAttachListener
            motion.mTempColumnAttachListener = null
            transition(false, force = true)
            assertNull(radius(temp))
            motion.mTempColumnAttachListener = registered
            panel.removeView(motion.mDndButton)
            transition(false, force = true)
            assertEquals(percent, radius(temp))
            assertNull(radius(motion.mDndButton))
        } finally {
            Renderer.hook = null
            controller.pause().stop().destroy()
        }
    }

    private class Call(
        val method: Method, val owner: Any?, val arguments: List<Any?>,
        val native: () -> Any? = { method.invoke(owner, *arguments.toTypedArray()) }
    ) : XposedInterface.Chain {
        var called = false
        override fun getExecutable() = method
        override fun getThisObject() = owner
        override fun getArgs() = arguments
        override fun getArg(index: Int) = arguments[index]
        override fun proceed(): Any? {
            check(!called)
            called = true
            return native()
        }
        override fun proceed(args: Array<Any>): Any? = error("original arguments required")
        override fun proceedWith(target: Any): Any? = error("unused")
        override fun proceedWith(target: Any, args: Array<Any>): Any? = error("unused")
    }
}
