-- Run per SecurityCenter APK, then on its miui-framework.jar. Follow the declared
-- nested Runnable through DEX annotations without assuming an obfuscated class name.
-- InnerClass accessFlags carries the Java static bit (0x8).
WITH candidates AS (
    SELECT c.file_id, c.class_idx, c.descriptor, a.value_i64 AS inner_flags
    FROM classes c
    JOIN class_interfaces i ON i.file_id=c.file_id AND i.class_idx=c.class_idx
    JOIN annotation_elements_resolved a ON a.file_id=c.file_id AND a.owner=c.descriptor
    JOIN annotation_elements_resolved e ON e.file_id=c.file_id AND e.owner=c.descriptor
    JOIN types t ON t.file_id=e.file_id AND t.type_idx=e.value_index
    WHERE i.interface_descriptor='Ljava/lang/Runnable;'
      AND a.annotation='Ldalvik/annotation/InnerClass;' AND a.element_name='accessFlags'
      AND e.annotation='Ldalvik/annotation/EnclosingClass;' AND e.element_name='value'
      AND t.descriptor='Lcom/miui/dock/edit/DockAppEditActivity;'
)
SELECT c.file_id, c.descriptor, c.inner_flags, f.field_descriptor AS member
FROM candidates c JOIN class_fields f ON f.file_id=c.file_id AND f.class_idx=c.class_idx
UNION ALL
SELECT c.file_id, c.descriptor, c.inner_flags, m.method_descriptor AS member
FROM candidates c JOIN class_methods m ON m.file_id=c.file_id AND m.class_idx=c.class_idx
WHERE m.method_name IN ('<init>','run')
ORDER BY descriptor, member;

-- Calls can cross DEX entries within this APK. Keep both the boolean check and
-- the list getter so other callers of the same reflective helper stay visible.
SELECT DISTINCT file_id, method, callee FROM method_calls
WHERE callee IN (SELECT method FROM method_strings WHERE value='getFreeformSuggestionList')
   OR (callee_class='Landroid/util/MiuiMultiWindowUtils;' AND callee_name='getFreeformSuggestionList')
ORDER BY callee, method;

SELECT file_id, method_descriptor FROM class_methods
WHERE class_descriptor='Landroid/util/MiuiMultiWindowUtils;' AND method_name='getFreeformSuggestionList'
ORDER BY method_descriptor;
