-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/android_memory_counter_summary.skill.yaml
-- Source SHA-256: ec0acbd2b0bc33782f6f01d1cdec0c78998501f9dabebf56e136ee02290d1fa0

WITH tracks AS MATERIALIZED (
  SELECT t.id, p.upid, p.name AS process_name, t.name AS counter_name,
    CASE
      WHEN t.name = 'Heap size (KB)' THEN 'KB'
      WHEN t.name IN ('Bitmap Count', 'binder_proxies', 'JNI Global Refs',
                      'JNI Weak Global Refs') THEN 'count'
      WHEN t.name IN ('mem.rss', 'mem.rss.anon', 'mem.rss.file', 'mem.rss.shmem',
                      'mem.rss.watermark', 'mem.swap', 'mem.virt', 'mem.locked',
                      'GPU Memory', 'Bitmap Memory') THEN 'bytes'
      ELSE COALESCE(NULLIF(t.unit, ''), 'unknown')
    END AS unit,
    MAX(COALESCE(${start_ts}, trace_start()), COALESCE(p.start_ts, trace_start())) AS lo,
    MIN(COALESCE(${end_ts}, trace_end()), COALESCE(p.end_ts, trace_end()), trace_end()) AS hi
  FROM process_counter_track t JOIN process p USING (upid)
  WHERE p.name = '${process_name}' AND (
    t.name GLOB 'mem.*' OR t.name GLOB '*HWUI*' OR t.name GLOB 'Skia *'
    OR t.name IN ('Heap size (KB)', 'GPU Memory', 'Bitmap Count', 'Bitmap Memory',
                  'binder_proxies', 'JNI Global Refs', 'JNI Weak Global Refs'))
), spans AS (
  SELECT c.track_id, c.value, MAX(c.ts, t.lo) AS begin_ns,
    LEAD(c.ts, 1, t.hi) OVER w AS stop_ns,
    SUM(c.ts >= t.lo) OVER (PARTITION BY c.track_id) AS samples
  FROM counter c JOIN tracks t ON c.track_id = t.id
  WHERE c.ts < t.hi
  WINDOW w AS (PARTITION BY c.track_id ORDER BY c.ts, c.id)
), covered AS (
  SELECT track_id, samples, value, begin_ns, stop_ns, stop_ns - begin_ns AS weight,
    FIRST_VALUE(value) OVER w AS first_val, LAST_VALUE(value) OVER w AS last_val
  FROM spans WHERE stop_ns > begin_ns
  WINDOW w AS (PARTITION BY track_id ORDER BY begin_ns
               ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING)
)
SELECT t.process_name, t.upid, s.track_id, t.counter_name, t.unit, s.samples,
  MIN(begin_ns) AS start_ts, MAX(stop_ns) AS end_ts, SUM(weight) AS covered_ns,
  first_val AS start_value, MIN(value) AS min_value,
  SUM(value * weight) / SUM(weight) AS weighted_avg,
  MAX(value) AS max_value, last_val AS end_value, last_val - first_val AS net_delta
FROM covered s JOIN tracks t ON t.id = s.track_id
GROUP BY s.track_id
ORDER BY t.upid, t.counter_name, s.track_id
LIMIT 200
