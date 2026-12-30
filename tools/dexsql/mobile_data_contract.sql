-- SystemUI, framework.jar and telephony-common.jar. Compare the unbound phone's
-- default with the data tile's choice, including its fallback and SIM readiness.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/qs/tiles/MiuiCellularTile;'
       AND method_name IN ('handleClick','handleUpdateState'))
   OR (class_descriptor='Lcom/android/settingslib/net/DataUsageController;'
       AND method_name IN ('getTelephonyManager','isMobileDataSupported','setMobileDataEnabled'))
   OR (class_descriptor='Landroid/telephony/SubscriptionManager;'
       AND method_name IN ('getDefaultDataSubscriptionId','getDefaultSubscriptionId','isUsableSubscriptionId',
                           'isUsableSubIdValue','getActiveSubscriptionIdList','getSlotIndex'))
   OR (class_descriptor='Landroid/telephony/TelephonyManager;'
       AND method_name IN ('createForSubscriptionId','getSubId','isDataEnabled','isDataEnabledForReason',
                           'setDataEnabledForReason','isDataCapable','getSimState'))
   OR (class_descriptor='Lcom/android/internal/telephony/subscription/SubscriptionManagerService;'
       AND method_name IN ('updateDefaultSubId','getDefaultDataSubId','getPhoneId','getSlotIndex'))
ORDER BY method_descriptor;

-- TeleService.apk or MtkTeleService.apk and telephony-common.jar. Decode reason USER (0)
-- through the vendor policy gate and message queue. A void return does not imply a write.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/phone/PhoneInterfaceManager;'
       AND method_name IN ('getPhone','isDataEnabledForReason','setDataEnabledForReason'))
   OR (class_descriptor='Lcom/android/phone/MiuiPhoneApp;'
       AND method_name IN ('setDataEnabledForReason','setAllPhonesDataEnabled'))
   OR (class_descriptor='Lcom/android/internal/telephony/data/DataSettingsManager;'
       AND method_name IN ('handleMessage','isDataEnabledForReason','isUserDataEnabled','setUserDataEnabled'))
ORDER BY method_descriptor;

-- Compare subscription ID with logical slot for the mobile_data suffix. Inspect
-- miui-framework.jar and miui-telephony-common.jar for the MIUI and global branches.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/internal/telephony/GlobalSettingsHelper;' AND method_name='getSettingName')
   OR (class_descriptor IN ('Landroid/telephony/TelephonyBaseUtilsImpl;',
                            'Lcom/android/internal/telephony/TelephonyCommonUtilsImpl;')
       AND method_name IN ('isMiuiRom','setMobileData'))
ORDER BY method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/qs/tiles/MiuiCellularTile;'
       AND method_name IN ('handleClick','handleUpdateState')
       AND callee_name IN ('getTelephonyManager','isMobileDataSupported','isDataEnabled','setMobileDataEnabled'))
   OR (method_class='Landroid/telephony/TelephonyManager;'
       AND method_name IN ('getSubId','setDataEnabledForReason','isDataEnabledForReason')
       AND callee_name IN ('getDefaultSubscriptionId','getSubId','setDataEnabledForReason','isDataEnabledForReason'))
   OR (method_class='Lcom/android/phone/MiuiPhoneApp;' AND method_name='setAllPhonesDataEnabled'
       AND callee_name IN ('getPhoneCount','getDataSettingsManager','obtainMessage','sendToTarget'))
   OR (method_class='Lcom/android/internal/telephony/data/DataSettingsManager;'
       AND method_name IN ('isUserDataEnabled','setUserDataEnabled')
       AND callee_name IN ('getPhoneId','isMiuiRom','getBoolean','setInt','setMobileData'))
   OR (method_class='Lcom/android/internal/telephony/TelephonyCommonUtilsImpl;'
       AND method_name='setMobileData' AND callee_name='setInt')
ORDER BY method, callee;
