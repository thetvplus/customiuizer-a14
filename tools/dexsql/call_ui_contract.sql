-- InCallUI (including the satellite edition). A Google dialer is not this host.
SELECT method_descriptor AS member FROM class_methods
WHERE (class_descriptor='Lcom/android/incallui/InCallPresenter;'
       AND method_name IN ('startUi','showInCall','answerIncomingCall','getInstance','getInCallState'))
   OR (class_descriptor='Lcom/android/incallui/StatusBarNotifier;' AND method_name='cancelInCall')
   OR (class_descriptor='Lcom/android/incallui/InCallActivity;' AND method_name='onCreate')
UNION ALL
SELECT field_descriptor FROM class_fields WHERE
    (class_descriptor='Lcom/android/incallui/InCallPresenter;' AND field_name IN ('mContext','mStatusBarNotifier'))
 OR (class_descriptor='Lcom/android/incallui/InCallPresenter$InCallState;'
     AND field_name IN ('INCOMING','OUTGOING','PENDING_OUTGOING'))
ORDER BY member;

-- A successful startUi may already have launched the activity. Decode both return paths.
SELECT DISTINCT method, callee FROM method_calls
WHERE method_class='Lcom/android/incallui/InCallPresenter;'
  AND ((method_name='startUi' AND callee_name IN ('showInCall','updateNotification'))
    OR (method_name='showInCall' AND callee_name='startActivity'))
ORDER BY method, callee;

-- SystemUI. Resolve the listener from the field type, never from an anonymous class number.
SELECT field_descriptor AS member FROM class_fields WHERE
    (class_descriptor='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;'
     AND field_name IN ('mStateListener','mContext','mStatusBarStateController','mUiBgExecutor'))
 OR (class_descriptor='Lcom/android/systemui/statusbar/StatusBarStateControllerImpl;' AND field_name='mIsFullscreen')
UNION ALL
SELECT method_descriptor FROM class_methods WHERE
    (class_descriptor='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name='start')
 OR (class_descriptor LIKE 'Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl$%;'
     AND method_name='onFullscreenStateChanged')
ORDER BY member;

SELECT DISTINCT method, callee FROM method_calls WHERE
    (method_class='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name='start'
     AND callee_class='Lcom/android/systemui/statusbar/StatusBarStateControllerImpl;' AND callee_name='addCallback')
 OR (method_class='Lcom/android/systemui/statusbar/phone/SystemBarAttributesListener;'
     AND method_name='onSystemBarAttributesChanged' AND callee_name='onFullscreenStateChanged')
ORDER BY method, callee;

SELECT DISTINCT method, field FROM method_field_accesses WHERE
    (method_class='Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;' AND method_name='start'
     AND field_name='mStateListener' AND using_type='get')
 OR (method_class='Lcom/android/systemui/statusbar/phone/SystemBarAttributesListener;'
     AND method_name='onSystemBarAttributesChanged' AND field_name='mIsFullscreen' AND using_type='put')
ORDER BY method, field;

-- miui-framework.jar. Query the foreground package only for a call that needs it.
SELECT method_descriptor AS member FROM class_methods
WHERE class_descriptor='Lmiui/process/ProcessManager;' AND method_name='getForegroundInfo'
UNION ALL
SELECT field_descriptor FROM class_fields
WHERE class_descriptor='Lmiui/process/ForegroundInfo;' AND field_name='mForegroundPackageName'
ORDER BY member;

-- miui-services.jar. The server checks its caller. Static presence cannot prove access.
SELECT DISTINCT method, callee FROM method_calls
WHERE method_class='Lcom/android/server/am/ProcessManagerService;'
  AND method_name IN ('getForegroundInfo','checkPermission')
  AND callee_name IN ('isSystemApp','getForegroundInfo','checkPermission')
ORDER BY method, callee;
