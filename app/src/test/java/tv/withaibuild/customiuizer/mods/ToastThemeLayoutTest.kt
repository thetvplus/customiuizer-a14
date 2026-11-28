package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ToastThemeLayoutTest {
    private val base: Context = RuntimeEnvironment.getApplication()
    private val themedFrame = InsetDrawable(ColorDrawable(Color.MAGENTA), 2, 36, 2, 6)
    private var baseOffset = 8
    private val context = object : ContextWrapper(base) {
        private val res = object : Resources(base.assets, base.resources.displayMetrics, base.resources.configuration) {
            override fun getIdentifier(name: String, defType: String?, defPackage: String?): Int = when {
                name == "text" && defPackage == "com.android.systemui" -> android.R.id.text1
                name == "toast_frame" && defPackage == "android" -> FRAME
                name == "TextAppearance.Toast" && defPackage == "android" -> android.R.style.TextAppearance
                name == "toast_y_offset" && defPackage == "android" -> BASE_OFFSET
                name == "toast_y_offset_new" && defPackage == "com.android.systemui" -> MATERIAL_OFFSET
                else -> super.getIdentifier(name, defType, defPackage)
            }
            override fun getDrawable(id: Int, theme: Theme?): Drawable =
                if (id == FRAME) themedFrame else super.getDrawable(id, theme)
            override fun getDimensionPixelSize(id: Int): Int = when (id) {
                BASE_OFFSET -> baseOffset
                MATERIAL_OFFSET -> 92
                else -> super.getDimensionPixelSize(id)
            }
        }
        override fun getResources() = res
    }

    private fun root(withText: Boolean = true) = FrameLayout(context).apply {
        if (withText) addView(TextView(context).apply { id = android.R.id.text1 })
    }

    // Model the two ROM writes: the factory returns a view, then the blur stub schedules
    // a replacement on its first layout. Dispatch the callbacks prepared by production.
    class Host(val view: View, @JvmField val mSupportMiBlur: Boolean, val plugin: Boolean = false) {
        fun isPluginToast() = plugin
        @Suppress("UNUSED_PARAMETER")
        fun createToast(context: Context, text: CharSequence, pkg: String, user: Int, orientation: Int) = this
        @Suppress("UNUSED_PARAMETER")
        fun onUIModeChange(dark: Boolean) {}
        @Suppress("UNUSED_PARAMETER")
        fun updateToastViewShadow(view: View) {}
        fun getYOffset(): Int? = 100
        var blurRegistrations = 0
        @Suppress("UNUSED_PARAMETER")
        fun addBlur(view: View, context: Context, custom: Boolean) {
            blurRegistrations++
            view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (!custom) v.background = ColorDrawable(Color.GRAY)
            }
        }
    }

    private class Dispatch(withBlur: Boolean = true) {
        private val host = Host::class.java
        private val hooks = SystemUIToastPresentation.prepareThemeHooks(host, host, host, host.takeIf { withBlur })
            .associate { (method, callback) -> method.name to callback }

        fun call(owner: Host, method: String, args: List<Any?> = emptyList(), native: () -> Any?): Any? {
            val hook = hooks[method] ?: return native()
            val chain = Proxy.newProxyInstance(XposedInterface.Chain::class.java.classLoader,
                arrayOf(XposedInterface.Chain::class.java)) { _, called, values ->
                when (called.name) {
                    "getThisObject" -> owner
                    "getArg" -> args[values!![0] as Int]
                    "proceed" -> native()
                    else -> error(called.name)
                }
            } as XposedInterface.Chain
            return hook.intercept(chain)
        }
    }

    @Test fun ordinaryThemeSurvivesFirstLayoutWithAndWithoutSystemUiMaterial() {
        val hooks = Dispatch()
        for (material in listOf(true, false)) {
            val view = root()
            view.background = if (material) ColorDrawable(Color.BLUE) else themedFrame
            val toast = Host(view, material)
            assertSame(toast, hooks.call(toast, "createToast") { toast })
            hooks.call(toast, "addBlur", listOf(view, context, false)) { toast.addBlur(view, context, false) }
            view.layout(0, 0, 200, 100)
            assertSame(themedFrame, view.background)
            assertEquals(36, view.paddingTop)
            assertEquals(0, toast.blurRegistrations)
        }
    }

    @Test fun pluginAndUnresolvedTextKeepNativeBlurAndPosition() {
        val hooks = Dispatch()
        for (toast in listOf(Host(root(), true, plugin = true), Host(root(false), true))) {
            val view = toast.view
            hooks.call(toast, "createToast") { toast }
            hooks.call(toast, "addBlur", listOf(view, context, false)) { toast.addBlur(view, context, false) }
            view.layout(0, 0, 200, 100)
            assertEquals(1, toast.blurRegistrations)
            assertEquals(Color.GRAY, (view.background as ColorDrawable).color)
            assertEquals(100, hooks.call(toast, "getYOffset") { 100 })
        }
    }

    @Test fun themedMaterialUsesCurrentNativePlainOffsetEvenWithoutTheBlurStub() {
        val hooks = Dispatch(withBlur = false)
        val toast = Host(root(), true)
        hooks.call(toast, "createToast") { toast }
        assertSame(themedFrame, toast.view.background)
        assertEquals(8, hooks.call(toast, "getYOffset") { 100 })
        baseOffset = 24
        assertEquals(24, hooks.call(toast, "getYOffset") { 116 })
        assertEquals(50, hooks.call(toast, "getYOffset") { 50 })
    }

    companion object {
        private const val FRAME = 0x7f02fff0
        private const val BASE_OFFSET = 0x7f07fff1
        private const val MATERIAL_OFFSET = 0x7f07fff2
    }
}
