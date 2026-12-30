-- HyperOS 1. Verify the two delegates, the resolved MIME type and the queried user in the final overload.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/server/pm/ComputerEngine;' AND method_name IN ('queryIntentActivitiesInternal','isPackageAvailable'))
   OR (class_descriptor='Lcom/miui/server/xspace/XSpaceManagerServiceImpl;' AND method_name IN ('checkXSpaceControl','getResolverActivity'))
   OR (class_descriptor='Lcom/miui/xspace/ui/activity/XSpaceResolveActivity;' AND method_name='onCreate')
   OR (class_descriptor='Lmiui/securityspace/XSpaceResolverActivityHelper$ResolverActivityRunner;' AND method_name='run')
ORDER BY file_id, method_descriptor;

-- Check the manifest process and the dialog superclass. Its field name and the runner class are obfuscated.
SELECT file_id, field_descriptor FROM class_fields
WHERE class_descriptor='Lcom/miui/xspace/ui/activity/XSpaceResolveActivity;'
   OR (class_descriptor='Lmiui/securityspace/XSpaceResolverActivityHelper$ResolverActivityRunner;'
       AND field_name IN ('mOriginalIntent','mAimPackageName','mRootView'))
ORDER BY file_id, field_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE (method_class='Lcom/android/server/pm/ComputerEngine;' AND method_name='queryIntentActivitiesInternal'
       AND callee_name IN ('queryIntentActivitiesInternal','queryIntentActivitiesInternalBody'))
   OR (method_class='Lcom/miui/server/xspace/XSpaceManagerServiceImpl;' AND callee_name IN ('getResolverActivity','setClassName'))
   OR (method_class='Lcom/miui/xspace/ui/activity/XSpaceResolveActivity;' AND method_name='onCreate'
       AND callee_name IN ('run','show'))
   OR (callee_class='Lmiui/securityspace/XSpaceResolverActivityHelper$ResolverActivityRunner;' AND callee_name='run')
ORDER BY file_id, method, callee;

-- Decode each runner and its click listener against the APK's app1 and app2 IDs. Never reuse numerical IDs.
SELECT DISTINCT file_id, method, value FROM method_strings
WHERE value IN ('miui.intent.action.ACTION_XSPACE_RESOLVER_ACTIVITY_FROM_CORE',
                'miui.intent.action.ACTION_XSPACE_RESOLVER_ACTIVITY',
                'android.intent.extra.xspace_resolver_activity_original_intent',
                'android.intent.extra.xspace_resolver_activity_aim_package',
                'com.miui.xspace.ui.activity.XSpaceResolveActivity')
ORDER BY file_id, method, value;

-- The framework and SecurityCore use separate runners. Bind the item loader
-- and click handler to the runner that reads the original Intent. Match each
-- branch to its own app1/app2 resource IDs.
WITH runners AS (
    SELECT DISTINCT method_class AS owner FROM method_strings
    WHERE value='android.intent.extra.xspace_resolver_activity_original_intent' AND method_name='run'
)
SELECT DISTINCT m.file_id, m.method_descriptor FROM class_methods m, runners r
WHERE (m.class_descriptor=r.owner AND (m.method_name='run'
       OR m.method_descriptor LIKE '%(ILandroid/graphics/drawable/Drawable;Ljava/lang/CharSequence;)V'))
   OR (m.method_descriptor LIKE '%->onClick(Landroid/view/View;)V'
       AND instr(m.class_descriptor,substr(r.owner,1,length(r.owner)-1)||'$')=1)
ORDER BY m.file_id, m.method_descriptor;

-- In framework.jar, verify the selector's profile lookup and the missing-package
-- branch separately from errors accessing another user. Follow the flags overload.
SELECT file_id, method_descriptor, access_flags FROM class_methods
WHERE (class_descriptor='Landroid/content/pm/PackageManager;' AND method_name='getPackageInfoAsUser')
   OR (class_descriptor='Landroid/app/ApplicationPackageManager;'
       AND method_name IN ('getPackageInfoAsUser','queryIntentActivities','queryIntentActivitiesAsUser'))
ORDER BY file_id, method_descriptor;

-- Compare document and playlist cases with the archive extensions in
-- framework.jar res/{android,debian,vendor}.mime.types. The selector has
-- independent document, archive and other categories.
SELECT DISTINCT file_id, method_name, value FROM method_strings
WHERE method_class='Landroid/media/MediaFile;'
  AND method_name IN ('isDocumentMimeType','isPlayListMimeType')
ORDER BY file_id, method_name, value;
