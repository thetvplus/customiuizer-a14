-- MiuiSystemUI.apk. Verify the two screen callbacks on the class declared by
-- mScreenObserver. Do not depend on its compiler-assigned numeric suffix.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/shade/MiuiNotificationPanelViewController;' AND method_name IN ('onViewAttachedToWindow','updatePanelExpanded'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name IN ('start','updateDozingState'))
   OR (class_descriptor LIKE 'Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl$%;' AND method_name IN ('onScreenTurnedOn','onScreenTurnedOff'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/KeyguardStateControllerImpl;' AND method_name='notifyKeyguardState')
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationMediaManager;' AND method_name='updateMediaMetaData')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND field_name IN ('mDozing','mScreenObserver','mScreenLifecycle','mMediaManager','mKeyguardStateController'))
   OR (class_descriptor='Lcom/android/systemui/keyguard/ScreenLifecycle;' AND field_name='mScreenState')
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/KeyguardStateControllerImpl;' AND field_name='mShowing')
   OR (class_descriptor='Lcom/android/systemui/statusbar/NotificationMediaManager;' AND field_name IN ('mMediaMetadata','mMediaController'))
   OR (class_descriptor IN ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;','Lcom/android/systemui/shade/NotificationPanelViewController;') AND field_name IN ('panelView','mPanelExpanded'))
ORDER BY file_id, field_descriptor;

-- Decode the dispatcher and the dispatched Consumer to confirm that state 2
-- is the completed screen-on transition, not the start of wake-up.
SELECT DISTINCT file_id, method FROM method_field_accesses
WHERE field_class='Lcom/android/systemui/keyguard/ScreenLifecycle;' AND field_name='mScreenState' AND using_type='put'
ORDER BY file_id, method;
