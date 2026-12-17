-- services.jar and miui-services.jar from the same build. Decode the constructor, observer and updateBlurEnabled.
-- Confirm the observer writes its input before the update lock and the constructor calls the update.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE class_descriptor='Lcom/android/server/wm/BlurController;'
   OR (class_descriptor='Lcom/android/server/wm/BlurController$3;' AND method_name='onChange')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE class_descriptor='Lcom/android/server/wm/BlurController;'
   OR (class_descriptor='Lcom/android/server/wm/WindowManagerService;' AND field_name='mBlurController')
ORDER BY file_id, field_descriptor;

-- Keep the native restriction checks on restore. Some builds omit the power-save check.
SELECT DISTINCT file_id, method, field, using_type FROM method_field_accesses
WHERE method='Lcom/android/server/wm/BlurController;->updateBlurEnabled()V'
   OR (field_class='Lcom/android/server/wm/BlurController;' AND field_name IN ('mBlurDisabledSetting','mBlurEnabled'))
ORDER BY file_id, method, field, using_type;

-- Check entry points, nested accessors and the locked listener notification.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_class='Lcom/android/server/wm/BlurController;'
   OR method='Lcom/android/server/wm/BlurController;->notifyBlurEnabledChangedLocked(Z)V'
ORDER BY file_id, method, callee;

-- WMS constructs BlurController before onInitReady starts policy initialization.
-- The module retries the first preference snapshot after BaseMiuiPhoneWindowManager.initInternal.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/android/server/wm/WindowManagerService;' AND callee_name IN ('onInitReady','initPolicy'))
   OR (method_class='Lcom/android/server/wm/WindowManagerService;' AND method_name='initPolicy' AND callee_name IN ('<init>','runWithScissors'))
   OR (callee_class='Lcom/android/server/policy/WindowManagerPolicy;' AND callee_name='init')
   OR (method_class='Lcom/android/server/policy/MiuiPhoneWindowManager;' AND method_name='init' AND callee_name='initInternal')
ORDER BY file_id, method, callee;
