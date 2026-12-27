-- Decode initialization, setSize and window params before changing area scaling.
SELECT file_id, method_descriptor FROM class_methods
WHERE class_descriptor IN ('Lcom/miui/home/recents/GestureStubView;',
 'Lcom/miui/home/recents/GestureStubView$3;', 'Lcom/miui/home/recents/GestureBackArrowView;',
 'Lcom/miui/home/recents/NavStubView;')
 AND method_name IN ('initScreenSizeAndDensity','initGestureStubSize','setSize',
 'getGestureStubWindowParam','disableQuickSwitch','isDisableQuickSwitch','getNextTask',
 'onSwipeStop','setReadyFinish','onTouchEvent','onPointerEvent')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee = 'Lcom/miui/home/recents/GestureStubView;->initScreenSizeAndDensity()V'
 OR (method_class = 'Lcom/miui/home/recents/GestureStubView;'
 AND method_name IN ('initGestureStubSize','onConfigurationChanged') AND callee_name = 'setSize')
 OR callee = 'Lcom/miui/home/recents/GestureStubView;->getGestureStubWindowParam()Landroid/view/WindowManager$LayoutParams;'
ORDER BY file_id, method, callee;

SELECT file_id, field_descriptor FROM class_fields
WHERE class_descriptor = 'Lcom/miui/home/recents/GestureStubView;'
 AND field_name IN ('mGestureStubDefaultSize','mGestureStubSize','mGestureStubPos',
 'mRotation','mIsInMultiWindowMode','mIsInMinimizedMultiWindowMode','mScreenHeight','mScreenWidth')
ORDER BY file_id, field_descriptor;

-- The native window method uses mGestureStubSize for position 2 (bottom),
-- 100% for non-minimized portrait split screen, and 60% for other side windows.
-- Repeated calls rewrite the same LayoutParams before the module's after work.

-- Keep the system quick-switch writer intact. Decode onSwipeStop for the speed
-- gate (20), cancellation and the 100 ms failure vibration. Check getNextTask
-- for a null-only body before carrying this behavior to a new launcher.
SELECT DISTINCT file_id, method, using_type FROM method_field_accesses
WHERE field_class = 'Lcom/miui/home/recents/GestureStubView;' AND field_name = 'mDisableQuickSwitch'
ORDER BY file_id, method, using_type;

SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor = 'Lcom/miui/home/recents/GestureStubView;'
 AND method_name IN ('isInSpeedLimit','supportNextTask','onBackCancelled'))
 OR (class_descriptor = 'Lcom/miui/home/recents/GestureBackArrowView;'
 AND method_name IN ('changeScale','getCurrentState','onActionUp'))
 OR (class_descriptor = 'Lcom/miui/home/recents/BaseRecentsImpl;'
 AND (method_name IN ('addFsgGestureWindow','updateFsgWindowState','showBackStubWindow',
 'clearBackStubWindow','removeNavStubView') OR method_name LIKE 'lambda$showBackStubWindow$%'
 OR method_name LIKE 'lambda$updateFsgWindowVisibilityState$%'))
 OR (class_descriptor = 'Lcom/miui/launcher/utils/MiuiSettingsUtils;' AND method_name = 'getGlobalBoolean')
 OR (class_descriptor = 'Lcom/miui/home/launcher/Workspace;'
 AND method_name IN ('onPinching','onPinchingEnd','getDampingScale','getScreenScaleRatio',
 'enterNormalEditingByGesture','resetCellScreenScale'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/Launcher;' AND method_name = 'changeEditingEntryViewToHotseats')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor = 'Lcom/miui/home/recents/GestureStubView;'
 AND field_name IN ('mGestureBackArrowView','mKeyguardManager','mContentResolver'))
 OR (class_descriptor = 'Lcom/miui/home/recents/GestureStubView$3;' AND field_name = 'this$0')
 OR (class_descriptor = 'Lcom/miui/home/recents/GestureBackArrowView;' AND field_name IN ('mReadyState','mScale'))
 OR (class_descriptor = 'Lcom/miui/home/recents/BaseRecentsImpl;' AND field_name IN
 ('mHasNavigationBar','mIsFsgNavBar','mIsInAnotherPro','mIsUseMiuiHomeAsDefaultHome'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/Workspace;' AND field_name IN ('mState','mLauncher'))
ORDER BY file_id, field_descriptor;

-- Separate visibility from bottom-window ownership. DeviceConfig.usingFsGesture
-- also drives layout and Back. Pinch ends after ScreenView finishes the gesture,
-- and only the Workspace caller applies the edit ratio before entering edit mode.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class = 'Lcom/miui/home/recents/BaseRecentsImpl;'
 AND callee_name IN ('getGlobalBoolean','showBackStubWindow','removeNavStubView','clearBackStubWindow'))
 OR (method_class = 'Lcom/miui/home/recents/GestureStubView$3;' AND method_name = 'onSwipeStop'
 AND callee_name IN ('supportNextTask','getNextTask','onBackCancelled','onActionUp','vibrate'))
 OR callee = 'Lcom/miui/home/launcher/DeviceConfig;->usingFsGesture()Z'
 OR callee = 'Lcom/miui/home/launcher/Workspace;->enterNormalEditingByGesture()V'
 OR (method_class = 'Lcom/miui/home/launcher/ScreenView$ScaleDetectorListener;'
 AND callee_name IN ('finishCurrentGesture','onPinching','onPinchingEnd'))
 OR (method_class = 'Lcom/miui/home/launcher/Workspace;' AND method_name = 'onPinchingEnd'
 AND callee_name IN ('getDampingScale','getScreenScaleRatio','updateNormalEditProgress','resetCellScreenScale'))
ORDER BY file_id, method, callee;
