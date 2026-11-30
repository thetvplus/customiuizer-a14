package tv.withaibuild.customiuizer.utils

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.xmlpull.v1.XmlPullParser
import tv.withaibuild.customiuizer.BuildConfig
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.io.File

@Suppress("WeakerAccess")
object Helpers {

    // const, not @JvmField val: a const read is inlined at the call site, so the twelve hook-side
    // references to it no longer touch this class and cannot trigger its object initialiser.
    const val modulePkg = BuildConfig.APPLICATION_ID

    // Manifest activity-alias names are component identifiers, not Activity classes.
    const val LAUNCHER_ALIAS_NAME = "tv.withaibuild.customiuizer.GateWayLauncher"
    const val CREDENTIALS_LAUNCHER_ALIAS_NAME = "tv.withaibuild.customiuizer.CredentialsLauncher"

    const val NEW_MODS_SEARCH_QUERY = "\uD83C\uDD95"

    @Volatile
    var allModsList: List<ModData> = emptyList()
        private set

    // One settings-process index; font, density and theme changes do not change its strings.
    private var allModsLocales: String? = null

    @JvmField
    val markColor = Color.rgb(205, 73, 97)

    @JvmField
    val markColorVibrant = Color.rgb(255, 0, 0)

    const val REQUEST_PERMISSIONS_WIFI = 3

    const val REQUEST_PERMISSIONS_BLUETOOTH = 5

    @JvmField
    val newMods = HashSet<String>()

    fun interface InputCallback {
        fun onInputFinished(key: String?, text: String?)
    }

    @JvmStatic
    fun isNightMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    @JvmStatic
    fun isDeviceEncrypted(context: Context?): Boolean {
        context ?: return false
        val policyMgr = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val encryption = policyMgr?.storageEncryptionStatus ?: return false
        return encryption == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
            encryption == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER
    }

    @JvmStatic
    fun launchActivity(act: AppCompatActivity, pkg: String, cmp: String) {
        launchActivity(act, pkg, cmp, false)
    }

    @JvmStatic
    fun launchActivity(act: AppCompatActivity, pkg: String, cmp: String, silent: Boolean): Boolean {
        val pm = act.packageManager
        return try {
            pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            val intent = Intent(Intent.ACTION_MAIN)
            intent.addCategory(Intent.CATEGORY_DEFAULT)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            intent.component = ComponentName(pkg, cmp)
            act.startActivity(intent, android.app.ActivityOptions.makeCustomAnimation(
                act, R.anim.activity_open_enter, R.anim.activity_open_exit
            ).toBundle())
            true
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            if (!silent) Toast.makeText(act, R.string.various_hiddenfeatures_not_found, Toast.LENGTH_LONG).show()
            false
        }
    }

    @JvmStatic
    fun hideKeyboard(act: AppCompatActivity?, view: View?) {
        view ?: return
        try {
            val context = act ?: view.context
            val inputManager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
            val token = act?.currentFocus?.windowToken ?: view.windowToken ?: return
            inputManager.hideSoftInputFromWindow(token, 0)
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            XposedHelpers.log(t)
        }
    }

    @JvmStatic
    fun showOKDialog(context: Context, title: Int, text: Int) {
        AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    @JvmStatic
    fun getAppName(context: Context, pkgActName: String): CharSequence? {
        return getAppName(context, pkgActName, false)
    }

    @JvmStatic
    fun getAppName(context: Context, pkgActName: String, forcePkg: Boolean): CharSequence? {
        val pm = context.packageManager
        val notSelected = context.resources.getString(R.string.notselected)
        val pkgActArray = pkgActName.split(PrefPair.DELIMITER)

        if (pkgActName != notSelected) {
            if (!forcePkg && pkgActArray.size >= 2 && pkgActArray[1].isNotBlank()) {
                return try {
                    pm.getActivityInfo(ComponentName(pkgActArray[0], pkgActArray[1]), 0).loadLabel(pm).toString()
                } catch (e: Throwable) {
                    null
                }
            } else if (pkgActArray[0].isNotBlank()) {
                return try {
                    val ai = pm.getApplicationInfo(pkgActArray[0], 0)
                    pm.getApplicationLabel(ai)
                } catch (e: Throwable) {
                    null
                }
            }
        }
        return null
    }

    @JvmStatic
    fun getAppIcon(context: Context, pkgActName: String): Drawable? {
        return getAppIcon(context, pkgActName, false)
    }

    @JvmStatic
    fun getAppIcon(context: Context, pkgActName: String, forcePkg: Boolean): Drawable? {
        val pm = context.packageManager
        val notSelected = context.resources.getString(R.string.notselected)
        val pkgActArray = pkgActName.split(PrefPair.DELIMITER)

        if (pkgActName != notSelected) {
            if (!forcePkg && pkgActArray.size >= 2 && pkgActArray[1].isNotBlank()) {
                return try {
                    pm.getActivityIcon(ComponentName(pkgActArray[0], pkgActArray[1]))
                } catch (e: Throwable) {
                    null
                }
            } else if (pkgActArray[0].isNotBlank()) {
                return try {
                    pm.getApplicationIcon(pkgActArray[0])
                } catch (e: Throwable) {
                    null
                }
            }
        }
        return null
    }

    @JvmStatic
    fun getShortcutIcon(context: Context, key: String): Drawable {
        val shortcutIconPath = context.filesDir.path + "/shortcuts/" + key + "_shortcut.png"
        val shortcutIconFile = File(shortcutIconPath)
        val shortcutIcon: Drawable? = if (shortcutIconFile.exists()) {
            val bitmap = BitmapFactory.decodeFile(shortcutIconFile.absolutePath)
            if (bitmap != null) BitmapDrawable(context.resources, bitmap) else null
        } else null
        val layers = arrayOf(shortcutIcon ?: ColorDrawable())
        val insetShortcutIcon = LayerDrawable(layers)
        val padding = (5 * context.resources.displayMetrics.density).toInt()
        insetShortcutIcon.setLayerInset(0, padding, padding, padding, padding)
        return insetShortcutIcon
    }

    @Suppress("ConstantConditions")
    @JvmStatic
    fun getActionImageLocal(context: Context, key: String): Drawable? {
        return try {
            val action = AppHelper.getIntOfAppPrefs(key + "_action", 1)
            when (action) {
                8 -> getAppIcon(context, AppHelper.getStringOfAppPrefs(key + "_app", "") ?: "")
                9 -> getShortcutIcon(context, key)
                20 -> getAppIcon(context, AppHelper.getStringOfAppPrefs(key + "_activity", "") ?: "", true)
                else -> null
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun parseModSearchIndex(context: Context, entries: MutableList<ModData>) {
        val res = context.resources
        try {
            res.getXml(R.xml.mod_search_index).use { xml ->
                var eventType = xml.eventType
                var category: ModData.ModCat? = null
                var categoryTitleResId = 0
                var categoryKeywords = ""
                var routeSub: String? = null
                var breadcrumbSubTitleResId = 0
                var breadcrumbSubSubTitleResId = 0
                var searchPage: SearchPreferencePage? = null
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        try {
                            when (xml.name) {
                                "category" -> {
                                    category = ModData.ModCat.valueOf(
                                        xml.getAttributeValue(null, "key")
                                    )
                                    categoryTitleResId =
                                        xml.getAttributeResourceValue(null, "title", 0)
                                    val keywordsRes = xml.getAttributeResourceValue(null, "keywords", 0)
                                    categoryKeywords = if (keywordsRes != 0) res.getString(keywordsRes)
                                        else xml.getAttributeValue(null, "keywords").orEmpty()
                                    routeSub = null
                                    breadcrumbSubTitleResId = 0
                                    breadcrumbSubSubTitleResId = 0
                                }
                                "group" -> {
                                    routeSub = xml.getAttributeValue(null, "routeSub")
                                    breadcrumbSubTitleResId =
                                        xml.getAttributeResourceValue(null, "breadcrumbTitle", 0)
                                    breadcrumbSubSubTitleResId = 0
                                    val pageResId = xml.getAttributeResourceValue(null, "page", 0)
                                    val pageTitleResId = xml.getAttributeResourceValue(null, "pageTitle", 0)
                                    searchPage = if (pageResId != 0 && pageTitleResId != 0) {
                                        SearchPreferencePage(
                                            pageResId,
                                            res.getString(pageTitleResId),
                                            xml.getAttributeValue(null, "pageFragment").orEmpty(),
                                            xml.getAttributeBooleanValue(null, "pageDynamic", false),
                                        )
                                    } else null
                                }
                                "section" -> {
                                    breadcrumbSubSubTitleResId =
                                        xml.getAttributeResourceValue(null, "title", 0)
                                }
                                "mod" -> {
                                    val titleResId =
                                        xml.getAttributeResourceValue(null, "title", 0)
                                    val currentCategory = category
                                    val modKey = xml.getAttributeValue(null, "key").orEmpty()
                                    val supportedOnRom = modKey != "pref_key_various_disable_defraud_apps_detect" ||
                                        !miui.os.Build.IS_INTERNATIONAL_BUILD
                                    val visibleOnRom = modKey != "pref_key_system_cc_switch_qsandnotification" ||
                                        !miui.os.Build.IS_INTERNATIONAL_BUILD
                                    if (titleResId > 0 && categoryTitleResId > 0 && currentCategory != null && supportedOnRom && visibleOnRom) {
                                        val modData = ModData()
                                        modData.title = res.getString(titleResId)
                                        val keywordRes = xml.getAttributeResourceValue(null, "keywords", 0)
                                        val keywords = if (keywordRes != 0) res.getString(keywordRes)
                                            else xml.getAttributeValue(null, "keywords").orEmpty()
                                        modData.searchKeywords = if (categoryKeywords.isEmpty()) keywords
                                            else categoryKeywords + " " + keywords
                                        modData.breadcrumbs = buildString {
                                            append(res.getString(categoryTitleResId))
                                            if (breadcrumbSubTitleResId > 0) {
                                                append('/')
                                                append(res.getString(breadcrumbSubTitleResId))
                                            }
                                            searchPage?.let {
                                                append('/')
                                                append(it.title)
                                            }
                                            if (breadcrumbSubSubTitleResId > 0) {
                                                append('/')
                                                append(res.getString(breadcrumbSubSubTitleResId))
                                            }
                                        }
                                        modData.key = modKey
                                        modData.cat = currentCategory
                                        modData.sub = routeSub
                                        modData.page = searchPage
                                        modData.order = xml.getAttributeIntValue(null, "order", 0)
                                        entries.add(modData)
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            FatalErrors.rethrowIfFatal(t)
                            t.printStackTrace()
                        }
                    }
                    eventType = xml.next()
                }
            }
        } catch (t: Throwable) {
            FatalErrors.rethrowIfFatal(t)
            t.printStackTrace()
        }
    }

    /**
     * Builds the searchable index of every mod, in the order the search results are shown.
     *
     * Sorting here rather than after each filter pass is what lets the filter be a single
     * linear scan: a subsequence of a sorted list is still sorted, so filtering preserves
     * the order. The list is rebuilt only on an explicit reload, while the filter runs on
     * every keystroke.
     */
    @JvmStatic
    @Synchronized
    fun getAllMods(context: Context, force: Boolean) {
        val locales = context.resources.configuration.locales.toLanguageTags()
        if (!force && allModsList.isNotEmpty() && allModsLocales == locales) return
        val snapshot = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration))
        val entries = ArrayList<ModData>()
        parseModSearchIndex(snapshot, entries)
        entries.sortWith(MOD_DISPLAY_ORDER)
        // Readers see only complete indexes. A locale changed during preparation
        // invalidates this result; the configuration callback owns the next rebuild.
        if (snapshot.resources.configuration.locales == context.resources.configuration.locales) {
            allModsList = entries
            allModsLocales = snapshot.resources.configuration.locales.toLanguageTags()
        }
    }

    /** Breadcrumb first, then title; both case-insensitive. */
    @JvmField
    val MOD_DISPLAY_ORDER = Comparator<ModData> { a, b ->
        val byBreadcrumbs = a.breadcrumbs.compareTo(b.breadcrumbs, ignoreCase = true)
        if (byBreadcrumbs != 0) byBreadcrumbs else a.title.compareTo(b.title, ignoreCase = true)
    }

}
