-- A14 Launcher inputs only. Compare full descriptors and sample hashes, never
-- dataset-local IDs. Decode the selected callers to establish ordering/ownership.
SELECT file_id, source_path, entry_name FROM dex_files ORDER BY file_id;

-- Native fixed rotation may keep a portrait Window with a landscape container.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/miui/home/launcher/DeviceConfig;'
 AND method_name='isKeepRecentsViewPortrait')
 OR (class_descriptor='Lcom/miui/home/recents/util/RotationHelper;'
 AND method_name IN ('notifyChange','getScreenOrientationByRequest','updateMultiWindowRotationRequest','onMultiWindowModeChanged'))
 OR (class_descriptor='Lcom/miui/home/launcher/util/UiThreadHelper;' AND method_name='setOrientationAsync')
 OR (class_descriptor='Lcom/miui/home/launcher/Launcher;'
 AND method_name IN ('getRecentsContainer','getRotationHelper','getCurrentDisplayRotation','isInState','onConfigurationChanged','onStop'))
 OR (class_descriptor='Lcom/miui/home/recents/OverviewState;' AND method_name IN ('onStateEnabled','onExitState'))
 OR (class_descriptor='Lcom/miui/home/recents/NavStubView;' AND method_name IN ('getCurrentWindowMode','performAppToRecents','finalization'))
 OR (class_descriptor='Lcom/miui/home/recents/views/RecentsContainer;'
 AND method_name IN ('isInLandscapeOverview','exitLandscapeOverview','onDisplayRotationChanged','setIsNeedSkipTouch'))
ORDER BY method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/miui/home/recents/NavStubView;' AND field_name IN ('mLauncher','mWindowMode'))
 OR (class_descriptor='Lcom/miui/home/recents/util/RotationHelper;' AND field_name='mLauncher')
 OR (class_descriptor='Lcom/miui/home/launcher/LauncherState;' AND field_name='OVERVIEW')
 OR (class_descriptor='Lcom/miui/home/recents/views/RecentsContainer;' AND field_name='mIsNeedSkipTouch')
ORDER BY file_id, field_descriptor;

-- Check the stack passed to update, the ignored-task filter and grouped tasks.
-- Decode isFreeformTask: it can be a constant even with a freeform TaskKey.
SELECT file_id, method_descriptor FROM class_methods
WHERE method_descriptor IN (
 'Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;->update(Lcom/android/systemui/shared/recents/model/TaskStack;Landroid/util/ArraySet;)V',
 'Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;->getVisibleTasks(Ljava/util/ArrayList;Landroid/util/ArraySet;)Ljava/util/ArrayList;',
 'Lcom/android/systemui/shared/recents/model/TaskStack;->getStackTasks()Ljava/util/ArrayList;',
 'Lcom/android/systemui/shared/recents/model/Task;->hasMultipleTasks()Z',
 'Lcom/android/systemui/shared/recents/model/GroupedRecentTaskInfoCompat;->hasMultipleTasks()Z',
 'Lcom/android/systemui/shared/recents/model/Task;->isFreeformTask()Z',
 'Lcom/miui/home/recents/views/TaskView;->checkIfNeedLaunchForegroundSmallWindow(Lcom/android/systemui/shared/recents/model/Task;Ljava/lang/String;)Z')
ORDER BY method_descriptor;

-- Card opening consumes this Task overload before the native direction conversion.
-- Entry and predicted-scroll queries use the index overloads instead.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE method_descriptor='Lcom/miui/home/recents/views/TaskStackView;->getTaskViewWithoutHeaderRectF(Lcom/android/systemui/shared/recents/model/Task;)Landroid/graphics/RectF;'
ORDER BY file_id;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee='Lcom/miui/home/recents/views/TaskStackView;->getTaskViewWithoutHeaderRectF(Lcom/android/systemui/shared/recents/model/Task;)Landroid/graphics/RectF;'
ORDER BY file_id, method;

-- Decode the gesture before judging readiness. It can request a target
-- between initialization of the active layout and the next onMeasure.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE method='Lcom/miui/home/recents/NavStubView;->performAppToRecents(Z)V'
 AND callee_name IN ('updateRotation','updateInsetsForLayoutAlgorithm','initLayoutAlgorithm',
 'getScrollForTaskView','getTaskViewWithoutHeaderRectF')
ORDER BY file_id,callee;

-- Native measure already computes the scroll limit before binding visible cards.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method='Lcom/miui/home/recents/views/TaskStackView;->onMeasure(II)V'
 AND callee_name IN ('initialize','updateLayoutAlgorithm','bindVisibleTaskViews'))
 OR (method='Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;->update(Lcom/android/systemui/shared/recents/model/TaskStack;Landroid/util/ArraySet;)V'
 AND callee_name IN ('getVisibleTasks','calculateMinScrollP'))
ORDER BY file_id,method,callee;

SELECT file_id, descriptor, superclass_descriptor FROM classes
WHERE descriptor IN ('Lcom/miui/home/recents/views/TaskStackView;',
 'Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;',
 'Lcom/miui/home/recents/views/TaskStackViewsAlgorithmHorizontal;',
 'Lcom/miui/home/recents/views/TaskView;',
 'Lcom/miui/home/recents/views/TaskViewThumbnail;',
 'Lcom/miui/home/recents/views/TaskStackViewTouchHandler;',
 'Lcom/miui/home/recents/views/TaskStackViewTouchHandler$1;',
 'Lcom/miui/home/recents/views/SwipeHelperForRecents;',
 'Lcom/miui/home/recents/views/VerticalSwipe;',
 'Lcom/miui/home/recents/views/TaskViewTransform;',
 'Lcom/miui/home/recents/NavStubView;',
 'Lcom/miui/home/recents/anim/WindowElement;',
 'Lcom/miui/home/recents/anim/HyperSpringAnimation;',
 'Lcom/miui/home/recents/anim/MultiSpringDynamicAnimation;',
 'Lcom/miui/home/recents/anim/SpringBundle;',
 'Lcom/miui/home/recents/util/RectFSpringAnim;',
 'Lcom/miui/home/recents/util/ClipAnimationHelper;') ORDER BY descriptor;

SELECT file_id, method_descriptor FROM class_methods
WHERE class_descriptor LIKE 'Lcom/miui/home/recents/%'
 AND method_name IN ('calculate','onMoveUpdate','prepareSnapBackAnimation',
 'getViewTranslationAnimator','onDragEnd','onChildSnappedBack','snapChild',
 'onTouchEvent','setChildrenViewAlpha','setCornerRadius','bindVisibleTaskViews',
 'applyToTaskView','modifyTransformVisible','setRunningTaskHidden',
 'onReturnViewToPool','onPickUpViewFromPool','resetViewProperties',
 'initTaskViews','animTo','onUpdate','reset','initAllAnimations',
 'calculateWindowCrop','startClosingWindowToRecentsAnimators',
 'isLandscapeVisually','getRecentsContainerRotation','onDisplayRotationChanged','updateRotation',
 'initLayoutAlgorithm','getTaskViewBounds','updateInsetsForLayoutAlgorithm',
 'updateTaskView','applyParams','setFullscreenProgress')
ORDER BY method_descriptor;

SELECT file_id, method_descriptor FROM class_methods
WHERE method_descriptor IN (
 'Lcom/miui/home/recents/views/RecentsContainer;->onMessageEvent(Lcom/miui/home/recents/messages/FsGestureEnterRecentsCompleteEvent;)V',
 'Lcom/miui/home/recents/views/RecentsContainer;->isInLandscapeOverview()Z',
 'Lcom/miui/home/recents/views/RecentsContainer;->exitLandscapeOverview()V')
ORDER BY method_descriptor;

SELECT file_id, class_descriptor, field_descriptor FROM class_fields
WHERE (field_name='mCornerRadius' AND class_descriptor LIKE 'Lcom/miui/home/recents/%')
 OR (class_descriptor='Lcom/android/systemui/shared/recents/model/Task$TaskKey;' AND field_name IN ('id','windowingMode'))
 OR (class_descriptor='Lcom/miui/home/recents/views/TaskView;' AND field_name='mFullscreenProgress')
 OR (class_descriptor='Lcom/miui/home/recents/views/RecentsContainer;' AND field_name='mRecentsContainerRotation')
 OR (class_descriptor='Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;'
 AND field_name IN ('mWindowRect','mTaskViewRectF','mVisualRotationSystemInsets'))
 OR (class_descriptor='Lcom/miui/home/recents/views/SwipeHelperForRecents;'
 AND field_name IN ('mVerticalSwipe','mCurrView','mSwipeDirection'))
ORDER BY class_descriptor,field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee_class LIKE 'Lcom/miui/home/recents/%'
 AND callee_name IN ('calculate','onMoveUpdate','prepareSnapBackAnimation',
 'getViewTranslationAnimator','onDragEnd','onChildSnappedBack',
 'setChildrenViewAlpha','setCornerRadius','applyToTaskView',
 'modifyTransformVisible','bindVisibleTaskViews','onDisplayRotationChanged')
ORDER BY method,callee;

SELECT file_id, method, field, using_type FROM method_field_accesses
WHERE (field_name='mCornerRadius' AND field_class LIKE 'Lcom/miui/home/recents/%')
 OR (field_class='Lcom/miui/home/recents/views/TaskStackView;'
 AND field_name IN ('mLayoutAlgorithm','mStableLayoutAlgorithm'))
 OR (field_class='Lcom/miui/home/recents/views/TaskStackLayoutAlgorithm;'
 AND field_name IN ('mWindowRect','mTaskViewRectF','mVisualRotationSystemInsets'))
 OR (field_class='Lcom/miui/home/recents/views/SwipeHelperForRecents;'
 AND field_name IN ('mVerticalSwipe','mCurrView'))
ORDER BY method,field,using_type;

-- Determine the setter overload first. Some enum hosts also declare bundles,
-- but only the String setter uses the live SpringBundle getters for restoration.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/miui/home/recents/util/RectFSpringAnim;'
 AND method_name IN ('setAnimParam','setAnimParamByType','initAllAnimations',
 'getModifyResponse','calculateStiffFromResponse'))
 OR method_descriptor IN (
 'Lcom/miui/home/recents/anim/MultiSpringDynamicAnimation;->getBundle(Ljava/lang/String;)Lcom/miui/home/recents/anim/SpringBundle;',
 'Lcom/miui/home/recents/anim/SpringBundle;->getDamping()F',
 'Lcom/miui/home/recents/anim/SpringBundle;->getStiffness()F',
 'Lcom/miui/home/recents/anim/SpringBundle;->setDampingAndStiffness(FF)V')
ORDER BY method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/miui/home/recents/util/RectFSpringAnim;'
 AND field_name IN ('RECT_CENTERX','RECT_CENTERY','RECT_WIDTH','RECT_RATIO',
 'mCenterXDamping','mCenterXStiffness','mCenterYDamping','mCenterYStiffness',
 'mWidthDamping','mWidthStiffness','mRatioDamping','mRatioStiffness',
 'mCenterXBundle','mCenterYBundle','mWidthBundle','mRatioBundle'))
 OR (class_descriptor='Lcom/miui/home/recents/util/RectFSpringAnim$RectAnimType;'
 AND field_name IN ('RECT_CENTER_X','RECT_CENTER_Y','RECT_WIDTH','RECT_RATIO'))
ORDER BY field_descriptor;

-- DOWN is classified before mWindowMode is assigned and the native state
-- machine runs. Full/half app-to-app intents must not inherit Deck geometry.
-- Both HOLD paths can display task thumbnails before gesture release.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE class_descriptor='Lcom/miui/home/recents/NavStubView;'
 AND method_name IN ('getCurrentWindowMode','isQuickSwitchMode','enterAppHoldState','enterHomeHoldState',
 'performAppToApp','performHalfAppToHalfApp','performAppToRecents','performHomeToRecents')
ORDER BY method_descriptor;

-- Decode the caller to check which case-sensitive names reach the String setter.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE method_class='Lcom/miui/home/recents/util/RectFSpringAnim;'
 AND method_name='setAnimParamByType' AND value IN ('centerX','centerY','Width','Ratio')
ORDER BY file_id, method, value;
