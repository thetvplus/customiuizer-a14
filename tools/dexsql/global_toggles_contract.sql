-- Query MiuiSystemUI.apk, framework.jar, services.jar, miui-framework.jar and miui-services.jar separately.
-- Decode Dependency.start and CentralSurfacesImpl.start to check controller ownership.
-- Compare the location refusal branch with the void hotspot setter and its early return.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/Dependency;' AND method_name IN ('start','get'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name='start')
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/LocationControllerImpl;'
       AND method_name IN ('isLocationEnabled','setLocationEnabled'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/HotspotControllerImpl;'
       AND method_name IN ('addCallback','isHotspotSupported','isHotspotEnabled','setHotspotEnabled',
                           'onStateChanged','maybeResetSoftApState'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/HotspotControllerImpl$2;' AND method_name='onTetheringFailed')
   OR (class_descriptor IN ('Lcom/android/systemui/qs/tiles/MiuiHotspotTile;','Lcom/android/systemui/qs/tiles/MiuiLocationTile;')
       AND method_name='handleClick')
   OR (class_descriptor IN ('Lcom/android/systemui/qs/tiles/NightModeTile;','Lcom/android/systemui/qs/tiles/UiModeNightTile;')
       AND method_name IN ('handleClick','handleUpdateState'))
   OR (class_descriptor='Landroid/app/UiModeManager;' AND method_name IN ('getNightMode','setNightModeActivated'))
   OR (class_descriptor LIKE 'Lcom/android/server/UiModeManagerService$%;'
       AND method_name IN ('getNightMode','setNightModeActivated','setNightModeActivatedForModeInternal','onTwilightStateChanged'))
   OR method_descriptor='Lcom/android/server/MiuiUiModeManagerServiceStubImpl;->modifySettingValue(II)V'
ORDER BY method_descriptor;

-- Check the terminal states in both MiuiHotspotTile.handleClick and maybeResetSoftApState.
-- Distinguish the configured schedule from the UI_MODE_NIGHT_MASK bits in handleUpdateState.
SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/systemui/Dependency;' AND field_name IN ('mLocationController','mHotspotController'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/HotspotControllerImpl;'
       AND field_name IN ('mHotspotState','mWaitingForTerminalState'))
   OR (class_descriptor='Lcom/android/server/UiModeManagerService;'
       AND field_name IN ('mNightMode','mOverrideNightModeOn','mOverrideNightModeOff'))
ORDER BY field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name='start'
       AND callee='Lcom/android/systemui/statusbar/policy/HotspotControllerImpl;->addCallback(Ljava/lang/Object;)V')
   OR (method_class IN ('Lcom/android/systemui/qs/tiles/MiuiHotspotTile;', 'Lcom/android/systemui/qs/tiles/MiuiLocationTile;',
                        'Lcom/android/systemui/qs/tiles/NightModeTile;', 'Lcom/android/systemui/qs/tiles/UiModeNightTile;')
       AND method_name IN ('handleClick','handleUpdateState')
       AND callee_name IN ('getConfiguration','setNightModeActivated','setLocationEnabled','setHotspotEnabled'))
   OR (method_class='Lcom/android/systemui/statusbar/policy/LocationControllerImpl;'
       AND callee_name IN ('hasUserRestriction','isLocationEnabledForUser','setLocationEnabledForUser'))
   OR (method_class IN ('Lcom/android/systemui/statusbar/policy/HotspotControllerImpl;',
                        'Lcom/android/systemui/statusbar/policy/HotspotControllerImpl$2;')
       AND callee_name IN ('registerSoftApCallback','maybeResetSoftApState','startTethering','stopTethering'))
   OR (method_class LIKE 'Lcom/android/server/UiModeManagerService$%;'
       AND callee_name IN ('setNightModeActivatedForModeInternal','-$$Nest$mpersistNightModeOverrides'))
   OR (method_class LIKE 'Lcom/android/server/UiModeManagerService$%;'
       AND method_name IN ('onTwilightStateChanged','onReceive')
       AND callee='Lcom/android/server/MiuiUiModeManagerServiceStub;->modifySettingValue(II)V')
ORDER BY method, callee;

-- Compare the manual marker written by SystemUI with its automatic reset on schedule changes.
-- If services.jar delegates (1, 0), decode case 1 of modifySettingValue in miui-services.jar.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE value='dark_mode_enable_by_setting'
   OR (value='no_share_location' AND method='Lcom/android/systemui/statusbar/policy/LocationControllerImpl;->setLocationEnabled(Z)Z')
ORDER BY method, value;

-- SystemUI. Check which controller callback starts and stops observing screen_brightness_mode.
-- Follow the constructor's third argument from the provider, then the inline branch of runOrPost.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController;'
       AND method_name IN ('<init>','addCallback','removeCallback','setListening','setEnabled',
                           'updateAutoBrightness','toggleAutoBrightness'))
   OR (class_descriptor='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController$toggleAutoBrightness$1;'
       AND method_name='invoke')
   OR (class_descriptor='Lcom/android/systemui/qs/tiles/AutoBrightnessTile;'
       AND method_name IN ('handleClick','handleUpdateState','isAvailable'))
   OR (class_descriptor='Lcom/miui/utils/CommonExtensionsKt;' AND method_name='runOrPost')
ORDER BY method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE class_descriptor='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController;'
  AND field_name IN ('context','uiHandler','userTracker','enabled','autoBrightnessAvailable')
ORDER BY field_descriptor;

-- The setter can update its cached state without checking the Settings write's return value.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController;'
       AND callee_name IN ('<init>','setListening','updateAutoBrightness','toggleAutoBrightness'))
   OR (method_class='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController;'
       AND callee_name IN ('runOrPost','getIntForUser','setEnabled','registerContentObserver','unregisterContentObserver'))
   OR (method_class='Lcom/android/systemui/controlcenter/policy/AutoBrightnessController$toggleAutoBrightness$1;'
       AND callee_name IN ('putIntForUser','setEnabled'))
ORDER BY method, callee;

-- SystemUI, framework.jar, services.jar. Match the tile's current-user policy and angle -1.
-- Inspect the separate accessibility write before choosing the window service entry points.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/qs/tiles/MiuiRotationLockTile;'
       AND method_name IN ('handleClick','handleUpdateState'))
   OR (class_descriptor='Lcom/android/internal/view/RotationPolicy;'
       AND method_name IN ('isRotationLocked','setRotationLockAtAngle','setRotationLock'))
   OR (class_descriptor='Lcom/android/internal/view/RotationPolicy$1;' AND method_name='run')
   OR (class_descriptor='Landroid/view/WindowManagerGlobal;' AND method_name='getWindowManagerService')
   OR (class_descriptor='Lcom/android/server/wm/WindowManagerService;'
       AND method_name IN ('freezeRotation','thawRotation','freezeDisplayRotation','thawDisplayRotation'))
   OR (class_descriptor='Lcom/android/server/wm/DisplayRotation;'
       AND method_name IN ('freezeRotation','thawRotation','setUserRotation','useDefaultSettingsProvider'))
ORDER BY method_descriptor;

-- Follow the default display to synchronous Settings writes for USER_CURRENT.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/qs/tiles/MiuiRotationLockTile;'
       AND callee_class='Lcom/android/internal/view/RotationPolicy;')
   OR (method_class IN ('Lcom/android/internal/view/RotationPolicy;','Lcom/android/internal/view/RotationPolicy$1;')
       AND callee_name IN ('getIntForUser','putIntForUser','getWindowManagerService','freezeRotation','thawRotation'))
   OR (method_class='Lcom/android/server/wm/WindowManagerService;'
       AND method_name IN ('freezeDisplayRotation','thawDisplayRotation')
       AND callee_class='Lcom/android/server/wm/DisplayRotation;')
   OR (method_class='Lcom/android/server/wm/DisplayRotation;' AND method_name='setUserRotation'
       AND callee='Landroid/provider/Settings$System;->putIntForUser(Landroid/content/ContentResolver;Ljava/lang/String;II)Z')
ORDER BY method, callee;

-- Ringer profiles use the external mode. Check fixed/single volume and vibrator branches
-- before the synchronous update, and the policy check on changes that could affect Zen.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Landroid/media/AudioManager;' AND method_name IN ('getRingerMode','setRingerMode'))
   OR (class_descriptor='Lcom/android/server/audio/AudioService;'
       AND method_name IN ('getRingerModeExternal','setRingerModeExternal','setRingerMode','setRingerModeExt'))
ORDER BY method_descriptor;

-- Follow QuietModeTile's availability gate and compare the manual Zen request with the
-- separate policy update in miui-framework.jar. Decode the proxy's transact flags too.
-- setZenMode is one-way even when the server updates the effective mode inline.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/qs/tiles/QuietModeTile;' AND method_name='handleClick')
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/ZenModeControllerImpl;'
       AND method_name IN ('isZenAvailable','isZenModeOn','setZen'))
   OR (class_descriptor='Landroid/provider/MiuiSettings$SoundMode;' AND method_name='setZenModeOn')
   OR (class_descriptor IN ('Landroid/app/NotificationManager;','Landroid/app/INotificationManager$Stub$Proxy;')
       AND method_name IN ('getZenMode','setZenMode'))
   OR (class_descriptor LIKE 'Lcom/android/server/notification/NotificationManagerService$%;'
       AND method_name IN ('getZenMode','setZenMode'))
   OR (class_descriptor='Lcom/android/server/notification/ZenModeHelper;'
       AND method_name IN ('getZenMode','setManualZenMode','setConfigLocked','updateConfigAndZenModeLocked','evaluateZenMode'))
ORDER BY method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/qs/tiles/QuietModeTile;' AND method_name='handleClick'
       AND callee_class='Lcom/android/systemui/statusbar/policy/ZenModeControllerImpl;')
   OR (method_class='Landroid/provider/MiuiSettings$SoundMode;' AND method_name='setZenModeOn'
       AND callee_class='Landroid/app/NotificationManager;')
   OR (method_class='Landroid/media/AudioManager;' AND callee_name IN ('setRingerModeExternal','getRingerModeExternal'))
   OR (method_class='Lcom/android/server/audio/AudioService;' AND method_name='setRingerMode'
       AND callee_name IN ('setRingerModeExt','onSetRingerModeExternal'))
   OR (method_class LIKE 'Lcom/android/server/notification/NotificationManagerService$%;'
       AND method_name='setZenMode' AND callee_name IN ('enforceSystemOrSystemUI','setManualZenMode'))
ORDER BY method, callee;
