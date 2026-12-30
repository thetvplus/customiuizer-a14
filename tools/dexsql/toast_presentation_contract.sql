-- Input: supported SystemUI APKs, framework.jar and miui-framework.jar, with file_id kept per definition.
-- Decode both regions: plain ToastPresenter insertion/hide and the native text_bitmap model path.
SELECT 'method' AS kind, file_id, method_descriptor AS descriptor
FROM class_methods
WHERE (class_descriptor='Landroid/widget/ToastPresenter;'
  AND method_name IN ('addToastView','show','hide','adjustLayoutParams','createLayoutParams','updateLayoutParams'))
   OR (class_descriptor='Lcom/android/systemui/toast/SystemUIToast;'
  AND method_name IN ('<init>','getView','onOrientationChange'))
   OR (class_descriptor='Lcom/android/systemui/toast/ToastUI;'
  AND method_name='onConfigurationChanged')
   OR (class_descriptor='Lcom/android/systemui/toast/MIUIStrongToastControl;'
  AND method_name IN ('<init>','showCustomStrongToast'))
   OR (class_descriptor='Lcom/android/systemui/toast/MIUIStrongToast;'
  AND method_name IN ('showCustomStrongToast','hideStrongToast','setValue'))
UNION ALL
SELECT 'field', file_id, field_descriptor
FROM class_fields
WHERE (class_descriptor='Landroid/widget/ToastPresenter;'
  AND field_name IN ('mView','mParams','mPackageName'))
   OR (class_descriptor='Lcom/android/systemui/toast/MIUIStrongToastControl;'
  AND field_name IN ('mContext','mMiuiStrongToast'))
   OR (class_descriptor='Lcom/android/systemui/toast/MIUIStrongToast;'
  AND field_name IN ('mLeftTextView','mCurrentToastCategory','mStrongToastShow','mCheckStartAnimation','mCheckInOutStrongToasting'))
ORDER BY file_id, kind, descriptor;

-- Follow-theme mode. Decode ToastPresenter.show after addToastView to check
-- whether it calls ToastStub.addBlur. The stub exists even on builds that skip it.
-- Compare onOrientationChange's two dimension IDs with android:toast_y_offset
-- and com.android.systemui:toast_y_offset_new before attributing a Y adjustment.
SELECT 'method' AS kind, file_id, method_descriptor AS descriptor
FROM class_methods
WHERE (class_descriptor='Lcom/android/systemui/toast/ToastFactory;' AND method_name='createToast')
   OR (class_descriptor='Lcom/android/systemui/toast/SystemUIToast;'
       AND method_name IN ('onUIModeChange','isPluginToast','getYOffset'))
   OR (class_descriptor='Lcom/android/systemui/toast/ToastUI;' AND method_name='updateToastViewShadow')
   OR (class_descriptor='Landroid/widget/ToastStubImpl;' AND method_name='addBlur')
   OR (class_descriptor='Landroid/widget/ToastStubImpl$1;' AND method_name='onLayoutChange')
UNION ALL
SELECT 'field', file_id, field_descriptor
FROM class_fields
WHERE class_descriptor='Lcom/android/systemui/toast/SystemUIToast;'
  AND field_name IN ('mSupportMiBlur','mDefaultY')
ORDER BY file_id, kind, descriptor;
