INSERT INTO analysis_task_stage (
    task_id,
    stage_code,
    status,
    attempt_count,
    execution_version
)
SELECT
    t.id,
    c.stage_code,
    0,
    0,
    0
FROM analysis_task t
         CROSS JOIN (
    SELECT 1 AS stage_code
    UNION ALL
    SELECT 2
    UNION ALL
    SELECT 3
) c
         LEFT JOIN analysis_task_stage s
                   ON s.task_id = t.id
                       AND s.stage_code = c.stage_code
WHERE t.status IN (0, 1, 3)
  AND s.id IS NULL;