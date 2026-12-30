-- GENERATED FILE - DO NOT EDIT.
-- Source: backend/skills/composite/gpu_compute_kernel_analysis.skill.yaml
-- Source SHA-256: 02d19b1e7d41dcd0300045982e570237946ab7e6c047676db95c9adda259d64e

SELECT CASE
  WHEN (SELECT COUNT(*) FROM pragma_table_info('gpu_slice')
        WHERE name IN ('logical_queue_id', 'graph_node_id', 'upid')) < 3
    OR (SELECT COUNT(*) FROM sqlite_master
        WHERE name IN ('gpu_graph', 'gpu_graph_node', 'gpu_graph_edge')) < 3
    THEN 'runtime_lacks_gpu_execution_metadata'
  ELSE 'runtime_supported'
END AS status
