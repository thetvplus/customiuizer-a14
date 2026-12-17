-- Match services.jar, miui-services.jar, miui-framework.jar and Settings.apk from the same HyperOS 1 build.
-- Check Settings' shared UID in the manifest. Decode its Parcel writes and the matching IUiModeManager call.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/server/wm/WallpaperController;' AND method_name IN ('zoomOutToScale','updateWallpaperOffset'))
   OR (class_descriptor='Lcom/android/server/ForceDarkAppListManager;' AND method_name IN (
       'getInstalledPkgList','getAppInfo','getDarkModeAppList','getAppDarkModeEnable','setAppDarkModeEnable','clearCache'))
   OR (class_descriptor='Lcom/android/server/DarkModeAppSettingsInfo;' AND method_name IN (
       '<init>','isShowInSettings','getOverrideEnableValue','getAdaptStat'))
   OR (class_descriptor='Lmiui/security/SecurityManagerInternal;' AND method_name='getAppDarkModeForUser')
   OR (class_descriptor='Lcom/miui/darkmode/DarkModeAppData;' AND method_name IN (
       '<init>','getCreateTime','setCreateTime','getDarkModeAppDetailInfoList','setDarkModeAppDetailInfoList','writeToParcel'))
   OR (class_descriptor='Lcom/miui/darkmode/DarkModeAppDetailInfo;' AND method_name='getPkgName')
   OR (class_descriptor='Lcom/android/settings/display/util/DarkModeAppCacheManager;' AND method_name IN (
       'getDarkModeAppInfoList','getCacheDarkModeAppData','saveDarkModeToCacheFile','setAppDarkMode'))
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/android/server/ForceDarkAppListManager;' AND field_name IN (
       'mAppListCacheRef','mForceDarkAppSettings','mPackageManager','mSecurityManagerService','mDarkModeAppData'))
   OR (class_descriptor='Lcom/android/server/wm/WallpaperController;' AND field_name='mMaxWallpaperScale')
   OR class_descriptor='Lcom/miui/darkmode/DarkModeAppData;'
ORDER BY file_id, field_descriptor;

-- Check the unscaled endpoint, policy branches, user ID and createTime comparison. A null reply reuses the Settings cache.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/android/server/wm/WallpaperController;' AND callee_name='zoomOutToScale')
   OR (method_class='Lcom/android/server/wm/WallpaperController;' AND method_name='zoomOutToScale' AND callee_name='lerp')
   OR (method_name='onTransact' AND callee_name='onTransact' AND callee_class IN (
       'Lcom/android/server/MiuiUiModeManagerServiceStub;','Lcom/android/server/ForceDarkUiModeModeManager;'))
   OR (callee_class='Lcom/android/server/ForceDarkAppListManager;' AND callee_name IN (
       'getDarkModeAppList','getAppInfo','getInstalledPkgList','getAppDarkModeEnable','setAppDarkModeEnable'))
   OR (method_class='Lcom/android/server/ForceDarkAppListManager;' AND callee_name IN (
       'getAppDarkModeForUser','isShowInSettings','getOverrideEnableValue','setCreateTime','getCreateTime','setDarkModeAppDetailInfoList'))
   OR (method_class='Lcom/android/settings/display/util/DarkModeAppCacheManager;' AND method_name='getDarkModeAppInfoList'
       AND callee_name IN ('getCreateTime','writeLong','myUserId','writeInt','transact','readParcelable','saveDarkModeToCacheFile'))
ORDER BY file_id, method, callee;
