package tv.withaibuild.customiuizer.mods

import android.app.Activity
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import org.robolectric.shadows.ShadowToast
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppInformationOwnershipTest {
    @Test fun launcherClickIsHandledOnlyWhenAnAppInfoScreenOpens() {
        val attempts = mutableListOf<Intent>()
        var acceptedAction: String? = null
        val context = object : ContextWrapper(null) {
            override fun startActivity(intent: Intent) {
                attempts.add(intent)
                if (intent.action != acceptedAction) throw SecurityException()
            }
        }
        assertFalse(ModuleHelper.openAppInfo(context, "test.app", -1))
        assertTrue(attempts.isEmpty())
        assertFalse(ModuleHelper.openAppInfo(context, "test.app", 0))
        assertEquals(2, attempts.size)
        assertEquals("com.miui.securitycenter", attempts.first().`package`)
        assertEquals("package:test.app", attempts.last().dataString)

        acceptedAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        assertTrue(ModuleHelper.openAppInfo(context, "test.app", 0))
        assertEquals(0, attempts.first().getIntExtra("miui.intent.extra.USER_ID", -1))
        acceptedAction = attempts.first().action
        attempts.clear()
        assertTrue(ModuleHelper.openAppInfo(context, "test.app", 10))
        assertEquals(10, attempts.single().getIntExtra("miui.intent.extra.USER_ID", -1))
    }

    @Test fun settingsFallbackRespectsTheRequestedUserFromASecondaryLauncher() {
        val original = Process.myUid()
        val launches = mutableListOf<Pair<Intent, UserHandle>>()
        val context = object : ContextWrapper(null) {
            override fun startActivity(intent: Intent) {
                if (intent.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) throw SecurityException()
                launches.add(intent to Process.myUserHandle())
            }
            fun startActivityAsUser(intent: Intent, user: UserHandle) { launches.add(intent to user) }
        }
        try {
            ShadowProcess.setUid(10 * 100000 + Process.FIRST_APPLICATION_UID)
            for (user in listOf(0, 10, 999)) {
                assertTrue(ModuleHelper.openAppInfo(context, "test.app", user))
                val (intent, profile) = launches.single()
                assertEquals(UserHandle.getUserHandleForUid(user * 100000), profile)
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
                assertEquals("package:test.app", intent.dataString)
                launches.clear()
            }
        } finally { ShadowProcess.setUid(original) }
    }

    class Row(val key: String, val title: String, val value: String)
    class Fragment(private val host: Activity, pkg: String, uid: Int) {
        @JvmField var info = PackageInfo().apply {
            packageName = pkg; setLongVersionCode(5_000_000_001L)
            applicationInfo = ApplicationInfo().apply { packageName = pkg; this.uid = uid; sourceDir = "/$pkg/base.apk"; dataDir = "/$pkg/data" }
        }
        val arguments = Bundle().apply { putString("am_app_pkgname", pkg); putInt("am_app_uid", uid) }
        var screen = Any(); val rows = linkedMapOf<String, Row>()
        fun getActivity() = host
        fun getPreferenceScreen() = screen
        fun findPreference(key: CharSequence) = rows[key.toString()]
        fun addRow(key: String, title: String, value: String) { rows[key] = Row(key, title, value) }
        fun onCreatePreferences(state: Bundle?, key: String?) = Unit
        fun onPreferenceTreeClick(row: Row) = false
    }
    private fun access() = AppInformationHooks.Access(Fragment::class.java, Activity::class.java)

    class InformationActivity : Activity() {
        var available = true
        var requested: UserHandle? = null
        var profileLookups = 0
        val launches = mutableListOf<Pair<Intent, UserHandle>>()

        fun createPackageContextAsUser(pkg: String, flags: Int, user: UserHandle): Context? {
            check(pkg == "android" && flags == 0)
            requested = user
            return if (!available) null else object : ContextWrapper(this) {
                override fun getPackageManager(): PackageManager {
                    profileLookups++
                    return super.getPackageManager()
                }
            }
        }

        fun startActivityAsUser(intent: Intent, user: UserHandle) { launches.add(intent to user) }
    }

    @Test fun launchRowResolvesAndStartsInTheSameProfileWithoutOwnerFallback() {
        Robolectric.buildActivity(InformationActivity::class.java).setup().use { host ->
            val act = host.get()
            val entry = ComponentName("test.profile", "test.profile.MainActivity")
            val pm = shadowOf(act.packageManager)
            pm.addActivityIfNotPresent(entry).exported = true
            pm.addIntentFilterForActivity(entry, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
            val uid = 1010001
            val profile = UserHandle.getUserHandleForUid(uid)
            val page = Fragment(act, entry.packageName, uid)
            val access = access()
            access.decorate(page)
            val row = page.rows.getValue("launch_app")
            assertNull(act.requested)
            assertTrue(access.click(page, row))
            assertEquals(profile, act.requested)
            assertEquals(1, act.profileLookups)
            val (intent, user) = act.launches.single()
            assertEquals(profile, user)
            assertEquals(entry, intent.component)
            act.available = false
            assertTrue(access.click(page, row))
            assertEquals(1, act.launches.size)
            assertNull(shadowOf(act).nextStartedActivity)
        }
    }

    @Test fun incompletePackageWithMatchingNullNamesIsRejected() {
        val info = PackageInfo().apply { applicationInfo = ApplicationInfo().apply { uid = 10001 } }
        val arguments = Bundle().apply { putInt("am_app_uid", 10001) }
        assertNull(AppInformationHooks.target(info, arguments))
    }

    @Test fun twoPagesCopyTheirOwnPackageAndRepeatedCreationDoesNotAppendDuplicates() {
        Robolectric.buildActivity(Activity::class.java).setup().use { host ->
            val a = Fragment(host.get(), "first.app", 10001); val b = Fragment(host.get(), "second.app", 10002)
            val access = access(); access.decorate(a); access.decorate(b); access.decorate(a)
            assertEquals(7, a.rows.size); assertEquals("5000000001", a.rows.getValue("apk_versioncode").value)
            ShadowToast.reset()
            assertTrue(access.click(a, a.rows.getValue("apk_filename")))
            assertEquals("/first.app/base.apk", host.get().getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
            assertEquals(0, ShadowToast.shownToastCount())
            assertFalse(access.click(a, b.rows.getValue("apk_filename")))
            assertFalse(access.click(a, Row("apk_filename", "forged", "")))
        }
    }

    @Test fun replacedScreensChangedProfilesAndDestroyedActivitiesInvalidateOldRows() {
        val host = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val fragment = Fragment(host.get(), "first.app", 10001); val access = access(); access.decorate(fragment)
            val old = fragment.rows.getValue("apk_filename")
            fragment.screen = Any(); fragment.rows.clear(); access.decorate(fragment)
            assertFalse(access.click(fragment, old))
            val current = fragment.rows.getValue("apk_filename")
            fragment.arguments.putInt("am_app_uid", 1010001)
            assertFalse(access.click(fragment, current))
            fragment.arguments.putInt("am_app_uid", 10001)
            host.destroy(); assertFalse(access.click(fragment, current))
        } finally { if (!host.get().isDestroyed) host.destroy() }
    }
}
