-- thinglinks-job v1.5.0（V0002）
-- 核心数据库变更：xxl-job 相关表结构从 2.5.0 升级到 3.4.2
--
-- 前置条件：
--   1. 已备份本库。
--   2. 调度中心与执行器均已停止，避免升级期间写入。
--
-- 本脚本可重复执行：MODIFY COLUMN 幂等，新增列与数据更新均带存在性判断。
--
-- 变更依据：xxl-job 3.4.2 官方 doc/db/tables_xxl_job.sql 与 2.5.0 结构逐列比对。
-- 3.4.2 未新增或删除表，八张表全部沿用。两版之间 int/int(11)、tinyint/tinyint(4)
-- 这类差异仅为显示宽度写法不同（MySQL 8 已废弃该语法），语义等价，无需变更。

SET NAMES utf8mb4;

-- 1. 执行器名称长度上限由 12 放宽至 64。
--    3.4.2 的页面与校验按 64 处理，维持 12 会导致较长的执行器名保存失败。
--    注意 xxl_job_log 无 title 列，只有 xxl_job_group 需要调整。
ALTER TABLE `xxl_job_group`
    MODIFY COLUMN `title` varchar(64) NOT NULL COMMENT '执行器名称';

-- 2. 任务参数由 varchar(512) 放宽为 text。
--    3.4.2 起任务参数不再限长，超过 512 字节的参数在旧结构下会被拒绝写入。
ALTER TABLE `xxl_job_info`
    MODIFY COLUMN `executor_param` text COMMENT '执行器任务参数';

ALTER TABLE `xxl_job_log`
    MODIFY COLUMN `executor_param` text COMMENT '执行器任务参数';

-- 3. 注册表主键 int -> bigint。
--    该表按心跳周期高频写入并清理，3.4.2 改用 bigint 以避免长期运行后自增值溢出。
ALTER TABLE `xxl_job_registry`
    MODIFY COLUMN `id` bigint NOT NULL AUTO_INCREMENT;

-- 4. 密码字段扩容。
--    2.5.0 存 32 位 MD5，varchar(50) 足够；3.4.2 改用 SHA-256，密文长 64 字符。
ALTER TABLE `xxl_job_user`
    MODIFY COLUMN `password` varchar(100) NOT NULL COMMENT '密码加密信息';

-- 5. 新增登录 token 列，供 xxl-sso 保存登录态，允许为空。
--    MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，此处按存在性判断以保证可重复执行。
SET @add_token := (
    SELECT IF(
        (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA = DATABASE()
            AND TABLE_NAME = 'xxl_job_user'
            AND COLUMN_NAME = 'token') > 0,
        'DO 0',
        'ALTER TABLE `xxl_job_user` ADD COLUMN `token` varchar(100) DEFAULT NULL COMMENT ''登录token'' AFTER `password`'
    )
);
PREPARE add_token_stmt FROM @add_token;
EXECUTE add_token_stmt;
DEALLOCATE PREPARE add_token_stmt;

-- 6. 旧摘要无法转换为新版所需的 SHA-256。逐账号重新设置口令之前禁用旧登录态。
UPDATE `xxl_job_user`
   SET `password` = '!reset-required!', `token` = NULL
 WHERE `password` NOT REGEXP '^[0-9a-fA-F]{64}$';

-- 升级后按 docs/db/mysql/README.md 为每个待重置账号设置独立密码。
-- SELECT id, username FROM xxl_job_user WHERE password = '!reset-required!';
-- 若需回退，停止服务并恢复升级前的备份，再启动对应版本的应用。
