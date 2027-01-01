package tv.withaibuild.customiuizer.mods.vpn

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VpnClientControlTest {
    private val pkg = "example.vpn"
    private val control = ComponentName(pkg, "$pkg.ControlActivity")
    private val pm = RuntimeEnvironment.getApplication().packageManager

    private fun registerControl(): ActivityInfo {
        val info = shadowOf(pm).addActivityIfNotPresent(control)
        info.exported = true
        info.taskAffinity = pkg
        shadowOf(pm).addIntentFilterForActivity(control, IntentFilter("$pkg.action.START_CLASH").apply {
            addCategory(Intent.CATEGORY_DEFAULT)
        })
        return info
    }

    @Test fun transientControlCannotBringTheExistingClientTaskToTheFront() {
        val main = shadowOf(pm).addActivityIfNotPresent(ComponentName(pkg, "$pkg.MainActivity"))
        main.taskAffinity = pkg
        main.launchMode = ActivityInfo.LAUNCH_SINGLE_TASK
        val entry = registerControl()
        entry.flags = ActivityInfo.FLAG_NO_HISTORY or ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS
        val intent = requireNotNull(VpnAutoSwitchAccess.clientControlIntent(pm, pkg))
        assertEquals(control, intent.component)
        assertEquals("$pkg.action.START_CLASH", intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_DEFAULT))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        // A14 looks for an existing task with the same affinity unless MULTIPLE_TASK is set.
        assertEquals(main.taskAffinity, entry.taskAffinity)
        assertTrue("The control activity can reuse the client's main task",
            intent.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK != 0)
    }

    @Test fun persistentAndSingleTaskEntriesKeepTheirLaunchBehavior() {
        val entry = registerControl()
        fun flags() = requireNotNull(VpnAutoSwitchAccess.clientControlIntent(pm, pkg)).flags
        val original = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION
        assertEquals(original, flags())
        entry.flags = ActivityInfo.FLAG_NO_HISTORY
        entry.launchMode = ActivityInfo.LAUNCH_SINGLE_TASK
        assertEquals(original, flags())
    }

    @Test fun missingOrPrivateEntryLeavesTheServicePathAvailable() {
        assertNull(VpnAutoSwitchAccess.clientControlIntent(pm, pkg))
        val entry = registerControl()
        entry.exported = false
        assertNull(VpnAutoSwitchAccess.clientControlIntent(pm, pkg))
        entry.exported = true
        entry.enabled = false
        assertNull(VpnAutoSwitchAccess.clientControlIntent(pm, pkg))
    }
}
