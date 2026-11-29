package tv.withaibuild.customiuizer.mods.statusicons

import android.app.Application
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StatusBarIconPlacementTest {
    @Test
    fun eachIconListUsesTheNativeBaselineAndItsOwnSlots() {
        val romRight = arrayListOf("alarm_clock", "vpn")
        val placement = StatusBarIconPlacement(romRight)
        val leftIcons = setOf("location", "wifi")
        repeat(2) {
            placement.update(listOf("location", "clock"), leftIcons, setOf("vpn"), true)
            assertEquals(listOf("alarm_clock", "network_speed", "location"), romRight)
            assertEquals(listOf("clock"), placement.current!!.left)
            assertEquals(listOf("alarm_clock", "network_speed"), placement.current!!.keyguardRight)
        }
        val first = placement.current!!
        placement.update(listOf("wifi", "volume"), leftIcons, emptySet(), false)
        assertEquals(listOf("alarm_clock", "vpn", "wifi"), romRight)
        assertEquals(listOf("volume"), placement.current!!.left)
        assertEquals(listOf("alarm_clock", "vpn"), placement.current!!.keyguardRight)
        assertEquals(listOf("clock"), first.left)
    }

    @Test
    fun visibilityFollowsTheHostAcrossEarlyCallbacksAndReplacementContainers() {
        val app = RuntimeEnvironment.getApplication()
        val firstBar = View(app)
        val secondBar = View(app)
        val first = View(app)
        val replacement = View(app)
        val second = View(app)

        LeftStatusBarIconVisibility.update(firstBar, false)
        LeftStatusBarIconVisibility.bind(firstBar, first)
        LeftStatusBarIconVisibility.bind(secondBar, second)
        assertEquals(View.INVISIBLE, first.visibility)
        assertEquals(View.VISIBLE, second.visibility)

        LeftStatusBarIconVisibility.bind(firstBar, replacement)
        assertEquals(View.INVISIBLE, replacement.visibility)
        LeftStatusBarIconVisibility.update(secondBar, false)
        assertEquals(View.INVISIBLE, second.visibility)
        LeftStatusBarIconVisibility.update(firstBar, true)
        assertEquals(View.VISIBLE, replacement.visibility)
        assertEquals(View.INVISIBLE, first.visibility)
        assertEquals(View.INVISIBLE, second.visibility)
    }
}
