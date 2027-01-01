-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/composite/gpu_compute_kernel_analysis.skill.yaml
-- Source SHA-256: 02d19b1e7d41dcd0300045982e570237946ab7e6c047676db95c9adda259d64e

WITH launches AS (
  SELECT ROW_NUMBER() OVER (ORDER BY s.ts, s.id) AS launch_id,
    s.id AS slice_id, s.upid, CAST(s.logical_queue_id AS TEXT) AS logical_queue_id,
    s.graph_node_id
  FROM gpu_slice s JOIN gpu_track t ON s.track_id = t.id
  WHERE s.render_stage_category = 2 AND s.dur > 0
    AND (${start_ts} IS NULL OR s.ts >= ${start_ts})
    AND (${end_ts} IS NULL OR s.ts < ${end_ts})
    AND (${ugpu} IS NULL OR IFNULL(EXTRACT_ARG(t.dimension_arg_set_id, 'ugpu'), 0) = ${ugpu})
), edges AS (
  SELECT dest_node_id, COUNT(*) AS n FROM gpu_graph_edge GROUP BY dest_node_id
)
SELECT l.launch_id, l.slice_id, l.upid, l.logical_queue_id,
  g.id AS graph_id, g.name AS graph_name, n.id AS node_id, n.name AS node_name,
  IIF(n.id IS NULL, NULL, COALESCE(e.n, 0)) AS incoming_edges
FROM launches l
LEFT JOIN gpu_graph_node n ON n.id = l.graph_node_id
LEFT JOIN gpu_graph g ON g.id = n.graph_id
LEFT JOIN edges e ON e.dest_node_id = n.id
WHERE l.logical_queue_id IS NOT NULL OR l.graph_node_id IS NOT NULL
ORDER BY l.launch_id
LIMIT MIN(MAX(COALESCE(${max_rows|50}, 50), 1), 200)
