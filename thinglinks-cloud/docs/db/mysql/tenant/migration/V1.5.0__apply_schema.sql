-- thinglinks Cloud 租户库 1.4.0 → 1.5.0
-- 目标库 thinglinks_base_{tenantId}，每租户一库，每个库各执行一次。执行前先备份。

-- 本脚本升级现有租户的表结构。
-- 配套视频服务的升级命令见本目录 README.md。

-- 1. base_operation_log 补二级索引：本表原先只有主键，而查询清一色是
--    「按 start_time 过滤 + 倒序取前 N 条」，只能全表扫加 filesort。
--    操作人落在 created_by（user_name 平台从没写过值）。
SET NAMES utf8mb4;

ALTER TABLE `base_operation_log`
  ADD INDEX `idx_start_time` (`start_time`) COMMENT '操作时间索引',
  ADD INDEX `idx_created_by_start_time` (`created_by`,`start_time`) COMMENT '操作人+时间复合索引';

-- 2. video_device_alarm.handle_result 由 varchar(512) 放宽为 text，与建表基线
--    schema/mysql/thinglinks_base.sql 对齐。存量租户库建自旧版脚本，两处已实测偏差
--    （类型 varchar(512)、注释「处理结果/备注」）。放宽不截断存量数据，该列无索引，
--    不涉及索引重建。
ALTER TABLE `video_device_alarm`
  MODIFY COLUMN `handle_result` text COMMENT '处理结果描述';

-- 3. 场景联动执行日志的时间列由 datetime 提到 datetime(3)。
--    原来是秒精度，而一次规则执行通常在同一秒内跑完：三张表的 start_time 全都相等，
--    执行详情页既排不出步骤先后，也算不出子步骤耗时（TIMESTAMPDIFF 恒为 0）。
--    步骤顺序已改由 extend_params.seq 决定，不再依赖本列；这里修的是耗时的可计算性。
--    注意：改列精度是数据类型变更，MySQL 需要重建表。三张表都带索引，
--    大表请挑窗口，或先跑 sceneExecutionLogCleanupJobHandler 把历史清掉再执行。
ALTER TABLE `rule_execution_log`
  MODIFY COLUMN `start_time` datetime(3) NOT NULL COMMENT '规则执行开始时间',
  MODIFY COLUMN `end_time` datetime(3) DEFAULT NULL COMMENT '规则执行结束时间';

ALTER TABLE `rule_condition_execution_log`
  MODIFY COLUMN `start_time` datetime(3) NOT NULL COMMENT '条件评估开始时间',
  MODIFY COLUMN `end_time` datetime(3) DEFAULT NULL COMMENT '条件评估结束时间';

ALTER TABLE `rule_action_execution_log`
  MODIFY COLUMN `start_time` datetime(3) NOT NULL COMMENT '动作开始执行时间',
  MODIFY COLUMN `end_time` datetime(3) DEFAULT NULL COMMENT '动作结束执行时间';

-- 4. 媒体服务器标识必须唯一，避免 ZLM Hook 匹配到错误的媒体节点。
--    如有存量重复值，MySQL 会直接报错；修正后仅重新执行下面这条 ALTER TABLE。
ALTER TABLE `video_media_server`
ADD UNIQUE KEY `uk_media_identification` (`media_identification`);

-- 5. video_sip_config 删除两个地址字段：sip_server_address、bind_ip。
ALTER TABLE `video_sip_config`
  DROP COLUMN `sip_server_address`,
  DROP COLUMN `bind_ip`;

-- 6. video_device 增加在线状态事件的因果时钟（HLC）
ALTER TABLE `video_device`
    ADD COLUMN `last_status_event_hlc` bigint NOT NULL DEFAULT '0' COMMENT '最新在线状态事件因果时钟(HLC,64-bit)';

-- 7. video_sip_config 增加注册来源 IP 白名单。
ALTER TABLE `video_sip_config`
    ADD COLUMN `ip_whitelist` varchar(2000) NULL DEFAULT NULL COMMENT '注册来源IP白名单(单个IP或CIDR网段,逗号/换行分隔;留空=不启用)';

-- 8. video_record_plan 增加录像通道绑定。
ALTER TABLE `video_record_plan`
    ADD COLUMN `device_identification` varchar(50) NULL DEFAULT NULL COMMENT '录像通道所属设备国标编号',
    ADD COLUMN `channel_identification` varchar(50) NULL DEFAULT NULL COMMENT '录像通道国标编号',
    ADD KEY `idx_record_plan_channel` (`device_identification`, `channel_identification`);

-- 9. video_record_plan 删除 storage_path。
ALTER TABLE `video_record_plan`
  DROP COLUMN `storage_path`;

-- 10. video_gateway_mapping 删除 register_status、last_register_time。
ALTER TABLE `video_gateway_mapping`
  DROP COLUMN `register_status`,
  DROP COLUMN `last_register_time`;

-- 11. video_media_server 增加默认节点标记。
--     设备注册时不再一律写占位值 auto，而是从默认节点里挑一台心跳最近的绑定；
--     没有配置默认节点时仍然写 auto，点播时再现选，保持旧行为。
--     与 video_sip_config.is_default 同一套语义：每租户仅一条为 1。
ALTER TABLE `video_media_server`
    ADD COLUMN `is_default` tinyint NOT NULL DEFAULT '0' COMMENT '是否默认节点(1=是,每租户仅一条;新设备注册时从默认节点中选绑)';

-- 12. 通道预置位登记簿。
--     预置位的名字在多数协议里传不回来（国标的 PTZCmd 只有编号），没有这张表页面就只能盲填数字。
--     preset_token 是协议原生标识：国标下等于编号的字符串，ONVIF 下是设备给的不透明 token；
--     preset_id 只有 token 是纯数字时才有值。
CREATE TABLE `video_channel_preset` (
  `id` bigint NOT NULL COMMENT '主键',
  `device_identification` varchar(50) NOT NULL COMMENT '设备国标编号',
  `channel_identification` varchar(50) NOT NULL COMMENT '通道国标编号',
  `preset_token` varchar(64) NOT NULL COMMENT '预置位原生标识(国标=编号字符串,ONVIF=设备token)',
  `preset_id` int NULL DEFAULT NULL COMMENT '预置位编号,token非数字时为空',
  `preset_name` varchar(128) NULL DEFAULT NULL COMMENT '预置位名称',
  `preset_source` tinyint NOT NULL DEFAULT '2' COMMENT '来源:1-设备同步 2-平台设置',
  `sync_time` datetime NULL DEFAULT NULL COMMENT '最近一次从设备同步的时间',
  `remark` varchar(255) NULL DEFAULT NULL COMMENT '备注',
  `created_org_id` bigint NULL DEFAULT NULL COMMENT '创建组织',
  `created_by` bigint NULL DEFAULT NULL COMMENT '创建人',
  `created_time` datetime NULL DEFAULT NULL COMMENT '创建时间',
  `updated_by` bigint NULL DEFAULT NULL COMMENT '更新人',
  `updated_time` datetime NULL DEFAULT NULL COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除:0-未删除 1-已删除',
  PRIMARY KEY (`id`),
  KEY `idx_channel_preset_channel` (`device_identification`, `channel_identification`, `preset_token`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COMMENT = '通道预置位';

-- ----------------------------
-- video_device 增加接入实体角色
-- ----------------------------
-- GB28181 的 REGISTER 报文里没有任何字段能证明对端是摄像机还是一整个下级平台——两者用同一条报文。
-- 所以角色不靠识别、靠登记：管理员事先把下级平台的国标编号登记成 PLATFORM，注册时走平台分支
-- （独立口令、平台级目录参数）。没登记的一律按设备处理，行为与本次改动前一致。
-- 存量行取默认值 DEVICE，不需要数据订正。
ALTER TABLE `video_device`
  ADD COLUMN `device_role` varchar(16) NOT NULL DEFAULT 'DEVICE' COMMENT '接入实体角色(DEVICE=设备/PLATFORM=下级平台)' AFTER `access_protocol`,
  ADD INDEX `idx_device_role` (`device_role`);

-- ----------------------------
-- video_sip_config 增加自动建档开关
-- ----------------------------
-- 未登记的编号拿租户共享口令就能注册成一台"设备"，身份判定挡不住（REGISTER 报文里没有
-- 任何字段能证明对端是什么），只能靠台账。已交付、设备台账固定的现场关掉这个开关，
-- 没进过台账的编号一律拒绝。默认开，存量行为不变。
-- 通道数闸门：一台真摄像机不会报几百个通道，一个伪装成设备的下级平台一定会。超限挂起目录同步，
-- 让管理员确认要不要登记成下级平台。大路数 NVR 合法存在，所以可配而不是写死。
ALTER TABLE `video_sip_config`
  ADD COLUMN `allow_device_auto_register` tinyint NOT NULL DEFAULT '1' COMMENT '允许设备自动建档(0=否/1=是)' AFTER `status`,
  ADD COLUMN `auto_register_channel_limit` int NOT NULL DEFAULT '64' COMMENT '自动建档设备的通道数上限' AFTER `allow_device_auto_register`;

-- ----------------------------
-- video_device_group 增加目录来源列
-- ----------------------------
-- 下级平台上报的目录天然是树（行政区划 / 业务分组 / 虚拟组织），此前只落在 video_channel
-- 的 extend_params JSON 里，页面拿到的是一张平铺的通道表。目录同步收尾时按 ParentID /
-- BusinessGroupID 把树落进本表，两个来源列是同步的自然键：
--   source_device_identification 为空 = 用户自建分组，同步一行都不碰；
--   非空 = 同步自动建的，重名/改名/删除都以设备下一轮上报为准。
-- 刻意不建唯一键：本表 deleted 是逻辑删除，软删多次会攒出多行同键值，唯一键必然撞。
-- 唯一性由同步逻辑保证（先按来源列查，命中就改、没命中才插）。
-- 存量行两列取 NULL，等同"用户自建"，行为与本次改动前一致。
ALTER TABLE `video_device_group`
  ADD COLUMN `source_device_identification` varchar(50) NULL DEFAULT NULL COMMENT '目录来源设备国标编号(非空=目录同步自动建的分组，空=用户自建)' AFTER `remark`,
  ADD COLUMN `source_group_identification` varchar(50) NULL DEFAULT NULL COMMENT '目录来源节点编号(业务分组/虚拟组织/行政区划编号，设备根节点取设备编号)' AFTER `source_device_identification`,
  ADD INDEX `idx_source_group` (`source_device_identification`, `source_group_identification`);

-- group_type 扩两个取值，列类型不变，只是注释与字典口径：
--   3=虚拟组织（国标类型码 216），4=设备根节点（每台设备/下级平台一个树根）。
ALTER TABLE `video_device_group`
  MODIFY COLUMN `group_type` tinyint NOT NULL DEFAULT '0' COMMENT '分组类型(0=自定义分组/1=行政区划/2=业务分组/3=虚拟组织/4=设备根节点)';

-- AI 会话和消息按租户保存，升级时创建空表。
CREATE TABLE IF NOT EXISTS `ai_conversation` (
  `id` bigint NOT NULL COMMENT '主键',
  `title` varchar(128) COMMENT '会话标题,取首条提问前32字',
  `last_active_time` datetime COMMENT '最后活跃时间',
  `created_time` datetime COMMENT '创建时间',
  `created_by` bigint COMMENT '创建人',
  `updated_time` datetime COMMENT '最后更新时间',
  `updated_by` bigint COMMENT '最后更新人',
  `created_org_id` bigint COMMENT '创建人组织',
  `deleted` int NOT NULL DEFAULT 0 COMMENT '逻辑删除标识:0-未删除 1-已删除',
  PRIMARY KEY (`id`),
  KEY `idx_created_by_last_active` (`created_by`, `last_active_time`) COMMENT '提问人+最后活跃时间索引',
  KEY `idx_created_org_id_last_active` (`created_org_id`, `last_active_time`) COMMENT '组织+最后活跃时间索引,审计用'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI会话';

CREATE TABLE IF NOT EXISTS `ai_message` (
  `id` bigint NOT NULL COMMENT '主键',
  `conversation_id` bigint NOT NULL COMMENT '会话ID',
  `seq` int NOT NULL COMMENT '会话内写入序;只增不减,不等于轮次,将来的分支消息各占一个',
  `parent_id` bigint COMMENT '父消息ID;消息树,首版就是上一条,支撑将来的重答分支',
  `role` varchar(16) NOT NULL COMMENT '角色;#AiMessageRoleEnum{USER:用户;ASSISTANT:助手;TOOL:工具}',
  `content` mediumtext COMMENT '正文',
  `reasoning` mediumtext COMMENT '推理过程;独立于正文,不回灌下一轮上下文',
  `tool_trace` mediumtext COMMENT '工具调用轨迹JSON,摘要非原始返回值',
  `tokens` int NOT NULL DEFAULT 0 COMMENT 'token数',
  `elapsed_ms` int COMMENT '耗时毫秒',
  `finish_reason` varchar(16) COMMENT '结束原因;#AiFinishReasonEnum{STOP:正常结束;LENGTH:超长截断;MAX_ROUNDS:达到轮次上限;ABORTED:用户停止;ERROR:异常结束}',
  `feedback` varchar(8) COMMENT '用户反馈;#AiFeedbackEnum{GOOD:有用;BAD:没用}',
  `created_time` datetime COMMENT '创建时间',
  `created_by` bigint COMMENT '创建人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conversation_seq` (`conversation_id`, `seq`) COMMENT '会话内序号唯一,同时支撑按会话查消息并排序',
  KEY `idx_created_time_tokens` (`created_time`, `tokens`) COMMENT 'Token趋势覆盖索引'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI会话消息';

-- 配套部署本仓库视频服务时，将新媒体节点的自动配置默认值设为 1。
-- 普通结构升级保留现场设置。
SET @thinglinks_zlm_ddl = IF(
  COALESCE(@thinglinks_upgrade_zlm, 0) = 1,
  'ALTER TABLE `video_media_server`
  MODIFY COLUMN `auto_config` tinyint(1) DEFAULT ''1'' COMMENT ''是否开启自动配置ZLM''',
  'DO 0'
);
PREPARE configure_thinglinks_zlm FROM @thinglinks_zlm_ddl;
EXECUTE configure_thinglinks_zlm;
DEALLOCATE PREPARE configure_thinglinks_zlm;
