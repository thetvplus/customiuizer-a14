package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.withaibuild.customiuizer.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppOpenByDefaultTest {
    class Details : Activity() {
        var info: ApplicationInfo? = null
        val launches = mutableListOf<Pair<Intent, UserHandle>>()
        var rejectProfile = false
        override fun startActivity(intent: Intent) { launches.add(intent to Process.myUserHandle()) }
        fun startActivityAsUser(intent: Intent, user: UserHandle) {
            if (rejectProfile) throw SecurityException()
            launches.add(intent to user)
        }
    }

    private val field = appManagerInfoField(Details::class.java)

    @Test fun reusingTheBannerLayoutOnlyChangesTheInsertedTitle() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val original = TextView(act).apply { id = android.R.id.title; text = "Storage" }
            val title = TextView(act).apply { id = android.R.id.title }
            val summary = TextView(act).apply { id = android.R.id.summary; text = "Summary" }
            val row = LinearLayout(act).apply { addView(title); addView(summary) }
            act.setContentView(LinearLayout(act).apply { addView(original); addView(row) })
            Various.setOpenByDefaultTitle(row, android.R.id.title)
            assertEquals(act.getString(R.string.various_open_by_default_title), title.text.toString())
            assertEquals("Storage", original.text)
            assertEquals("Summary", summary.text)
        }
    }

    private fun Details.page(user: Int): View {
        intent = Intent().putExtra("package_name", "example.app").putExtra("miui.intent.extra.USER_ID", user)
        info = ApplicationInfo().apply { packageName = "example.app"; uid = user * 100000 + 10042 }
        return View(this).also { setContentView(it) }
    }

    @Test fun launchesLinkSettingsInTheSelectedUserIncludingClonesAfterAHostRefresh() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            for (user in listOf(0, 10, 999)) {
                val row = act.page(user)
                assertTrue(Various.bindOpenByDefault(act, row, field))
                act.info = ApplicationInfo(act.info!!)
                row.performClick()
                val (intent, profile) = act.launches.single()
                assertEquals(UserHandle.getUserHandleForUid(act.info!!.uid), profile)
                assertEquals(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, intent.action)
                assertEquals("com.android.settings", intent.`package`)
                assertEquals("package:example.app", intent.dataString)
                act.launches.clear()
            }
        }
    }

    @Test fun aRejectedProfileLaunchNeverFallsBackToTheOwner() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val row = act.page(999)
            act.rejectProfile = true
            assertTrue(Various.bindOpenByDefault(act, row, field))
            row.performClick()
            assertTrue(act.launches.isEmpty())
        }
    }

    @Test fun staleOrDetachedRowsCannotLaunchAnotherAppOrUser() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val row = act.page(0)
            assertTrue(Various.bindOpenByDefault(act, row, field))
            act.info!!.uid += 1
            row.performClick()
            act.info!!.uid -= 1
            act.info!!.packageName = "other.app"
            row.performClick()
            act.info!!.packageName = "example.app"
            act.intent.putExtra("miui.intent.extra.USER_ID", 10)
            row.performClick()
            act.intent.putExtra("miui.intent.extra.USER_ID", 0)
            act.intent.putExtra("package_name", "another.app")
            row.performClick()
            act.page(0)
            row.performClick()
            assertTrue(act.launches.isEmpty())
        }
    }

    @Test fun normalNativeEntryWorksWithoutAUserExtraUntilThePageFinishes() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val row = act.page(0)
            act.intent.removeExtra("miui.intent.extra.USER_ID")
            assertTrue(Various.bindOpenByDefault(act, row, field))
            row.performClick()
            assertEquals(Process.myUserHandle(), act.launches.single().second)
            act.finish()
            row.performClick()
            assertEquals(1, act.launches.size)
        }
    }

    @Test fun removingTheProfileExtraRestoresTheNativeDefaultUser() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val row = act.page(10)
            assertTrue(Various.bindOpenByDefault(act, row, field))
            act.intent.removeExtra("miui.intent.extra.USER_ID")
            row.performClick()
            assertTrue(act.launches.isEmpty())
            assertFalse(Various.bindOpenByDefault(act, View(act), field))
        }
    }

    @Test fun missingOrInconsistentPageIdentityDoesNotBind() {
        Robolectric.buildActivity(Details::class.java).setup().use { controller ->
            val act = controller.get()
            val row = act.page(10)
            act.info!!.uid = 10042
            assertFalse(Various.bindOpenByDefault(act, row, field))
            act.info!!.uid = -1
            assertFalse(Various.bindOpenByDefault(act, row, field))
            act.info = null
            assertFalse(Various.bindOpenByDefault(act, row, field))
            assertFalse(row.hasOnClickListeners())
        }
    }
}
