-- A14 SystemUI. Decode the constructors in the selected DEX to check when the
-- background View is inflated and which collection owns the blur listener.
SELECT m.file_id, d.entry_name, m.method_idx, m.method_descriptor
FROM class_methods m JOIN dex_files d ON d.file_id=m.file_id
WHERE (m.class_descriptor IN ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;',
                              'Lcom/android/systemui/statusbar/phone/MiuiNotificationPanelViewController;')
       AND m.method_name IN ('<init>','onFinishInflate','isOnShade','linkageViewAnim',
                             'onStartedGoingToSleep','onFinishedGoingToSleep','onStartedWakingUp',
                             'updateThemeBackground','updateThemeBackgroundVisibility'))
   OR (m.class_descriptor IN ('Lcom/android/systemui/shade/NotificationPanelViewController;',
                              'Lcom/android/systemui/statusbar/NotificationShadeDepthController;')
       AND m.method_name='<init>')
   OR (m.class_descriptor='Lcom/android/keyguard/utils/MiuiKeyguardUtils;'
       AND m.method_name IN ('isDefaultKeyguardNotTheme','isDefaultLockScreenTheme'))
   OR (m.class_descriptor='Lcom/android/systemui/statusbar/NotificationMediaManager;'
       AND m.method_name='updateMediaMetaData')
ORDER BY m.file_id, m.method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor IN ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;',
                            'Lcom/android/systemui/statusbar/phone/MiuiNotificationPanelViewController;',
                            'Lcom/android/systemui/shade/NotificationPanelViewController;')
       AND field_name IN ('mThemeBackgroundView','mBlurRatioChangedListener','mDepthController','mInteractive'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationShadeDepthController;' AND field_name='listeners')
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationMediaManager;'
       AND field_name IN ('mContext','mMediaMetadata'))
ORDER BY field_descriptor;

-- The linkage animation is conditional. Inspect the caller before inferring a
-- screen transition from this callback or treating a missing call as a defect.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_class IN ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;',
                       'Lcom/android/systemui/statusbar/phone/MiuiNotificationPanelViewController;',
                       'Lcom/android/systemui/shade/NotificationPanelViewController;')
  AND callee_name IN ('onFinishInflate','linkageViewAnim','updateThemeBackgroundDrawable',
                      'updateThemeBackgroundVisibility')
ORDER BY method, callee;

-- Follow the unconditional interactive writes before any optional animation.
SELECT DISTINCT file_id, method, field, using_type FROM method_field_accesses
WHERE method_class IN ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;',
                       'Lcom/android/systemui/statusbar/phone/MiuiNotificationPanelViewController;')
  AND method_name IN ('onStartedGoingToSleep','onFinishedGoingToSleep','onStartedWakingUp')
  AND field_name IN ('mInteractive','mFastUnlock','mFastUnlockInScreenOff','isLinkageState','mScreenOffNeedLinkageAnim')
ORDER BY method, field, using_type;
