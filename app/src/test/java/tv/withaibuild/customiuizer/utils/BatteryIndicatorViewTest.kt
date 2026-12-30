package tv.withaibuild.customiuizer.utils

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ShapeDrawable
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.SystemUIBatteryHooks
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BatteryIndicatorViewTest {
    private val prefs = MainModule.mPrefs
    private val saved = prefs.getAll()
    private val activity = Robolectric.buildActivity(Activity::class.java).setup()
    private val root = FrameLayout(activity.get()).also { activity.get().setContentView(it) }
    private val view = BatteryIndicator(activity.get())
    private val key = "system_batteryindicator"

    @After fun tearDown() {
        root.removeAllViews()
        activity.pause().stop().destroy()
        prefs.replaceSnapshot(saved)
    }

    private fun start(vararg options: Pair<String, Any>) {
        prefs.replaceSnapshot(mapOf(key to true, *options))
        root.addView(view)
        view.init(null)
    }

    private class Controller {
        @JvmField val mLevel = 64
        @JvmField val mCharging = false
        @JvmField val mCharged = false
        @JvmField val mPowerSave = true
        var dispatches = 0
        fun fireBatteryLevelChanged() { dispatches++ }
        fun firePowerSaveChanged() { dispatches++ }
    }

    private class Host(window: FrameLayout, private val locked: Boolean) {
        @JvmField val mContext = window.context
        @JvmField val mStatusBarWindowController = object { @JvmField val mStatusBarWindowView = window }
        @JvmField val mNotificationIconAreaController = Any()
        @JvmField val mBatteryController = Controller()
        @JvmField val mPanelExpanded = true
        fun isKeyguardShowing() = locked
    }

    @Test fun startupReadsCurrentStateWithoutReplayingNativeBatteryEvents() {
        prefs.replaceSnapshot(mapOf(key to true, "${key}_limitvis" to true, "${key}_colorval3" to Color.CYAN))
        for (locked in listOf(true, false)) {
            val host = Host(root, locked)
            SystemUIBatteryHooks.attachBatteryIndicator(host)
            assertEquals(0, host.mBatteryController.dispatches)
            val bar = root.getChildAt(0) as BatteryIndicator
            for (owner in listOf(host, host.mNotificationIconAreaController, host.mBatteryController)) {
                assertSame(bar, XposedHelpers.getAdditionalInstanceField(owner, "mBatteryIndicator"))
            }
            size(1000, bar)
            assertEquals(640, bar.drawable.intrinsicWidth)
            assertEquals(Color.CYAN, (bar.drawable as ShapeDrawable).paint.color)
            assertEquals(View.VISIBLE, bar.visibility)
            if (locked) bar.onKeyguardStateChanged(false) else bar.onExpandingChanged(false)
            assertEquals(View.GONE, bar.visibility)
            root.removeView(bar)
        }
    }

    @Test fun visibilityIsRestrictedEvenBeforeTheFirstBatteryEvent() {
        start("${key}_limitvis" to true)
        assertEquals(View.GONE, view.visibility)
        view.onKeyguardStateChanged(true)
        assertEquals(View.VISIBLE, view.visibility)
        view.updateScreenShotState(true)
        view.onExpandingChanged(true)
        view.onKeyguardStateChanged(false)
        assertEquals(View.GONE, view.visibility)
        view.updateScreenShotState(false)
        assertEquals(View.VISIBLE, view.visibility)
        view.onExpandingChanged(false)
        assertEquals(View.GONE, view.visibility)
    }

    @Test fun fullRefreshIncludesRemovedSettingsAndPreservesScreenshotHiding() {
        start()
        view.updateScreenShotState(true)
        prefs.clear()
        ModuleHelper.handlePreferenceChanged(null)
        shadowOf(Looper.getMainLooper()).idle()
        view.updateScreenShotState(false)
        assertEquals(View.GONE, view.visibility)
        prefs.put(key, true)
        ModuleHelper.handlePreferenceChanged("pref_key_$key")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, view.visibility)
    }

    @Test fun unknownColorModeKeepsTheDiscreteLowBatteryColor() {
        start("${key}_color" to "99", "${key}_colorval2" to Color.MAGENTA)
        size(500)
        view.onBatteryLevelChanged(1, false, false)
        assertEquals(Color.MAGENTA, (view.drawable as ShapeDrawable).paint.color)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun centeredRainbowStaysAnchoredToTheUsableWidthAtEveryLevel() {
        start("${key}_color" to "3", "${key}_centered" to true, "${key}_padding" to 10)
        size(1000)
        val middle = sample(100, 400)
        assertNearColor(Color.rgb(255, 85, 0), middle)
        assertEquals(middle, sample(50, 200))
        assertEquals(middle, sample(25, 100))
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun rainbowUsesCurrentInsetsAfterLayoutAndRotation() {
        start("${key}_color" to "3", "${key}_padding" to 10)
        size(1000)
        val middle = sample(100, 400)
        assertNearColor(Color.rgb(0, 255, 85), middle)
        val paint = (view.drawable as ShapeDrawable).paint
        val shader = paint.shader
        assertEquals(middle, sample(75, 400))
        assertSame(shader, paint.shader)
        size(500)
        assertNearColor(middle, sample(100, 200))
        prefs.put("${key}_padding", 0)
        ModuleHelper.handlePreferenceChanged("${key}_padding")
        shadowOf(Looper.getMainLooper()).idle()
        size(500)
        assertNearColor(middle, sample(100, 250))
        prefs.remove("${key}_color")
        ModuleHelper.handlePreferenceChanged(null)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(paint.shader)
    }

    // Pixel centers differ by half a pixel from the gradient stop after resizing.
    private fun assertNearColor(expected: Int, actual: Int) {
        assertEquals(255, Color.alpha(actual))
        for (shift in 0..16 step 8) {
            val delta = ((expected ushr shift) and 255) - ((actual ushr shift) and 255)
            assertTrue("expected ${expected.toHexString()}, got ${actual.toHexString()}", delta in -2..2)
        }
    }

    private fun size(width: Int, target: BatteryIndicator = view) {
        target.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY))
        target.layout(0, 0, width, 40)
        target.update()
    }

    private fun sample(level: Int, x: Int): Int {
        view.onBatteryLevelChanged(level, false, false)
        val d = view.drawable
        d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight)
        val pixels = Bitmap.createBitmap(d.intrinsicWidth, d.intrinsicHeight, Bitmap.Config.ARGB_8888)
        d.draw(Canvas(pixels))
        return pixels.getPixel(x, pixels.height / 2)
    }
}
