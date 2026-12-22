package tv.withaibuild.customiuizer.subs

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import miui.os.Build
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.SubFragment
import tv.withaibuild.customiuizer.mods.GlobalActions
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.prefs.CheckBoxPreferenceEx
import tv.withaibuild.customiuizer.prefs.PreferenceEx
import tv.withaibuild.customiuizer.utils.AppHelper
import tv.withaibuild.customiuizer.utils.MaintenanceJournal
import tv.withaibuild.customiuizer.utils.UpdaterServices
import tv.withaibuild.customiuizer.utils.isComponentState
import tv.withaibuild.customiuizer.utils.maintenanceComponents
import tv.withaibuild.customiuizer.utils.parseMaintenanceStates
import tv.withaibuild.customiuizer.utils.XposedServiceManager

class Various : SubFragment() {
    private val maintenanceContext by lazy { requireContext().applicationContext }
    private val maintenanceJournal get() = MaintenanceJournal.open(maintenanceContext)

    private fun recoverySnapshot(key: String) = ModuleHelper.guarded<MaintenanceJournal.Snapshot?>(null) {
        maintenanceJournal.snapshot(key)
    }

    private fun configureMaintenancePreference(preference: CheckBoxPreferenceEx) {
        if (!preference.extras.containsKey("maintenance_summary"))
            preference.extras.putCharSequence("maintenance_summary", preference.summary)
        preference.isPersistent = false
        val configured = AppHelper.appPrefs?.getBoolean(preference.key, false) == true
        val retained = maintenanceJournal.contains(preference.key)
        preference.isChecked = configured || retained
        preference.summary = if (retained && !configured) maintenanceContext.getString(R.string.various_maintenance_recovery)
            else preference.extras.getCharSequence("maintenance_summary")
    }

    private companion object {
        const val UPDATER_PACKAGE = UpdaterServices.PACKAGE
        const val UPDATE_SERVICES_PREF = UpdaterServices.KEY
        const val SYSTEM_APP_UPDATER_PREF = "pref_key_various_disable_system_app_updater"
        const val UPDATE_SERVICE_NAMES_SNAPSHOT = "internal_updater_service_names"
        const val UPDATE_SERVICE_STATES_SNAPSHOT = "internal_updater_service_states"
        const val CLEAR_UPDATE_PREF = "pref_key_various_clear_update_state"
        const val MIUI_DAEMON_PACKAGE = "com.miui.daemon"
        const val MIUI_DAEMON_PREF = "pref_key_various_disable_miui_daemon"
        const val MIUI_DAEMON_STATE_SNAPSHOT = "internal_miui_daemon_application_state"
        const val DAEMON_NETWORK_TRIM_PREF = "pref_key_various_trim_miui_daemon_network"
        const val XIAOMI_ANALYTICS_TRIM_PREF = "pref_key_various_disable_xiaomi_analytics"
        const val SECURITY_CENTER_MARKETING_TRIM_PREF =
            "pref_key_various_trim_security_center_marketing"
        const val SECURITY_CENTER_ANTIVIRUS_TRIM_PREF =
            "pref_key_various_remove_security_center_antivirus"
        const val PROFILE_PACKAGES_SUFFIX = "_packages"
        const val PROFILE_COMPONENTS_SUFFIX = "_components"
        const val PROFILE_STATES_SUFFIX = "_states"
        val DAEMON_NETWORK_COMPONENTS = listOf(
            ComponentName(
                MIUI_DAEMON_PACKAGE,
                "com.miui.daemon.performance.cloudcontrol.CloudControlSyncService"
            ),
            ComponentName(
                MIUI_DAEMON_PACKAGE,
                "com.miui.daemon.performance.mispeed.CloudServerReceiver"
            ),
            ComponentName(
                MIUI_DAEMON_PACKAGE,
                "com.miui.daemon.mqsas.jobs.EventUploadService"
            ),
            ComponentName(
                MIUI_DAEMON_PACKAGE,
                "com.miui.daemon.mqsas.jobs.FileUploadService"
            ),
            ComponentName(
                MIUI_DAEMON_PACKAGE,
                "com.miui.daemon.mqsas.jobs.HeartBeatUploadService"
            )
        )
        val SECURITY_CENTER_MARKETING_COMPONENTS = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.analytics.RemoteAnalyticsReceiver"),
            ComponentName(
                "com.miui.securitycenter",
                "com.facebook.ads.AudienceNetworkContentProvider"
            ),
            ComponentName(
                "com.miui.securitycenter",
                "com.my.target.common.MyTargetContentProvider"
            ),
            ComponentName(
                "com.miui.securitycenter",
                "com.yandex.mobile.ads.core.initializer.MobileAdsInitializeProvider"
            ),
            ComponentName("com.miui.securitycenter", "com.yandex.metrica.MetricaService"),
            ComponentName("com.miui.securitycenter", "com.yandex.metrica.ConfigurationService"),
            ComponentName(
                "com.miui.securitycenter",
                "com.yandex.metrica.ConfigurationJobService"
            ),
            ComponentName(
                "com.miui.securitycenter",
                "com.yandex.metrica.PreloadInfoContentProvider"
            )
        )
        val SECURITY_CENTER_ANTIVIRUS_COMPONENTS = listOf(
            "com.miui.antivirus.activity.MainActivity",
            "com.miui.antivirus.activity.SettingsActivity",
            "com.miui.antivirus.whitelist.WhiteListActivity",
            "com.miui.antivirus.activity.VirusMonitorDialogActivity",
            "com.miui.antivirus.activity.DangerousAlertActivity",
            "com.miui.antivirus.activity.VirusDetailActivity",
            "com.miui.antivirus.activity.MonitoredAppSettingsActivity",
            "com.miui.antivirus.activity.WebsiteSecurityCheckActivity",
            "com.miui.antivirus.activity.SignExceptionActivity",
            "com.miui.antivirus.service.GuardService",
            "com.miui.antivirus.service.DialogService",
            "com.miui.antivirus.service.VirusAutoUpdateJobService",
            "com.miui.antivirus.receiver.UpdaterReceiver",
            "com.miui.securityscan.job.ScanJobService"
        ).map { className -> ComponentName("com.miui.securitycenter", className) }
        val XIAOMI_ANALYTICS_PACKAGES = listOf("com.miui.analytics", "com.miui.msa.global")
        const val BLOCK_NOTIFICATION_PROMPTS_PREF =
            "pref_key_various_block_notification_permission_prompts"
        const val BLOCK_LOCATION_PROMPTS_PREF =
            "pref_key_various_block_location_permission_prompts"
        val PERMISSION_CONTROLLER_PACKAGES = listOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller"
        )
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        selectSub()
        if (Build.IS_INTERNATIONAL_BUILD) {
            findPreference<Preference>("pref_key_various_disable_defraud_apps_detect")?.isVisible = false
        }
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        findPreference<Preference>("pref_key_various_alarmcompat_apps")?.setOnPreferenceClickListener(openAppsEdit)

        findPreference<Preference>("pref_key_various_calluibright_cat")?.setOnPreferenceClickListener {
            openSubFragment(Various_CallUIBright(), null, AppHelper.SettingsType.Preference, AppHelper.ActionBarType.HomeUp, R.string.various_calluibright_title, R.id.prefs_various_calluibright)
            true
        }

        findPreference<Preference>("pref_key_various_hiddenfeatures_cat")?.setOnPreferenceClickListener {
            openSubFragment(Various_HiddenFeatures(), null, AppHelper.SettingsType.Preference, AppHelper.ActionBarType.HomeUp, R.string.various_hiddenfeatures_title, R.id.prefs_various_hiddenfeatures)
            true
        }

        setupUpdaterServiceControl()
        setupPackageTrimProfile(SYSTEM_APP_UPDATER_PREF, listOf("com.xiaomi.discover"),
            R.string.various_disable_system_app_updater_confirm)
        setupUpdaterStateCleaner()
        setupMiuiDaemonControl()
        // The two Security Center profiles share one manifest read for this page only.
        val declarations = HashMap<String, Set<String>>(2)
        setupComponentTrimProfile(
            declarations,
            DAEMON_NETWORK_TRIM_PREF,
            DAEMON_NETWORK_COMPONENTS,
            R.string.various_trim_miui_daemon_network_confirm
        )
        setupPackageTrimProfile(
            XIAOMI_ANALYTICS_TRIM_PREF,
            XIAOMI_ANALYTICS_PACKAGES,
            R.string.various_disable_xiaomi_analytics_confirm
        )
        setupComponentTrimProfile(
            declarations,
            SECURITY_CENTER_MARKETING_TRIM_PREF,
            SECURITY_CENTER_MARKETING_COMPONENTS,
            R.string.various_trim_security_center_marketing_confirm
        )
        setupComponentTrimProfile(
            declarations,
            SECURITY_CENTER_ANTIVIRUS_TRIM_PREF,
            SECURITY_CENTER_ANTIVIRUS_COMPONENTS,
            R.string.various_remove_security_center_antivirus_confirm
        )
        setupPermissionControllerScopeRequests()

        val installer = findPreference<CheckBoxPreferenceEx>("pref_key_various_miuiinstaller") ?: return
        val enabled = ModuleHelper.guarded<Boolean?>(null) {
            try {
                maintenanceContext.packageManager.getApplicationInfo("com.miui.packageinstaller",
                    PackageManager.MATCH_DISABLED_COMPONENTS).enabled
            } catch (_: PackageManager.NameNotFoundException) { false }
        } ?: return
        if (!enabled) {
            installer.isChecked = false
            installer.setUnsupported(true)
            installer.setSummary(R.string.various_miuiinstaller_error)
        }
    }

    private fun setupPermissionControllerScopeRequests() {
        for (key in listOf(BLOCK_NOTIFICATION_PROMPTS_PREF, BLOCK_LOCATION_PROMPTS_PREF)) {
            val preference = findPreference<CheckBoxPreferenceEx>(key) ?: continue
            preference.setOnPreferenceChangeListener { _, newValue ->
                if (newValue != true) return@setOnPreferenceChangeListener true
                val scopeContext = maintenanceContext
                val packageManager = scopeContext.packageManager
                val installedTargets = PERMISSION_CONTROLLER_PACKAGES.filter { packageName ->
                    try {
                        packageManager.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS)
                        true
                    } catch (_: PackageManager.NameNotFoundException) { false }
                }
                if (installedTargets.isEmpty()) return@setOnPreferenceChangeListener true
                val requested = XposedServiceManager.requestScope(installedTargets) {
                        success, message ->
                    if (!success) {
                        AppHelper.log("PermissionScope", message ?: "scope request rejected")
                        Toast.makeText(
                            scopeContext,
                            R.string.various_permission_scope_failed,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                if (!requested) {
                    Toast.makeText(
                        scopeContext,
                        R.string.various_permission_scope_unavailable,
                        Toast.LENGTH_LONG
                    ).show()
                }
                true
            }
        }
    }

    private fun setupUpdaterStateCleaner() {
        val preference = findPreference<PreferenceEx>(CLEAR_UPDATE_PREF) ?: return
        preference.setOnPreferenceClickListener {
            val activity = activity ?: return@setOnPreferenceClickListener false
            AlertDialog.Builder(activity)
                .setTitle(R.string.various_clear_update_state_title)
                .setMessage(R.string.various_clear_update_state_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    requestMaintenanceAction(preference,
                        Intent(GlobalActions.CLEAR_UPDATER_REMINDER_ACTION).setPackage("android"),
                        R.string.various_clear_update_state_success, R.string.various_clear_update_state_failed)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
    }

    private fun setupMiuiDaemonControl() {
        val preference = findPreference<CheckBoxPreferenceEx>(MIUI_DAEMON_PREF) ?: return
        configureMaintenancePreference(preference)
        val context = context ?: return
        try {
            val info = context.packageManager.getApplicationInfo(
                MIUI_DAEMON_PACKAGE,
                PackageManager.MATCH_DISABLED_COMPONENTS
            )
            if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) {
                throw PackageManager.NameNotFoundException()
            }
        } catch (_: PackageManager.NameNotFoundException) {
            preference.setUnsupported(true)
            preference.setSummary(R.string.various_disable_miui_daemon_unavailable)
            return
        }
        preference.setOnPreferenceChangeListener { _, value ->
            val disable = value == true
            if (disable == preference.isChecked) return@setOnPreferenceChangeListener false
            val targetState = if (disable) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
            } else {
                recoverySnapshot(MIUI_DAEMON_PREF)?.original?.singleOrNull()
                    ?: AppHelper.appPrefs?.getInt(MIUI_DAEMON_STATE_SNAPSHOT, Int.MIN_VALUE)
                    ?.takeIf { it != Int.MIN_VALUE }
                    ?: return@setOnPreferenceChangeListener missingSnapshot(preference)
            }
            val runAction = {
                val intent = Intent(GlobalActions.SET_MIUI_DAEMON_STATE_ACTION).apply {
                    setPackage("android")
                    putExtra(GlobalActions.EXTRA_APPLICATION_STATE, targetState)
                }
                requestMaintenanceAction(
                    preference,
                    intent,
                    R.string.various_disable_miui_daemon_success,
                    R.string.various_disable_miui_daemon_failed,
                    profileEnabled = disable
                )
            }
            if (disable) {
                val activity = activity ?: return@setOnPreferenceChangeListener false
                AlertDialog.Builder(activity)
                    .setTitle(R.string.various_disable_miui_daemon_title)
                    .setMessage(R.string.various_disable_miui_daemon_confirm)
                    .setPositiveButton(android.R.string.ok) { _, _ -> runAction() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } else {
                runAction()
            }
            false
        }
    }

    private fun setupComponentTrimProfile(
        declarations: MutableMap<String, Set<String>>,
        preferenceKey: String,
        knownComponents: List<ComponentName>,
        confirmation: Int
    ) {
        val preference = findPreference<CheckBoxPreferenceEx>(preferenceKey) ?: return
        configureMaintenancePreference(preference)
        val packageManager = context?.packageManager ?: return
        val available = knownComponents.filter { component ->
            component.className in declarations.getOrPut(component.packageName) {
                packageManager.maintenanceComponents(component.packageName)
            }
        }
        if (available.isEmpty()) {
            preference.setUnsupported(true)
            preference.setSummary(R.string.various_xiaomi_trim_unavailable)
            return
        }
        preference.setOnPreferenceChangeListener { _, value ->
            val enable = value == true
            if (enable == preference.isChecked) return@setOnPreferenceChangeListener false
            val snapshot = if (enable) null else ModuleHelper.guarded<Pair<List<ComponentName>, IntArray>?>(null) {
                readComponentProfileSnapshot(preferenceKey)
            }
            if (!enable && snapshot == null) {
                if (!ModuleHelper.guarded(false) { offerComponentDefaults(preference, available); true })
                    missingSnapshot(preference)
                return@setOnPreferenceChangeListener false
            }
            val targets = snapshot?.first ?: available
            if (!enable && targets.any { it !in knownComponents }) return@setOnPreferenceChangeListener missingSnapshot(preference)
            val requestedStates = snapshot?.second ?: IntArray(targets.size) { PackageManager.COMPONENT_ENABLED_STATE_DISABLED }
            val runAction = {
                val intent = Intent(GlobalActions.SET_XIAOMI_COMPONENTS_ACTION).apply {
                    setPackage("android")
                    putExtra(
                        GlobalActions.EXTRA_PACKAGE_NAMES,
                        targets.map { it.packageName }.toTypedArray()
                    )
                    putExtra(
                        GlobalActions.EXTRA_COMPONENT_NAMES,
                        targets.map { it.className }.toTypedArray()
                    )
                    putExtra(GlobalActions.EXTRA_COMPONENT_STATES, requestedStates)
                }
                requestMaintenanceAction(
                    preference,
                    intent,
                    R.string.various_xiaomi_trim_success,
                    R.string.various_xiaomi_trim_failed,
                    profileEnabled = enable
                )
            }
            if (enable) showTrimConfirmation(confirmation, targets.size, runAction)
            else runAction()
            false
        }
    }

    // Only a checked component group without a usable record reaches this path.
    // Never infer an original package state or reset a manually enabled component.
    private fun offerComponentDefaults(preference: CheckBoxPreferenceEx, available: List<ComponentName>) {
        val activity = activity ?: return
        val pm = activity.packageManager
        val pkg = available.first().packageName
        val disabled = available.mapNotNull {
            require(it.packageName == pkg)
            val state = pm.getComponentEnabledSetting(it)
            require(isComponentState(state))
            it.className.takeIf { state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED }
        }
        val repair = maintenanceJournal.ComponentRepair(preference.key, pkg, disabled)
        fun finish() = repair.finish { saveMaintenanceSwitch(preference.key, false) }
        if (disabled.isEmpty()) {
            finish()
            configureMaintenancePreference(preference)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle(preference.title)
            .setMessage(getString(R.string.various_maintenance_defaults_confirm, disabled.joinToString("\n")))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!isResumed || !preference.isEnabled || !preference.isChecked) return@setPositiveButton
                if (!ModuleHelper.guarded(false) { repair.current() }) {
                    missingSnapshot(preference)
                    return@setPositiveButton
                }
                requestMaintenanceAction(preference, repair.request(), R.string.various_xiaomi_trim_success,
                    R.string.various_xiaomi_trim_failed, onVerified = ::finish)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setupPackageTrimProfile(
        preferenceKey: String,
        knownPackages: List<String>,
        confirmation: Int
    ) {
        val preference = findPreference<CheckBoxPreferenceEx>(preferenceKey) ?: return
        val packageManager = context?.packageManager ?: return
        val updater = preferenceKey == SYSTEM_APP_UPDATER_PREF
        fun entryOnly(): Boolean {
            if (!updater || maintenanceJournal.contains(preferenceKey)) return false
            val prefs = AppHelper.appPrefs ?: return false
            return !prefs.contains(preferenceKey + PROFILE_PACKAGES_SUFFIX) &&
                !prefs.contains(preferenceKey + PROFILE_STATES_SUFFIX)
        }
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS or
            (if (updater) PackageManager.MATCH_UNINSTALLED_PACKAGES else 0)
        val installed = ArrayList<String>(knownPackages.size)
        for (pkg in knownPackages) {
            val info = try {
                packageManager.getApplicationInfo(pkg, flags)
            } catch (_: PackageManager.NameNotFoundException) { continue }
            if (info.flags and ApplicationInfo.FLAG_SYSTEM == 0) continue
            if (info.flags and ApplicationInfo.FLAG_INSTALLED != 0) {
                installed.add(pkg)
            } else if (entryOnly()) {
                // Removed for this user. The ordinary preference controls only the Settings entry.
                return
            }
        }
        configureMaintenancePreference(preference)
        fun unavailable() {
            preference.setUnsupported(true)
            preference.setSummary(R.string.various_xiaomi_trim_unavailable)
        }
        if (installed.isEmpty() && !(preference.isChecked && entryOnly())) return unavailable()
        preference.setOnPreferenceChangeListener { _, value ->
            val enable = value == true
            if (enable == preference.isChecked) return@setOnPreferenceChangeListener false
            val snapshot = if (enable) null else readPackageProfileSnapshot(preferenceKey)
            if (!enable && snapshot == null) {
                // A hide-only setting owns no package state, even after removal or reinstall.
                if (!entryOnly()) return@setOnPreferenceChangeListener missingSnapshot(preference)
                if (AppHelper.appPrefs?.edit()?.putBoolean(preferenceKey, false)?.commit() == true) {
                    preference.isChecked = false
                    if (installed.isEmpty()) unavailable()
                } else Toast.makeText(preference.context, R.string.various_xiaomi_trim_failed, Toast.LENGTH_LONG).show()
                return@setOnPreferenceChangeListener false
            }
            val targets = snapshot?.first ?: installed
            if (!enable && targets.any { it !in knownPackages }) return@setOnPreferenceChangeListener missingSnapshot(preference)
            val requestedStates = snapshot?.second ?: IntArray(targets.size) { PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER }
            val runAction = {
                val intent = Intent(GlobalActions.SET_XIAOMI_PACKAGES_ACTION).apply {
                    setPackage("android")
                    putExtra(GlobalActions.EXTRA_PACKAGE_NAMES, targets.toTypedArray())
                    putExtra(GlobalActions.EXTRA_COMPONENT_STATES, requestedStates)
                }
                requestMaintenanceAction(
                    preference,
                    intent,
                    R.string.various_xiaomi_trim_success,
                    R.string.various_xiaomi_trim_failed,
                    profileEnabled = enable
                )
            }
            if (enable) showTrimConfirmation(confirmation, targets.size, runAction)
            else runAction()
            false
        }
    }

    private fun showTrimConfirmation(message: Int, count: Int, action: () -> Unit) {
        val activity = activity ?: return
        AlertDialog.Builder(activity)
            .setTitle(R.string.various_xiaomi_trim_confirm_title)
            .setMessage(getString(message, count))
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // MaintenanceJournal already owns the original states until a verified restore.
    // Retire the old preference copies only after a successful change.
    private fun saveMaintenanceSwitch(key: String, enabled: Boolean) {
        val edit = checkNotNull(AppHelper.appPrefs).edit().putBoolean(key, enabled)
        when (key) {
            UPDATE_SERVICES_PREF -> edit.remove(UPDATE_SERVICE_NAMES_SNAPSHOT).remove(UPDATE_SERVICE_STATES_SNAPSHOT)
            MIUI_DAEMON_PREF -> edit.remove(MIUI_DAEMON_STATE_SNAPSHOT)
            else -> edit.remove(key + PROFILE_PACKAGES_SUFFIX).remove(key + PROFILE_COMPONENTS_SUFFIX)
                .remove(key + PROFILE_STATES_SUFFIX)
        }
        check(edit.commit())
    }

    private fun readComponentProfileSnapshot(
        key: String
    ): Pair<List<ComponentName>, IntArray>? {
        recoverySnapshot(key)?.let { saved ->
            return saved.targets.map { ComponentName(it.packageName, it.component ?: return null) } to saved.original
        }
        if (maintenanceJournal.contains(key)) return null
        val prefs = AppHelper.appPrefs ?: return null
        val packages = prefs.getString(key + PROFILE_PACKAGES_SUFFIX, null)
            ?.split('\n') ?: return null
        val names = prefs.getString(key + PROFILE_COMPONENTS_SUFFIX, null)
            ?.split('\n') ?: return null
        val states = readProfileStates(key) ?: return null
        if (packages.isEmpty() || packages.size != names.size || names.size != states.size) return null
        return names.indices.map { ComponentName(packages[it], names[it]) } to states
    }

    private fun readPackageProfileSnapshot(key: String): Pair<List<String>, IntArray>? {
        recoverySnapshot(key)?.let { saved -> return saved.targets.map { it.packageName } to saved.original }
        if (maintenanceJournal.contains(key)) return null
        val packages = AppHelper.appPrefs?.getString(key + PROFILE_PACKAGES_SUFFIX, null)
            ?.split('\n') ?: return null
        val states = readProfileStates(key) ?: return null
        return if (packages.isNotEmpty() && packages.size == states.size) packages to states else null
    }

    private fun readProfileStates(key: String): IntArray? =
        parseMaintenanceStates(AppHelper.appPrefs?.getString(key + PROFILE_STATES_SUFFIX, null))

    private fun missingSnapshot(preference: Preference): Boolean {
        Toast.makeText(preference.context, R.string.various_maintenance_missing, Toast.LENGTH_LONG).show()
        return false
    }

    private fun requestMaintenanceAction(
        preference: Preference,
        intent: Intent,
        successMessage: Int,
        failedMessage: Int,
        profileEnabled: Boolean? = null,
        onVerified: (() -> Unit)? = null,
    ) {
        val context = context ?: return
        val journal = maintenanceJournal
        val attempt = if (profileEnabled == null) null else ModuleHelper.guarded<MaintenanceJournal.Attempt?>(null) {
            journal.prepare(preference.key, intent, profileEnabled)
        }
        if (profileEnabled != null && attempt == null) {
            if (!profileEnabled) missingSnapshot(preference)
            else Toast.makeText(context, failedMessage, Toast.LENGTH_LONG).show()
            return
        }
        fun complete(handled: Boolean, failure: Int = failedMessage) {
            val verified = handled && ModuleHelper.guarded(false) {
                if (attempt?.verify() == false) return@guarded false
                if (profileEnabled != null) saveMaintenanceSwitch(preference.key, profileEnabled)
                attempt?.finish()
                onVerified?.invoke()
                true
            }
            if (!verified) {
                recoverMaintenanceFailure(context, preference, intent, attempt, failure)
                return
            }
            if (preference is CheckBoxPreferenceEx) configureMaintenancePreference(preference)
            if (successMessage != 0) Toast.makeText(context, successMessage, Toast.LENGTH_LONG).show()
        }
        fun send() {
            // Only a committed switch proves the earlier restriction finished. A journal alone
            // can belong to a request still queued when the settings page was recreated.
            if (attempt?.alreadyRestored == true && AppHelper.appPrefs?.getBoolean(preference.key, false) == true) {
                return complete(true)
            }
            preference.isEnabled = false
            val resultReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    preference.isEnabled = true
                    complete(resultCode == GlobalActions.ACTION_HANDLED,
                        if (resultCode == GlobalActions.ACTION_UNHANDLED) R.string.various_disable_update_services_bridge_unavailable
                        else failedMessage)
                }
            }
            try {
                ModuleHelper.sendOrderedBroadcastWithIdentity(context, intent, null, resultReceiver,
                    Handler(Looper.getMainLooper()), GlobalActions.ACTION_UNHANDLED)
            } catch (t: Throwable) {
                preference.isEnabled = true
                FatalErrors.unwrapAndRethrowIfFatal(t)
                AppHelper.log("SystemMaintenance", t)
                complete(false)
            }
        }
        if (attempt?.needsConfirmation != true) return send()
        AlertDialog.Builder(activity ?: return)
            .setTitle(preference.title)
            .setMessage(getString(R.string.various_maintenance_upgrade_confirm, attempt.packageNames))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!isResumed || !preference.isEnabled) return@setPositiveButton
                val confirmed = ModuleHelper.guarded(false) {
                    attempt.confirmUpgrade(intent, maintenanceContext.packageManager)
                }
                if (confirmed) send() else Toast.makeText(context, failedMessage, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun recoverMaintenanceFailure(context: Context, preference: Preference, request: Intent,
        attempt: MaintenanceJournal.Attempt?, message: Int) {
        val complete = {
            ModuleHelper.guarded {
                if (attempt?.rollbackComplete() == true) {
                    check(AppHelper.appPrefs?.edit()?.putBoolean(preference.key, false)?.commit() == true)
                    attempt.recovered()
                }
                if (preference is CheckBoxPreferenceEx) configureMaintenancePreference(preference)
            }
            preference.isEnabled = true
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
        val rollback = ModuleHelper.guarded<Intent?>(null) { attempt?.rollbackIntent(request) }
        if (rollback == null) { complete(); return }
        preference.isEnabled = false
        try {
            // One bounded compensation request; an unsuccessful rollback keeps recovery on disk.
            ModuleHelper.sendOrderedBroadcastWithIdentity(context, rollback, null,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent?) = ModuleHelper.guarded { complete() }
                }, Handler(Looper.getMainLooper()), GlobalActions.ACTION_UNHANDLED)
        } catch (error: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(error)
            complete()
        }
    }

    private fun declaredUpdaterServices() = ModuleHelper.guarded<Array<String>?>(null) {
        UpdaterServices.declared(maintenanceContext.packageManager)
    }

    private fun setupUpdaterServiceControl() {
        val preference = findPreference<CheckBoxPreferenceEx>(UPDATE_SERVICES_PREF) ?: return
        configureMaintenancePreference(preference)
        val current = declaredUpdaterServices()
        findPreference<Preference>("pref_key_various_restore_update_services")?.setOnPreferenceClickListener {
            if (preference.isEnabled || current == null) showUpdaterDefaults(preference)
            true
        }
        findPreference<Preference>("pref_key_various_open_system_update")?.setOnPreferenceClickListener {
            when {
                current == null && preference.isChecked -> updaterMessage(R.string.various_disable_update_services_unavailable)
                current == null -> openUpdater()
                preference.isEnabled -> restoreUpdater(preference, open = true)
            }
            true
        }
        if (current == null) {
            preference.setUnsupported(true)
            preference.setSummary(R.string.various_disable_update_services_unavailable)
            return
        }
        preference.setOnPreferenceChangeListener { _, value ->
            if ((value == true) == preference.isChecked) return@setOnPreferenceChangeListener false
            if (value == true) {
                val activity = activity ?: return@setOnPreferenceChangeListener false
                AlertDialog.Builder(activity)
                    .setTitle(R.string.various_disable_update_services_title)
                    .setMessage(getString(R.string.various_disable_update_services_confirm, current.size))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val latest = declaredUpdaterServices()
                        if (latest == null || !latest.contentEquals(current)) {
                            Toast.makeText(context, R.string.various_disable_update_services_failed, Toast.LENGTH_LONG).show()
                            return@setPositiveButton
                        }
                        requestUpdaterServiceState(
                            preference,
                            true,
                            latest,
                            IntArray(latest.size) {
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                            }
                        )
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } else {
                restoreUpdater(preference, open = false)
            }
            false
        }
    }

    private fun readUpdaterServiceSnapshot(): Pair<Array<String>, IntArray>? {
        val journal = maintenanceJournal
        journal.snapshot(UPDATE_SERVICES_PREF, UPDATER_PACKAGE)?.let { saved ->
            return saved.targets.map { it.component ?: return null }.toTypedArray() to saved.original
        }
        if (journal.contains(UPDATE_SERVICES_PREF)) return null
        val prefs = AppHelper.appPrefs ?: return null
        val names = prefs.getString(UPDATE_SERVICE_NAMES_SNAPSHOT, null)
            ?.split('\n')
            ?.toTypedArray()
            ?: return null
        val states = parseMaintenanceStates(prefs.getString(UPDATE_SERVICE_STATES_SNAPSHOT, null))
            ?: return null
        return if (names.isNotEmpty() && names.none { it.isEmpty() } && names.size == states.size) names to states else null
    }

    private fun updaterMessage(message: Int) = Toast.makeText(maintenanceContext, message, Toast.LENGTH_LONG).show()

    private fun updaterStatus() = ModuleHelper.guarded<UpdaterServices.Status?>(null) {
        UpdaterServices.status(maintenanceContext.packageManager)
    }

    private fun showUpdaterDefaults(preference: CheckBoxPreferenceEx) {
        val activity = activity ?: return
        val status = updaterStatus() ?: return updaterMessage(R.string.various_disable_update_services_unavailable)
        val changed = status.states.values.any { it != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }
        val canRestore = preference.isEnabled && status.states.isNotEmpty() && (changed || preference.isChecked)
        val message = buildString {
            append(UPDATER_PACKAGE).append(' ').append(status.version)
            for ((name, state) in status.states) {
                val label = when (state) {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> R.string.array_disable
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> R.string.array_enable
                    else -> R.string.array_default
                }
                append("\n").append(name.removePrefix("$UPDATER_PACKAGE.")).append(" · ").append(getString(label))
            }
            if (status.blocked.isNotEmpty()) {
                append("\n\n").append(getString(R.string.various_updater_blocked))
                for (name in status.blocked) append("\n× ").append(name.removePrefix("$UPDATER_PACKAGE."))
            }
            if (canRestore) append("\n\n").append(getString(R.string.various_updater_defaults_confirm))
            else if (status.blocked.isEmpty()) {
                val summary = if (status.states.isEmpty()) R.string.various_disable_update_services_unavailable
                    else R.string.various_updater_defaults_done
                append("\n\n").append(getString(summary))
            }
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.various_restore_update_services)
            .setMessage(message)
        if (!canRestore) {
            dialog.setPositiveButton(android.R.string.ok, null).show()
            return
        }
        confirmUpdaterRepair(preference, status, dialog, open = false, defaults = true)
    }

    private fun openUpdater(status: UpdaterServices.Status? = updaterStatus()) {
        val activity = activity ?: return
        if (!isResumed) return
        if (status == null) return updaterMessage(R.string.various_disable_update_services_unavailable)
        if (!status.readyToOpen) return updaterMessage(R.string.various_updater_blocked)
        val opened = ModuleHelper.guarded(false) {
            val intent = Intent("miui.intent.action.CHECK_UPDATE").setPackage(UPDATER_PACKAGE)
            val target = activity.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            if (target == null || !target.exported || target.packageName != UPDATER_PACKAGE ||
                target.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0
            ) return@guarded false
            activity.startActivity(intent)
            true
        }
        if (!opened) updaterMessage(R.string.various_disable_update_services_unavailable)
    }

    private fun restoreUpdater(preference: CheckBoxPreferenceEx, open: Boolean) {
        val activity = activity ?: return
        val snapshot = if (!preference.isChecked) null else ModuleHelper.guarded<Pair<Array<String>, IntArray>?>(null) {
            readUpdaterServiceSnapshot()?.takeIf { (names, states) ->
                val declared = declaredUpdaterServices() ?: return@takeIf false
                names.toSet().size == names.size && names.all { it in declared } && states.all(::isComponentState)
            }
        }
        if (snapshot != null) {
            fun restore() = requestUpdaterServiceState(preference, false, snapshot.first, snapshot.second, open)
            if (!open) return restore()
            AlertDialog.Builder(activity)
                .setTitle(R.string.various_open_system_update)
                .setMessage(R.string.various_updater_restore_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> restore() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        finishUpdaterRestore(preference, open, staleRecord = preference.isChecked)
    }

    // A valid snapshot may itself contain disabled services. Restoring those defaults
    // needs separate consent, even when the user already agreed to undo our switch.
    private fun finishUpdaterRestore(preference: CheckBoxPreferenceEx, open: Boolean, staleRecord: Boolean = false) {
        val activity = activity ?: return
        if (!isResumed) return
        val status = updaterStatus() ?: return updaterMessage(R.string.various_disable_update_services_unavailable)
        if (status.readyToOpen && !staleRecord) {
            if (open) openUpdater(status)
            return
        }
        val disabled = status.disabled
        if (disabled.isEmpty() && !status.readyToOpen) return updaterMessage(R.string.various_updater_blocked)
        val message = if (disabled.isEmpty()) getString(R.string.various_updater_forget_confirm)
            else getString(R.string.various_updater_repair_confirm, disabled.joinToString("\n"))
        val dialog = AlertDialog.Builder(activity).setTitle(R.string.various_updater_repair).setMessage(message)
        confirmUpdaterRepair(preference, status, dialog, open, defaults = false)
    }

    private fun confirmUpdaterRepair(
        preference: CheckBoxPreferenceEx,
        status: UpdaterServices.Status,
        dialog: AlertDialog.Builder,
        open: Boolean,
        defaults: Boolean,
    ) {
        val failed = R.string.various_disable_update_services_failed
        val targets = if (defaults) status.states.keys.toList() else status.disabled
        val repair = ModuleHelper.guarded<MaintenanceJournal.ComponentRepair?>(null) {
            maintenanceJournal.ComponentRepair(UPDATE_SERVICES_PREF, UPDATER_PACKAGE, targets)
        } ?: return updaterMessage(failed)
        fun finish(verified: UpdaterServices.Status) {
            if (!verified.readyToOpen || !targets.all { it in verified.states })
                return updaterMessage(R.string.various_updater_blocked)
            repair.finish { saveMaintenanceSwitch(UPDATE_SERVICES_PREF, false) }
            if (open) openUpdater(verified)
            else if (defaults) updaterMessage(R.string.various_updater_defaults_done)
        }
        dialog.setPositiveButton(if (targets.isEmpty()) android.R.string.ok else R.string.various_updater_repair) { _, _ ->
            if (!isResumed || !preference.isEnabled) return@setPositiveButton
            if (!ModuleHelper.guarded(false) { repair.current() && updaterStatus() == status }) {
                updaterMessage(failed)
                return@setPositiveButton
            }
            // After page recreation the restriction can still be queued even at DEFAULT.
            val pending = defaults && preference.isChecked && AppHelper.appPrefs?.getBoolean(UPDATE_SERVICES_PREF, false) != true
            if (!pending && targets.all { status.states[it] == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }) {
                if (!ModuleHelper.guarded(false) { finish(status); true }) updaterMessage(failed)
                configureMaintenancePreference(preference)
            } else {
                val before = if (defaults) status.states.values.toIntArray() else null
                requestMaintenanceAction(preference, repair.request(before), 0, failed,
                    onVerified = { finish(checkNotNull(updaterStatus())) })
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun requestUpdaterServiceState(
        preference: CheckBoxPreferenceEx,
        enabled: Boolean,
        names: Array<String>,
        requestedStates: IntArray,
        open: Boolean = false,
    ) {
        val intent = Intent(GlobalActions.SET_UPDATER_SERVICES_ACTION).apply {
            setPackage("android")
            putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES, names)
            putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_STATES, requestedStates)
        }
        fun afterRestore() {
            if (!enabled) finishUpdaterRestore(preference, open)
        }
        requestMaintenanceAction(preference, intent, 0, R.string.various_disable_update_services_failed,
            profileEnabled = enabled, onVerified = ::afterRestore)
    }
}
