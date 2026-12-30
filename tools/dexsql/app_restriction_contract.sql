-- SecurityCenter. Check the manifest for the FirewallService process separately.
-- Decode initView to confirm the system flag is consumed before the menu's clear-data policy.
-- PowerKeeper. The three reflected methods must be declared static and return boolean.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/miui/appmanager/ApplicationsDetailsActivity;' AND method_name IN ('onCreate','initView'))
   OR (class_descriptor='Lcom/miui/networkassistant/ui/fragment/ShowAppDetailFragment;' AND method_name IN ('initData','initFirewallData'))
   OR (class_descriptor='Lcom/miui/networkassistant/model/AppInfo;' AND method_descriptor LIKE '%-><init>(Lcom/miui/networkassistant/model/AppInfo;)V')
   OR (class_descriptor='Lcom/miui/networkassistant/service/FirewallService;' AND method_name IN ('loadWifiAndRoamingFirewall','setSystemAppWifiRuleAllow'))
   OR (class_descriptor='Lcom/miui/powerkeeper/provider/PreSetGroup;' AND method_name='isGroupUid')
   OR (class_descriptor='Lcom/miui/powerkeeper/provider/PreSetApp;' AND method_name='isPreSetApp')
   OR (class_descriptor='Lcom/miui/powerkeeper/utils/Utils;' AND method_name='pkgHasIcon')
ORDER BY method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/miui/appmanager/ApplicationsDetailsActivity;' AND field_descriptor LIKE '%:Landroid/content/pm/ApplicationInfo;')
   OR (class_descriptor='Lcom/miui/networkassistant/ui/fragment/ShowAppDetailFragment;' AND field_name='mAppInfo')
   OR (class_descriptor='Lcom/miui/networkassistant/model/AppInfo;' AND field_name='isSystemApp')
ORDER BY field_descriptor;

-- The same helper feeds unrelated consumers. Never change its package metadata globally.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_class='Lcom/miui/appmanager/AppManageUtils;'
  AND (callee LIKE '%(Ljava/lang/Object;Landroid/content/pm/PackageManager;Ljava/lang/String;II)Landroid/content/pm/ApplicationInfo;'
    OR callee LIKE '%(Landroid/content/pm/ApplicationInfo;Landroid/app/admin/DevicePolicyManager;Ljava/lang/String;)Z')
ORDER BY method, callee;

-- PowerKeeper. Decode initUserConfigure to verify isGroupUid guards getGroupHead.
-- Both icon checks must delegate to Utils.pkgHasIcon(Context,String).
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/miui/powerkeeper/provider/PreSetGroup;' AND callee_name IN ('isGroupUid','getGroupHead'))
   OR (callee_class='Lcom/miui/powerkeeper/provider/PreSetApp;' AND callee_name='isPreSetApp')
   OR (callee_class='Lcom/miui/powerkeeper/utils/Utils;' AND callee_name='pkgHasIcon')
ORDER BY method, callee;

-- Battery optimization. Both boxed-UID batches must belong only to the idle
-- controller. Verify that its handler clears both sets after the helper calls.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/miui/powerkeeper/DeviceIdlePolicyHelper;' AND method_descriptor LIKE '%([Ljava/lang/Integer;)V')
   OR (class_descriptor='Lcom/miui/powerkeeper/millet/MilletPolicy;' AND method_name='dealSleepModeWhiteList')
   OR (class_descriptor='Lcom/miui/powerkeeper/statemachine/ForceDozeController;' AND method_name IN ('removeWhiteListAppsIfEnterForceIdle','restoreWhiteListAppsIfQuitForceIdle'))
ORDER BY method_descriptor;

-- Follow the direct and posted sleep updates to the actual idle controller.
-- Adding packages uses a list. Removal may use the single-package call directly.
-- Verify the background service's process in the manifest before matching its manager.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/miui/powerkeeper/DeviceIdlePolicyHelper;' AND (callee LIKE '%([Ljava/lang/Integer;)V'
    OR callee LIKE '%([Ljava/lang/String;)V' OR callee LIKE '%(Ljava/lang/String;)V' OR callee LIKE '%(I)V'))
   OR (callee_class='Lcom/miui/powerkeeper/utils/CommonAdapter;' AND callee_name IN ('addPowerSaveWhitelistApps','removePowerSaveWhitelistApps'))
   OR (method_class='Lcom/miui/powerkeeper/PowerKeeperBackgroundService;' AND method_name='onCreate'
       AND callee_class='Lcom/miui/powerkeeper/PowerKeeperManager;' AND callee_name='getInstance')
   OR (method_class='Lcom/miui/powerkeeper/PowerKeeperManager;' AND callee_name='<init>'
       AND callee_class IN ('Lcom/miui/powerkeeper/PowerKeeperManager;','Lcom/miui/powerkeeper/controller/DeviceIdleController;'))
   OR (callee_class='Lcom/miui/powerkeeper/millet/MilletPolicy;'
       AND (callee_name='dealSleepModeWhiteList'
         OR callee LIKE '%(Lcom/miui/powerkeeper/millet/MilletPolicy;Ljava/util/List;Z)V'))
   OR (callee_class='Landroid/os/IDeviceIdleController;' AND callee_name IN ('addPowerSaveWhitelistApps','removePowerSaveWhitelistApp'))
   OR (callee_class='Lcom/miui/powerkeeper/statemachine/ForceDozeController;' AND callee_name IN ('removeWhiteListAppsIfEnterForceIdle','restoreWhiteListAppsIfQuitForceIdle'))
ORDER BY method, callee;

-- Compare queue cleanup after the helper returns with the separate force-idle
-- flag. Decode the early returns before inferring that restoration completed.
SELECT DISTINCT file_id, method, field_name, using_type FROM method_field_accesses
WHERE (field_class='Lcom/miui/powerkeeper/controller/DeviceIdleController;'
       AND field_name IN ('mTempNonWhitelistAppIds','mTempWhitelistAppIds'))
   OR (field_class='Lcom/miui/powerkeeper/statemachine/ForceDozeController;' AND field_name='mBlackAppApplied')
ORDER BY file_id, method, field_name, using_type;
