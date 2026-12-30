-- SystemUI inputs. Preserve the ROM's rotation/cutout and subscription ownership.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarContentInsetsProvider;'
 AND method_name IN ('getStatusBarContentInsetsForCurrentRotation','getStatusBarContentAreaForRotation',
 'onDensityOrFontScaleChanged','onMaxBoundsChanged','onThemeChanged'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/MiuiPhoneStatusBarView;'
 AND method_name IN ('onFinishInflate','onAttachedToWindow','onDetachedFromWindow','updateResources',
 'updateCutoutLocation','updateNotificationIconAreaInnnerParent'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/connectivity/NetworkControllerImpl;'
 AND method_name IN ('updateMobileControllers','doUpdateMobileControllers'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;'
 AND method_name IN ('setMobileIcons','removeAllIconsForSlot'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/MiuiStatusBarSignalPolicy;'
 AND method_name = 'setSubs')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/StatusBarMobileView;'
 AND method_name IN ('applyMobileState','updateState','setDripEnd','onDarkChanged','applyDarknessInternal'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/views/MiuiBatteryMeterView;'
 AND method_name IN ('onAttachedToWindow','onDetachedFromWindow','onBatteryLevelChanged','onBatteryStyleChanged','updateChargeAndText','updateAll'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/StatusBarWifiView;' AND method_name = 'applyWifiState')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/policy/MiuiBatteryControllerImpl;' AND method_name = 'addCallback')
 OR (class_descriptor IN ('Lcom/android/systemui/controlcenter/phone/widget/ControlCenterStatusBarIcon;',
 'Lcom/android/systemui/controlcenter/phone/widget/ControlCenterFakeStatusIcons;') AND method_name = 'onFinishInflate')
ORDER BY file_id, method_descriptor;

-- Mobile and Wi-Fi state, their native images and the battery percentage views.
SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/StatusBarMobileView;'
 AND field_name IN ('mState','mMobile','mSmallHd','mSmallRoaming','mMobileRoaming','mLight','mUseTint'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;'
 AND field_name = 'mContext')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$MobileIconState;'
 AND field_name IN ('airplane','dataConnected','showName','strengthId','subId'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$SignalIconState;'
 AND field_name IN ('activityIn','activityOut','visible'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/StatusBarWifiView;' AND field_name = 'mWifiActivityView')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$WifiIconState;'
 AND field_name IN ('wifiStandard','showWifiStandard'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/views/MiuiBatteryMeterView;'
 AND field_name IN ('mBatteryTextDigitView','mBatteryPercentView','mBatteryPercentMarkView',
                    'mBatteryChargingView','mBatteryChargingInView'))
ORDER BY file_id,field_descriptor;

-- Decode onDarkChanged to confirm this draw call follows its native tint and image writes.
-- applyMobileState can skip drawing for an equal primary row. setDripEnd reuses the same
-- state in updateState. setSubs compares each subscription ID even when the count is unchanged.
SELECT file_id, method, callee FROM method_calls
WHERE callee = 'Lcom/android/systemui/statusbar/StatusBarMobileView;->applyDarknessInternal()V'
 OR callee = 'Lcom/android/systemui/statusbar/StatusBarMobileView;->updateState(Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$MobileIconState;)Z'
 OR (method LIKE 'Lcom/android/systemui/statusbar/StatusBarMobileView;->applyMobileState(%'
 AND callee = 'Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$MobileIconState;->equals(Ljava/lang/Object;)Z')
 OR (method = 'Lcom/android/systemui/statusbar/phone/MiuiStatusBarSignalPolicy;->setSubs(Ljava/util/List;)V'
 AND callee IN (
 'Landroid/telephony/SubscriptionInfo;->getSubscriptionId()I',
 'Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;->removeAllIconsForSlot(Ljava/lang/String;)V',
 'Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;->setMobileIcons(Ljava/lang/String;Ljava/util/List;)V'))
ORDER BY file_id, method;

-- The controller uses two instances of the same Handler class. Follow the field
-- types and this$0 before attributing a tick to the background instance.
SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController;'
       AND field_name IN ('mBgHandler','mHandler','mNetworkSpeedState','mLastTime','mContext','EMPTY'))
 OR (class_descriptor LIKE 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController$%'
       AND field_name = 'this$0')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/policy/NetworkSpeedState;'
       AND field_name IN ('visible','networkSpeedNumber','networkSpeedUnit'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/views/NetworkSpeedView;'
       AND field_name IN ('mNetworkSpeedNumberText','mNetworkSpeedUnitText'))
ORDER BY file_id, field_descriptor;

SELECT file_id, method_idx, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController;'
       AND method_name IN ('updateVisibility','onMinimalismModeChanged','updateText'))
 OR (class_descriptor LIKE 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController$%'
       AND method_name = 'handleMessage')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/views/NetworkSpeedView;'
       AND method_name IN ('onFinishInflate','onDensityOrFontScaleChanged','setNetworkSpeed','updateNetworkSpeed'))
ORDER BY file_id, method_descriptor;

-- Decode the two handler branches to separate the UI visibility change and
-- immediate restart from the background successor (200001 after 4000 ms).
SELECT DISTINCT file_id, method, long_value FROM method_using_numbers
WHERE method_class LIKE 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController$%'
 AND method_name = 'handleMessage' AND long_value IN (200001,100004,4000)
ORDER BY file_id, method, long_value;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE ((method_class LIKE 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController$%'
        AND method_name = 'handleMessage')
    OR (method_class = 'Lcom/android/systemui/statusbar/policy/NetworkSpeedController;'
        AND method_name IN ('updateVisibility','onMinimalismModeChanged','updateText'))
    OR (method_class = 'Lcom/android/systemui/statusbar/views/NetworkSpeedView;'
        AND method_name IN ('onDensityOrFontScaleChanged','setNetworkSpeed','updateNetworkSpeed')))
 AND callee_name IN ('removeMessages','sendEmptyMessageDelayed','updateVisibility','updateText',
                     'setNetworkSpeedIcon','getTotalRxBytes','getTotalTxBytes','getTxBytes','getRxBytes',
                     'setTextAppearance','updateNetworkSpeed','setText')
ORDER BY file_id, method, callee;

-- Battery overlay: read the host state at startup. The two fire* methods
-- below notify all native listeners, including those unrelated to the overlay.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;'
       AND method_name IN ('start','isKeyguardShowing','updateIsKeyguard','onShadeExpansionFullyChanged'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/phone/NotificationIconAreaController;'
       AND method_name = 'onDarkChanged')
 OR (class_descriptor = 'Lcom/android/systemui/shade/MiuiNotificationPanelViewController;'
       AND method_name = 'updatePanelExpanded')
 OR (class_descriptor = 'Lcom/android/systemui/shade/NotificationPanelViewController;'
       AND method_name = 'isKeyguardShowing')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/policy/MiuiBatteryControllerImpl;'
       AND method_name = 'fireBatteryLevelChanged')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/policy/BatteryControllerImpl;'
       AND method_name = 'firePowerSaveChanged')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor = 'Lcom/android/systemui/statusbar/phone/CentralSurfacesImpl;'
       AND field_name IN ('mContext','mStatusBarWindowController','mNotificationIconAreaController',
                          'mBatteryController','mPanelExpanded','mKeyguardIndicationController'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/window/StatusBarWindowController;'
       AND field_name = 'mStatusBarWindowView')
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/KeyguardIndicationController;' AND field_name = 'mDarkStyle')
 OR (class_descriptor = 'Lcom/android/systemui/shade/NotificationPanelViewController;'
       AND field_name IN ('mPanelExpanded','mCentralSurfaces'))
 OR (class_descriptor = 'Lcom/android/systemui/statusbar/policy/BatteryControllerImpl;'
       AND field_name IN ('mLevel','mCharging','mCharged','mPowerSave'))
ORDER BY file_id, field_descriptor;

-- Compare attach-time style delivery to the live level/power dispatch.
-- For Wi-Fi, follow the caller's StatusBarIconHolder.mWifiState into both
-- initial and subsequent applyWifiState branches. The View stores a copy.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class = 'Lcom/android/systemui/statusbar/views/MiuiBatteryMeterView;'
       AND method_name IN ('onAttachedToWindow','onDetachedFromWindow','onBatteryStyleChanged')
       AND callee_name IN ('addCallback','removeCallback','updateChargeAndText','onBatteryStyleChanged'))
 OR (method_class = 'Lcom/android/systemui/statusbar/policy/MiuiBatteryControllerImpl;'
       AND method_name IN ('addCallback','fireBatteryLevelChanged')
       AND callee_name IN ('onBatteryStyleChanged','onBatteryLevelChanged'))
 OR (method_class = 'Lcom/android/systemui/statusbar/policy/BatteryControllerImpl;'
       AND method_name = 'firePowerSaveChanged' AND callee_name = 'onPowerSaveChanged')
 OR callee = 'Lcom/android/systemui/statusbar/StatusBarWifiView;->applyWifiState(Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$WifiIconState;)V'
 OR (method_class = 'Lcom/android/systemui/statusbar/StatusBarWifiView;' AND method_name = 'applyWifiState'
       AND callee_class = 'Lcom/android/systemui/statusbar/phone/StatusBarSignalPolicy$WifiIconState;'
       AND callee_name IN ('equals','copy'))
ORDER BY file_id, method, callee;

-- Digital signal: trace the receiver looper from Dagger to the telephony callback.
-- Inspect each setMobileIcons caller for copyStates before the controller reverses the list.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/statusbar/connectivity/NetworkControllerImpl;'
       AND method_name IN ('<init>','setCurrentSubscriptionsLocked'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/connectivity/MobileSignalController;'
       AND method_name IN ('<init>','registerListener'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/mobile/MobileStatusTracker;' AND method_name='<init>')
   OR (class_descriptor='Lcom/android/systemui/statusbar/mobile/MobileStatusTracker$MobileTelephonyCallback;'
       AND method_name='onSignalStrengthsChanged')
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;' AND method_name='setMobileIcons')
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class LIKE '%DaggerReference%' AND callee_class='Lcom/android/systemui/statusbar/connectivity/NetworkControllerImpl;'
       AND callee_name='<init>')
   OR (method_class='Lcom/android/systemui/statusbar/mobile/MobileStatusTracker$MobileTelephonyCallback;'
       AND method_name='onSignalStrengthsChanged' AND callee_name='onMobileStatusChanged')
   OR callee='Lcom/android/systemui/statusbar/phone/StatusBarIconControllerImpl;->setMobileIcons(Ljava/lang/String;Ljava/util/List;)V'
ORDER BY method, callee;
