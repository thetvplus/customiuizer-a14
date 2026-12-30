package tv.withaibuild.customiuizer.utils

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.MutableState
import org.robolectric.Robolectric
import org.robolectric.util.ReflectionHelpers
import tv.withaibuild.customiuizer.ActionSenderBoundaryTest
import tv.withaibuild.customiuizer.AppSelectionRow
import tv.withaibuild.customiuizer.AppTypeFilter
import tv.withaibuild.customiuizer.filterAppSelectionRows
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.subs.AppSelector
import tv.withaibuild.customiuizer.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AppDataOrderingUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun apps() = ArrayList<AppData>().apply {
        repeat(80) { index -> add(AppData().apply {
            pkgName = "app.${index / 2}"
            actName = "Activity.${index / 2}"
            label = "Name ${index / 2}"
            user = if (index % 2 == 0) 0 else 999
        }) }
    }
    private val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
    private val activity by lazy { controller.get().apply { setTheme(R.style.AppTheme) }; controller.setup().visible().get() }
    private fun selector(rows: ArrayList<AppData>, multi: Boolean, key: String, blackWhite: Boolean = false): AppSelector {
        AppHelper.installedAppsList = rows
        Helpers.launchableAppsList = rows
        val page = AppSelector().apply { arguments = Bundle().apply {
            putInt("settingsType", AppHelper.SettingsType.Edit.ordinal)
            putInt("abType", AppHelper.ActionBarType.HomeUp.ordinal)
            putInt("contentResId", R.id.prefs_app_selector)
            putString("key", key); putBoolean("multi", multi); putBoolean("standalone", !multi)
            putBoolean("bw", blackWhite); putBoolean("share", key == "pref_key_system_cleanshare_apps")
            putBoolean("openwith", key == "pref_key_system_cleanopenwith_apps")
        } }
        if (key == "pref_key_system_cleanshare_apps") Helpers.shareAppsList = rows
        if (key == "pref_key_system_cleanopenwith_apps") Helpers.openWithAppsList = rows
        activity.supportFragmentManager.beginTransaction().replace(android.R.id.content, page).commitNow()
        ReflectionHelpers.callInstanceMethod<Unit>(page, "setupList")
        return page
    }
    private fun items(page: AppSelector, query: String = "", type: AppTypeFilter = AppTypeFilter.ALL): List<AppData> {
        val rows = ReflectionHelpers.getField<MutableState<List<AppSelectionRow>>>(page, "appRows\$delegate").value
        return filterAppSelectionRows(rows, query.lowercase(java.util.Locale.ROOT), false, type).map { it.app }
    }
    @After fun clean() {
        controller.pause().stop().destroy()
        AppHelper.appPrefs = null; AppHelper.installedAppsList = null
        Helpers.launchableAppsList = null; Helpers.shareAppsList = null
        Helpers.openWithAppsList = null
    }

    @Test
    @Config(shadows = [ActionSenderBoundaryTest.Sender::class])
    fun recreatedPrivacyViewRequestsMissingConfigAndWaitsForTheLauncher() {
        AppHelper.appPrefs = context.getSharedPreferences("privacy", 0)
        AppHelper.installedAppsList = apps()
        val page = AppSelector().apply { arguments = Bundle().apply {
            putInt("settingsType", AppHelper.SettingsType.Edit.ordinal)
            putInt("contentResId", R.id.prefs_app_selector)
            putBoolean("privacy", true)
        } }
        // The Fragment survived but its old view left before the launcher replied.
        ReflectionHelpers.setField(page, "appsLoaded", true)
        fun requests() = shadowOf(context).broadcastIntents.count {
            it.action == GlobalActions.EVENT_PREFIX + "FETCHAPPCONFIG" && it.getStringExtra("DATATYPE") == "privacy"
        }
        val before = requests()
        activity.supportFragmentManager.beginTransaction().replace(android.R.id.content, page).commitNow()
        assertEquals(before + 1, requests())
        val receiver = ReflectionHelpers.getField<BroadcastReceiver>(page, "configReceiver")
        val reply = Intent(GlobalActions.EVENT_PREFIX + "PUSHAPPCONFIG")
            .putExtra("DATATYPE", "privacy")
            .putExtra("privacyAppsMap", hashMapOf(999 to arrayListOf("app.8")))
        try {
            ActionSenderBoundaryTest.Sender.identity = "synthetic.untrusted"
            receiver.onReceive(context, reply)
            assertTrue(items(page).isEmpty())
            ActionSenderBoundaryTest.Sender.identity = "com.miui.home"
            receiver.onReceive(context, reply)
            assertEquals("app.8", items(page).first().pkgName)
            assertEquals(999, items(page).first().user)
        } finally { ActionSenderBoundaryTest.Sender.identity = null }
    }

    @Test fun openWithSelectionIsCommittedOnlyAfterConfirmingTheMimeDialog() {
        val key = "pref_key_system_cleanopenwith_apps"
        val mime = "${key}_app.0|999"
        val prefs = context.getSharedPreferences("openWith", 0)
        AppHelper.appPrefs = prefs
        val page = selector(apps(), true, key)
        val dual = items(page).first { it.pkgName == "app.0" && it.user == 999 }
        fun selectDual() = ReflectionHelpers.callInstanceMethod<Unit>(page, "handleMultiSelect",
            ReflectionHelpers.ClassParameter.from(AppData::class.java, dual))
        selectDual()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.cancel()
        assertTrue(prefs.getStringSet(key, emptySet()).isNullOrEmpty())
        assertFalse(prefs.contains(mime))

        selectDual()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("app.0|999"), prefs.getStringSet(key, null))
        assertEquals(Helpers.MimeType.ALL, prefs.getInt(mime, -1))
    }

    @Test fun confirmingTypesKeepsOtherSelectionsChangedWhileTheDialogWasOpen() {
        val key = "pref_key_system_cleanopenwith_apps"
        val prefs = context.getSharedPreferences("openWith", 0)
        AppHelper.appPrefs = prefs
        val page = selector(apps(), true, key)
        ReflectionHelpers.callInstanceMethod<Unit>(page, "handleMultiSelect",
            ReflectionHelpers.ClassParameter.from(AppData::class.java, items(page).first()))
        prefs.edit().putStringSet(key, setOf("app.2|0")).apply()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("app.0|0", "app.2|0"), prefs.getStringSet(key, null))
    }

    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class MenuPackages : ShadowApplicationPackageManager() {
        var crossUser = true

        @Implementation override fun checkPermission(permission: String, packageName: String): Int {
            if (permission != "android.permission.INTERACT_ACROSS_USERS" || packageName != Helpers.modulePkg) {
                return super.checkPermission(permission, packageName)
            }
            return if (crossUser) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }

        @Implementation override fun getPackageInfoAsUser(pkg: String, flags: Int, userId: Int): Any {
            if (userId != 999) return super.getPackageInfoAsUser(pkg, flags, userId)
            return when (pkg) {
                "app.dual" -> PackageInfo().apply { packageName = pkg }
                "app.unknown" -> throw SecurityException()
                else -> throw PackageManager.NameNotFoundException()
            }
        }

        @Implementation override fun queryIntentActivities(intent: Intent, flags: Int): List<ResolveInfo> {
            if (!intent.getBooleanExtra("CustoMIUIzer", false)) return super.queryIntentActivities(intent, flags)
            val untypedLink = intent.action == Intent.ACTION_VIEW && intent.scheme != "content"
            assertEquals(if (untypedLink) null else "*/*", intent.type)
            assertTrue(flags and PackageManager.MATCH_DISABLED_COMPONENTS != 0)
            val matches = when (intent.action) {
                Intent.ACTION_SEND -> listOf("app.single", "app.both", "app.unknown", "app.dual")
                Intent.ACTION_SEND_MULTIPLE -> listOf("app.multi", "app.both")
                Intent.ACTION_VIEW -> when (intent.scheme) {
                    "content" -> listOf("app.file", "app.unknown")
                    "https" -> listOf("app.secure", "app.both")
                    "http" -> listOf("app.plain", "app.both")
                    "vnd.youtube" -> listOf("app.video")
                    else -> emptyList()
                }
                else -> emptyList()
            }
            return matches.map { pkg -> ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = pkg }
                }
            } }
        }
    }

    @Test @Config(shadows = [MenuPackages::class])
    fun shareIncludesMultiOnlyTargetsAndPrunesOnlyKnownMissingClones() {
        val key = "pref_key_system_cleanshare_apps"
        val prefs = context.getSharedPreferences("share", 0)
        AppHelper.appPrefs = prefs
        val retained = setOf("app.multi|0", "app.unknown|999", "app.dual|999")
        prefs.edit().putStringSet(key, retained + "app.single|999" + "app.removed|999").apply()
        Helpers.getShareApps(context)
        val page = selector(requireNotNull(Helpers.shareAppsList), true, key)
        val rows = items(page)
        assertEquals(listOf("app.both", "app.dual", "app.multi", "app.single", "app.unknown"),
            rows.filter { it.user == 0 }.map { it.pkgName }.sorted())
        assertEquals(listOf("app.dual"), rows.filter { it.user == 999 }.map { it.pkgName })
        assertEquals(retained, prefs.getStringSet(key, null))
    }

    @Test @Config(shadows = [MenuPackages::class])
    fun missingCrossUserPermissionDoesNotEraseTheHiddenCloneSelection() {
        val key = "pref_key_system_cleanshare_apps"
        val prefs = context.getSharedPreferences("share", 0)
        AppHelper.appPrefs = prefs
        prefs.edit().putStringSet(key, setOf("app.dual|999", "app.removed|999")).apply()
        org.robolectric.shadow.api.Shadow.extract<MenuPackages>(context.packageManager).crossUser = false
        Helpers.getShareApps(context)
        val page = selector(requireNotNull(Helpers.shareAppsList), true, key)
        assertTrue(items(page).none { it.user == 999 })
        assertEquals(setOf("app.dual|999"), prefs.getStringSet(key, null))
    }

    @Test @Config(shadows = [MenuPackages::class])
    fun openWithListsEachSupportedSchemeAndKeepsItsSavedRules() {
        val key = "pref_key_system_cleanopenwith_apps"
        val prefs = context.getSharedPreferences("openWith", 0)
        AppHelper.appPrefs = prefs
        val retained = setOf("app.plain|0", "app.video|0", "app.unknown|999")
        prefs.edit().putStringSet(key, retained).apply()
        Helpers.getOpenWithApps(context)
        val page = selector(requireNotNull(Helpers.openWithAppsList), true, key)
        assertEquals(listOf("app.both", "app.file", "app.plain", "app.secure", "app.unknown", "app.video"),
            items(page).map { it.pkgName }.sorted())
        assertEquals(retained, prefs.getStringSet(key, null))
    }

    @Test fun positiveNegativeAndUserSelectionsKeepStableGroupsAcrossFiltering() {
        val rows = apps()
        val chosen = setOf("app.3", "app.8|0", "app.8|999", "app.15|999")
        val excluded = setOf("app.6", "app.9")
        for ((key, blackWhite) in listOf("pref_key_selection" to false, "pref_key_selection" to true,
            "pref_key_system_cleanshare_apps" to false)) {
            AppHelper.appPrefs = context.getSharedPreferences("ordering", 0).also {
                it.edit().clear().putStringSet(key, chosen).putStringSet(key + "_black", excluded).commit()
            }
            val multiUser = key == "pref_key_system_cleanshare_apps"
            val normalized = chosen.map { if ('|' !in it && multiUser) "$it|0" else it }.toSet()
            val admitted = rows.filter { multiUser || it.user == 0 }
            val adapter = selector(rows, true, key, blackWhite)
            val active = AppHelper.getStringSetOfAppPrefs(key, emptySet())
            val activeBlack = AppHelper.getStringSetOfAppPrefs(key + "_black", emptySet())
            fun selected(app: AppData) = if (blackWhite) app.pkgName in active || app.pkgName in activeBlack
                else if (multiUser) "${app.pkgName}|${app.user}" in active
                else app.pkgName in active || "${app.pkgName}|0" in active
            for (query in listOf("", "Name 1", "missing", "")) {
                val matching = admitted.filter { it.label.contains(query, ignoreCase = true) }
                val expected = matching.filter(::selected) + matching.filterNot(::selected)
                assertEquals("$key / blackWhite=$blackWhite / query=$query",
                    expected.map { "${it.pkgName}|${it.user}" }, items(adapter, query).map { "${it.pkgName}|${it.user}" })
            }
        }
        assertEquals("Sorting must not mutate the cached source", "app.0", rows.first().pkgName)
    }

    @Test fun standaloneDefaultRemainsFirstAndChangingSelectionDoesNotReuseOldMembership() {
        val rows = apps()
        rows.filter { it.pkgName == "app.8" }.forEach { it.isSystemApp = true }
        val prefs = context.getSharedPreferences("standalone-ordering", 0)
        AppHelper.appPrefs = prefs
        prefs.edit().clear().putString("pref_key_pick", "app.8|Activity.8").putInt("pref_key_pick_user", 999).commit()
        val adapter = selector(rows, false, "pref_key_pick")
        assertEquals("", items(adapter)[0].pkgName)
        assertSame(rows[17], items(adapter)[1])
        assertEquals(listOf(items(adapter)[0], rows[17], rows[16]), items(adapter, "Name 8", AppTypeFilter.SYSTEM))
        assertEquals(listOf(items(adapter)[0]), items(adapter, "Name 8", AppTypeFilter.THIRD_PARTY))
        assertEquals("app.8|Activity.8", prefs.getString("pref_key_pick", null))
        prefs.edit().putString("pref_key_pick", "app.15|Activity.15").putInt("pref_key_pick_user", 0).commit()
        ReflectionHelpers.callInstanceMethod<Unit>(adapter, "setupList")
        assertEquals("", items(adapter)[0].pkgName)
        assertSame(rows[30], items(adapter, "Name 1")[1])
        assertEquals(listOf(items(adapter)[0]) + rows.filter { it.label.startsWith("Name 1") }
            .sortedBy { if (it === rows[30]) 0 else 1 }, items(adapter, "Name 1"))
    }
}
