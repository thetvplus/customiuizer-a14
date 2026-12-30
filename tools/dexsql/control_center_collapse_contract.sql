-- Selected A14 SystemUI contract. The async state refresh must finish normally;
-- suppress only its late cosmetic header message when auto-collapse is enabled.
SELECT file_id, method_descriptor FROM class_methods
WHERE class_descriptor='Lcom/android/systemui/qs/tileimpl/QSTileImpl;'
 AND method_name IN ('click','getState','getTileLabel','getTileSpec','handleRefreshState',
                     'handleShowStateMessage','showStateMessage')
ORDER BY method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/systemui/qs/tileimpl/QSTileImpl;'
       AND callee_name IN ('handleShowStateMessage','onShowStateMessage'))
   OR (method_class='Lcom/android/systemui/qs/tileimpl/QSTileImpl$H;' AND method_name='handleMessage'
       AND callee_name IN ('handleClick','getShowAdminSupportDetailsIntent','handleRefreshState'))
ORDER BY method,callee;

-- The BooleanState subclass inherits the policy and transition flags from State.
-- Decode the handler to distinguish a policy redirect from a dispatched toggle.
SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor='Lcom/android/systemui/qs/tileimpl/QSTileImpl;'
       AND field_name IN ('mContext','mHost','mClickEventId','mPendingShowStateMessage','mState'))
   OR (class_descriptor IN ('Lcom/android/systemui/plugins/qs/QSTile$State;',
                            'Lcom/android/systemui/plugins/qs/QSTile$BooleanState;')
       AND field_name IN ('value','state','isTransient','disabledByPolicy'))
ORDER BY field_descriptor;

SELECT DISTINCT file_id, method, field, using_type FROM method_field_accesses
WHERE (method_class='Lcom/android/systemui/qs/tileimpl/QSTileImpl;'
       AND method_name IN ('click','handleRefreshState')
       AND field_name IN ('mClickEventId','mPendingShowStateMessage'))
   OR (method_class='Lcom/android/systemui/qs/tileimpl/QSTileImpl$H;'
       AND method_name='handleMessage' AND field_name='disabledByPolicy')
ORDER BY file_id, method, field, using_type;
