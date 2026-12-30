-- A14 SystemUI and framework.jar. The panel installs native taps at view binding.
-- Repeated updateIcons calls refresh the icons without restoring those listeners.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/keyguard/injector/KeyguardBottomAreaInjector;'
       AND method_name IN ('updateIcons','updateLeftIcon','updateRightIcon','updateRightAffordanceViewLayoutVisibility'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/KeyguardAffordanceView;'
       AND method_name IN ('getCircleRadius','setCircleRadiusWithoutAnimation','setImageDrawable'))
   OR (class_descriptor='Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl;'
       AND method_name IN ('isEnabled','setFlashlight','dispatchModeChanged'))
ORDER BY method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/keyguard/injector/KeyguardBottomAreaInjector;'
       AND field_name IN ('mLeftButton','mRightButton','mContext','mBottomIconRectIsDeep'))
   OR (class_descriptor='Landroid/view/View;' AND field_name='mListenerInfo')
   OR (class_descriptor='Landroid/view/View$ListenerInfo;' AND field_name IN ('mOnClickListener','mOnLongClickListener'))
ORDER BY field_descriptor;

SELECT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/shade/NotificationPanelViewController;' AND method_name='setKeyguardBottomArea'
       AND callee_name IN ('setOnClickListener','setOnLongClickListener','updateIcons'))
   OR (method_class='Lcom/android/keyguard/injector/KeyguardBottomAreaInjector;' AND method_name='updateIcons'
       AND callee_name IN ('setOnClickListener','setOnLongClickListener','updateLeftIcon','updateRightIcon',
                           'updateRightAffordanceViewLayoutVisibility'))
   OR (method_class='Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl;'
       AND method_name='dispatchModeChanged' AND callee_class='Landroid/provider/Settings$Global;' AND callee_name='putInt')
ORDER BY method, callee;

SELECT file_id, method, value FROM method_strings
WHERE method_class='Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl;'
  AND method_name='dispatchModeChanged' AND value='torch_state';
