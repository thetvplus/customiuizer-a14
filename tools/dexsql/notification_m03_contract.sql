-- A14: supply SystemUI, framework.jar, services.jar, Settings.apk, Launcher,
-- miui-framework.jar and miui-services.jar. Definitions only, retain source/file keys.
SELECT d.source_path, m.file_id, m.method_idx, m.descriptor, m.access_flags
FROM methods m JOIN dex_files d ON d.file_id = m.file_id
WHERE m.access_flags IS NOT NULL AND (
 (m.class_descriptor IN (
  'Lcom/android/systemui/statusbar/phone/StatusBarNotificationActivityStarter;',
  'Lcom/android/systemui/statusbar/phone/StatusBarNotificationActivityStarter$1;',
  'Lcom/android/systemui/statusbar/phone/StatusBarNotificationActivityStarter$$ExternalSyntheticLambda3;',
  'Lcom/android/systemui/statusbar/phone/StatusBarNotificationActivityStarter$$ExternalSyntheticLambda4;'
 ) AND m.name IN ('onNotificationClicked','onDismiss','run','startPendingIntent'))
 OR (m.class_descriptor = 'Landroid/util/MiuiMultiWindowUtils;' AND m.name IN ('getActivityOptions','isForceResizeable','isPkgMainActivityResizeable'))
 OR (m.class_descriptor = 'Landroid/util/MiuiMultiWindowAdapter;' AND m.name IN ('getFreeformBlackList','getFreeformBlackListFromCloud','getStartFromFreeformBlackListFromCloud','setFreeformBlackList'))
 OR (m.class_descriptor = 'Lcom/android/server/wm/ActivityStarterImpl;' AND m.name IN ('checkStartActivityByFreeForm','startActivityByFreeForm'))
 OR (m.class_descriptor = 'Lcom/android/server/wm/ActivityTaskManagerServiceImpl;' AND m.name IN ('inResizeBlackList','updateResizeBlackList','getSplitScreenBlackListFromXml'))
 OR (m.class_descriptor = 'Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND m.name = 'handleLongClick')
 OR (m.class_descriptor = 'Lcom/android/systemui/controlcenter/utils/ControlCenterUtils;' AND m.name = 'getSettingsSplitIntent')
 OR (m.class_descriptor = 'Lcom/android/systemui/shared/recents/model/Task;' AND m.name = 'isSupportSplit')
 OR (m.class_descriptor = 'Lcom/miui/home/recents/views/RecentMenuView;' AND m.name IN ('isSupportMultiWindow','updateMenuItemSmallWindowEnable','setMenuItemSmallWindowEnable'))
 OR (m.class_descriptor = 'Lcom/miui/server/SecurityManagerService$LocalService;' AND m.name = 'checkGameBoosterPayPassAsUser')
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/collection/coordinator/CountLimitCoordinator;' AND m.name = 'attach')
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/collection/coordinator/CountLimitCoordinator$$ExternalSyntheticLambda0;' AND m.name = 'onViewBound')
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/collection/coordinator/FoldCoordinator;' AND m.name IN ('attach','scheduleHistoryNotification','transferNotifications'))
 OR (m.class_descriptor LIKE 'Lcom/android/systemui/statusbar/notification/collection/coordinator/FoldCoordinator$%' AND m.name IN ('shouldFilterOut','onEntryAdded','onEntryRemoved','onEntryUpdated'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/NotificationUtil;' AND m.name IN ('shouldSuppressFold','setFold','isFold','shouldIgnoreEntry'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/phone/NotificationIconAreaController;' AND m.name = 'updateStatusBarIcons')
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/phone/HeadsUpManagerPhone$HeadsUpEntryPhone;' AND m.name IN ('isSticky','updateEntry','reset','calculateFinishTime'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarNotificationPresenter;' AND m.name = 'onExpandClicked')
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/row/ExpandableNotificationRow;' AND m.name IN ('setHeadsUp','setEntry','setRemoved','isExpanded','setFeedbackIcon','getEntry','setSystemExpanded'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/interruption/NotificationInterruptStateProviderImpl;' AND m.name IN ('canAlertAwakeCommon','canAlertHeadsUpCommon'))
 OR (m.class_descriptor LIKE 'Lcom/android/systemui/statusbar/notification/policy/MiuiAlertManager%' AND m.name IN ('buzzBeepBlink','run'))
 OR (m.class_descriptor = 'Landroid/app/INotificationManager$Stub$Proxy;' AND m.name = 'buzzBeepBlinkForNotification')
 OR (m.class_descriptor = 'Landroid/app/NotificationChannel;' AND m.name IN ('isBlockable','setBlockable','isImportanceLockedByCriticalDeviceFunction'))
 OR (m.class_descriptor = 'Lcom/android/server/notification/PreferencesHelper;' AND m.name IN ('createNotificationChannel','updateNotificationChannel'))
 OR (m.class_descriptor = 'Lmiui/util/NotificationFilterHelper;' AND m.name IN ('isNotificationForcedEnabled','isNotificationForcedFor','canSystemNotificationBeBlocked','containNonBlockableChannel','getNotificationForcedEnabledList'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/row/MiuiExpandableNotificationRow;' AND m.name IN ('getMAppMiniWindowManager','getMiniWindowTargetPkg','updateMiniWindowBar','setHeadsUp'))
 OR (m.class_descriptor = 'Lcom/android/systemui/statusbar/notification/NotificationSettingsManager;' AND m.name IN ('canFloat','canShowOnKeyguard','getStringArray'))
 OR (m.class_descriptor = 'Lcom/android/settings/notification/app/NotificationPreferenceController;' AND m.name IN ('isAppBlockable','isChannelBlockable','isChannelConfigurable','isChannelGroupBlockable'))
 OR (m.class_descriptor IN ('Lcom/android/settings/notification/app/ChannelNotificationSettings;','Lcom/android/settings/notification/ChannelNotificationSettings;') AND m.name IN ('setupChannelDefaultPrefs','updateDependents'))
)
ORDER BY d.source_path, m.file_id, m.method_idx;

-- Direct callers: not a proof of execution, indirect/reflective calls need decode/runtime evidence.
SELECT d.source_path, c.file_id, c.method_idx, c.method, c.callee
FROM method_calls c JOIN dex_files d ON d.file_id = c.file_id
WHERE c.callee_name IN ('shouldSuppressFold','canAlertAwakeCommon','canAlertHeadsUpCommon','checkGameBoosterPayPassAsUser')
 OR (c.method LIKE 'Lcom/android/systemui/statusbar/notification/row/MiuiExpandableNotificationRow;->updateMiniWindowBar(%' AND c.callee_name IN ('getMiniWindowTargetPkg','contains'))
 OR (c.callee_class = 'Lcom/android/systemui/statusbar/notification/row/ExpandableNotificationRow;' AND c.callee_name IN ('setFeedbackIcon','setHeadsUp'))
 OR (c.method_class = 'Lcom/android/systemui/statusbar/notification/policy/MiuiAlertManager;' AND c.method_name = 'buzzBeepBlink' AND c.callee_name IN ('<init>','post'))
 OR (c.callee_class = 'Landroid/util/MiuiMultiWindowAdapter;' AND c.callee_name IN ('getListFromCloudData','getFreeformBlackList','setFreeformBlackList'))
 OR (c.callee_class = 'Lcom/miui/home/recents/views/RecentMenuView;' AND c.callee_name IN ('isSupportMultiWindow','updateMenuItemSmallWindowEnable','setMenuItemSmallWindowEnable'))
 OR (c.method_class = 'Lcom/miui/home/recents/views/RecentMenuView;' AND c.callee_name = 'execParallel')
 OR (c.callee_class = 'Lcom/android/systemui/controlcenter/utils/ControlCenterUtils;' AND c.callee_name = 'getSettingsSplitIntent')
 OR (c.callee_class = 'Lcom/android/server/wm/ActivityStarterStub;' AND c.callee_name = 'checkStartActivityByFreeForm')
 OR (c.callee_class = 'Lcom/android/server/wm/ActivityStarterImpl;' AND c.callee_name = 'startActivityByFreeForm')
 OR (c.method_class LIKE '%StatusBarNotificationActivityStarter%' AND c.callee_name IN ('getActivityOptions','send','sendAndReturnResult','startWorkChallengeIfNecessary','startPendingIntentWithAnimation'))
 OR (c.method_class LIKE '%FoldCoordinator%' AND c.callee_name IN ('addCollectionListener','addPreGroupFilter','cancel','schedule','registerReceiver','registerContentObserver','addCallback'))
 OR (c.method_class LIKE '%CountLimitCoordinator%' AND c.callee_name IN ('addIfAbsent','dismissNotification','getAllNotifs'))
 OR (c.callee_class = 'Landroid/app/NotificationChannel;' AND c.callee_name IN ('isBlockable','isImportanceLockedByCriticalDeviceFunction'))
ORDER BY d.source_path, c.file_id, c.method_idx, c.callee;

-- Read class_fields declarations, not the fields reference universe. Types/owners must be decoded.
SELECT d.source_path, f.file_id, f.class_descriptor, f.field_name, f.field_descriptor
FROM class_fields f JOIN dex_files d ON d.file_id = f.file_id
WHERE (f.class_descriptor LIKE '%StatusBarNotificationActivityStarter$$ExternalSyntheticLambda3;' AND f.field_name IN ('f$0','f$1','f$2','f$3','f$6'))
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/row/ExpandableNotificationRow;' AND f.field_name IN ('mEntry','mOnKeyguard','mIsHeadsUp','mUserLocked','mRemoved','mPrivateLayout','mExpandClickListener'))
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/row/NotificationContentView;' AND f.field_name = 'mRemoteInputVisible')
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/collection/NotificationEntry;' AND f.field_name IN ('mSbn','mKey'))
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/policy/MiuiAlertManager;' AND f.field_name IN ('mNm','mContext'))
 OR (f.class_descriptor GLOB 'Lcom/android/systemui/statusbar/notification/policy/MiuiAlertManager$$ExternalSyntheticLambda*;' AND f.field_name IN ('f$0','f$1'))
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/policy/AppMiniWindowManager;' AND f.field_name = 'notificationSettingsManager')
 OR (f.class_descriptor = 'Lcom/android/systemui/statusbar/notification/NotificationSettingsManager;' AND f.field_name = 'mAllowNotificationSlide')
 OR (f.class_descriptor = 'Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND f.field_name = 'mContext')
 OR (f.class_descriptor = 'Lcom/android/server/wm/SafeActivityOptions;' AND f.field_name = 'mOriginalOptions')
 OR (f.class_descriptor = 'Landroid/app/ActivityOptions;' AND f.field_name = 'mLaunchWindowingMode')
 OR (f.class_descriptor LIKE '%HeadsUpEntryPhone;' AND f.field_name IN ('expanded','remoteInputActive','mGutsShownPinned'))
 OR (f.class_descriptor = 'Lcom/android/settings/notification/NotificationBackend$AppRow;' AND f.field_name IN ('systemApp','lockedImportance','uid','pkg'))
ORDER BY d.source_path, f.file_id, f.class_descriptor, f.field_name;

-- Decode the controller before extending suppression to other ROMs. It must
-- only show the empty view and refresh its labels.
SELECT file_id,method_descriptor,access_flags FROM class_methods
WHERE class_descriptor in ('Lcom/android/systemui/shade/MiuiNotificationPanelViewController;',
 'Lcom/android/systemui/qs/MiuiQSHeaderView;',
 'Lcom/android/systemui/qs/MiuiNotificationHeaderView;',
 'Lcom/android/systemui/statusbar/notification/stack/NotificationStackScrollLayout;',
 'Lcom/android/systemui/statusbar/notification/row/StackScrollerDecorView;',
 'Lcom/android/systemui/statusbar/notification/stack/NotificationStackScrollLayoutController;')
 AND method_name in ('setVisible','updateEmptyShadeView','updateShortCutVisibility','updateDismissView','inflateEmptyShadeView','updateShowEmptyShadeView')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE method = 'Lcom/android/systemui/statusbar/notification/stack/NotificationStackScrollLayoutController;->updateShowEmptyShadeView()V'
   OR callee = 'Lcom/android/systemui/statusbar/notification/stack/NotificationStackScrollLayout;->updateEmptyShadeView(III)V'
ORDER BY file_id, method, callee;

-- The alert task names the Binder method reflectively. Resolve both reflection
-- calls in that same DEX method, then decode the receiver, key and flag bits.
SELECT DISTINCT d.source_path, s.file_id, s.method_idx, s.method, s.value, c.callee
FROM method_strings s
JOIN method_calls c ON c.file_id = s.file_id AND c.method_idx = s.method_idx
JOIN dex_files d ON d.file_id = s.file_id
WHERE s.method_class GLOB 'Lcom/android/systemui/statusbar/notification/policy/MiuiAlertManager*;'
  AND s.method_name = 'run' AND s.value = 'buzzBeepBlinkForNotification'
  AND c.callee IN ('Ljava/lang/Class;->getMethod(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;',
                   'Ljava/lang/reflect/Method;->invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;')
ORDER BY d.source_path, s.file_id, s.method_idx, c.callee;

-- Decode createMenuViews and its item consumer. Resolve the dimension in this
-- APK's resource table and check the display-width fallback and both margins.
SELECT DISTINCT d.source_path, c.file_id, c.method_idx, c.method, c.callee
FROM method_calls c JOIN dex_files d ON d.file_id = c.file_id
WHERE (c.method_class = 'Lcom/android/systemui/statusbar/notification/row/MiuiNotificationMenuRow;'
       AND c.method_name = 'createMenuViews'
       AND c.callee_name IN ('getDimensionPixelOffset','getDisplayMetrics','size','forEach','removeAllViews'))
   OR (c.method_class GLOB 'Lcom/android/systemui/statusbar/notification/row/MiuiNotificationMenuRow$*;'
       AND c.method_name = 'accept' AND c.callee_name IN ('getMenuView','setMaxWidth','addView'))
ORDER BY d.source_path, c.file_id, c.method_idx, c.callee;
