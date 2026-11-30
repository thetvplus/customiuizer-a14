package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.libxposed.api.XposedInterface
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.volume.SideVolumeMaterial
import java.lang.reflect.Executable
import java.lang.reflect.Method

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VolumePanelRestorationTest {
    private val savedPrefs = MainModule.mPrefs.getAll()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup()
    private val hook = SystemUIControlCenterHooks.VolumeBlurWindowHook()

    @Test
    fun onlySideBlurValuesThatChangeTheNativeMaterialEnableThePlugin() {
        MainModule.mPrefs.replaceSnapshot(emptyMap<String, Any>())
        assertFalse(SystemUIControlCenterHooks.hasControlCenterModifications())
        for ((value, enabled) in listOf(-1 to false, 0 to true, 50 to true, 99 to true, 100 to false, 101 to false)) {
            MainModule.mPrefs.put(SideVolumeMaterial.KEY, value)
            assertEquals("side volume blur $value", enabled, SystemUIControlCenterHooks.hasControlCenterModifications())
        }
        assertEquals(0, SideVolumeMaterial.scaledRadius(10, 0))
        assertEquals(1, SideVolumeMaterial.scaledRadius(10, 1))
        assertEquals(5, SideVolumeMaterial.scaledRadius(10, 50))
        assertEquals(10, SideVolumeMaterial.scaledRadius(10, 100))
    }

    @Test
    fun clearSideBackgroundRestoresItsOwnLayerAndKeepsLaterNativeWrites() {
        val view = View(activity.get())
        val native = ColorDrawable(Color.BLUE)
        view.background = native
        SideVolumeMaterial.setTransparentBackground(view, true)
        val transparent = view.background
        assertEquals(0, transparent.alpha)
        SideVolumeMaterial.setTransparentBackground(view, true)
        assertSame(transparent, view.background)
        SideVolumeMaterial.setTransparentBackground(view, false)
        assertSame(native, view.background)

        SideVolumeMaterial.setTransparentBackground(view, true)
        view.background = null
        SideVolumeMaterial.setTransparentBackground(view, false)
        assertNull(view.background)
    }

    @Test
    fun foldedTempContainerClearsNativeBackgroundAndKeepsTheNextExpandedBackground() {
        val context = activity.get()
        val container = FrameLayout(context)
        val dialog = SideDialog(SideColumn(View(context), View(context)), container)
        val entries = mutableListOf<Pair<Method, MethodHook>>()
        SideVolumeMaterial.prepareTransparentColumnHooks(SideDialog::class.java, SideColumn::class.java, entries)
        val (update, hook) = entries.single { it.first.name == "updateColumnH" }
        val chain = SideColumnChain(dialog, update)
        val folded = ColorDrawable(Color.BLUE)
        val expanded = ColorDrawable(Color.RED)

        container.background = folded
        hook.intercept(chain)
        assertEquals(0, container.background.alpha)
        assertEquals(0, dialog.mTempColumn.slider.background.alpha)

        dialog.mExpanded = true
        container.background = expanded
        hook.intercept(chain)
        assertSame(expanded, container.background)
        assertEquals(Color.GREEN, (dialog.mTempColumn.slider.background as ColorDrawable).color)

        dialog.mExpanded = false
        container.background = folded
        hook.intercept(chain)
        assertEquals(0, container.background.alpha)
        dialog.mExpanded = true
        hook.intercept(chain)
        assertSame(folded, container.background)
        assertEquals(4, chain.proceeds)
    }

    @After
    fun tearDown() {
        MainModule.mPrefs.replaceSnapshot(savedPrefs)
        SystemUIControlCenterHooks.refreshVolumeBlurSnapshot()
        activity.pause().stop().destroy()
    }

    @Test
    fun collapsedDefaultKeepsTheNativeDimmingAndFocusFlags() {
        configure(0, 80)
        val dialog = Dialog(activity.get().window)
        val chain = Chain(dialog)
        hook.intercept(chain)
        assertEquals(1, chain.proceeds)
        assertEquals(0.15f, dialog.mWindow.attributes.dimAmount, 0.001f)
        assertTrue(dialog.mWindow.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(dialog.blurTargets.isEmpty())
    }

    @Test
    fun expandedDefaultKeepsTheNativeBlurAndDimAmount() {
        configure(65, 0)
        val dialog = Dialog(activity.get().window).apply { mExpanded = true }
        hook.intercept(Chain(dialog))
        assertEquals(listOf(1f), dialog.blurTargets)
        assertEquals(0.4f, dialog.mWindow.attributes.dimAmount, 0.001f)
    }

    @Test
    fun returningToCollapsedDefaultClearsOnlyThePreviouslyOwnedBlur() {
        configure(0, 80)
        val dialog = Dialog(activity.get().window).apply { mExpanded = true }
        hook.intercept(Chain(dialog))
        assertEquals(0.8f, dialog.blurTargets.last(), 0.001f)
        dialog.mExpanded = false
        hook.intercept(Chain(dialog))
        assertEquals(0f, dialog.blurTargets.last(), 0.001f)
        assertEquals(0.15f, dialog.mWindow.attributes.dimAmount, 0.001f)
        val count = dialog.blurTargets.size
        hook.intercept(Chain(dialog))
        assertEquals(count, dialog.blurTargets.size)
    }

    @Test
    fun customCollapsedBlurIsAppliedWhenTheNativeStateCollapses() {
        configure(65, 80)
        val dialog = Dialog(activity.get().window)
        hook.intercept(Chain(dialog))
        assertEquals(listOf(0.65f), dialog.blurTargets)
        assertEquals(0f, dialog.mWindow.attributes.dimAmount, 0.001f)
    }

    @Test
    fun aNewWindowWithDefaultValuesDoesNotInheritAnotherWindowsCleanup() {
        configure(0, 80)
        val first = Dialog(activity.get().window).apply { mExpanded = true }
        hook.intercept(Chain(first))
        val other = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val second = Dialog(other.get().window)
            hook.intercept(Chain(second))
            assertTrue(second.blurTargets.isEmpty())
            assertEquals(0.15f, second.mWindow.attributes.dimAmount, 0.001f)
        } finally {
            other.pause().stop().destroy()
        }
    }

    @Test
    fun disablingCustomCollapsedBlurRestoresNativeStateOnTheNextUpdate() {
        configure(65, 0)
        val dialog = Dialog(activity.get().window)
        hook.intercept(Chain(dialog))
        configure(0, 0)
        hook.intercept(Chain(dialog))
        assertEquals(listOf(0.65f, 0f), dialog.blurTargets)
        assertEquals(0.15f, dialog.mWindow.attributes.dimAmount, 0.001f)
        assertTrue(dialog.mWindow.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
    }

    @Test
    fun forcingCollapsedDimensionsUsesTheCollapsedPreference() {
        configure(65, 80)
        val dialog = Dialog(activity.get().window).apply { mExpanded = true }
        hook.intercept(Chain(dialog, forceCollapsed = true))
        assertEquals(listOf(1f, 0.65f), dialog.blurTargets)
    }

    @Test
    fun aNativeWindowFailureIsPreservedWithoutApplyingCustomEffects() {
        configure(65, 80)
        val dialog = Dialog(activity.get().window)
        val failure = IllegalStateException("native window failure")
        val chain = Chain(dialog, failure = failure)
        assertSame(failure, assertThrows(IllegalStateException::class.java) { hook.intercept(chain) })
        assertEquals(1, chain.proceeds)
        assertTrue(dialog.blurTargets.isEmpty())
    }

    private fun configure(collapsed: Int, expanded: Int) {
        MainModule.mPrefs.put("system_volumeblur_collapsed", collapsed)
        MainModule.mPrefs.put("system_volumeblur_expanded", expanded)
        SystemUIControlCenterHooks.refreshVolumeBlurSnapshot()
    }

    class Dialog(@JvmField val mWindow: Window) {
        @JvmField var mExpanded = false
        val blurTargets = mutableListOf<Float>()
        @Suppress("UNUSED_PARAMETER")
        fun startBlurAnim(from: Float, to: Float, duration: Int) { blurTargets += to }
        fun updateDialogWindowH(forceCollapsed: Boolean) {
            mWindow.setDimAmount(if (mExpanded && !forceCollapsed) 0.4f else 0.15f)
            if (mExpanded) {
                mWindow.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                startBlurAnim(0f, 1f, 0)
            } else {
                mWindow.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            }
        }
    }

    class SideColumn(@JvmField val view: View, @JvmField val slider: View)

    class SideDialog(@JvmField val mTempColumn: SideColumn, @JvmField val mTempColumnContainer: FrameLayout) {
        @JvmField var mExpanded = false
        @JvmField val mColumns = emptyList<SideColumn>()
        val sliderBackground = ColorDrawable(Color.GREEN)

        fun updateColumnH(column: SideColumn) {
            column.slider.background = sliderBackground
        }

        @Suppress("UNUSED_PARAMETER")
        fun updateTempColumnH(show: Boolean, reset: Boolean) = Unit
    }

    private class SideColumnChain(val dialog: SideDialog, val method: Method) : XposedInterface.Chain {
        var proceeds = 0
        override fun getExecutable(): Executable = method
        override fun getThisObject(): Any = dialog
        override fun getArgs(): List<Any?> = listOf(dialog.mTempColumn)
        override fun getArg(index: Int): Any = getArgs()[index]!!
        override fun proceed(): Any? {
            proceeds++
            dialog.updateColumnH(dialog.mTempColumn)
            return null
        }
        override fun proceed(args: Array<Any>): Any? = error("unused")
        override fun proceedWith(target: Any): Any = error("unused")
        override fun proceedWith(target: Any, args: Array<Any>): Any = error("unused")
    }

    private class Chain(val dialog: Dialog, val forceCollapsed: Boolean = false, val failure: Throwable? = null) : XposedInterface.Chain {
        var proceeds = 0
        override fun getExecutable(): Executable = Dialog::class.java.getMethod("updateDialogWindowH", Boolean::class.javaPrimitiveType)
        override fun getThisObject(): Any = dialog
        override fun getArgs(): List<Any?> = listOf(forceCollapsed)
        override fun getArg(index: Int): Any = forceCollapsed
        override fun proceed(): Any? { proceeds++; failure?.let { throw it }; dialog.updateDialogWindowH(forceCollapsed); return null }
        override fun proceed(args: Array<Any>): Any? = proceed()
        override fun proceedWith(target: Any): Any = error("unused")
        override fun proceedWith(target: Any, args: Array<Any>): Any = error("unused")
    }
}
