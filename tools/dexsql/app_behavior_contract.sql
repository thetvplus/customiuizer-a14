-- Run separately on services.jar, miui-services.jar, framework.jar, SystemUI and its plugin. Decode the
-- FINISH_LAYOUT_REDO_CONFIG branch, manual brightness veto and audio focus handoff.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/server/wm/ActivityRecord;' AND method_name IN ('getOrientation','getDisplayId'))
OR (class_descriptor='Lcom/android/server/wm/ConfigurationContainer;' AND method_name='inMultiWindowMode')
OR (class_descriptor='Lcom/android/server/wm/WindowManagerService;' AND method_name IN ('getDefaultDisplayContentLocked','requestTraversal','updateRotationUnchecked'))
OR (class_descriptor='Lcom/android/server/wm/DisplayContent;' AND method_name IN ('applySurfaceChangesTransaction','updateOrientation'))
OR (class_descriptor='Lcom/android/server/wm/DisplayRotation;' AND method_name IN ('updateOrientation','updateRotationUnchecked'))
OR (class_descriptor='Lcom/android/server/wm/RootWindowContainer;' AND method_name IN ('handleNotObscuredLocked','performSurfacePlacementNoTrace'))
OR (class_descriptor='Lcom/android/server/wm/WindowManagerServiceImpl;' AND method_name IN ('notifySystemBrightnessChange','shouldApplyOverrideBrightness','clearOverrideBrightnessRecord'))
OR (class_descriptor='Lcom/android/server/audio/FocusRequester;' AND method_name IN ('handleFocusGainFromRequest','handleFocusGain','handleFocusLoss','release'))
OR (class_descriptor='Lcom/android/server/audio/AudioService;' AND method_name IN ('getDeviceForStream','sendVolumeUpdate'))
OR (class_descriptor='Landroid/media/AudioPlaybackConfiguration;' AND method_name IN ('isActive','getClientUid'))
OR (class_descriptor='Lcom/android/internal/os/BackgroundThread;' AND method_name='getHandler')
OR (class_descriptor='Landroid/os/ServiceManager;' AND method_name='getService')
OR (class_descriptor='Landroid/app/ActivityManager;' AND method_name='getCurrentUser')
ORDER BY method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/server/wm/ActivityRecord;' AND field_name IN ('packageName','mUserId','info'))
OR (class_descriptor='Lcom/android/server/wm/WindowState;' AND field_name IN ('mActivityRecord','mAttrs'))
OR (class_descriptor='Lcom/android/server/wm/WindowManagerService;' AND field_name='mGlobalLock')
OR (class_descriptor='Lcom/android/server/wm/RootWindowContainer;' AND field_name='mScreenBrightnessOverride')
OR (class_descriptor='Lcom/android/server/wm/WindowManagerServiceImpl;' AND field_name='mTaskIdScreenBrightnessOverrides')
OR (class_descriptor='Lcom/android/server/wm/DisplayContent;' AND field_name='pendingLayoutChanges')
OR (class_descriptor='Lcom/android/server/policy/WindowManagerPolicy;' AND field_name='FINISH_LAYOUT_REDO_CONFIG')
OR (class_descriptor='Lcom/android/server/audio/FocusRequester;' AND field_name IN ('mPackageName','mCallingUid','mAttributes','mFocusGainRequest'))
OR (class_descriptor='Landroid/media/AudioManager;' AND field_name='FLAG_FROM_KEY')
ORDER BY field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/server/wm/DisplayContent;' AND callee_name IN ('getOrientation','updateOrientation','sendNewConfiguration')
    AND method_name IN ('applySurfaceChangesTransaction','updateOrientation'))
OR (method_class='Lcom/android/server/wm/DisplayRotation;' AND method_name='updateOrientation'
    AND callee_name IN ('updateOrientationListenerLw','updateRotationUnchecked'))
OR (method_class='Lcom/android/server/wm/RootWindowContainer;' AND callee_name='shouldApplyOverrideBrightness')
OR (method_class='Lcom/android/server/audio/MediaFocusControl;' AND callee_class='Lcom/android/server/audio/FocusRequester;'
    AND callee_name IN ('handleFocusGainFromRequest','handleFocusGain','handleFocusLoss','release'))
ORDER BY method, callee;

-- system_server overlay ownership starts at the WMS lifecycle boundary.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/server/wm/WindowManagerService;' AND method_name = 'onInitReady')
   OR (class_descriptor = 'Lcom/android/server/wm/Session;'
       AND method_name IN ('onWindowSurfaceVisibilityChanged','killSessionLocked'))
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee = 'Lcom/android/server/wm/WindowManagerService;->onInitReady()V'
ORDER BY file_id, method, callee;

-- Decode each input separately. Both SystemUI sliders pass zero flags. Check the
-- actual argument registers, op package forwarding and the synchronous device/index update.
SELECT file_id, method_idx, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/systemui/volume/VolumeDialogControllerImpl$W;'
       AND method_name = 'handleMessage')
   OR (class_descriptor = 'Lmiui/systemui/controlcenter/panel/main/volume/VolumeSliderController$bgHandler$1;'
       AND method_name = 'handleMessage')
   OR (class_descriptor = 'Lcom/android/systemui/SystemVolumeController;'
       AND method_name IN ('doSetVolume','doAdjustVolume'))
   OR (class_descriptor = 'Landroid/media/AudioManager;'
       AND method_name IN ('setStreamVolume','adjustStreamVolume'))
   OR (class_descriptor = 'Landroid/media/IAudioService$Stub$Proxy;'
       AND method_name IN ('setStreamVolumeWithAttribution','adjustStreamVolumeWithAttribution'))
   OR (class_descriptor = 'Lcom/android/server/audio/AudioService;'
       AND method_name IN ('setStreamVolumeWithAttribution','setStreamVolumeWithAttributionInt',
           'adjustStreamVolumeWithAttribution','setStreamVolume','adjustStreamVolume','handleVolumeKey',
           'sendVolumeUpdate','getStreamVolume','getDeviceForStream','isVolumeFixed'))
ORDER BY file_id, method_descriptor;

-- Also list callers outside the panel and system_server restore path. An update
-- without SHOW_UI or FROM_KEY alone is insufficient to identify a panel adjustment.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee IN ('Landroid/media/AudioManager;->setStreamVolume(III)V',
                 'Landroid/media/AudioManager;->adjustStreamVolume(III)V',
                 'Lcom/android/server/audio/AudioService;->sendVolumeUpdate(IIIII)V')
   OR (method_class = 'Landroid/media/AudioManager;' AND method_name IN ('setStreamVolume','adjustStreamVolume')
       AND callee_name IN ('getOpPackageName','setStreamVolumeWithAttribution','adjustStreamVolumeWithAttribution'))
   OR (method_class = 'Lcom/android/server/audio/AudioService;'
       AND method_name IN ('setStreamVolumeWithAttribution','setStreamVolumeWithAttributionInt','adjustStreamVolumeWithAttribution')
       AND callee_name IN ('getCallingUid','setStreamVolumeWithAttributionInt','setStreamVolume','adjustStreamVolume'))
ORDER BY file_id, method, callee;
