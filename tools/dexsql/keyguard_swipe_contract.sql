-- A14 SystemUI. Decode endMotion(FZ)V to check the second argument forces snap-back
-- and all exits pass through the velocity tracker cleanup. The fling listener clears
-- the swipe flag. Check both the normal finishAction and direct cancellation callers.
SELECT file_id, method_descriptor FROM class_methods
WHERE (class_descriptor='Lcom/android/keyguard/KeyguardMoveHelper;'
       AND method_name IN ('setTranslation','finishAction','endMotion','reset'))
   OR (class_descriptor='Lcom/android/keyguard/KeyguardMoveRightController;'
       AND method_name IN ('onTouchDown','onTouchMove','onTouchUp'))
   OR (class_descriptor IN ('Lcom/android/keyguard/KeyguardMoveHelper$1;',
                            'Lcom/android/keyguard/KeyguardMoveHelper$3;')
       AND method_name='onAnimationEnd')
ORDER BY method_descriptor;

SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee='Lcom/android/keyguard/KeyguardMoveHelper;->endMotion(FZ)V'
   OR (method='Lcom/android/keyguard/KeyguardMoveHelper;->endMotion(FZ)V'
       AND callee_name IN ('recycle','addListener','reset','start','computeCurrentVelocity'))
ORDER BY method, callee;

SELECT DISTINCT file_id, method, field, using_type FROM method_field_accesses
WHERE (method_class='Lcom/android/keyguard/KeyguardMoveHelper;'
       AND method_name IN ('endMotion','setTranslation')
       AND field_name IN ('mCurrentScreen','mTranslation','mVelocityTracker','mSwipingInProgress','mFlingEndListener'))
   OR (method_class IN ('Lcom/android/keyguard/KeyguardMoveHelper$1;',
                        'Lcom/android/keyguard/KeyguardMoveHelper$3;')
       AND method_name='onAnimationEnd'
       AND field_name IN ('mSwipeAnimator','mSwipingInProgress','val$snapBack'))
ORDER BY method, field, using_type;
