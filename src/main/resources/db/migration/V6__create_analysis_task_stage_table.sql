
CREATE TABLE analysis_task_stage (

    -- 主键
    id BIGINT NOT NULL AUTO_INCREMENT
        COMMENT '阶段记录ID',

    -- 所属任务
    task_id BIGINT NOT NULL
        COMMENT '分析任务ID',

    -- 阶段信息
    stage_code TINYINT UNSIGNED NOT NULL
        COMMENT '阶段：1音频提取，2语音转录，3内容分析',

    status TINYINT UNSIGNED NOT NULL DEFAULT 0
        COMMENT '状态：0等待，1执行中，2成功，3失败',

    -- 执行控制
    attempt_count INT NOT NULL DEFAULT 0
        COMMENT '阶段执行次数',

    execution_version INT NOT NULL DEFAULT 0
        COMMENT '执行该阶段时的任务版本',

    attempt_id CHAR(36)
        CHARACTER SET ascii COLLATE ascii_bin
        DEFAULT NULL
        COMMENT '本次阶段执行唯一标识',

    -- 输入指纹
    input_fingerprint CHAR(64)
        CHARACTER SET ascii COLLATE ascii_bin
        DEFAULT NULL
        COMMENT '输入及处理配置SHA256',

    -- 输出文件
    output_object_key VARCHAR(512)
        DEFAULT NULL
        COMMENT 'MinIO对象路径',

    output_sha256 CHAR(64)
        CHARACTER SET ascii COLLATE ascii_bin
        DEFAULT NULL
        COMMENT '输出文件SHA256',

    output_size BIGINT
        DEFAULT NULL
        COMMENT '输出文件大小，单位字节',

    -- 异常信息
    error_code INT
        DEFAULT NULL
        COMMENT '错误码',

    error_message VARCHAR(512)
        DEFAULT NULL
        COMMENT '错误原因',

    -- 执行时间
    start_time DATETIME
        DEFAULT NULL
        COMMENT '阶段开始时间',

    finish_time DATETIME
        DEFAULT NULL
        COMMENT '阶段结束时间',

    create_time DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        COMMENT '创建时间',

    update_time DATETIME NOT NULL
        DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间',

    -- 主键
    PRIMARY KEY (id),

    -- 一个任务的一个阶段只有一条记录
    UNIQUE KEY uk_task_stage (
        task_id,
        stage_code
    ),

    -- 一次执行只能对应一个阶段记录
    UNIQUE KEY uk_stage_attempt_id (
        attempt_id
    ),

    -- 支持查询超时执行中的阶段
    KEY idx_stage_status_start_time (
        status,
        start_time
    ),

    -- 外键约束
    CONSTRAINT fk_analysis_task_stage_task
        FOREIGN KEY (task_id)
        REFERENCES analysis_task(id)
        ON DELETE CASCADE,

    -- 状态合法性
    CONSTRAINT chk_stage_status
        CHECK (status IN (0, 1, 2, 3)),

    CONSTRAINT chk_stage_code
        CHECK (stage_code IN (1, 2, 3)),

    CONSTRAINT chk_stage_attempt_count
        CHECK (attempt_count >= 0),

    CONSTRAINT chk_stage_execution_version
        CHECK (execution_version >= 0),

    CONSTRAINT chk_stage_output_size
        CHECK (output_size IS NULL OR output_size >= 0),

    -- 文件输出元数据必须同时存在或同时为空
    CONSTRAINT chk_stage_output_metadata
        CHECK (
            (
                output_object_key IS NULL
                AND output_sha256 IS NULL
                AND output_size IS NULL
            )
            OR
            (
                output_object_key IS NOT NULL
                AND output_sha256 IS NOT NULL
                AND output_size IS NOT NULL
            )
        )

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '分析任务阶段表';
