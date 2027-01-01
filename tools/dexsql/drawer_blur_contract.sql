-- Query MiuiSystemUI.apk and its matching MIUISystemUIPlugin.apk separately.
-- Decode the callback, switch, panel and modal paths. Compare the receiver, View and ratio at applyBlur.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/statusbar/NotificationShadeDepthController$updateBlurCallback$1;' AND method_name='doFrame')
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationShadeDepthController;' AND method_name='getRoot')
   OR (class_descriptor='Lcom/android/systemui/controlcenter/policy/NCSwitchController;' AND method_name='changePanelState')
   OR (class_descriptor IN ('Lcom/android/systemui/controlcenter/phone/ControlPanelWindowManager;',
        'Lcom/android/systemui/statusbar/notification/modal/ModalWindowManager;') AND method_name='setBlurRatio')
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/BlurUtilsExt;' AND method_name='applyBlur')
   OR (class_descriptor IN ('Lcom/android/systemui/plugins/miui/controlcenter/ControlCenterWindowView;',
        'Lmiui/systemui/controlcenter/windowview/ControlCenterWindowViewController;') AND method_name='asView')
   OR (class_descriptor='Lmiui/systemui/util/ViewController;' AND method_name='getView')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/android/systemui/statusbar/NotificationShadeDepthController$updateBlurCallback$1;' AND field_name='this$0')
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationShadeDepthController;' AND field_name IN ('blurUtils','blurUtilsExt','root'))
   OR (class_descriptor='Lcom/android/systemui/controlcenter/policy/NCSwitchController;' AND field_name='depthController')
   OR (class_descriptor='Lcom/android/systemui/controlcenter/phone/ControlPanelWindowManager;' AND field_name IN ('blurUtils','windowView'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/notification/modal/ModalWindowManager;' AND field_name IN ('mBlurUtils','mWindowView'))
ORDER BY file_id, field_descriptor;

-- Include callers that finish or reset a switch outside the panel's own setBlurRatio.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/android/systemui/statusbar/policy/BlurUtilsExt;' AND callee_name='applyBlur')
   OR (callee_class='Lcom/android/systemui/controlcenter/policy/NCSwitchController;' AND callee_name='changePanelState')
ORDER BY file_id, method, callee;

-- The panel sends the original ratio to the theme View. Decode applyBlur
-- separately for MIUI blend colors and the framework/solid color fallbacks.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/controlcenter/phone/ControlPanelWindowManager;'
       AND method_name='setBlurRatio' AND callee_name IN ('asView','setAlpha','changePanelState','applyBlur'))
   OR (method_class='Lcom/android/systemui/statusbar/policy/BlurUtilsExt;'
       AND method_name='applyBlur' AND callee_name IN ('setMiBackgroundBlurRadiusCompat',
           'setMiBackgroundBlendColors','blurRadiusOfRatio','setBackgroundColor','applyBlur'))
ORDER BY file_id, method, callee;
