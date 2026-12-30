-- Open SystemUI, its control-center plugin, framework.jar and services.jar.
SELECT file_id, method_descriptor FROM class_methods
WHERE class_descriptor IN ('Lcom/android/systemui/statusbar/phone/PhoneStatusBarView;',
 'Lcom/android/systemui/statusbar/phone/MiuiPhoneStatusBarView;')
 AND method_name IN ('onTouchEvent','onInterceptTouchEvent','handleEvent',
 'onAttachedToWindow','onDetachedFromWindow')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE method_class = 'Lcom/android/systemui/statusbar/phone/PhoneStatusBarView;'
 AND method_name IN ('onTouchEvent','onInterceptTouchEvent')
 AND callee_name IN ('onTouchEvent','onInterceptTouchEvent','handleEvent','updateBarInteracting')
ORDER BY file_id, method, callee;

-- Plugin owners have a declared destroy(), but inherit onDetachedFromWindow.
-- onTouchEvent forwards external=false; handleMotionEvent's second flag is not intercept.
SELECT d.source_path, d.entry_name, m.method_descriptor
FROM class_methods m
JOIN dex_files d ON d.file_id = m.file_id
WHERE m.class_descriptor = 'Lmiui/systemui/controlcenter/windowview/ControlCenterWindowViewImpl;'
 AND m.method_name IN ('onAttachedToWindow','onDetachedFromWindow','destroy',
 'handleMotionEvent','onTouchEvent','onInterceptTouchEvent')
ORDER BY m.file_id, m.method_idx;

SELECT DISTINCT file_id, method, callee
FROM method_calls
WHERE method_class = 'Lmiui/systemui/controlcenter/windowview/ControlCenterWindowViewImpl;'
 AND method_name IN ('onAttachedToWindow','destroy','onTouchEvent','onInterceptTouchEvent')
 AND callee_name IN ('onAttachedToWindow','notifyLifecycleStateChanged','handleMotionEvent')
ORDER BY file_id, method, callee;

-- Both touch owners resolve the same lazy brightness controller during preparation.
SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor = 'Lmiui/systemui/controlcenter/windowview/ControlCenterWindowViewImpl;'
       AND field_name = 'controlCenterController')
   OR (class_descriptor = 'Lcom/android/systemui/controlcenter/policy/ControlCenterControllerImpl;'
       AND field_name = 'brightnessController')
   OR (class_descriptor = 'Lcom/android/systemui/controlcenter/policy/MiuiBrightnessController;'
       AND field_name IN ('mDisplayManager','mDisplayId','mMinimumBacklight','mMaximumBacklight'))
ORDER BY file_id, field_descriptor;

-- Decode BinderService.getBrightness(I)F to check the missing-display return value.
SELECT file_id, method_idx, method_descriptor, access_flags FROM class_methods
WHERE class_descriptor IN ('Landroid/hardware/display/DisplayManager;',
 'Lcom/android/server/display/DisplayManagerService$BinderService;')
 AND method_name IN ('getBrightness','setTemporaryBrightness','setBrightness')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class = 'Lcom/android/systemui/controlcenter/policy/ControlCenterControllerImpl;'
       AND method_name = 'provideBrightnessController' AND callee_class = 'Ldagger/Lazy;' AND callee_name = 'get')
   OR (method_class IN ('Landroid/hardware/display/DisplayManager;',
       'Lcom/android/server/display/DisplayManagerService$BinderService;')
       AND method_name IN ('getBrightness','setTemporaryBrightness','setBrightness')
       AND callee_name IN ('getBrightness','getScreenBrightnessSetting','setTemporaryBrightness','setBrightness'))
ORDER BY file_id, method, callee;

-- Decode the native slider's final write. An unchanged setting releases the override
-- via setTemporaryBrightness(displayId, NaN); a changed setting uses setBrightness.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class LIKE 'Lcom/android/systemui/controlcenter/policy/MiuiBrightnessController$%'
       AND callee_class = 'Landroid/hardware/display/DisplayManager;'
       AND callee_name IN ('getBrightness','setTemporaryBrightness','setBrightness'))
   OR (method_class = 'Lcom/android/server/display/DisplayPowerController;'
       AND method_name = 'updatePowerStateInternal'
       AND callee_name IN ('updateUserSetScreenBrightness','isValidBrightnessValue'))
ORDER BY file_id, method, callee;
