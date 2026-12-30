-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/android_gpu_work_period_track.skill.yaml
-- Source SHA-256: 5410fa03ce86abc172d1a67691167803205b8411c18d1ec38f5abe6307564013

SELECT
  s.ts,
  s.dur,
  CASE WHEN s.thread_dur BETWEEN 0 AND s.dur THEN s.thread_dur END AS active_ns,
  ROUND(s.dur / 1e6, 2) AS dur_ms,
  t.uid,
  t.gpu_id
FROM android_gpu_work_period_track t
JOIN slice s ON s.track_id = t.id
WHERE s.dur > 0
  AND (${start_ts} IS NULL OR s.ts >= ${start_ts})
  AND (${end_ts} IS NULL OR s.ts < ${end_ts})
  AND (
    '${package}' = ''
    OR EXISTS (
      SELECT 1
      FROM package_list p
      WHERE p.uid = t.uid
        AND ('${package}' = '' OR p.package_name = '${package}' OR p.package_name GLOB '${package}:*')
    )
  )
ORDER BY s.ts, s.id
LIMIT 100
