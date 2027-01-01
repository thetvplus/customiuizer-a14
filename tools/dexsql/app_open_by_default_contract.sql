-- Compare SecurityCenter, Settings and framework from the same ROM. Check the
-- package-scheme intent filter and the details layout in the APKs separately.
-- Match the banner constructor's title view ID to setTitle's field and the resource table.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/miui/appmanager/ApplicationsDetailsActivity;' AND method_name IN ('onCreate','initView'))
   OR (class_descriptor='Lcom/miui/appmanager/fragment/AMAppInformationFragment;'
       AND method_name IN ('onCreatePreferences','onPreferenceTreeClick'))
   OR (class_descriptor='Lcom/miui/appmanager/widget/AppDetailBannerItemView;' AND method_name IN ('<init>','setTitle'))
   OR (class_descriptor='Lcom/android/settings/applications/InstalledAppOpenByDefaultActivity;' AND method_name='getIntent')
   OR (class_descriptor='Lcom/android/settings/applications/AppInfoBase;' AND method_name='retrieveAppEntry')
   OR (class_descriptor='Lcom/android/settings/applications/intentpicker/AppLaunchSettings;'
       AND method_name IN ('onAttach','onCreate','onPreferenceChange','setDomainVerificationUserSelection'))
   OR (class_descriptor='Landroid/app/Activity;' AND method_name='startActivityAsUser')
   OR (class_descriptor IN ('Landroid/content/ContextWrapper;','Landroid/app/ContextImpl;')
       AND method_name IN ('createContextAsUser','createPackageContextAsUser'))
   OR (class_descriptor='Landroid/app/ApplicationPackageManager;'
       AND method_name IN ('getUserId','getLaunchIntentForPackage','queryIntentActivities'))
   OR (class_descriptor='Landroid/content/pm/verify/domain/DomainVerificationManager;'
       AND method_name IN ('getDomainVerificationUserState','setDomainVerificationUserSelection'))
ORDER BY file_id, method_descriptor;

-- Decode the lookup before initView. The target user can differ from the
-- SecurityCenter process. Verify ApplicationInfo comes from the same lookup.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE (method_class='Lcom/miui/appmanager/ApplicationsDetailsActivity;'
       AND value IN ('package_name','miui.intent.extra.USER_ID'))
   OR (method_class='Lcom/miui/appmanager/AppManageUtils;' AND value='getApplicationInfoAsUser')
   OR (method_class='Lcom/miui/appmanager/fragment/AMAppInformationFragment;' AND value IN ('am_app_uid','am_app_pkgname'))
ORDER BY file_id, method, value;

-- The header and the domain manager can resolve their users independently.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/settings/applications/AppInfoBase;' AND method_name='retrieveAppEntry'
       AND callee_name IN ('getSchemeSpecificPart','getUserId','myUserId','getContentUserHint','getPackageInfoAsUser'))
   OR (method_class='Lcom/android/settings/applications/intentpicker/AppLaunchSettings;'
       AND callee_name IN ('getSystemService','getDomainVerificationUserState','setDomainVerificationUserSelection'))
   OR (method_class='Landroid/content/pm/verify/domain/DomainVerificationManager;'
       AND method_name IN ('getDomainVerificationUserState','setDomainVerificationUserSelection') AND callee_name='getUserId')
   OR (method_class='Landroid/app/ApplicationPackageManager;'
       AND method_name IN ('getLaunchIntentForPackage','queryIntentActivities','getUserId')
       AND callee_name IN ('queryIntentActivities','queryIntentActivitiesAsUser','getUserId'))
ORDER BY file_id, method, callee;
