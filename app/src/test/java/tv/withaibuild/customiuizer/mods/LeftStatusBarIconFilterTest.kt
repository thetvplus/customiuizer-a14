package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.utils.PrefMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LeftStatusBarIconFilterTest {
    @Test
    fun repeatedConstructionKeepsNativeKeyguardBlocksSeparateFromLeftOnlySlots() {
        val prefs = PrefMap().apply { put("system_statusbar_vpn_atright", true) }
        val blocks = arrayListOf("headset", "vpn", "alarm_clock")
        val added = mutableSetOf<String>()
        repeat(3) {
            SystemUIStatusBarHooks.adjustRightIconBlocks(blocks, prefs, true, setOf("alarm_clock", "wifi"), added)
        }
        assertEquals(listOf("headset", "alarm_clock", "network_speed", "wifi"), blocks)
        assertEquals(setOf("wifi"), added)
        val variant = arrayListOf("vpn", 42)
        SystemUIStatusBarHooks.adjustRightIconBlocks(variant, prefs, true, setOf("wifi"), added)
        assertEquals(listOf("vpn", 42), variant)
    }

    @Test
    fun lateSlotsStayOutOfTheLeftGroupUnlessSelected() {
        val context = RuntimeEnvironment.getApplication()
        val left = LinearLayout(context)
        val right = LinearLayout(context)
        val ignoredSlots = mutableListOf<String>()
        SystemUIStatusBarHooks.filterLeftStatusBarIcons(left, setOf("hotspot", "wifi"), ignoredSlots)

        left.addView(Icon(context, "volume"))
        left.addView(Icon(context, "hotspot"))
        assertEquals(listOf("volume"), ignoredSlots)

        right.addView(Icon(context, "external_hotspot"))
        assertEquals(listOf("volume"), ignoredSlots)
        left.addView(Icon(context, "external_hotspot"))
        left.addView(Icon(context, "external_hotspot"))
        left.addView(Icon(context, "wifi"))
        assertEquals(listOf("volume", "external_hotspot"), ignoredSlots)
    }

    class Icon(context: Context, val slot: String) : View(context)
}
