-- Run per launcher APK. Decode short overloads before choosing a single interception point.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor = 'Lcom/miui/home/launcher/common/BlurUtils;' AND method_name IN (
    'fastBlur', 'fastBlurWhenEnterRecents', 'fastBlurWhenExitRecents', 'fastBlurWhenGestureResetTaskView',
    'fastBlurWhenUseCompleteRecentsBlur', 'fastBlurWhenOpenOrCloseFolder', 'getLauncherBlur'))
 OR (class_descriptor = 'Lcom/miui/home/recents/OverviewState;' AND method_name IN ('onExitState', 'onStateDisabled'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/Launcher;' AND method_name IN (
    'isFolderShowing', 'isFolderOpened', 'isFolderOpen', 'cancelShortcutMenu'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/DeviceConfig;' AND method_name IN (
    'getMiuiWidgetSizeSpec', 'isCellSizeChangedByTheme', 'loadCellsCountConfig', 'getCellHeight',
    'calcHotSeatsHeight', 'calcHotSeatsMarginTop', 'calcHotSeatsMarginBottom', 'getWorkspaceCellPaddingTop'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/MIUIWidgetUtil;' AND method_name = 'getMiuiWidgetPadding')
 OR (class_descriptor = 'Lcom/miui/home/launcher/ScreenUtils;' AND method_name = 'getScreenCellsSizeOptions')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE field_name = 'mScreenCellsConfig'
 OR (class_descriptor = 'Lcom/miui/home/launcher/LauncherState;' AND field_name = 'mIsFromFsGesture')
 OR (class_descriptor = 'Lcom/miui/home/launcher/DeviceConfig;' AND field_name IN ('sCellCountY', 'sFolderCellHeight'))
ORDER BY file_id, field_descriptor;

-- Check the window, exit callback, folder state and the real owner of the grid preference.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class = 'Lcom/miui/home/launcher/common/BlurUtils;' AND method_name = 'fastBlur' AND callee_name = 'fastBlur')
 OR (method_name = 'getMiuiWidgetSizeSpec' AND callee_name = 'getMiuiWidgetSizeSpec')
 OR (method_name = 'isFolderShowing' AND callee_name = 'isOpened')
 OR (method_name = 'onStateTransitionStart' AND callee_name = 'onExitState')
 OR (method_name IN ('getCellCompareTargetX', 'getCellCompareTargetY') AND callee_name = 'isNoWordModel')
 OR callee_name IN ('fastBlurWhenEnterRecents', 'fastBlurWhenExitRecents', 'getScreenCellsSizeOptions')
ORDER BY file_id, method, callee;
