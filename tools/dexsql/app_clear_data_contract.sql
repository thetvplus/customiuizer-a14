-- Run on the HyperOS 1 Security Center APK. Check its manifest for the two main-process activities.
-- Decode both direct clicks and dialog listeners. The same field selects the label and the action.
SELECT DISTINCT file_id, method, using_type FROM method_field_accesses
WHERE field_class='Landroid/content/pm/ApplicationInfo;' AND field_name='manageSpaceActivityName'
ORDER BY file_id, method;

-- The page fields and the policy helper are minified differently across builds.
SELECT file_id, field_descriptor, access_flags FROM class_fields
WHERE (class_descriptor IN ('Lcom/miui/appmanager/ApplicationsDetailsActivity;',
                            'Lcom/miui/appmanager/fragment/AMStorageDetailsFragment;')
       AND (field_descriptor LIKE '%:Landroid/content/pm/ApplicationInfo;'
         OR field_descriptor LIKE '%:Landroid/app/admin/DevicePolicyManager;'
         OR field_descriptor LIKE '%:Lcom/miui/appmanager/ApplicationsDetailsActivity$%;'))
   OR (class_descriptor LIKE 'Lcom/miui/appmanager/ApplicationsDetailsActivity$%'
       AND field_descriptor LIKE '%:Ljava/lang/ref/WeakReference;')
ORDER BY file_id, field_descriptor;

SELECT file_id, descriptor, superclass_descriptor FROM classes
WHERE descriptor LIKE 'Lcom/miui/appmanager/ApplicationsDetailsActivity$%'
  AND superclass_descriptor='Landroid/os/Handler;';

-- Verify message 1 reloads ApplicationInfo before the separate storage update reads it.
-- Compare the fragment's pause flag with the refresh condition on resume.
-- For a null manage-space activity, verify the native system flag and admin checks.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor IN ('Lcom/miui/appmanager/ApplicationsDetailsActivity;',
                            'Lcom/miui/appmanager/fragment/AMStorageDetailsFragment;')
       AND method_name IN ('onCreateOptionsMenu','onResume','onPause'))
   OR (class_descriptor LIKE 'Lcom/miui/appmanager/ApplicationsDetailsActivity$%' AND method_name='handleMessage')
   OR (class_descriptor='Lcom/miui/appmanager/AppManageUtils;'
       AND (method_descriptor LIKE '%(Landroid/content/pm/ApplicationInfo;Landroid/app/admin/DevicePolicyManager;Ljava/lang/String;)Z'
         OR method_descriptor LIKE '%(Landroid/view/MenuItem;JJJZLjava/lang/String;)V'
         OR method_descriptor LIKE '%(Landroid/content/Context;ILandroid/content/DialogInterface$OnClickListener;)V'
         OR method_descriptor LIKE '%(Landroid/content/Context;Ljava/lang/String;JJZLandroid/content/DialogInterface$OnClickListener;)V'))
ORDER BY file_id, method_descriptor;

SELECT DISTINCT file_id, method, value FROM method_strings
WHERE method_class='Lcom/miui/appmanager/AppManageUtils;'
  AND value IN ('packageHasActiveAdmins','clearApplicationUserData','getApplicationInfoAsUser')
ORDER BY file_id, method, value;
