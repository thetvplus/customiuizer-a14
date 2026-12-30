-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/atomic/compose_recomposition_hotspot.skill.yaml
-- Source SHA-256: f55a189a0b8a5c2ad0e8069fdf5c640ba5668f6833b4e41c64063669e1cb5108

WITH selected AS MATERIALIZED (
  SELECT id, track_id, upid, utid, process_name, name AS slice_name,
    CASE WHEN name GLOB '*(*.kt:*)' THEN 'source_marker' ELSE 'phase' END AS kind,
    MAX(ts, COALESCE(${start_ts}, trace_start())) AS lo,
    MIN(ts + dur, COALESCE(${end_ts}, trace_end())) AS hi
  FROM thread_slice
  WHERE is_main_thread = 1 AND dur > 0
    AND ('${package}' = '' OR process_name = '${package}' OR process_name GLOB '${package}:*')
    AND (name IN ('Recomposer:recompose', 'Compose:recompose', 'Compose:applyChanges',
                  'Compose:onRemembered', 'Compose:onForgotten', 'AndroidOwner:onMeasure',
                  'AndroidOwner:onLayout', 'AndroidOwner:measureAndLayout', 'AndroidOwner:draw')
         OR name GLOB 'compose:lazy:prefetch:*' OR name GLOB '*(*.kt:*)')
), costs AS (
  SELECT s.upid, s.utid, s.process_name, s.kind, s.slice_name, s.hi - s.lo AS inclusive_ns,
    s.hi - s.lo - COALESCE(SUM(MIN(s.hi, c.ts + c.dur) - MAX(s.lo, c.ts)), 0) AS self_ns
  FROM selected s LEFT JOIN slice c ON c.parent_id = s.id AND c.track_id = s.track_id
    AND c.dur > 0 AND c.ts < s.hi AND c.ts + c.dur > s.lo
  WHERE s.hi > s.lo
  GROUP BY s.id
)
SELECT process_name, upid, utid, kind, slice_name, COUNT(*) AS calls,
  SUM(inclusive_ns) AS inclusive_ns, SUM(self_ns) AS self_ns
FROM costs
GROUP BY upid, utid, kind, slice_name
ORDER BY self_ns DESC, upid, utid, slice_name
LIMIT 100
