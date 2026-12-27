-- A14 Updater, Settings, MiuiSettingsSearchLib, SystemUI and framework owners.
-- Inspect the matching manifest for exported actions and enabled defaults.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/updater/MainActivity;' AND method_name IN ('onCreate','onNewIntent'))
   OR (class_descriptor = 'Lcom/android/updater/UpdateService;' AND method_name = 'onStartCommand')
   OR (class_descriptor IN ('Lcom/android/updater/DailyCheckJobService;',
       'Lcom/android/updater/server/UploadInfoJobService;') AND method_name = 'onStartJob')
   OR (class_descriptor = 'Lcom/android/settings/MiuiSettings;' AND method_name = 'updateHeaderList')
   OR (class_descriptor = 'Lcom/android/settings/device/MiuiMyDeviceSettings;' AND method_name IN ('onCreate','triggerSystemUpdate'))
   OR (class_descriptor = 'Lcom/android/settings/device/MiuiAboutPhoneUtils;' AND method_name IN ('getUpdateInfo','startUpdater','isUseGota'))
   OR (class_descriptor = 'Lcom/android/settings/personal/OtherPersonalSettings;' AND method_name = 'onCreate')
   OR (class_descriptor = 'Lcom/android/settingslib/search/SettingsTree;' AND method_name = 'getColumnValues')
   OR (class_descriptor = 'Lcom/android/settings/wifi/MiuiSavedAccessPointsWifiSettings;' AND method_name = 'showDeleteDialog')
   OR (class_descriptor = 'Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND method_name IN ('click','longClick','secondaryClick'))
   OR (class_descriptor = 'Lcom/android/systemui/plugins/ActivityStarter;' AND method_name = 'postQSRunnableDismissingKeyguard')
   OR (class_descriptor = 'Lcom/android/server/policy/BaseMiuiPhoneWindowManager;' AND method_name = 'initInternal')
   -- Persistent restarts can reuse ProcessRecord.info. ApplicationPackageManager uses its context's user.
   OR (class_descriptor = 'Landroid/app/ApplicationPackageManager;' AND method_name IN
       ('setComponentEnabledSettings','getApplicationEnabledSetting','getUserId'))
   OR (class_descriptor = 'Landroid/app/ContextImpl;' AND method_name = 'createContextAsUser')
   OR (class_descriptor = 'Lcom/android/server/am/ActivityManagerService;' AND method_name IN
       ('addAppLocked','startPersistentApps','trimApplicationsLocked','clearApplicationUserData'))
   OR (class_descriptor = 'Lcom/android/server/am/ProcessList;' AND method_name = 'removeProcessLocked')
   -- ServiceInfo.enabled comes from the manifest. Read per-user overrides separately.
   OR (class_descriptor = 'Lcom/android/server/pm/parsing/PackageInfoUtils;' AND method_name IN
       ('generateServiceInfo','assignFieldsComponentInfoParsedMainComponent'))
   -- A declared service can still be absent from JobScheduler's enabled-only lookup.
   OR (class_descriptor = 'Lcom/android/server/pm/ComputerEngine;' AND method_name IN
       ('getServiceInfo','getServiceInfoBody','getApplicationEnabledSetting','getPersistentApplications'))
   OR (class_descriptor = 'Lcom/android/server/pm/pkg/PackageUserStateUtils;' AND method_name = 'isEnabled')
   -- Compare the component switch (0..2) with the package-only states (3 and 4).
   OR (class_descriptor = 'Lcom/android/server/pm/PackageManagerService;' AND method_name IN ('setEnabledSettings','setEnabledSettingInternalLocked'))
   OR (class_descriptor = 'Lcom/android/server/pm/PackageSetting;' AND method_name IN ('getCurrentEnabledStateLPr','restoreComponentLPw'))
ORDER BY file_id, method_descriptor;

-- Decode the callers before distinguishing badge refresh from installation readiness.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE value IN ('miui_new_version','miui_update_ready','miui_updater_enable','miui.intent.action.CHECK_UPDATE')
ORDER BY file_id, method, value;

-- Trace startup scheduling and the framework's component lookup before launching Updater.
-- Decode the matching callers to check the job guard, lookup flags and exception path.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method = 'Lcom/android/updater/Application;->onCreate()V'
       AND callee_class = 'Lcom/android/updater/DailyCheckJobService;')
   OR (method LIKE 'Lcom/android/updater/%JobService;->%'
       AND callee_class = 'Landroid/app/job/JobScheduler;' AND callee_name IN ('getAllPendingJobs','schedule'))
   OR (method LIKE 'Lcom/android/updater/DailyCheckJobService;->%'
       AND callee_class = 'Landroid/app/job/JobInfo$Builder;' AND callee_name IN ('setPersisted','setRequiredNetworkType'))
   OR (method LIKE 'Lcom/android/updater/%' AND callee_name IN ('startService','bindService'))
   -- About phone may start UpdateService before the user taps the update card.
   OR (method LIKE 'Lcom/android/settings/device/MiuiMyDeviceSettings;->%'
       AND callee_name IN ('triggerSystemUpdate','getUpdateInfo','startService'))
   OR (callee_class = 'Lcom/android/updater/server/UploadInfoJobService;'
       AND method NOT LIKE 'Lcom/android/updater/server/UploadInfoJobService;->%')
   OR (method LIKE 'Lcom/android/server/pm/PackageManagerService;->setEnabledSettingInternalLocked(%'
       AND callee_name IN ('restoreComponentLPw','enableComponentLPw','disableComponentLPw'))
   -- Clearing data can remove the pending job that let startup skip scheduling.
   OR (method LIKE 'Lcom/android/server/am/ActivityManagerService;->clearApplicationUserData(%'
       AND callee_name = 'cancelJobsForUid')
   OR (method LIKE 'Lcom/android/server/job/JobSchedulerService$JobSchedulerStub;->enforceValidJobRequest(%'
       AND (callee_name IN ('getServiceInfo','canPersistJobs') OR callee_name LIKE '%hasPermission'))
ORDER BY file_id, method, callee;
