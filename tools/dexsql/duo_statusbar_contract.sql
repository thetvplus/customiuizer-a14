-- A14 SystemUI artifacts. Missing optional audio/Control Center members are
-- independent fallback boundaries; methods with equal arity are not substitutes.
-- The trust list also uses BluetoothControllerImpl. Compare the cached device
-- snapshot with connected profiles before the controller publishes status.
-- For BluetoothDevice use framework.jar or the btservices APEX framework-bluetooth.jar.
-- Decode getAddress and getBondState to distinguish a field read from the bond cache query.
-- For the settings picker, compare both blocking reads with BluetoothUtils.<clinit>.
SELECT file_id, source_path, entry_name FROM dex_files ORDER BY file_id;

SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor IN (
 'Lcom/android/systemui/statusbar/views/MiuiBatteryMeterView;',
 'Lcom/android/systemui/statusbar/policy/BatteryControllerImpl;',
 'Lcom/android/systemui/statusbar/policy/MiuiBatteryControllerImpl;',
 'Lcom/android/systemui/statusbar/policy/MiuiWifiSignalController;',
 'Lcom/android/systemui/statusbar/connectivity/MobileSignalController;',
 'Lcom/android/systemui/statusbar/connectivity/CallbackHandler;',
 'Lcom/android/systemui/statusbar/StatusBarWifiView;',
 'Lcom/android/systemui/statusbar/StatusBarMobileView;',
 'Lcom/android/systemui/statusbar/mobile/MobileStatusTracker$MobileTelephonyCallback;',
 'Lcom/android/systemui/statusbar/policy/BluetoothControllerImpl;')
AND method_name IN ('onAttachedToWindow','onDetachedFromWindow','updateAll','onDarkChanged',
 'fireBatteryLevelChanged','firePowerSaveChanged','notifyListeners','setIsAirplaneMode','setSubs',
 'applyWifiState','applyMobileState','updateState','setVisibleState','onActiveDataSubscriptionIdChanged',
 'onConnectionStatusFetched','onActiveDeviceChanged','onBluetoothStateChanged','setBluetoothBattery'))
OR (class_descriptor='Lcom/android/systemui/statusbar/policy/BluetoothControllerImpl;'
    AND method_name IN ('<init>','getDevices','updateConnected'))
OR (class_descriptor='Lcom/android/settingslib/bluetooth/CachedBluetoothDevice;' AND method_name='isConnected')
OR (class_descriptor='Landroid/bluetooth/BluetoothDevice;' AND method_name IN ('getAddress','getBondState','getName'))
OR (class_descriptor='Landroid/bluetooth/BluetoothAdapter;' AND method_name='getBondedDevices')
OR (class_descriptor='Landroid/bluetooth/BluetoothUtils;' AND method_name IN ('<clinit>','getSyncTimeout'))
ORDER BY method_descriptor;

SELECT file_id, field_descriptor FROM class_fields
WHERE (class_descriptor GLOB 'Lcom/android/systemui/statusbar/*'
AND field_name IN ('mLevel','mCharging','mPowerSave','mCurrentState','mSubscriptionInfo',
 'mWifiSignalController','mMobileSignalControllers','mAirplaneMode','mState','mBatteryPercentView',
 'mIntentReceiver','mHeadsetMap','mEnabled','mConnectionState','mAudioProfileOnly','mIsActive',
 'mBluetoothBattery','mConnectedDevices'))
OR (class_descriptor='Lcom/android/systemui/statusbar/policy/BluetoothControllerImpl;'
    AND field_name IN ('mContext','mLocalBluetoothManager'))
OR (class_descriptor='Lcom/android/settingslib/bluetooth/CachedBluetoothDevice;' AND field_name='mDevice')
OR (class_descriptor='Landroid/bluetooth/BluetoothDevice;' AND field_name='mAddress')
ORDER BY field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/statusbar/policy/BluetoothControllerImpl;'
       AND method_name IN ('getDevices','updateConnected')
       AND callee_name IN ('getCachedDevicesCopy','getDevices','isConnected','onConnectionStatusFetched'))
   OR (method_class='Lcom/android/systemui/statusbar/policy/BluetoothControllerImpl;'
       AND callee_class=method_class AND callee_name='updateConnected')
   OR (method_class='Lcom/android/settingslib/bluetooth/CachedBluetoothDevice;'
       AND method_name='isConnected' AND callee_name='getProfileConnectionState')
   OR (((method_class='Landroid/bluetooth/BluetoothAdapter;' AND method_name='getBondedDevices')
      OR (method_class='Landroid/bluetooth/BluetoothDevice;' AND method_name='getName'))
       AND callee_name IN ('getSyncTimeout','awaitResultNoInterrupt','getRemoteName','getBondedDevices'))
ORDER BY file_id, method, callee;
