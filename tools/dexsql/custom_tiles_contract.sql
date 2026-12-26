-- HyperOS 1: match the proxy factory and NFC overrides by full descriptor.
SELECT method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/SystemUIApplication;' AND method_name='onCreate')
   OR (class_descriptor='Lcom/android/systemui/qs/tileimpl/MiuiQSFactory;' AND method_name='createTile')
   OR (class_descriptor='Lcom/android/systemui/qs/tiles/MiuiNfcTile;' AND method_name IN
       ('isAvailable','getTileLabel','handleSetListening','handleShowStateMessage',
        'getLongClickIntent','handleClick','handleUpdateState'))
   OR (class_descriptor='Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND method_name IN
       ('handleInitialize','handleStale','refreshState','destroy'))
   OR (class_descriptor='Lcom/android/systemui/qs/tileimpl/QSTileImpl$ResourceIcon;' AND method_name='get')
ORDER BY method_descriptor;

SELECT field_descriptor FROM class_fields
WHERE (class_descriptor='Lcom/android/systemui/qs/tileimpl/MiuiQSFactory;' AND field_name='nfcTileProvider')
   OR (class_descriptor='Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND field_name IN ('mContext','mState'))
   OR (class_descriptor='Lcom/android/systemui/plugins/qs/QSTile$State;' AND field_name IN
       ('state','label','contentDescription','expandedAccessibilityClassName','icon'))
   OR (class_descriptor='Lcom/android/systemui/plugins/qs/QSTile$BooleanState;' AND field_name='value')
ORDER BY field_descriptor;

-- The factory overload delegates. Secondary clicks route to handleClick.
-- Verify the host releases listening when a listening tile is destroyed.
SELECT DISTINCT method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/qs/tileimpl/MiuiQSFactory;' AND callee_name='createTile')
   OR (method_class='Lcom/android/systemui/qs/tiles/MiuiNfcTile;' AND method_name IN ('handleSecondaryClick','newTileState'))
   OR (method_class='Lcom/android/systemui/qs/tileimpl/QSTileImpl;' AND method_name='handleDestroy'
       AND callee_name='handleSetListening')
ORDER BY method, callee;

-- miui-framework.jar and TeleService.apk (MtkTeleService.apk on MTK). Check the long-click activity's manifest separately.
SELECT method_descriptor FROM class_methods
WHERE (class_descriptor='Lmiui/telephony/TelephonyManager;' AND method_name IN
       ('getDefault','isUserFiveGEnabled','setUserFiveGEnabled'))
   OR (class_descriptor='Lcom/android/phone/settings/MiuiFiveGNetworkSetting;' AND method_name='onCreate')
ORDER BY method_descriptor;

SELECT DISTINCT value, method FROM method_strings
WHERE value IN ('fiveg_user_enable','dual_nr_enabled','miui_time_floating_window')
ORDER BY value, method;
