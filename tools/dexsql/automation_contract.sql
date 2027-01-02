-- Query services.jar, miui-services.jar, framework.jar, MITSMClient, NQNfcNci, Settings, SettingsProvider and the active
-- framework-{connectivity,wifi}.jar and service-{connectivity,wifi}.jar separately. Keep each file_id for decode.
-- Follow the connecting branch before COMPLETED. Compare the state and identity in the redacted WifiInfo copy.
-- Decode WifiSsid.toString as well as WifiInfo.getSSID: quoted UTF-8 and unquoted bytes may look identical.
-- Keep connected identity separate from scans. Decode startScan and getScanResults through
-- enforceCanAccessScanResults, including the location switch and the caller's target SDK.
-- Follow the four synchronous IWifiManager replies through WifiThreadRunner.call.
-- Decode the timeout argument and the same-thread shortcut before postAndWait.
-- For radio toggles, check the boolean service reply separately from the later state change.
-- On modular Bluetooth builds, query framework-bluetooth.jar in the active btservices APEX.
-- Contrast the location flag in synchronous capabilities reads and callback delivery.
-- Verify setState's no-op branch and callback order in the method bodies.
-- Trace location_mode from SystemSettingsHelper to Secure. Compare the no-op and new-ID branches
-- in Setting.update, then check how query returns the requested _id and value columns.
-- Compare IKEv2 failure with normal exit. FAILED can precede runner removal.
-- Follow VpnSettings.loadVpnProfiles and the server store into LegacyVpnProfileStore.
-- Check prefix removal, the exception path in list, and the type ranges in decode and isLegacyType.
-- Follow startLegacyVpn(VpnProfile, Network, LinkProperties) to the synchronous mVpnRunner assignment.
-- In getReusableTask, check NEW_TASK with and without MULTIPLE_TASK for a standard VPN control activity.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/server/wm/ActivityRecord;' AND method_name IN ('getTask','setState','completeResumeLocked','forToken'))
OR (class_descriptor='Lcom/android/server/wm/ActivityStarter;' AND method_name='getReusableTask')
OR (class_descriptor='Lcom/android/server/wm/ActivityTaskManagerService;' AND method_name='startActivity')
OR (class_descriptor IN ('Landroid/content/pm/PackageManager;','Landroid/app/ApplicationPackageManager;')
    AND method_name='getDefaultBrowserPackageNameAsUser')
OR (class_descriptor='Lcom/miui/server/input/util/ShortCutActionsUtils;' AND method_name='launchMiPay')
OR (class_descriptor='Lcom/miui/tsmclient/ui/quick/DoubleClickActivity;' AND method_name IN ('onCreate','onResume','onPause','onDestroy'))
OR (class_descriptor='Landroid/bluetooth/BluetoothAdapter;' AND method_name IN ('getState','isEnabled','enable','disable'))
OR (class_descriptor='Landroid/nfc/NfcAdapter;' AND method_name IN ('isEnabled','enable','disable','getAdapterState','getDefaultAdapter','getNfcAdapter'))
OR (class_descriptor='Lcom/android/nfc/NfcService$NfcAdapterService;' AND method_name IN ('enable','disable','getState'))
OR (class_descriptor='Lcom/android/nfc/NfcService;' AND method_name='saveNfcOnSetting')
OR (class_descriptor='Lcom/android/nfc/NfcService$EnableDisableTask;' AND method_name IN ('updateState','enableInternal','disableInternal'))
OR (class_descriptor='Lcom/android/server/am/UserController;' AND method_name IN ('startUserInternal','dispatchUserSwitchComplete','sendUserSwitchBroadcasts'))
OR (class_descriptor='Lcom/android/server/wm/Task;' AND method_name IN ('removedFromRecents','getBaseIntent'))
OR (class_descriptor='Lcom/android/server/connectivity/Vpn;' AND method_name IN ('updateState','prepare','startLegacyVpn','startLegacyVpnPrivileged','establish','prepareInternal','startVpnProfilePrivileged',
    'cleanupVpnStateLocked','stopVpnRunnerAndNotifyAppLocked','agentDisconnect'))
OR (class_descriptor='Lcom/android/server/connectivity/Vpn$IkeV2VpnRunner;'
    AND method_name IN ('markFailedAndDisconnect','disconnectVpnRunner','exitVpnRunner'))
OR (class_descriptor='Lcom/android/server/connectivity/Vpn$VpnRunner;' AND method_name='exit')
OR (class_descriptor='Lcom/android/server/connectivity/VpnProfileStore;' AND method_name IN ('get','list'))
OR (class_descriptor='Landroid/security/LegacyVpnProfileStore;' AND method_name IN ('get','list'))
OR (class_descriptor='Lcom/android/settings/vpn2/VpnSettings;' AND method_name='loadVpnProfiles')
OR (class_descriptor='Lcom/android/server/VpnManagerService;' AND method_name IN ('getVpnConfig','startLegacyVpn'))
OR (class_descriptor='Lcom/android/internal/net/VpnProfile;' AND method_name IN ('decode','isLegacyType'))
OR (class_descriptor='Lcom/android/internal/os/BackgroundThread;' AND method_name = 'getHandler')
OR (class_descriptor='Landroid/app/ActivityManager;' AND method_name IN ('getCurrentUser','getRecentTasks'))
OR (class_descriptor='Landroid/app/AppOpsManager;' AND method_name IN ('checkOpNoThrow','unsafeCheckOpNoThrow')
    AND method_descriptor LIKE '%(Ljava/lang/String;ILjava/lang/String;)I')
OR (class_descriptor='Landroid/location/LocationManager;' AND method_name IN ('isLocationEnabled','isLocationEnabledForUser','setLocationEnabledForUser'))
OR (class_descriptor='Lcom/android/server/location/LocationManagerService;' AND method_name IN ('isLocationEnabledForUser','setLocationEnabledForUser'))
OR (class_descriptor='Lcom/android/server/location/injector/SystemSettingsHelper;' AND method_name='setLocationEnabled')
OR (class_descriptor='Lcom/android/providers/settings/SettingsState$Setting;' AND method_name IN ('getId','update','init'))
OR (class_descriptor='Lcom/android/providers/settings/SettingsProvider;'
    AND method_name IN ('query','packageSettingForQuery','appendSettingToCursor'))
OR (class_descriptor='Landroid/net/ConnectivityManager$NetworkCallback;' AND method_name IN ('onAvailable','onCapabilitiesChanged','onLost'))
OR (class_descriptor='Landroid/net/ConnectivityManager$CallbackHandler;' AND method_name='handleMessage')
OR (class_descriptor='Landroid/net/wifi/WifiManager;'
    AND method_name IN ('isWifiEnabled','getWifiState','getConnectionInfo','getScanResults','startScan','setWifiEnabled'))
OR (class_descriptor IN ('Landroid/net/wifi/IWifiManager$Stub$Proxy;','Lcom/android/server/wifi/WifiServiceImpl;')
    AND method_name IN ('getWifiEnabledState','getConnectionInfo','getScanResults','startScan','setWifiEnabled'))
OR (class_descriptor='Lcom/android/server/wifi/WifiThreadRunner;' AND method_name IN ('call','runWithScissors'))
OR (class_descriptor='Lcom/android/server/wifi/WifiThreadRunner$BlockingRunnable;' AND method_name='postAndWait')
OR (class_descriptor='Landroid/net/wifi/WifiSsid;' AND method_name IN ('toString','decodeSsid'))
OR (class_descriptor='Landroid/net/wifi/util/HexEncoding;' AND method_name IN ('encodeToString','encode'))
OR (class_descriptor='Landroid/net/wifi/WifiInfo;' AND (method_name IN ('getSSID','getSupplicantState','shouldRedactLocationSensitiveFields')
    OR method_descriptor='Landroid/net/wifi/WifiInfo;-><init>(Landroid/net/wifi/WifiInfo;J)V'))
OR (class_descriptor='Lcom/android/server/wifi/ClientModeImpl;' AND method_name='handleSupplicantStateChange')
OR (class_descriptor='Lcom/android/server/wifi/util/WifiPermissionsUtil;'
    AND method_name IN ('enforceCanAccessScanResults','isLocationModeEnabled','checkCallersLocationPermission'))
OR (class_descriptor='Landroid/net/connectivity/com/android/server/ConnectivityService;'
    AND (method_name IN ('getNetworkCapabilities','retrieveRequiredRedactions',
            'createWithLocationInfoSanitizedIfNecessaryWhenParceled','createWithSensitiveInfoSanitizedIfNecessaryWhenParceled')
        OR (method_name='callCallbackForRequest' AND method_descriptor LIKE '%/NetworkAgentInfo;II)V')))
OR (class_descriptor='Landroid/database/ContentObserver;' AND method_name='onChange')
OR (class_descriptor='Landroid/os/ServiceManager;' AND method_name='getService')
ORDER BY method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/server/wm/ActivityRecord;' AND field_name IN ('packageName','mUserId','mState','info','launchedFromUid'))
OR (class_descriptor='Lcom/android/server/wm/WindowToken;' AND field_name='token')
OR (class_descriptor='Lcom/android/server/wm/ActivityTaskManagerService;' AND field_name='mContext')
OR (class_descriptor='Lcom/android/server/wm/Task;' AND field_name IN ('mUserId','mTaskId'))
OR (class_descriptor='Lcom/android/server/connectivity/Vpn;' AND field_name IN ('mPackage','mConnection','mVpnRunner','mNetworkInfo','mLockdown','mAlwaysOn','mConfig','mUserId'))
OR (class_descriptor='Lcom/android/server/VpnManagerService;' AND field_name IN ('mVpns','mVpnProfileStore','mLockdownEnabled'))
OR (class_descriptor='Lcom/android/internal/net/VpnProfile;' AND field_name IN ('name','type'))
OR (class_descriptor='Lcom/android/internal/net/VpnConfig;' AND field_name IN ('user'))
OR (class_descriptor='Lcom/android/server/wm/ActivityRecord$State;' AND field_name IN ('RESUMED','STOPPED','FINISHING','DESTROYING','DESTROYED'))
OR (class_descriptor='Lcom/android/server/audio/AudioService;' AND field_name='mVolumePolicy')
OR (class_descriptor='Landroid/media/VolumePolicy;' AND field_name='doNotDisturbWhenSilent')
ORDER BY field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/server/VpnManagerService;' AND callee LIKE 'Lcom/android/server/connectivity/Vpn;->startLegacyVpn(%')
   OR (method_class='Lcom/android/settings/vpn2/VpnSettings;' AND method_name='loadVpnProfiles'
       AND callee_name IN ('list','get','decode'))
   OR (method_class='Lcom/android/server/connectivity/VpnProfileStore;' AND method_name IN ('list','get')
       AND callee_class='Landroid/security/LegacyVpnProfileStore;')
   OR (method_class='Landroid/security/LegacyVpnProfileStore;' AND method_name IN ('list','get')
       AND callee_name IN ('list','get','substring'))
   OR (method_class='Lcom/android/server/connectivity/Vpn;' AND method_name='startLegacyVpnPrivileged'
       AND callee_name='startVpnProfilePrivileged')
   OR (method LIKE 'Landroid/app/Instrumentation;->execStartActivity(%'
       AND callee LIKE 'Landroid/app/IActivityTaskManager;->startActivity(%')
   OR (method LIKE 'Lcom/android/server/wm/ActivityTaskManagerService;->startActivity(%'
       AND callee_name='startActivityAsUser')
   OR (method_class='Lcom/android/nfc/NfcService$NfcAdapterService;' AND callee_name IN ('saveNfcOnSetting','execute'))
   OR (method_class='Lcom/android/nfc/NfcService$EnableDisableTask;' AND callee_name IN ('updateState','initialize','saveNfcOnSetting'))
   OR (method_class='Lcom/android/server/am/UserController;' AND callee_name IN ('moveUserToForeground','sendUserSwitchBroadcasts'))
   OR callee='Lcom/android/server/wm/Task;->removedFromRecents()V'
   OR (method_class='Lcom/android/server/location/injector/SystemSettingsHelper;' AND method_name='setLocationEnabled'
       AND callee_name='putIntForUser')
   OR (method_class='Lcom/android/providers/settings/SettingsProvider;'
       AND method_name IN ('query','packageSettingForQuery','appendSettingToCursor')
       AND callee_name IN ('getSecureSetting','packageSettingForQuery','appendSettingToCursor','getId','getValue'))
   OR (method_class IN ('Lcom/android/server/connectivity/Vpn;', 'Lcom/android/server/connectivity/Vpn$IkeV2VpnRunner;')
       AND callee LIKE 'Lcom/android/server/connectivity/Vpn;->updateState(%')
   OR (method_class IN ('Landroid/net/ConnectivityManager$NetworkCallback;','Landroid/net/ConnectivityManager$CallbackHandler;')
       AND callee LIKE 'Landroid/net/ConnectivityManager$NetworkCallback;->on%')
   OR (method_class='Lcom/android/server/wifi/ClientModeImpl;' AND method_name='handleSupplicantStateChange'
       AND callee_name IN ('setSupplicantState','isConnecting','setSSID','setBSSID'))
   OR (method_class='Landroid/net/wifi/WifiInfo;' AND method_name='getSSID'
       AND callee='Landroid/net/wifi/WifiSsid;->toString()Ljava/lang/String;')
   OR (method_class='Landroid/net/wifi/WifiSsid;' AND method_name='toString'
       AND callee_name IN ('decodeSsid','encodeToString'))
   OR (method_class IN ('Landroid/bluetooth/BluetoothAdapter;', 'Landroid/nfc/NfcAdapter;')
       AND method_name IN ('isEnabled','getState','getAdapterState','enable','disable')
       AND callee_name IN ('getState','getStateInternal','enable','disable'))
   OR (method_class='Landroid/net/wifi/WifiManager;'
       AND method_name IN ('isWifiEnabled','getWifiState','getConnectionInfo','getScanResults','startScan','setWifiEnabled')
       AND callee_name IN ('getWifiState','getWifiEnabledState','getConnectionInfo','getScanResults','startScan','setWifiEnabled'))
   OR (method_class='Landroid/net/wifi/IWifiManager$Stub$Proxy;'
       AND method_name IN ('getWifiEnabledState','getConnectionInfo','getScanResults','startScan','setWifiEnabled')
       AND callee_name IN ('transact','readException','readBoolean'))
   OR (method_class='Lcom/android/server/wifi/WifiServiceImpl;'
       AND method_name IN ('getWifiEnabledState','getConnectionInfo','getScanResults','startScan','setWifiEnabled')
       AND callee_name IN ('enforceCanAccessScanResults','makeCopy','call','post'))
   OR (method_class='Lcom/android/server/wifi/WifiThreadRunner;' AND method_name IN ('call','runWithScissors')
       AND callee_name IN ('runWithScissors','currentThread','postAndWait'))
   OR (method_class='Lcom/android/server/wifi/WifiThreadRunner$BlockingRunnable;' AND method_name='postAndWait'
       AND callee_name IN ('post','wait'))
   OR (method_class='Lcom/android/server/wifi/util/WifiPermissionsUtil;'
       AND method_name IN ('enforceCanAccessScanResults','isLocationModeEnabled','checkCallersLocationPermission')
       AND callee_name IN ('isLocationModeEnabled','isLocationEnabledForUser','checkCallersLocationPermission',
                            'isTargetSdkLessThan','getUidPermission'))
   OR (method_class='Landroid/net/connectivity/com/android/server/ConnectivityService;'
       AND method_name IN ('getNetworkCapabilities','callCallbackForRequest',
            'createWithLocationInfoSanitizedIfNecessaryWhenParceled','createWithSensitiveInfoSanitizedIfNecessaryWhenParceled')
       AND callee_name IN ('createWithLocationInfoSanitizedIfNecessaryWhenParceled','createWithSensitiveInfoSanitizedIfNecessaryWhenParceled',
            'retrieveRequiredRedactions'))
   OR (method_class='Landroid/database/ContentObserver;' AND callee LIKE 'Landroid/database/ContentObserver;->onChange(%')
ORDER BY file_id, method, callee;
