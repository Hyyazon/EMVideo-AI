-- 扩展主任务进度编码，增加 OCR 识别阶段
ALTER TABLE analysis_task
    DROP CHECK chk_task_stage,
    ADD CONSTRAINT chk_task_stage_v2
        CHECK (stage IN (0, 1, 2, 3, 4, 5)),
    MODIFY COLUMN stage TINYINT NOT NULL DEFAULT 0
        COMMENT '执行阶段：0等待，1音频提取，2语音转录，3内容分析，4完成，5画面文字识别';