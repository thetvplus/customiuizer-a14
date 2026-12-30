-- Run against services.jar, framework.jar and MiuiSystemUI.apk of the same HyperOS 1 build.
-- Check the declared return type and static flag as well as all parameter types.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/server/display/DisplayPowerController;'
       AND method_name IN ('initialize','setScreenState','readyToUpdateDisplayState','animateScreenStateChange','updatePowerStateInternal'))
   OR (class_descriptor='Lcom/android/server/wm/DisplayRotation;'
       AND method_name IN ('<init>','rotationForOrientation','isValidRotationChoice','getAllowAllRotations','resetAllowAllRotations'))
   OR (class_descriptor='Lcom/android/internal/view/RotationPolicy;'
       AND method_name IN ('areAllRotationsAllowed','getRotationLockOrientation','setRotationLock'))
   OR (class_descriptor='Lcom/android/server/display/AutomaticBrightnessController;'
       AND method_name IN ('getAutomaticScreenBrightness','nextAmbientLightBrighteningTransition','nextAmbientLightDarkeningTransition'))
   OR (class_descriptor='Lcom/android/server/display/ScreenOffBrightnessSensorController;' AND method_name='getAutomaticScreenBrightness')
   OR (class_descriptor='Lcom/android/server/power/PowerManagerService;' AND method_name IN ('getScreenDimDurationLocked','wakePowerGroupLocked'))
   OR (class_descriptor='Lcom/miui/charge/MiuiChargeController;' AND method_name IN ('shouldShowChargeAnim','showChargeAnimation','dismissChargeAnimation'))
   OR (class_descriptor='Lcom/miui/charge/container/MiuiChargeAnimationView;' AND method_name='getAnimationDuration')
   OR (class_descriptor='Lcom/android/server/BatteryService;' AND method_name IN ('processValuesLocked','sendBatteryChangedIntentLocked'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/NetworkSpeedController;' AND method_name='<init>')
   OR (class_descriptor='Lcom/android/systemui/statusbar/views/NetworkSpeedView;' AND method_name IN ('setVisibilityByController','setNetworkSpeed'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/StatusBarIconList;' AND method_name='<init>')
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/MiuiKeyguardStatusBarView;' AND method_name='miuiOnAttachedToWindow')
ORDER BY file_id, method_descriptor;

SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/android/server/display/DisplayPowerController;'
       AND field_name IN ('mColorFadeOffAnimator','MSG_RESET_SHORT_MODEL','mPowerState','mHandler','mUseAutoBrightness'))
   OR (class_descriptor='Lcom/android/server/wm/DisplayRotation;' AND field_name='mAllowAllRotations')
   OR (class_descriptor='Lcom/android/server/display/DisplayPowerState;' AND field_name='mScreenState')
   OR (class_descriptor='Lcom/android/server/display/AutomaticBrightnessController;'
       AND field_name IN ('mDisplayPolicy','mScreenBrightnessRangeMinimum','mScreenBrightnessRangeMaximum',
                          'mBrighteningLightDebounceConfig','mDarkeningLightDebounceConfig'))
   OR (class_descriptor='Lcom/android/server/power/PowerManagerService;'
       AND field_name IN ('mMaximumScreenDimDurationConfig','mMaximumScreenDimRatioConfig'))
   OR (class_descriptor='Lcom/android/server/BatteryService;' AND field_name IN ('mLastBatteryVoltage','mLastBatteryTemperature'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/policy/NetworkSpeedController;' AND field_name IN ('mContext','mBgHandler'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/MiuiIconManagerUtils;' AND field_name='RIGHT_BLOCK_LIST')
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/StatusBarIconController$IconManager;' AND field_name IN ('mBlockList','mController'))
   OR (class_descriptor='Lcom/android/systemui/statusbar/phone/MiuiKeyguardStatusBarView;' AND field_name='mTintedIconManager')
ORDER BY file_id, field_descriptor;

-- Decode the update method for ordering. HBM, thermal, dimming and low-power constraints must stay downstream.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/server/display/DisplayManagerService;' AND method_name='addDisplayPowerControllerLocked'
       AND callee_name='<init>')
   OR (method_class='Lcom/android/server/display/DisplayPowerController;'
       AND method_name IN ('updatePowerStateInternal','animateScreenStateChange','setScreenState')
       AND callee_name IN ('initialize','getAutomaticScreenBrightness','clampScreenBrightness','getBrightnessCap',
                           'readyToUpdateDisplayState','setScreenState','start','end'))
   OR (method_class='Lcom/android/server/display/DisplayPowerController$DisplayControllerHandler;'
       AND method_name='handleMessage' AND callee_name='resetShortTermModel')
   OR (callee_class='Lcom/android/server/display/AutomaticBrightnessController;'
       AND callee_name IN ('getAutomaticScreenBrightness','nextAmbientLightBrighteningTransition','nextAmbientLightDarkeningTransition'))
   OR (method_class='Lcom/android/server/power/PowerManagerService;'
       AND method_name IN ('updateIsPoweredLocked','updateUserActivitySummaryLocked')
       AND callee_name IN ('getScreenDimDurationLocked','wakePowerGroupLocked'))
   OR (method_class='Landroid/os/PowerManager;' AND method_name='wakeUp' AND callee_name='wakeUp')
   OR (method_class='Lcom/android/systemui/statusbar/phone/MiuiKeyguardStatusBarView;' AND method_name='miuiOnAttachedToWindow'
       AND callee_name IN ('clear','addAll','refreshIconGroup','addIconGroup'))
   OR (method_class='Landroid/animation/ValueAnimator;' AND method_name IN ('start','startAnimation')
       AND callee_name IN ('startAnimation','notifyStartListeners','setCurrentPlayTime'))
   OR (callee_class='Lcom/miui/charge/MiuiChargeController;'
       AND callee_name IN ('shouldShowChargeAnim','showChargeAnimation','dismissChargeAnimation'))
   OR (callee_class='Lcom/miui/charge/container/MiuiChargeAnimationView;' AND callee_name='getAnimationDuration')
ORDER BY file_id, method, callee;

-- Decode the numeric wake reason alongside the detail string. Do not suppress unrelated wake reasons.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE (method_class='Lcom/android/server/power/PowerManagerService;' AND value LIKE 'android.server.power:PLUGGED%')
   OR (method_class='Lcom/miui/charge/MiuiChargeController;' AND value LIKE 'com.android.systemui:%CHARGE')
   -- Decode processValuesLocked to confirm changes in either field trigger this broadcast.
   OR (method_class='Lcom/android/server/BatteryService;' AND method_name='sendBatteryChangedIntentLocked'
       AND value IN ('android.intent.action.BATTERY_CHANGED','temperature','voltage'))
ORDER BY file_id, method, value;

-- DisplayWindowSettings resets the cached choice when applying display settings.
-- Check both the policy for a proposed rotation and the framework rotation lock.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (callee_class='Lcom/android/server/wm/DisplayRotation;'
       AND callee_name IN ('getAllowAllRotations','resetAllowAllRotations'))
   OR (callee_class='Lcom/android/internal/view/RotationPolicy;' AND callee_name='areAllRotationsAllowed')
   OR (callee_class='Lcom/android/server/wm/DisplayWindowSettings;' AND callee_name='applyRotationSettingsToDisplayLocked')
ORDER BY file_id, method, callee;

SELECT DISTINCT file_id, method, using_type FROM method_field_accesses
WHERE field='Lcom/android/server/wm/DisplayRotation;->mAllowAllRotations:I'
ORDER BY file_id, method, using_type;

-- Check 0x01110015 against framework-res.apk with
-- archive --operation query_resources --name bool/config_allowAllRotations.
SELECT DISTINCT file_id, method, long_value FROM method_using_numbers
WHERE long_value=17891349
ORDER BY file_id, method;
