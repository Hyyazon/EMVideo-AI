create table analysis_task_outbox(

    id bigint not null primary key auto_increment comment '主键',
    task_id bigint not null comment '任务ID',
    expected_execution_version int not null comment '入队时执行版本',
    status TINYINT UNSIGNED NOT NULL DEFAULT 0
        COMMENT '消息发送状态：0等待，1发送中，2已发送，3死信',

    send_attempt_count int not null default 0 comment '发送尝试次数',
    next_send_time datetime not null default current_timestamp comment '下一次发送时间',
    send_token CHAR(36) CHARACTER
        SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT '本次发送尝试的唯一标识',
    lease_expire_time datetime comment '发送租约过期时间',

    last_error varchar(512) comment '最后错误信息',
    send_time datetime default null comment '确认发送成功时间',
    create_time datetime not null default current_timestamp comment '创建时间',
    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',

    CONSTRAINT fk_outbox_task
        FOREIGN KEY (task_id)
            REFERENCES analysis_task(id)
            ON DELETE CASCADE,

    CONSTRAINT chk_outbox_status
        CHECK (status IN (0, 1, 2, 3)),

    CONSTRAINT chk_outbox_attempt_count
        CHECK (send_attempt_count >= 0),

    CONSTRAINT chk_outbox_execution_version
        CHECK (expected_execution_version >= 0)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
    COMMENT = '分析任务消息发件箱表';

create unique index uk_task_execution_version
    on analysis_task_outbox(task_id, expected_execution_version);

create index idx_analysis_task_outbox_status_next_send_time_id
    on analysis_task_outbox(status, next_send_time, id);

create index idx_analysis_task_outbox_status_lease_expire_time_id
    on analysis_task_outbox(status, lease_expire_time, id);
