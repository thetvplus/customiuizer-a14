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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LeftStatusBarIconFilterTest {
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
