-- thinglinks Cloud 默认库 1.4.0 → 1.5.0
-- 目标库 thinglinks_ds_c_defaults。执行前先备份。

-- 1. 新增 MCP 接入凭证表：外部 AI 工具接入时识别调用者身份。
--    放默认库是因为凭证校验发生在网关，那时租户上下文还没建立，而租户要从凭证里读出来。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `def_mcp_credential` (
  `id`              bigint(20)   NOT NULL COMMENT '主键',
  `user_id`         bigint(20)   NOT NULL COMMENT '用户ID',
  `tenant_id`       bigint(20)   NOT NULL COMMENT '租户ID',
  `name`            varchar(64)           DEFAULT NULL COMMENT '凭证名称',
  `credential_hash` varchar(64)  NOT NULL COMMENT '凭证哈希',
  `credential_cipher` varchar(255) NOT NULL COMMENT '凭证密文',
  `status`          tinyint(1)   NOT NULL DEFAULT '1' COMMENT '状态 1启用 0禁用',
  `expire_time`     datetime              DEFAULT NULL COMMENT '过期时间',
  `last_used_time`  datetime              DEFAULT NULL COMMENT '最后使用时间',
  `last_used_ip`    varchar(64)           DEFAULT NULL COMMENT '最后使用IP',
  `remark`          varchar(255)          DEFAULT NULL COMMENT '备注',
  `created_by`      bigint(20)            DEFAULT NULL COMMENT '创建人',
  `created_time`    datetime              DEFAULT NULL COMMENT '创建时间',
  `updated_by`      bigint(20)            DEFAULT NULL COMMENT '更新人',
  `updated_time`    datetime              DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_credential_hash` (`credential_hash`),
  KEY `idx_user_tenant` (`user_id`,`tenant_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='MCP接入凭证';

-- 2. def_resource 补数据权限查询所需索引：每次带 @DataScope 的查询都要按页面 path 查一次，
--    原先 path / parent_id / resource_type 均无索引，执行计划是全表扫加逐行回表。
--    两条必须成对，只有 path 时优化器不会改从 menu 侧驱动。
ALTER TABLE `def_resource`
  ADD INDEX `idx_resource_path` (`path`),
  ADD INDEX `idx_resource_parent_type` (`parent_id`,`resource_type`);

-- 3. def_mcp_credential 加作用域列：限定这把凭证能调用哪些能力域的 MCP 工具。
--    默认 '*' 且非空，存量凭证一升级即为全开，行为与现在完全一致——
--    可空的话代码里要同时处理 null / 空串 / '*' 三种「全部」的写法，漏掉一种就是一次越权或误拒。
--    注意它限的是「能调哪些工具」，不是「能看到哪些数据」。
ALTER TABLE `def_mcp_credential`
  ADD COLUMN `scope` varchar(255) NOT NULL DEFAULT '*' COMMENT '作用域码,逗号分隔;* 表示全部(含将来新增)' AFTER `expire_time`;

-- 结构升级后，执行同目录的 default-data.sql。
