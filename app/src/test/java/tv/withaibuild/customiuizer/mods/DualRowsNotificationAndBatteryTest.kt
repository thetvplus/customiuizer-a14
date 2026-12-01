package tv.withaibuild.customiuizer.mods

import android.app.Activity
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DualRowsNotificationAndBatteryTest {
    @Test
    fun nativeCutoutSwitchKeepsBothNotificationHostsMeasurable() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val row = LinearLayout(activity.get()).apply { orientation = LinearLayout.VERTICAL }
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
            SystemUIStatusBarHooks.updateStatusbarTextIcons(91, true, "350 mA")
            parent.addView(icon)
            assertEquals("350 mA", number.text.toString())
            parent.removeView(icon)
            state.commitPublished(generation, 91, true, "410 mA")
            SystemUIStatusBarHooks.updateStatusbarTextIcons(91, true, "410 mA")
            assertEquals("350 mA", number.text.toString())
            parent.addView(icon)
            assertEquals("410 mA", number.text.toString())
        } finally {
            activity.pause().stop().destroy()
            state.stop()
        }
    }
}
