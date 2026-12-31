-- 1. 扩展阶段编码约束
ALTER TABLE analysis_task_stage
    DROP CHECK chk_stage_code;

ALTER TABLE analysis_task_stage
    ADD CONSTRAINT chk_stage_code
        CHECK (stage_code IN (1, 2, 3, 4));

-- 2. 更新字段注释
ALTER TABLE analysis_task_stage
    MODIFY COLUMN stage_code TINYINT UNSIGNED NOT NULL
        COMMENT '阶段：1音频提取，2语音转录，3内容分析，4画面文字识别';

-- 3. 为尚未成功的历史任务补充 OCR 阶段
INSERT INTO analysis_task_stage (
    task_id,
    stage_code,
    status,
    attempt_count,
    execution_version
)
SELECT
    t.id,
    4,
    0,
    0,
    0
FROM analysis_task t
         LEFT JOIN analysis_task_stage s
                   ON s.task_id = t.id
                       AND s.stage_code = 4
WHERE t.status IN (0, 1, 3)
  AND s.id IS NULL;