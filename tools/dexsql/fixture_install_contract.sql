-- SecurityCenter. Decode the matched method to check the exception range around
-- ContentResolver.call. Compare the GuardProvider manifest and per-user state separately.
SELECT DISTINCT s.file_id, s.method, c.callee
FROM method_strings s
JOIN method_calls c ON c.file_id = s.file_id AND c.method_idx = s.method_idx
WHERE s.method_class = 'Lcom/miui/permcenter/install/AdbInstallActivity;'
  AND s.value = 'content://guard'
  AND c.callee = 'Landroid/content/ContentResolver;->call(Landroid/net/Uri;Ljava/lang/String;Ljava/lang/String;Landroid/os/Bundle;)Landroid/os/Bundle;'
ORDER BY s.file_id, s.method, c.callee;
