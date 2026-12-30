-- Mirror ScreenshotConfigHook's substring search and parameter guard.
-- Inspect all returned definitions: production requires exactly one candidate.
-- Count direct compress calls separately. A missing call must not hide a matching saver.
SELECT DISTINCT m.file_id, m.method_idx, m.descriptor,
       (SELECT COUNT(*) FROM method_calls c
         WHERE c.file_id=m.file_id AND c.method_idx=m.method_idx
           AND c.callee='Landroid/graphics/Bitmap;->compress(Landroid/graphics/Bitmap$CompressFormat;ILjava/io/OutputStream;)Z'
       ) AS compress_calls
FROM method_strings s
JOIN methods m ON m.file_id = s.file_id AND m.method_idx = s.method_idx
JOIN proto_params p ON p.file_id = m.file_id AND p.proto_idx = m.proto_idx
WHERE instr(s.value, 'saveBitmapToUri: external storage') > 0
  AND m.param_count >= 7
  AND EXISTS (SELECT 1 FROM proto_params b
              WHERE b.file_id = m.file_id AND b.proto_idx = m.proto_idx
                AND b.ordinal = 1 AND b.descriptor = 'Landroid/graphics/Bitmap;')
  AND p.ordinal = 4
  AND p.descriptor = 'Landroid/graphics/Bitmap$CompressFormat;'
  AND m.class_descriptor NOT LIKE 'Landroid%'
  AND m.class_descriptor NOT LIKE 'Lcom/xiaomi%'
  AND m.class_descriptor NOT LIKE 'Lcom/google/json%'
  AND m.class_descriptor NOT LIKE 'Lkotlin%'
  AND m.class_descriptor NOT LIKE 'Lmiuix%'
ORDER BY m.file_id, m.method_idx, m.descriptor;
