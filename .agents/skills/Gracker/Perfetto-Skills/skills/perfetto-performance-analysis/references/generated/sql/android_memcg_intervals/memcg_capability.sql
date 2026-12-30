-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/android_memcg_intervals.skill.yaml
-- Source SHA-256: 9d2e05b87e2c8ac2ec4992a547574388d48d982e35217556025201dc81645e51

SELECT CASE
  WHEN (SELECT COUNT(*) FROM pragma_table_info('android_memcg_intervals')
        WHERE name IN ('ts', 'dur', 'track_id', 'level', 'subtree', 'uid', 'upid', 'key', 'value')) < 9
    THEN 'runtime_lacks_memcg'
  WHEN NOT EXISTS (SELECT 1 FROM counter_track WHERE type IN ('memcg_process', 'memcg_uid', 'memcg_top'))
    THEN 'no_memcg_tracks'
  ELSE 'available'
END AS status
