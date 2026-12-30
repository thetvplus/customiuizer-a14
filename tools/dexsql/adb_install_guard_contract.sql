-- Run separately on Security Center (domestic and global), framework.jar and miui-services.jar.
-- Decode the base alert lifecycle and the direct guard call sites. Verify the native reply
-- channel exists before parsing and that an untouched result cancels the request on destruction.
SELECT file_id, method_idx, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/miui/common/base/AlertActivity;' AND method_name IN ('onCreate','onDestroy'))
   OR (class_descriptor='Lcom/miui/permcenter/install/AdbInstallActivity;'
       AND method_name IN ('<init>','onCreate','finish','onDestroy','onClick'))
   OR (class_descriptor='Landroid/content/ContentResolver;' AND method_name='call')
   OR (class_descriptor='Lcom/android/server/pm/PmInjector$InstallObserver;' AND method_name='send')
   OR (class_descriptor='Lcom/android/server/pm/PmInjector;' AND method_name IN ('installVerify','statusToString'))
ORDER BY method_descriptor;

SELECT DISTINCT file_id, method_idx, method, value FROM method_strings
WHERE (method_class='Lcom/miui/permcenter/install/AdbInstallActivity;' AND value IN ('content://guard','parseApk'))
   OR (method_class='Landroid/content/ContentResolver;' AND method_name='call' AND value LIKE 'Unknown authority%')
   OR (method_class='Lcom/android/server/pm/PmInjector;' AND method_name='installVerify'
       AND value IN ('com.miui.permcenter.install.AdbInstallActivity','Failure [INSTALL_CANCELED_BY_USER]'))
ORDER BY file_id, method, value;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/miui/common/base/AlertActivity;' AND method_name='onCreate'
       AND (callee_name='onCreate' OR callee_class='Lcom/miui/common/base/AlertActivity;'))
   OR (method_class='Lcom/miui/permcenter/install/AdbInstallActivity;'
       AND (callee_class='Landroid/content/ContentResolver;' AND callee_name='call'
            OR method_name IN ('finish','onDestroy') AND callee_name IN ('finish','removeMessages','send')))
   OR (method_class='Landroid/content/ContentResolver;' AND method_name='call'
       AND callee_name IN ('getAuthority','call','acquireProvider'))
ORDER BY file_id, method, callee;
