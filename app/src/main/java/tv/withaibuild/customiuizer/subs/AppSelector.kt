package tv.withaibuild.customiuizer.subs

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope

import java.lang.reflect.Method

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.AppSelectionRow
import tv.withaibuild.customiuizer.SubFragmentWithSearch
import tv.withaibuild.customiuizer.utils.selectedAppsFirst
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.utils.AppData
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.AppSelectionSanitizer
import tv.withaibuild.customiuizer.utils.DynamicAppScope
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.mods.utils.FatalErrors

class AppSelector : SubFragmentWithSearch() {

    override val showAppTypeFilter = true
    private var sourceApps: List<AppData> = emptyList()
    private val lockedApps = HashSet<String>()
    private var appsLoaded = false
    private var standalone = false
    private var multi = false
    private var bwlist = false
    private var privacy = false
    private var applock = false
    private var customTitles = false
    private var share = false
    private var openwith = false
    private var selectActivity = false
    private var receiverContext: Context? = null
    private var key: String? = null
    private var mPrivacyAppsMap: HashMap<Int, ArrayList<String>>? = null

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != GlobalActions.EVENT_PREFIX + "PUSHAPPCONFIG") {
                if (isOrderedBroadcast) setResultCode(GlobalActions.ACTION_FAILED)
                return
            }
            if (!ModuleHelper.isTrustedBroadcast(this, "com.miui.home", rejectionResultCode = GlobalActions.ACTION_FAILED)) return
            val datatype = intent.getStringExtra("DATATYPE")
            if (datatype == "privacy") {
                val received = intent.getSerializableExtra("privacyAppsMap", HashMap::class.java) ?: return
                val validated = HashMap<Int, ArrayList<String>>()
                for ((user, apps) in received) {
                    if (user !is Int || apps !is List<*> || apps.any { it !is String }) return
                    validated[user] = ArrayList(apps.filterIsInstance<String>())
                }
                mPrivacyAppsMap = validated
                if (appsLoaded && view != null) setupList()
            }
            if (isOrderedBroadcast) setResultCode(GlobalActions.ACTION_HANDLED)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val args = arguments
        standalone = args?.getBoolean("standalone", false) ?: false
        multi = args?.getBoolean("multi", false) ?: false
        bwlist = args?.getBoolean("bw", false) ?: false
        privacy = args?.getBoolean("privacy", false) ?: false
        applock = args?.getBoolean("applock", false) ?: false
        customTitles = args?.getBoolean("custom_titles", false) ?: false
        share = args?.getBoolean("share", false) ?: false
        openwith = args?.getBoolean("openwith", false) ?: false
        selectActivity = args?.getBoolean("activity", false) ?: false
        key = args?.getString("key")
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (privacy && mPrivacyAppsMap == null) requestPrivacyApps()
        if (appsLoaded) {
            setupList()
        } else {
            viewLifecycleOwner.lifecycleScope.launch {
                delay(animDur.toLong())
                withContext(Dispatchers.IO) { loadApps() }
                appsLoaded = true
                setupList()
            }
        }
    }

    private fun loadApps() {
        val ctx = context ?: return
        try {
            if (selectActivity || privacy || applock || (multi && key != null)) {
                if (openwith) {
                    if (Helpers.openWithAppsList == null) {
                        Helpers.getOpenWithApps(ctx)
                    }
                } else if (share) {
                    if (Helpers.shareAppsList == null) {
                        Helpers.getShareApps(ctx)
                    }
                } else {
                    if (AppHelper.installedAppsList == null) {
                        Helpers.getInstalledApps(ctx)
                    }
                }
            } else {
                if (Helpers.launchableAppsList == null) {
                    Helpers.getLaunchableApps(ctx)
                }
            }
            if (applock) {
                val manager = ctx.getSystemService("security")
                val method = manager?.javaClass?.getDeclaredMethod("getApplicationAccessControlEnabledAsUser",
                    String::class.java, Int::class.javaPrimitiveType)?.apply { isAccessible = true }
                val result = HashSet<String>()
                for (app in AppHelper.installedAppsList.orEmpty()) {
                    if (method?.invoke(manager, app.pkgName, app.user) == true) result.add("${app.pkgName}|${app.user}")
                }
                synchronized(lockedApps) { lockedApps.clear(); lockedApps.addAll(result) }
            }
        } catch (e: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(e)
            if (e is CancellationException) throw e
            e.printStackTrace()
        }
    }

    private fun setupList() {
        val context = context ?: return
        // The app list and the launcher's privacy reply can arrive in either order.
        if (!isAdded || privacy && mPrivacyAppsMap == null) return

        val currentKey = key ?: ""
        val available = when {
            openwith -> Helpers.openWithAppsList
            share -> Helpers.shareAppsList
            privacy || applock || selectActivity || multi -> AppHelper.installedAppsList
            else -> Helpers.launchableAppsList
        } ?: return
        if (multi && currentKey.isNotEmpty()) {
            val multiUser = openwith || share
            val hasSavedClones = multiUser && AppHelper.appPrefs?.getStringSet(currentKey, null)
                ?.any { it.endsWith("|999") } == true
            val availableIdentifiers = HashSet<String>(available.size * 4 / 3 + 1)
            for (app in available) {
                availableIdentifiers.add(
                    if (multiUser) "${app.pkgName}|${app.user}" else app.pkgName,
                )
                // Preserve saved rules without displaying a clone we could not verify.
                if (hasSavedClones && app.dualUserUnverified) availableIdentifiers.add("${app.pkgName}|999")
            }
            AppHelper.appPrefs?.let { prefs ->
                AppSelectionSanitizer.sanitizeOpenSelector(
                    prefs,
                    currentKey,
                    availableIdentifiers,
                    multiUser,
                    bwlist,
                )
            }
            if (DynamicAppScope.requiresTargetAppScope(currentKey)) {
                DynamicAppScope.requestForSelection(
                    context,
                    currentKey,
                    AppHelper.getStringSetOfAppPrefs(currentKey, emptySet()),
                )
            }
        }
        sourceApps = available.filter { !(multi && !share && !openwith ||
            selectActivity && currentKey.contains("pref_key_system_applock_skip_activities")) || it.user == 0 }
        if (standalone && !multi && currentKey.isNotEmpty()) sourceApps = listOf(AppData().apply {
            label = getString(R.string.array_default); enabled = true; prepareForList()
        }) + sourceApps
        sourceApps.forEach { it.prepareForList() }
        refreshRows(sort = true)
        loading = false
    }

    private fun refreshRows(sort: Boolean = false) {
        val selected = if (multi) AppHelper.getStringSetOfAppPrefs(key, emptySet()) else emptySet()
        val black = if (bwlist) AppHelper.getStringSetOfAppPrefs(key + "_black", emptySet()) else emptySet()
        val selectedApp = if (standalone && !multi) AppHelper.getStringOfAppPrefs(key, "") else ""
        val selectedUser = if (standalone) AppHelper.getIntOfAppPrefs(key + "_user", 0) else 0
        val showPackage = key == "pref_key_system_external_links_apps"
        val rows = sourceApps.map { app ->
            val identifier = if (share || openwith) "${app.pkgName}|${app.user}" else app.pkgName
            val checked = when {
                multi -> identifier in selected || !share && !openwith && "${app.pkgName}|0" in selected
                privacy -> mPrivacyAppsMap?.get(app.user)?.contains(app.pkgName) == true
                applock -> "${app.pkgName}|${app.user}" in lockedApps
                standalone -> selectedUser == app.user && (selectedApp == "${app.pkgName}|${app.actName}" || selectedApp.isNullOrEmpty() && app.pkgName.isEmpty())
                else -> null
            }
            AppSelectionRow(app,
                when {
                    customTitles -> AppHelper.getStringOfAppPrefs("$key:${app.pkgName}|${app.actName}|${app.user}", "").orEmpty()
                    showPackage && app.label != app.pkgName -> app.pkgName
                    else -> ""
                },
                if (bwlist) null else checked,
                if (bwlist) getString(when { app.pkgName in selected -> R.string.a14_selection_allow; app.pkgName in black -> R.string.a14_selection_block; else -> R.string.array_default }) else "",
                !applock || app.pkgName != "com.miui.securitycenter")
        }
        appRows = if (sort && (multi || privacy || applock || standalone))
            selectedAppsFirst(ArrayList(rows)) { it.app.pkgName.isEmpty() && it.app.actName.isEmpty() || it.selected == true || bwlist && (it.app.pkgName in selected || it.app.pkgName in black) }
            else rows
    }

    override fun selectApp(row: AppSelectionRow) {
        val app = row.app
        if (multi && key != null) {
            handleMultiSelect(app)
        } else if (selectActivity) {
            val args = Bundle().apply { putString("key", key); putString("package", app.pkgName); putInt("user", app.user) }
            val selector = ActivitySelector().apply { setTargetFragment(this@AppSelector, targetRequestCode) }
            openSubFragment(selector, args, AppHelper.SettingsType.Edit, AppHelper.ActionBarType.HomeUp, R.string.select_activity, R.id.prefs_app_selector)
        } else if (privacy) {
            toggleAppPrivacy(app); refreshRows()
        } else if (applock) {
            handleAppLock(app)
        } else if (customTitles) {
            val k = key ?: return
            AppHelper.showInputDialog(activity, "$k:${app.pkgName}|${app.actName}|${app.user}", R.string.launcher_renameapps_modified, 0, 1) { _, text ->
                val editor = AppHelper.appPrefs?.edit() ?: return@showInputDialog
                val name = "$k:${app.pkgName}|${app.actName}|${app.user}"
                if (text.isNullOrEmpty()) editor.remove(name) else editor.putString(name, text)
                editor.apply(); refreshRows()
            }
        } else {
            val component = if (app.pkgName.isEmpty() && app.actName.isEmpty()) "" else "${app.pkgName}|${app.actName}"
            if (standalone) {
                val pref = key ?: return
                val prefs = AppHelper.appPrefs ?: return
                prefs.edit().putString(pref, component).putInt("${pref}_user", app.user).apply()
            } else {
                val intent = Intent().putExtra("app", component).putExtra("user", app.user)
                targetFragment?.onActivityResult(targetRequestCode, Activity.RESULT_OK, intent)
            }
            finish()
        }
    }

    private fun handleMultiSelect(app: AppData) {
        val key = key ?: return
        val selectedApps = AppHelper.getStringSetOfAppPrefs(key, emptySet())
        if (bwlist) {
            val selectedAppsBlack = AppHelper.getStringSetOfAppPrefs(key + "_black", emptySet())
            when {
                selectedApps.contains(app.pkgName) -> {
                    selectedApps.remove(app.pkgName)
                    selectedAppsBlack.add(app.pkgName)
                }
                selectedAppsBlack.contains(app.pkgName) -> {
                    selectedApps.remove(app.pkgName)
                    selectedAppsBlack.remove(app.pkgName)
                }
                else -> {
                    selectedApps.add(app.pkgName)
                    selectedAppsBlack.remove(app.pkgName)
                }
            }
            AppHelper.appPrefs!!.edit().putStringSet(key + "_black", selectedAppsBlack).apply()
        } else {
            val identifier = if (share || openwith) app.pkgName + "|" + app.user else app.pkgName
            if (!selectedApps.remove(identifier)) {
                if (openwith) {
                    val mimeKey = "${key}_$identifier"
                    val mimeFlags = AppHelper.getIntOfAppPrefs(mimeKey, Helpers.MimeType.ALL)
                    val checkedTypes = BooleanArray(Helpers.MimeType.ALL.countOneBits()) { mimeFlags and (1 shl it) != 0 }
                    val builder = AlertDialog.Builder(requireActivity())
                    builder.setTitle(R.string.system_cleanopenwith_datatype)
                    builder.setMultiChoiceItems(R.array.mimetypes, checkedTypes) { _, which, isChecked ->
                        checkedTypes[which] = isChecked
                    }
                    builder.setCancelable(true)
                    builder.setPositiveButton(android.R.string.ok) { _, _ ->
                        var sum = 0
                        for (i in checkedTypes.indices) if (checkedTypes[i]) sum = sum or (1 shl i)
                        if (sum == 0 || !isAdded) return@setPositiveButton
                        val current = AppHelper.getStringSetOfAppPrefs(key, emptySet())
                        current.add(identifier)
                        AppHelper.appPrefs?.edit()?.putInt(mimeKey, sum)?.putStringSet(key, current)?.apply()
                        refreshRows()
                    }
                    builder.show()
                    return
                }
                selectedApps.add(identifier)
            }
        }
        AppHelper.appPrefs!!.edit().putStringSet(key, selectedApps).apply()
        DynamicAppScope.requestForSelection(context, key, selectedApps)
        refreshRows()
    }

    @SuppressLint("WrongConstant")
    private fun handleAppLock(app: AppData) {
        val act = activity ?: return
        try {
            val mSecurityManager = act.getSystemService("security") ?: return
            val smClass = mSecurityManager::class.java
            val getApplicationAccessControlEnabledAsUser: Method = smClass.getDeclaredMethod("getApplicationAccessControlEnabledAsUser", String::class.java, Int::class.javaPrimitiveType)
            getApplicationAccessControlEnabledAsUser.isAccessible = true
            val setApplicationAccessControlEnabledForUser: Method = smClass.getDeclaredMethod("setApplicationAccessControlEnabledForUser", String::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            setApplicationAccessControlEnabledForUser.isAccessible = true
            val enabled = getApplicationAccessControlEnabledAsUser.invoke(mSecurityManager, app.pkgName, app.user) as? Boolean ?: return
            setApplicationAccessControlEnabledForUser.invoke(mSecurityManager, app.pkgName, !enabled, app.user)
            val identifier = "${app.pkgName}|${app.user}"
            if (enabled) lockedApps.remove(identifier) else lockedApps.add(identifier)
            refreshRows()
        } catch (t: Throwable) {
            t.printStackTrace()
        }
    }

    private fun requestPrivacyApps() {
        val ctx = receiverContext ?: requireContext().applicationContext.also {
            it.registerReceiver(configReceiver, IntentFilter(GlobalActions.EVENT_PREFIX + "PUSHAPPCONFIG"), null, null, Context.RECEIVER_EXPORTED)
            receiverContext = it
        }
        val intent = Intent(GlobalActions.EVENT_PREFIX + "FETCHAPPCONFIG")
        intent.putExtra("DATATYPE", "privacy")
        intent.setPackage("com.miui.home")
        ModuleHelper.sendBroadcastWithIdentity(ctx, intent)
    }

    private fun unregisterReceivers() {
        val ctx = receiverContext ?: return
        receiverContext = null
        try {
            ctx.unregisterReceiver(configReceiver)
        } catch (t: Throwable) { FatalErrors.unwrapAndRethrowIfFatal(t) }
    }

    override fun onDestroy() {
        unregisterReceivers()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && requestCode == targetRequestCode) {
            targetFragment?.onActivityResult(targetRequestCode, Activity.RESULT_OK, data)
            finish()
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun toggleAppPrivacy(app: AppData) {
        val map = mPrivacyAppsMap ?: return
        val user = app.user
        val privacyApps = map[user] ?: ArrayList<String>().also { map[user] = it }
        val isPrivate = !privacyApps.remove(app.pkgName)
        if (isPrivate) privacyApps.add(app.pkgName)
        val intent = Intent(GlobalActions.EVENT_PREFIX + "FETCHAPPCONFIG")
        intent.putExtra("DATATYPE", "privacy_change")
        intent.putExtra("app", app.pkgName)
        intent.putExtra("userId", app.user)
        intent.putExtra("privacy", isPrivate)
        intent.setPackage("com.miui.home")
        ModuleHelper.sendBroadcastWithIdentity(getValidContext(), intent)
    }
}
