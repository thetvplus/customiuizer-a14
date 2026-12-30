-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/android_memcg_intervals.skill.yaml
-- Source SHA-256: 9d2e05b87e2c8ac2ec4992a547574388d48d982e35217556025201dc81645e51

WITH spans AS (
  SELECT i.level, i.subtree, i.uid, i.upid, p.name AS process_name, i.track_id,
    MAX(i.ts, COALESCE(${start_ts}, trace_start()), COALESCE(p.start_ts, trace_start())) AS lo,
    MIN(i.ts + i.dur, COALESCE(${end_ts}, trace_end()), COALESCE(p.end_ts, trace_end())) AS hi,
    i.key AS counter_key, i.value
  FROM android_memcg_intervals i LEFT JOIN process p USING (upid)
  WHERE ('${process_name}' = '' OR (i.level = 'process' AND p.name = '${process_name}'))
    AND (i.key IN ('current', 'peak', 'min', 'low', 'high', 'max', 'swap.current', 'swap.peak',
                   'swap.high', 'swap.max', 'zswap.current', 'zswap.max', 'stat.anon', 'stat.file')
         OR i.key GLOB 'events.*' OR i.key GLOB 'swap.events.*')
)
SELECT level, subtree, uid, upid, process_name, track_id,
  lo AS start_ts, hi - lo AS dur_ns, counter_key,
  -- Only the stdlib +infinity sentinel exceeds the uint64 sample domain.
  IIF(value > 18446744073709551615.0, NULL, value) AS value,
  CASE WHEN counter_key GLOB 'events.*' OR counter_key GLOB 'swap.events.*'
       THEN 'count' ELSE 'bytes' END AS unit,
  value > 18446744073709551615.0 AS is_unlimited
FROM spans WHERE hi > lo
ORDER BY lo, track_id
LIMIT MIN(MAX(COALESCE(${max_rows|100}, 100), 1), 500)
