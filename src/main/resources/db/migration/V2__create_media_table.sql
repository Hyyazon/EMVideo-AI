create table media (
   id bigint primary key auto_increment comment '媒体ID',

   user_id bigint not null comment '用户ID',

   media_name varchar(255) not null comment '原始媒体名称',

   object_key varchar(512) not null comment '对象存储标识',

   file_size bigint not null comment '文件大小，单位字节',

   content_type varchar(64) not null comment '媒体内容类型',

   duration_ms bigint default null comment '视频时长，单位毫秒',

   file_hash char(64) default null comment '文件SHA-256哈希值',

   status tinyint not null default 0
       comment '资源状态：0上传中，1可用，2失败，3删除中',

   create_time datetime not null default current_timestamp
       comment '创建时间',

   update_time datetime not null default current_timestamp
       on update current_timestamp comment '更新时间',

   unique key uk_object_key (object_key),

   index idx_user_create_time (user_id, create_time, id)

) engine=InnoDB default charset=utf8mb4 comment='媒体资源表';