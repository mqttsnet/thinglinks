-- thinglinks Cloud 租户库 1.5.0 数据升级，目标库 thinglinks_base_{tenantId}。
-- 备份后执行。仅当会话设置 @thinglinks_upgrade_zlm = 1 时更新本库已有的 ZLM 节点。
-- 开启自动配置后，视频服务可向节点下发 Hook 回调地址和凭据。
SET NAMES utf8mb4;

UPDATE `video_media_server`
SET `auto_config` = 1
WHERE COALESCE(@thinglinks_upgrade_zlm, 0) = 1
  AND `type` = 'zlm'
  AND (`auto_config` IS NULL OR `auto_config` = 0);
