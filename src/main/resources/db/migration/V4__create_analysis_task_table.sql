CREATE TABLE analysis_task (

    -- 基础信息
    id BIGINT PRIMARY KEY AUTO_INCREMENT
        COMMENT '分析任务ID',

    media_id BIGINT NOT NULL
        COMMENT '媒体ID',

    user_id BIGINT NOT NULL
        COMMENT '用户ID',

    -- 任务状态
    status TINYINT NOT NULL DEFAULT 0
        COMMENT '任务状态：0排队中，1执行中，2成功，3失败',

    stage TINYINT NOT NULL DEFAULT 0
        COMMENT '执行阶段：0等待，1音频提取，2语音转录，3内容分析，4完成',

    -- 重试与执行控制
    retry_count INT NOT NULL DEFAULT 0
        COMMENT '已重试次数',

    execution_version INT NOT NULL DEFAULT 0
        COMMENT '任务执行版本',

    -- 中间结果与最终结果
    transcript TEXT
        COMMENT 'ASR语音转录结果',

    result_json JSON
        COMMENT 'LLM结构化分析结果',

    -- 模型信息
    asr_model VARCHAR(128) NOT NULL
        COMMENT '使用的ASR模型',

    llm_model VARCHAR(128) NOT NULL
        COMMENT '使用的LLM模型',

    -- 异常信息
    error_code INT
        COMMENT '失败错误码',

    error_message VARCHAR(512)
        COMMENT '失败原因',

    -- 执行时间
    start_time DATETIME
        COMMENT '本次执行开始时间',

    finish_time DATETIME
        COMMENT '本次执行结束时间',

    create_time DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        COMMENT '创建时间',

    update_time DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间',

    -- 自动生成的活动任务约束字段
    active_media_id BIGINT
        GENERATED ALWAYS AS (
            CASE
                WHEN status IN (0, 1) THEN media_id
                ELSE NULL
            END
        ) STORED
        COMMENT '活动任务对应的媒体ID',

    -- 唯一索引
    UNIQUE KEY uk_active_media (active_media_id),

    -- 普通索引
    KEY idx_media_create_time (
        media_id, create_time, id
    ),

    KEY idx_user_create_time (
        user_id, create_time, id
    ),

    KEY idx_status_create_time (
        status, create_time, id
    ),

    KEY idx_status_start_time (
        status, start_time
    ),

    -- 状态合法性约束
    CONSTRAINT chk_task_status
        CHECK (status IN (0, 1, 2, 3)),

    CONSTRAINT chk_task_stage
        CHECK (stage IN (0, 1, 2, 3, 4))

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '分析任务表';