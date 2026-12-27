-- Launcher compatibility switches. Check the call signatures and the actual
-- readers of the statistics flag before deciding how to restore host behavior.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor = 'Lcom/miui/home/launcher/shortcuts/ShortcutMenuManager;'
 AND method_name = 'startAppDetailsActivity')
 OR (class_descriptor = 'Lcom/miui/home/launcher/animate/SpringAnimator;'
 AND method_name = 'getSpringForce')
 OR (class_descriptor = 'Lcom/miui/launcher/utils/MiuiSettingsUtils;' AND method_name = 'isSystemAnimationOpen')
 OR (class_descriptor = 'Lcom/miui/home/recents/QuickstepAppTransitionManagerImpl;'
 AND method_name = 'hasControlRemoteAppTransitionPermission')
 OR (class_descriptor = 'Lcom/miui/home/launcher/WallpaperUtils;'
 AND method_name IN ('setCurrentStatusBarAreaColorMode', 'setCurrentWallpaperColorMode'))
 OR (class_descriptor = 'Lcom/miui/home/launcher/AnalyticalDataCollectorJobService;'
 AND method_name = 'onStartJob')
 OR (class_descriptor = 'Lcom/miui/home/launcher/AnalyticalDataCollector;'
 AND method_name = 'canTrackLaunchAppEvent')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee = 'Lcom/miui/home/launcher/shortcuts/ShortcutMenuManager;->startAppDetailsActivity(Lcom/miui/home/launcher/shortcuts/ShortcutMenuItem;Landroid/view/View;)V'
 OR callee = 'Lcom/miui/home/launcher/animate/SpringAnimator;->getSpringForce(FFF)Landroidx/dynamicanimation/animation/SpringForce;'
 OR callee = 'Lcom/miui/launcher/utils/MiuiSettingsUtils;->isSystemAnimationOpen(Landroid/content/Context;Z)Z'
 OR callee = 'Lcom/miui/home/recents/QuickstepAppTransitionManagerImpl;->hasControlRemoteAppTransitionPermission()Z'
ORDER BY file_id, method, callee;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE class_descriptor = 'Lcom/miui/home/launcher/common/OneTrackInterfaceUtils;'
 AND field_name = 'IS_ENABLE';

SELECT DISTINCT file_id, method, using_type FROM method_field_accesses
WHERE field_class = 'Lcom/miui/home/launcher/common/OneTrackInterfaceUtils;'
 AND field_name = 'IS_ENABLE'
ORDER BY file_id, method;
