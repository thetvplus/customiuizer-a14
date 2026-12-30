-- Use services.jar, miui-services.jar, framework.jar, miui-framework.jar and MiuiSystemUI.apk from the same build.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/server/policy/MiuiPhoneWindowManager;' AND method_name='interceptKeyBeforeQueueing')
   OR (class_descriptor='Lcom/android/server/policy/BaseMiuiPhoneWindowManager;' AND method_name='startedWakingUp')
   OR (class_descriptor='Lcom/android/server/input/shortcut/singlekeyrule/VolumeDownKeyRule;'
       AND method_name IN ('isEnableLaunchCamera','volumeDownKeyDoubleClick'))
   OR (class_descriptor='Lcom/miui/server/input/util/ShortCutActionsUtils;' AND method_name IN ('triggerFunction','launchTorch'))
   OR (class_descriptor='Lcom/android/server/power/PowerManagerService;' AND method_name='wakePowerGroupLocked')
   OR (class_descriptor='Landroid/os/PowerManager;' AND method_name='wakeUp')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor IN ('Lcom/android/server/policy/PhoneWindowManager;','Lcom/android/server/policy/BaseMiuiPhoneWindowManager;',
                            'Lcom/android/server/policy/MiuiPhoneWindowManager;')
       AND field_name IN ('mContext','mPowerManager','mHandler','mBroadcastWakeLock'))
   OR (class_descriptor='Lcom/miui/server/input/util/ShortCutActionsUtils;' AND field_name='mContext')
   OR (class_descriptor='Landroid/inputmethodservice/AbstractInputMethodService$AbstractInputMethodSessionImpl;'
       AND field_name IN ('this$0','mEnabled','mRevoked'))
   OR (class_descriptor='Landroid/inputmethodservice/InputMethodService;'
       AND field_name IN ('mStartedInputConnection','mInputConnection'))
ORDER BY file_id, field_descriptor;

-- Decode the argument order at the shortcut dispatcher and wake reason/source at the binder boundary.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_name='getDoubleVolumeDownKeyFunction'
   OR (method_class IN ('Lcom/android/server/input/shortcut/singlekeyrule/VolumeDownKeyRule;',
                        'Lcom/android/server/input/shortcut/singlekeyrule/PowerKeyRule;',
                        'Lcom/android/server/input/shortcut/singlekeyrule/CameraKeyRule;')
       AND callee_name IN ('postTriggerFunction','triggerFunction'))
   OR (method_class='Lcom/android/keyguard/injector/KeyguardSensorInjector$mPickupSensorListener$1;' AND callee_name='wakeUp')
   OR (method_class='Landroid/inputmethodservice/AbstractInputMethodService$AbstractInputMethodSessionImpl;'
       AND method_name='dispatchKeyEvent' AND callee_name IN ('shouldInterceptKeyEventBeforeDispatch','dispatch','finishedEvent'))
   OR (method_class='Lcom/android/server/power/PowerManagerService$BinderService;' AND method_name='wakeUp'
       AND callee_name IN ('-$$Nest$mwakePowerGroupLocked','wakePowerGroupLocked'))
   OR (method_class IN ('Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl;',
                        'Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl$2;',
                        'Lcom/android/systemui/controlcenter/policy/MiuiFlashlightControllerImpl$$ExternalSyntheticLambda0;')
       AND callee_name IN ('setFlashlight','setTorchMode','setMiuiFlashlight','putInt'))
ORDER BY file_id, method, callee;

-- Compare explicit enable and toggle branches in the receiver with the state written on mode change.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE value IN ('double_click_volume_down','double_click_power_key','miui.intent.action.TOGGLE_TORCH',
                'miui.intent.extra.IS_ENABLE','miui.intent.extra.IS_TOGGLE','torch_state','com.android.systemui:PICK_UP')
ORDER BY file_id, method, value;

-- framework.jar and miui-framework.jar. Some builds finish an intercepted voice
-- key early. Check the two exclusive completion paths and the editor fallback.
-- Decode the repeat constructors by file_id and method_idx to compare device,
-- key and down time with the event time and repeat count of the new event.
SELECT file_id, method_idx, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor IN ('Landroid/inputmethodservice/AbstractInputMethodService$AbstractInputMethodSessionImpl;',
                            'Landroid/inputmethodservice/InputMethodService$InputMethodSessionImpl;')
       AND method_name IN ('dispatchKeyEvent','isEnabled'))
   OR (class_descriptor='Landroid/inputmethodservice/InputMethodService;'
       AND method_name IN ('getCurrentInputConnection','getCurrentInputEditorInfo','isInputViewShown'))
   OR (class_descriptor IN ('Landroid/inputmethodservice/AbstractInputMethodService;',
                            'Landroid/inputmethodservice/InputMethodService;',
                            'Landroid/inputmethodservice/InputMethodServiceInjector;')
       AND method_name IN ('shouldInterceptKeyEventBeforeDispatch','isVoiceKeyEvent'))
   OR (class_descriptor='Lmiui/hardware/input/MiuiKeyEventUtil;'
       AND method_name IN ('matchMiuiKey','matchMiuiKeyForIICKeyboard'))
   OR (class_descriptor='Landroid/view/KeyEvent;'
       AND (method_name='changeTimeRepeat' OR method_descriptor LIKE '%-><init>(Landroid/view/KeyEvent;%'))
ORDER BY file_id, method_descriptor;
