package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import tv.withaibuild.customiuizer.mods.utils.DeviceInfoMonitor
import tv.withaibuild.customiuizer.mods.utils.DeviceInfoMonitorState
import tv.withaibuild.customiuizer.mods.statusicons.BatteryReadingText

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DualRowsNotificationAndBatteryTest {
    @Test
    fun batteryReadingUsesSpacingOnlyWhenTheAdjacentSlotDrawsContent() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val lane = LinearLayout(context).apply { tag = BatteryReadingText.LANE }
        val left = FrameLayout(context).also { lane.addView(it) }
        val icon = View(context).also { left.addView(it) }
        val reading = BatteryReadingText(context).apply {
            text = "378 mA"
            setNeighborSpacing(12, 9)
        }
        lane.addView(FrameLayout(context).apply { addView(reading) })
        fun measure() {
            reading.forceLayout()
            reading.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.AT_MOST))
        }
        measure()
        assertEquals(12, reading.paddingStart)
        assertEquals(0, reading.paddingEnd)
        icon.visibility = View.GONE
        measure()
        assertEquals(0, reading.paddingStart)
    }
    @Test
    fun rowsRespectConfiguredGapAndStayInsideTheWindowBound() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val context = activity.get()
            val upper = LinearLayout(context)
            val lower = LinearLayout(context)
            val start = View(context).also { upper.addView(it) }
            val end = View(context).also { upper.addView(it) }
            val rows = DualStatusBarRows(
                context, DualStatusBarHeight(0, 0, 0, 8), upper, lower, start, end, null, 0f,
            )
            rows.updateWindowBounds(112, 0f)
            rows.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY))
            rows.layout(0, 0, 400, 200)
            val gap = (8 * context.resources.displayMetrics.density + .5f).toInt()
            assertEquals(gap, lower.top - upper.bottom)
            assertEquals(112, lower.bottom)
            assertEquals(400, lower.width)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun movingAndRemovingTheCutoutRestoresTheNativeSpacerAndBothSideWeights() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val upper = LinearLayout(context)
        fun side() = View(context).also { upper.addView(it, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
        val left = side()
        val spacer = View(context).also { upper.addView(it, LinearLayout.LayoutParams(10, MATCH_PARENT)) }
        val right = side()
        val rows = DualStatusBarRows(context, DualStatusBarHeight(0, 0, 0, 0),
            upper, LinearLayout(context), left, right, spacer, 0f)
        FrameLayout(context).addView(rows)
        val width = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY)
        fun check(cutout: Rect?, leftWidth: Int, rightWidth: Int) {
            rows.withUpperCutout(View.MeasureSpec.getSize(width), cutout) { upper.measure(width, height) }
            assertEquals(leftWidth, left.measuredWidth)
            assertEquals(rightWidth, right.measuredWidth)
            assertEquals(10, spacer.layoutParams.width)
            for (side in listOf(left, right)) {
                assertEquals(1f, (side.layoutParams as LinearLayout.LayoutParams).weight, 0f)
            }
        }
        check(Rect(80, 0, 100, 30), 80, 200)
        check(Rect(200, 0, 220, 30), 200, 80)
        check(null, 145, 145)
        spacer.visibility = View.GONE
        check(Rect(80, 0, 100, 30), 150, 150)
    }

    @Test
    fun nativeCutoutSwitchKeepsBothNotificationHostsMeasurable() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val row = FrameLayout(activity.get())
            val full = FrameLayout(row.context)
            val cutout = FrameLayout(row.context).apply {
                layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
            }
            SystemUIStatusBarHooks.addDualRowNotificationArea(row, full)
            SystemUIStatusBarHooks.addDualRowNotificationArea(row, cutout)
            for (visible in listOf(cutout, full, cutout)) {
                full.visibility = if (visible === full) View.VISIBLE else View.GONE
                cutout.visibility = if (visible === cutout) View.VISIBLE else View.GONE
                row.measure(View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(24, View.MeasureSpec.EXACTLY))
                assertEquals(160, visible.measuredWidth)
                assertEquals(24, visible.measuredHeight)
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun attachingAndReattachingBatteryViewReplaysTheLatestSample() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val state = ReflectionHelpers.getStaticField<DeviceInfoMonitorState>(DeviceInfoMonitor::class.java, "monitorState")
        try {
            val parent = FrameLayout(activity.get())
            activity.get().setContentView(parent)
            val number = TextView(parent.context).apply { tag = "network_speed_number" }
            val icon = FrameLayout(parent.context).apply {
                setTag(SystemUIStatusBarHooks.textIconTagId, 91)
                addView(number)
            }
            SystemUIStatusBarHooks.registerStatusbarTextIcon(icon)
            val generation = state.startNewGeneration()
            state.commitPublished(generation, 91, true, "350 mA")
            SystemUIStatusBarHooks.updateStatusbarTextIcons(91, true, "350 mA", visibilityChanged = true)
            parent.addView(icon)
            assertEquals("350 mA", number.text.toString())
            parent.removeView(icon)
            state.commitPublished(generation, 91, true, "410 mA")
            SystemUIStatusBarHooks.updateStatusbarTextIcons(91, true, "410 mA", visibilityChanged = false)
            assertEquals("350 mA", number.text.toString())
            parent.addView(icon)
            assertEquals("410 mA", number.text.toString())
        } finally {
            activity.pause().stop().destroy()
            state.stop()
        }
    }
}
