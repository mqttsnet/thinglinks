-- thinglinks Cloud 1.5.0 默认库数据升级，目标库 thinglinks_ds_c_defaults。
-- 备份后执行。先完成 default-schema.sql。各部分独立提交，失败后可重跑本文件。

-- 1. 产品配置
-- thinglinks 默认库 1.5.0 内置应用与视频协议字典；可重复执行。
-- 若目标库已占用预置应用的 ID 或名称，请先核对归属，再迁移该应用的菜单。
SET NAMES utf8mb4;

START TRANSACTION;

-- 凭据只在新装入这一行时生成，格式与应用服务的 12/36 字符约定一致。
INSERT INTO def_application
    (id, app_key, app_secret, name, version, type, url, is_general, is_visible, sort_value, created_time, updated_time)
SELECT 805501698853854208, LOWER(HEX(RANDOM_BYTES(6))), LOWER(HEX(RANDOM_BYTES(18))),
       'AI智能平台', 'v1.0', '10', '/ai/dashboard', 1, 1, 8, NOW(), NOW()
WHERE NOT EXISTS (
    SELECT 1 FROM def_application WHERE id = 805501698853854208 OR name = 'AI智能平台'
);

-- 已移除的四个旧协议没有对应的设备接入实现。保留已有子项、改过配置或改过展示文案的定制条目。
-- display_hash 由旧版 name、remark、i18n_json 三个字段的 UTF-8 十六进制值按 | 拼接计算，NULL 记作 -。
DELETE d
FROM def_dict d
JOIN (
    SELECT 660000000000100202 AS id, 'ISUP' AS dict_key, 20 AS sort_value, '7f2a0ee355946ff506cc83e1ced4fe3d7156b1724ee86f10c843c2a8c05ba274' AS display_hash
    UNION ALL
    SELECT 660000000000100206 AS id, 'SIP' AS dict_key, 60 AS sort_value, 'a25b918e062ed13d2ad9324089049ca51e532e347b7e2828a4cb7cebc697005f' AS display_hash
    UNION ALL
    SELECT 660000000000100207 AS id, 'PELCO_D' AS dict_key, 70 AS sort_value, '78852c43704dd918ff0eb5cb6ddabf414ccd6e26d1beec4d59f1f194ed7c649d' AS display_hash
    UNION ALL
    SELECT 660000000000100208 AS id, 'PELCO_P' AS dict_key, 80 AS sort_value, 'afaccfca5d51f8ea69462951e00f3d8cf4cfd568bb8b74c9e225420d58d19693' AS display_hash
) AS seed
    ON seed.id = d.id AND BINARY seed.dict_key = BINARY d.key_ AND seed.sort_value = d.sort_value
LEFT JOIN def_dict child ON child.parent_id = d.id
WHERE d.parent_id = 660000000000100200 AND BINARY d.parent_key = BINARY 'VIDEO_DEVICE_ACCESS_PROTOCOL'
  AND d.dict_group IS NULL AND d.classify = '20' AND d.data_type = '1' AND d.state = 1
  AND BINARY d.icon = BINARY '' AND BINARY d.css_style = BINARY '' AND BINARY d.css_class = BINARY '' AND BINARY d.prop_type = BINARY ''
  AND SHA2(CONCAT_WS('|', COALESCE(HEX(d.name), '-'), COALESCE(HEX(d.remark), '-'), COALESCE(HEX(d.i18n_json), '-')), 256)
      = seed.display_hash
  AND child.id IS NULL;

-- 桥接规则“数据形态”下拉的字典。缺少时下拉为空，规则只能转发原始报文。
-- 已经手工建过同名字典的环境保留原有条目，只补缺少的选项。
INSERT INTO def_dict
    (id, parent_id, classify, data_type, key_, name, state, remark, sort_value, i18n_json, created_time, updated_time)
SELECT 1900000000000010008, 0, '10', '1', 'BRIDGE_PAYLOAD_KIND', '桥接数据形态', b'1', '桥接规则转发的数据形态', 8,
       '{"zh-CN":"桥接数据形态","en-US":"Bridge Payload Kind","ja":"ブリッジデータ形式"}', NOW(), NOW()
WHERE NOT EXISTS (SELECT 1 FROM def_dict WHERE parent_id = 0 AND key_ = 'BRIDGE_PAYLOAD_KIND');

INSERT INTO def_dict
    (id, parent_id, parent_key, classify, data_type, key_, name, state, remark, sort_value, i18n_json, created_time, updated_time)
SELECT seed.id, parent.id, parent.key_, '10', '1', seed.dict_key, seed.name, b'1', seed.remark, seed.sort_value, seed.i18n_json, NOW(), NOW()
FROM def_dict parent
JOIN (
    SELECT 1900000000000010801 AS id, 'RAW' AS dict_key, '原始报文' AS name, '设备发来的原始内容，Base64 编码' AS remark, 10 AS sort_value,
           '{"zh-CN":"原始报文","en-US":"Raw Message","ja":"生データ"}' AS i18n_json
    UNION ALL
    SELECT 1900000000000010802, 'THING_MODEL', '物模型数据', '按物模型解析后的属性值', 20,
           '{"zh-CN":"物模型数据","en-US":"Thing Model Data","ja":"モノモデルデータ"}'
) AS seed
WHERE parent.parent_id = 0 AND parent.key_ = 'BRIDGE_PAYLOAD_KIND'
  AND NOT EXISTS (
      SELECT 1 FROM def_dict existing WHERE existing.parent_id = parent.id AND existing.key_ = seed.dict_key
  );

-- 字典英文翻译更正。只更新英文仍为出厂值的字典，改过翻译的条目保持不变。
DROP TEMPORARY TABLE IF EXISTS tmp_dict_en_fix;
CREATE TEMPORARY TABLE tmp_dict_en_fix (
  parent_key varchar(255) COLLATE utf8mb4_bin NOT NULL,
  key_ varchar(255) COLLATE utf8mb4_bin NOT NULL,
  old_en varchar(255) COLLATE utf8mb4_bin NOT NULL,
  new_en varchar(255) COLLATE utf8mb4_bin NOT NULL
);
INSERT INTO tmp_dict_en_fix (parent_key, key_, old_en, new_en) VALUES
  ('', 'TEST_ADD_DICT', 'Plastic Dictionary', 'Integer Dictionary'),
  ('', 'DefTenantStatusEnum', 'Status', 'Tenant Review Status'),
  ('DateType', 'MONTH', 'January', 'One Month'),
  ('', 'AuditStatusEnum', 'Audit Status', 'Review Status'),
  ('ACCESS_MODE', 'R', 'Readable', 'Read Only'),
  ('ACCESS_MODE', 'RE', 'Readable Report', 'Read Only + Report'),
  ('ACCESS_MODE', 'RWE', 'Read/Write Report', 'Read/Write + Report'),
  ('AuditStatusEnum', '0', 'Initialization', 'Initial'),
  ('AuditStatusEnum', '1', 'Applying', 'Pending'),
  ('AuditStatusEnum', '2', 'Passed', 'Approved'),
  ('BASE_POSITION_STATUS', '10', 'On Duty', 'Employed'),
  ('CARD_SIMINFO_CARD_TYPE', '0', 'Plug-in Card', 'Removable SIM'),
  ('CARD_SIMINFO_CARD_TYPE', '1', 'Patch IC Card', 'Embedded SIM'),
  ('CARD_SIMINFO_USETYPE', '3', 'Traffic Pool', 'Data Pool'),
  ('CreationMethodEnum', '0', 'Backend creation', 'Created by Admin'),
  ('CreationMethodEnum', '1', 'User application', 'User Request'),
  ('FileStorageType', 'ALI_OSS', 'aliyun OSS', 'Alibaba Cloud OSS'),
  ('PopupTypeEnum', 'JUMP', 'Jump', 'New Page'),
  ('GenTypeEnum', 'ZIP', 'Package Download', 'Download as Package'),
  ('GenTypeEnum', 'GEN', 'Direct Generation', 'Generate Directly'),
  ('LINK_CA_CERT_AUDIT_TYPE', 'DOWNLOAD_PACK', 'Download Pack', 'Download Client Package'),
  ('LINK_CA_LICENSE_STATUS', '1', 'Enable', 'Enabled'),
  ('LINK_DEVICE_ACTION_STATUS', '1', 'Failure', 'Failed'),
  ('LINK_DEVICE_ACTION_TYPE', 'DISCONNECT', 'Client Disconnect', 'Client Disconnected'),
  ('LINK_DEVICE_ACTION_TYPE', 'KICKED', 'Device Kicked', 'Kicked Offline'),
  ('LINK_DEVICE_ACTION_TYPE', 'CLOSE', 'Server Close', 'Closed by Server'),
  ('LINK_DEVICE_ACTION_TYPE', 'PUBLISH', 'Device PUBLISH (uplink)', 'Device Data Uplink'),
  ('LINK_DEVICE_ACTION_TYPE', 'SUBSCRIBE', 'Subscribe Acked', 'Subscribed'),
  ('LINK_DEVICE_ACTION_TYPE', 'UNSUBSCRIBE', 'Unsubscribe Acked', 'Unsubscribed'),
  ('LINK_DEVICE_ACTION_TYPE', 'PING', 'Ping (Heartbeat)', 'Heartbeat'),
  ('LINK_DEVICE_ACTION_TYPE', 'INBOUND', 'Inbound', 'Inbound Event'),
  ('LINK_DEVICE_ACTION_TYPE', 'DISPATCH_ERROR', 'Broker Dispatch Error', 'Broker Dispatch Failed'),
  ('LINK_DEVICE_ACTION_TYPE', 'UNKNOWN', 'Unknown', 'Unknown Action'),
  ('LINK_DEVICE_COMMAND_STATUS', '2', 'Failure', 'Failed'),
  ('LINK_DEVICE_COMMAND_TYPE', '0', 'Named Delivery', 'Command Delivery'),
  ('LINK_DEVICE_CONNECT_STATUS', '0', 'Disconnected', 'Not Connected'),
  ('LINK_OTA_TASK_RECORD_STATUS', '2', 'Upgrade Success', 'Upgrade Successful'),
  ('LINK_OTA_UPGRADE_METHOD', '0', 'StaticUpgrade', 'Static Upgrade'),
  ('LINK_OTA_UPGRADE_METHOD', '1', 'DynamicUpgrade', 'Dynamic Upgrade'),
  ('LINK_OTA_UPGRADE_SCOPE', '0', 'AllDevices', 'All Devices'),
  ('LINK_OTA_UPGRADE_SCOPE', '1', 'TargetedUpgrade', 'Targeted Upgrade'),
  ('LINK_OTA_UPGRADE_SCOPE', '2', 'GroupUpgrade', 'Group Upgrade'),
  ('LINK_OTA_UPGRADE_SCOPE', '3', 'RegionalUpgrade', 'Regional Upgrade'),
  ('LINK_PRODUCT_TOPIC_FUNCTION_TYPE', '0', 'default', 'Default'),
  ('LINK_PRODUCT_TOPIC_FUNCTION_TYPE', '5', 'OTA Update', 'OTA Upgrade'),
  ('LINK_PRODUCT_TOPIC_PUBLISHER', '0', 'IoT Cloud Platform', 'IoT Platform'),
  ('LINK_PRODUCT_TOPIC_SUBSCRIBER', '0', 'IoT Cloud Platform', 'IoT Platform'),
  ('LINK_PRODUCT_TOPIC_TYPE', '0', 'BasicTopic', 'Basic Topic'),
  ('LINK_PRODUCT_TOPIC_TYPE', '1', 'CustomTopic', 'Custom Topic'),
  ('LoginStatusEnum', '01', 'loginsuccess', 'Login Successful'),
  ('LoginStatusEnum', '02', 'Verification Code Error', 'Incorrect Captcha'),
  ('LoginStatusEnum', '03', 'Account Password Error', 'Incorrect Username or Password'),
  ('LoginStatusEnum', '04', 'Account Exception', 'Account Error'),
  ('LoginStatusEnum', '06', 'SMS Verification Code Error', 'Incorrect SMS Code'),
  ('LogType', 'EX', 'Exception', 'Error'),
  ('MsgInterfaceLoggingStatusEnum', '01', 'Initialization', 'Initial'),
  ('MsgTemplateCodeEnum', 'MOBILE_EDIT', 'Modify Mobile Number', 'Change Mobile Number'),
  ('MsgTemplateCodeEnum', 'EMAIL_EDIT', 'Modify Email', 'Change Email'),
  ('MsgTemplateTypeEnum', '03', 'Internal Message', 'In-App Message'),
  ('MsgTemplateTypeEnum', '04', 'robot', 'Bot'),
  ('NoticeRemindModeEnum', '01', 'Todo', 'To-do'),
  ('NotificationChannelType', 'WEWORK', 'WeWork', 'WeCom'),
  ('NOTIFY_CHANNEL_TYPE', 'NOTICE', 'In-App Notice', 'In-App Message'),
  ('NOTIFY_CHANNEL_TYPE', 'ENTERPRISE_WECHAT', 'Enterprise WeChat', 'WeCom'),
  ('RULE_ACTION_TYPE', '0', 'Issue Command', 'Send Command'),
  ('RULE_ALARM_CHANNEL_TYPE', '1', 'Enterprise WeChat', 'WeCom'),
  ('RULE_ALARM_SCENE', '0', 'Scenario Linkage', 'Scene Linkage'),
  ('RULE_ALARM_SCENE', '1', 'Chain Rule', 'Rule Chain'),
  ('RULE_ANTI_SHAKE_STATUS', '0', 'Enable', 'Enabled'),
  ('RULE_ANTI_SHAKE_STATUS', '1', 'Disable', 'Disabled'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'CONNECT', 'Device Connect', 'Device Connected'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'DISCONNECT', 'Client Disconnect', 'Client Disconnected'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'KICKED', 'Device Kicked', 'Kicked Offline'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'CLOSE', 'Server Close', 'Closed by Server'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'PUBLISH', 'Device PUBLISH (uplink)', 'Device Data Uplink'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'SUBSCRIBE', 'Subscribe Acked', 'Subscribed'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'UNSUBSCRIBE', 'Unsubscribe Acked', 'Unsubscribed'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'PING', 'Ping (Heartbeat)', 'Heartbeat'),
  ('RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE', 'DISPATCH_ERROR', 'Broker Dispatch Error', 'Broker Dispatch Failed'),
  ('RULE_EVENT_TYPE', '1', 'Timed Trigger', 'Scheduled Trigger'),
  ('RULE_PLUGIN_INFO_STATUS', '0', 'Upload Success', 'Uploaded'),
  ('RULE_PLUGIN_INFO_STATUS', '1', 'Preload Success', 'Preloaded'),
  ('SOP_API_INFO_API_MODE', '1', 'Open Interface', 'Open API'),
  ('SOP_ISV_CREATION_METHOD', '0', 'Background Creation', 'Created by Admin'),
  ('SOP_ISV_CREATION_METHOD', '1', 'User Application', 'User Request'),
  ('TaskStatus', 'WAITING', 'Waiting for Execution', 'Waiting'),
  ('TaskStatus', 'SUCCESS', 'zxcg', 'Successful'),
  ('TaskStatus', 'FAIL', 'Execution Failed', 'Failed'),
  ('TENANT_LOGIN_STATUS', '01', 'Login Success', 'Login Successful'),
  ('TENANT_LOGIN_STATUS', '02', 'Verification Code Error', 'Incorrect Captcha'),
  ('TENANT_LOGIN_STATUS', '03', 'Password Error', 'Incorrect Password'),
  ('TENANT_LOGIN_STATUS', '06', 'SMS Code Error', 'Incorrect SMS Code'),
  ('TplEnum', 'MAIN_SUB', 'Master-Slave Structure', 'Master-Detail Structure'),
  ('VIDEO_DEVICE_CHANNEL_PTZ_TYPE', '1', 'Dome Camera', 'PTZ Dome Camera'),
  ('VIDEO_DEVICE_CHANNEL_PTZ_TYPE', '2', 'Hemisphere Camera', 'Fixed Dome Camera'),
  ('VIDEO_DEVICE_CHANNEL_PTZ_TYPE', '4', 'Remote Bullet Camera', 'PTZ Bullet Camera'),
  ('VIDEO_DEVICE_CHANNEL_TYPE', '143', 'Voucher Recognition', 'Credential Recognition Unit');
UPDATE def_dict d
JOIN tmp_dict_en_fix f
  ON f.parent_key = COALESCE(d.parent_key, '') COLLATE utf8mb4_bin AND f.key_ = d.key_ COLLATE utf8mb4_bin
SET d.i18n_json = JSON_SET(d.i18n_json, '$."en-US"', f.new_en)
WHERE IF(JSON_VALID(d.i18n_json), JSON_UNQUOTE(JSON_EXTRACT(d.i18n_json, '$."en-US"')), NULL) COLLATE utf8mb4_bin = f.old_en;
UPDATE def_dict
SET i18n_json = JSON_SET(i18n_json, '$.ja', '成功')
WHERE parent_key = 'TaskStatus' AND key_ = 'SUCCESS'
  AND IF(JSON_VALID(i18n_json), JSON_UNQUOTE(JSON_EXTRACT(i18n_json, '$.ja')), NULL) = '执行成功2';
DROP TEMPORARY TABLE tmp_dict_en_fix;

COMMIT;

-- 2. 敏感接口权限
-- 1.5.0 默认库权限数据补丁。新装和升级环境都要执行，可重复执行。
-- 先执行结构升级，再在一个 MySQL 会话中运行本文件，随后滚动更新服务。
-- 仅调整下列具体 HTTP 操作的权限，保留其他操作及业务角色的授权。
SET NAMES utf8mb4;
START TRANSACTION;

-- 运营商查询可能涉及账单、短信记录和位置，运营商操作可变更卡的业务状态。
-- 单独建立可分配的资源，已有“查看卡资料”角色不会因升级而获得这些能力。
DROP TEMPORARY TABLE IF EXISTS tmp_thinglinks_109_new_card_resources;
CREATE TEMPORARY TABLE tmp_thinglinks_109_new_card_resources AS
SELECT seed.id, parent.application_id, parent.id AS parent_id, seed.code, seed.name,
       CONCAT(parent.tree_path, parent.id, '/') AS tree_path, parent.tree_grade + 1 AS tree_grade
FROM def_resource parent
JOIN (
    SELECT 698000000000019101 AS id, 'card:sim:cardSimInfo:carrierQuery' AS code, '查询运营商数据' AS name
    UNION ALL
    SELECT 698000000000019102, 'card:sim:cardSimInfo:carrierOperate', '变更运营商业务'
) seed ON 1 = 1
WHERE parent.code = BINARY 'card:sim:cardSimInfo'
  AND NOT EXISTS (SELECT 1 FROM def_resource existing WHERE existing.code = BINARY seed.code);

INSERT INTO def_resource (id, application_id, parent_id, code, name, resource_type, state,
                          tree_path, tree_grade, created_time, updated_time)
SELECT id, application_id, parent_id, code, name, '40', 1, tree_path, tree_grade, NOW(), NOW()
FROM tmp_thinglinks_109_new_card_resources;

-- 保持授权层级：仅已开通对应查看/编辑资源的企业获得相应运营商功能。
-- 普通角色由企业管理员按需分配，跨企业赋权不会在此迁移中发生。
INSERT INTO def_tenant_resource_rel (id, tenant_id, application_id, resource_id, created_time, updated_time)
SELECT (UUID_SHORT() & 9223372036854775807), old_grant.tenant_id, old_grant.application_id, target.id, NOW(), NOW()
FROM def_tenant_resource_rel old_grant
JOIN def_resource old ON old.id = old_grant.resource_id
JOIN tmp_thinglinks_109_new_card_resources target ON target.application_id = old.application_id
 AND ((old.code = 'card:sim:cardSimInfo:view' AND target.code = 'card:sim:cardSimInfo:carrierQuery')
   OR (old.code = 'card:sim:cardSimInfo:edit' AND target.code = 'card:sim:cardSimInfo:carrierOperate'))
WHERE NOT EXISTS (
    SELECT 1 FROM def_tenant_resource_rel existing
    WHERE existing.tenant_id = old_grant.tenant_id AND existing.application_id = old_grant.application_id
      AND existing.resource_id = target.id
);

DROP TEMPORARY TABLE IF EXISTS tmp_thinglinks_109_routes;
CREATE TEMPORARY TABLE tmp_thinglinks_109_routes (
    id BIGINT PRIMARY KEY,
    method VARCHAR(10) NOT NULL,
    uri VARCHAR(255) NOT NULL,
    resource_code VARCHAR(255) NOT NULL,
    controller VARCHAR(100) NOT NULL,
    service_name VARCHAR(100) NOT NULL,
    label VARCHAR(128) NOT NULL
);

INSERT INTO tmp_thinglinks_109_routes (id, method, uri, resource_code, controller, service_name, label) VALUES
    (698000000000019200, 'POST', '/base/baseEmployee/bindUser', 'tenant:tenant:tenant:bindUser', 'BaseEmployeeController', 'thinglinks-base-server', '企业管理员设置及解绑'),
    (698000000000019201, 'POST', '/base/baseEmployee/bindUser', 'tenant:tenant:tenant:view:unBind', 'BaseEmployeeController', 'thinglinks-base-server', '企业管理员设置及解绑'),
    (698000000000019202, 'POST', '/base/baseEmployee/bindTenantAdmin', 'tenant:tenant:tenant:bindUser', 'BaseEmployeeController', 'thinglinks-base-server', '企业管理员设置及解绑'),
    (698000000000019203, 'POST', '/base/baseEmployee/bindTenantAdmin', 'tenant:tenant:tenant:view:unBind', 'BaseEmployeeController', 'thinglinks-base-server', '企业管理员设置及解绑'),
    (698000000000019259, 'POST', '/base/baseEmployee/toExamineTenantAndBindUser', 'tenant:tenant:tenant:toExamine', 'BaseEmployeeController', 'thinglinks-base-server', '审核企业并设置申请人为管理员'),
    (698000000000019260, 'POST', '/system/defTenant/updateStatus', 'tenant:tenant:tenant:toExamine', 'DefTenantController', 'thinglinks-system-server', '企业审核状态'),
    (698000000000019261, 'POST', '/system/defTenant/updateStatus', 'tenant:tenant:tenant:initDataSource', 'DefTenantController', 'thinglinks-system-server', '企业数据源状态'),
    (698000000000019262, 'POST', '/system/defTenant/initData', 'tenant:tenant:tenant:initData', 'DefTenantController', 'thinglinks-system-server', '初始化企业数据'),
    (698000000000019263, 'POST', '/system/defUser/onlineUsers/page', 'tenant:system:online', 'DefUserController', 'thinglinks-system-server', '在线用户分页'),
    (698000000000019264, 'POST', '/system/defUser/onlineUsers/getTokenSignList', 'tenant:system:online', 'DefUserController', 'thinglinks-system-server', '查看在线设备'),
    (698000000000019265, 'POST', '/system/defUser/onlineUsers/logout', 'tenant:system:online:logout', 'DefUserController', 'thinglinks-system-server', '强制注销会话'),
    (698000000000019266, 'POST', '/system/defUser/onlineUsers/kickout', 'tenant:system:online:kickout', 'DefUserController', 'thinglinks-system-server', '强制会话下线'),
    (698000000000019204, 'POST', '/base/extendInterfaceLog/page', 'tenant:ops:interface:log', 'ExtendInterfaceLogController', 'thinglinks-base-server', '接口日志分页'),
    (698000000000019205, 'DELETE', '/base/extendInterfaceLog', 'tenant:ops:interfaces:log:delete', 'ExtendInterfaceLogController', 'thinglinks-base-server', '接口日志删除'),
    (698000000000019206, 'POST', '/base/extendInterfaceLogging/page', 'tenant:ops:interfaces:log:logging', 'ExtendInterfaceLoggingController', 'thinglinks-base-server', '接口记录分页'),
    (698000000000019207, 'DELETE', '/base/extendInterfaceLogging', 'tenant:ops:interfaces:log:logging:delete', 'ExtendInterfaceLoggingController', 'thinglinks-base-server', '接口记录删除'),
    (698000000000019208, 'POST', '/rule/groovyScript/runDirectCompile', 'rule:groovy:ruleGroovyScript:mockDebug', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本模拟调试'),
    (698000000000019209, 'POST', '/mqs/transform/debug', 'rule:groovy:ruleGroovyScript:mockDebug', 'InboundTransformDebugController', 'thinglinks-mqs-server', '脚本模拟调试'),
    (698000000000019217, 'POST', '/card/cardSimOpen/sim-basic-info', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡基本信息'),
    (698000000000019218, 'POST', '/card/cardSimOpen/sim-change-history', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡状态变更历史'),
    (698000000000019219, 'POST', '/card/cardSimOpen/sim-imei', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡绑定IMEI实时信息'),
    (698000000000019220, 'POST', '/card/cardSimOpen/sim-platform-batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询物联卡归属平台信息'),
    (698000000000019221, 'POST', '/card/cardSimOpen/sim-mo-sms-batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询物联卡终端控制上行短信记录'),
    (698000000000019222, 'POST', '/card/cardSimOpen/sim-data-usage-inpool', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡流量池内使用量实时信息'),
    (698000000000019223, 'POST', '/card/cardSimOpen/sim-data-usage', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡本月流量累计使用量'),
    (698000000000019224, 'POST', '/card/cardSimOpen/sim-status', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡状态信息'),
    (698000000000019225, 'POST', '/card/cardSimOpen/sim-session', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡在线信息'),
    (698000000000019226, 'POST', '/card/cardSimOpen/sim-communication-function-status', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡通信功能开通情况'),
    (698000000000019227, 'POST', '/card/cardSimOpen/group-data-usage', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '实时查询群组本月GPRS流量累计使用量'),
    (698000000000019228, 'POST', '/card/cardSimOpen/group-data-margin', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '实时查询群组本月套餐内GPRS流量使用量'),
    (698000000000019229, 'POST', '/card/cardSimOpen/sim-apn-function', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '单卡APN功能开停'),
    (698000000000019230, 'POST', '/card/cardSimOpen/sim-group-by-member', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡归属的群组信息'),
    (698000000000019231, 'POST', '/card/cardSimOpen/sim-gprs-status-reset', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '重置物联卡GPRS上网功能'),
    (698000000000019232, 'POST', '/card/cardSimOpen/limit-group-member-data-usage', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '设置群组成员卡流量池内流量限额'),
    (698000000000019233, 'POST', '/card/cardSimOpen/position-location-message', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡当前附网基站所在的经纬度信息'),
    (698000000000019234, 'POST', '/card/cardSimOpen/district-position-location-message', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡当前实时位置区号信息'),
    (698000000000019235, 'POST', '/card/cardSimOpen/last-position-location', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡的最后上网基站所在的经纬度信息'),
    (698000000000019236, 'POST', '/card/cardSimOpen/location-regeo', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询经纬度对应的语义化地理位置信息'),
    (698000000000019237, 'POST', '/card/cardSimOpen/change-sim-status', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '变更物联卡的状态'),
    (698000000000019238, 'POST', '/card/cardSimOpen/sim-status-batch', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量变更物联卡的状态'),
    (698000000000019239, 'POST', '/card/cardSimOpen/sim-parameter-node-batch', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量变更物联卡的节电参数'),
    (698000000000019240, 'POST', '/card/cardSimOpen/sim-data-margin', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '实时查询物联卡本月套餐内流量使用量'),
    (698000000000019241, 'POST', '/card/cardSimOpen/sim-batch-result', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡业务批量办理结果'),
    (698000000000019242, 'POST', '/card/cardSimOpen/sim-data-usage-daily/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询物联卡某一天GPRS流量使用量'),
    (698000000000019243, 'POST', '/card/cardSimOpen/sim-data-usage-monthly/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询集团客户下所属SIM卡的月数据使用情况'),
    (698000000000019244, 'POST', '/card/cardSimOpen/card-bind-status', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡机卡绑定状态'),
    (698000000000019245, 'POST', '/card/cardSimOpen/sim-communication-function/batch', 'card:sim:cardSimInfo:carrierOperate', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量办理物联卡通信功能开停'),
    (698000000000019246, 'POST', '/card/cardSimOpen/sim-sms-margin', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '实时查询物联卡本月套餐内短信使用量'),
    (698000000000019247, 'POST', '/card/cardSimOpen/sim-sms-usage-monthly/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询物联卡月短信使用情况'),
    (698000000000019248, 'POST', '/card/cardSimOpen/sim-sms-usage-daily/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '批量查询物联卡某一天短信使用量'),
    (698000000000019249, 'POST', '/card/cardSimOpen/sim-mt-sms/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡终端控制下行短信记录'),
    (698000000000019250, 'POST', '/card/cardSimOpen/on-off-status', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询终端开关机信息'),
    (698000000000019251, 'POST', '/card/cardSimOpen/balance-info', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询单卡余额信息'),
    (698000000000019252, 'POST', '/card/cardSimOpen/ec-bill', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询集团客户账单'),
    (698000000000019253, 'POST', '/card/cardSimOpen/last-district-position', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '查询物联卡最后上网位置区号信息'),
    (698000000000019254, 'POST', '/card/cardSimOpen/location/translate/batch', 'card:sim:cardSimInfo:carrierQuery', 'CardSimOpenAnyTenantController', 'thinglinks-card-server', '实现各位置坐标系的经纬度转换'),
    (698000000000019280, 'POST', '/rule/groovyScript/page', 'rule:groovy:ruleGroovyScript', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本分页'),
    (698000000000019281, 'POST', '/rule/groovyScript/query', 'rule:groovy:ruleGroovyScript', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本查询'),
    (698000000000019282, 'GET', '/rule/groovyScript/detail', 'rule:groovy:ruleGroovyScript:view', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019283, 'GET', '/rule/groovyScript/detail', 'rule:groovy:ruleGroovyScript:detail', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019284, 'GET', '/rule/groovyScript/detail', 'rule:groovy:ruleGroovyScript:edit', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019285, 'GET', '/rule/groovyScript/execStat/{id}', 'rule:groovy:ruleGroovyScript:view', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本执行统计'),
    (698000000000019286, 'GET', '/rule/groovyScript/execStat/{id}', 'rule:groovy:ruleGroovyScript:detail', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本执行统计'),
    (698000000000019287, 'GET', '/rule/groovyScript/execStat/{id}', 'rule:groovy:ruleGroovyScript:edit', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本执行统计'),
    (698000000000019288, 'POST', '/rule/groovyScript/saveGroovyScript', 'rule:groovy:ruleGroovyScript:add', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本保存'),
    (698000000000019289, 'POST', '/rule/groovyScript/saveGroovyScript', 'rule:groovy:ruleGroovyScript:copy', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本保存'),
    (698000000000019290, 'PUT', '/rule/groovyScript/updateGroovyScript', 'rule:groovy:ruleGroovyScript:edit', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本修改'),
    (698000000000019291, 'DELETE', '/rule/groovyScript/deleteGroovyScript/{id}', 'rule:groovy:ruleGroovyScript:delete', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本删除'),
    (698000000000019292, 'DELETE', '/rule/groovyScript', 'rule:groovy:ruleGroovyScript:delete', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本批量删除'),
    (698000000000019293, 'POST', '/rule/groovyScript/copy', 'rule:groovy:ruleGroovyScript:copy', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本复制'),
    (698000000000019294, 'POST', '/rule/groovyScript', 'rule:groovy:ruleGroovyScript:add', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本新增'),
    (698000000000019295, 'PUT', '/rule/groovyScript', 'rule:groovy:ruleGroovyScript:edit', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本修改'),
    (698000000000019296, 'GET', '/rule/groovyScript/{id}', 'rule:groovy:ruleGroovyScript:view', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019297, 'GET', '/rule/groovyScript/{id}', 'rule:groovy:ruleGroovyScript:detail', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019298, 'GET', '/rule/groovyScript/{id}', 'rule:groovy:ruleGroovyScript:edit', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本详情'),
    (698000000000019299, 'POST', '/rule/groovyScript/queryIds', 'rule:groovy:ruleGroovyScript:view', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本查询指定脚本'),
    (698000000000019300, 'POST', '/rule/groovyScript/findByIds', 'rule:groovy:ruleGroovyScript:view', 'RuleGroovyScriptController', 'thinglinks-rule-server', '脚本查询指定脚本');

-- 生成可用资源对应的实际规则。未安装模块或未登记的专用资源不会新增授权。
DROP TEMPORARY TABLE IF EXISTS tmp_thinglinks_109_bindings;
CREATE TEMPORARY TABLE tmp_thinglinks_109_bindings AS
SELECT route.*, r.id AS resource_id
FROM tmp_thinglinks_109_routes route JOIN def_resource r ON r.code = BINARY route.resource_code;

-- 只收紧列明的 URI + 方法，对相同 URI 的其他方法保留原配置。
-- 有效的旧映射原样保留；不同权限下的过宽映射在本次事务中更正。
DELETE api FROM def_resource_api api
JOIN tmp_thinglinks_109_routes route ON BINARY route.uri = api.uri AND BINARY route.method = UPPER(api.request_method)
LEFT JOIN tmp_thinglinks_109_bindings wanted ON BINARY wanted.uri = api.uri AND BINARY wanted.method = UPPER(api.request_method)
    AND wanted.resource_id = api.resource_id
WHERE wanted.resource_id IS NULL;

INSERT INTO def_resource_api (id, resource_id, controller, spring_application_name, request_method,
                              name, uri, is_input, created_time, updated_time)
SELECT rule.id, rule.resource_id, rule.controller, rule.service_name, rule.method,
       rule.label, rule.uri, 1, NOW(), NOW()
FROM tmp_thinglinks_109_bindings rule
WHERE NOT EXISTS (
    SELECT 1 FROM def_resource_api api
    WHERE UPPER(api.request_method) = BINARY rule.method AND api.uri = BINARY rule.uri AND api.resource_id = rule.resource_id
);


-- 设备管理页面的两项数据权限取值写反了：“查看本部门数据”实际按本部门及子部门过滤，“查看本部及其子部门数据”反而只看本部门。
-- 按名称和编码更正取值，已勾选这两项的角色从此按界面上看到的含义生效。
UPDATE def_resource
SET data_scope = IF(code = 'link:device:device:dept', '05', '04')
WHERE resource_type = '60'
  AND ((code = 'link:device:device:dept' AND data_scope = '04') OR (code = 'link:device:device:dept:children' AND data_scope = '05'));

-- 保留页面显式设置的默认数据范围；排序用于选择角色已获授权的范围。

COMMIT;
DROP TEMPORARY TABLE tmp_thinglinks_109_new_card_resources;

-- 列出需人工补齐或启用的资源。
SELECT DISTINCT route.resource_code AS missing_or_disabled_resource
FROM tmp_thinglinks_109_routes route
LEFT JOIN def_resource r ON r.code = BINARY route.resource_code AND r.state = 1
WHERE r.id IS NULL ORDER BY route.resource_code;

DROP TEMPORARY TABLE tmp_thinglinks_109_bindings;
DROP TEMPORARY TABLE tmp_thinglinks_109_routes;

-- 3. 菜单及数据范围
-- thinglinks Cloud 默认库 1.5.0。先备份，使用同一 MySQL 会话执行。
-- 来源为社区版种子与 Pro 公共资源配置。只对仍保留旧种子值的字段应用差异。
-- 预置菜单升级 376 项，新增资源 85 项（含 70 项数据范围）。保留已存在的同名资源。
-- 已有企业、用户和业务角色的授权由各部署自行维护。
SET NAMES utf8mb4;
START TRANSACTION;

DROP TEMPORARY TABLE IF EXISTS tmp_109_resource_change;
CREATE TEMPORARY TABLE tmp_109_resource_change (
  id BIGINT PRIMARY KEY, code VARCHAR(255) NOT NULL, parent_id BIGINT,
  before_data_scope VARCHAR(32), after_data_scope VARCHAR(32),
  before_name VARCHAR(255), after_name VARCHAR(255),
  before_redirect VARCHAR(1024), after_redirect VARCHAR(1024),
  before_sort_value INT, after_sort_value INT,
  before_state TINYINT, after_state TINYINT,
  before_tree_grade INT, after_tree_grade INT,
  before_tree_path VARCHAR(1024), after_tree_path VARCHAR(1024)
) DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
INSERT INTO tmp_109_resource_change (id, code, parent_id, before_data_scope, after_data_scope, before_name, after_name, before_redirect, after_redirect, before_sort_value, after_sort_value, before_state, after_state, before_tree_grade, after_tree_grade, before_tree_path, after_tree_path) VALUES
  (139702946697838592, 'tenant:application:resource:edit', 137848577387921414, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/137848577387921414/137848577387921409/', '/137848577387921409/137848577387921414/'),
  (179582070228516864, 'basic:msg:msg:self', 1449734007292952576, NULL, NULL, '查看个人消息', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516865, 'basic:msg:msg:all', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, 1010, 1001, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516866, 'basic:msg:msg:company:children', 1449734007292952576, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516867, 'basic:msg:msg:company', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516868, 'basic:msg:msg:dept', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516869, 'basic:msg:msg:dept:children', 1449734007292952576, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1006, 1004, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (179582070228516870, 'basic:msg:msg:custom', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, 1020, 1007, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (198310764748996609, 'tenant:developer:tools:generator', 198310764748996608, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/'),
  (199848844077301779, 'basic:user:employee:invitation', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (199848844077301787, 'tenant:tenant:tenant:view:unBind', 1461615207515160576, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1461615207515160576/137848577387921408/137848577387921411/', '/137848577387921408/137848577387921411/1461615207515160576/'),
  (201343651610099712, 'tenant:developer:tools:generator:edit', 198310764748996609, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/'),
  (206499429136465920, 'tenant:developer:tools:generator:project', 198310764748996608, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/'),
  (207209017863307265, 'tenant:developer:demo:simple', 207209017863307264, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/207209017863307264/160833820721938437/', '/160833820721938437/207209017863307264/'),
  (207209017863307266, 'tenant:developer:demo:tree', 207209017863307264, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/207209017863307264/160833820721938437/', '/160833820721938437/207209017863307264/'),
  (207209017863307267, 'tenant:developer:demo:m_s', 207209017863307264, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, 0, NULL, NULL, NULL, NULL),
  (207592996529504364, 'tenant:developer:tools:generator:import', 198310764748996609, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/'),
  (207592996529504370, 'tenant:developer:tools:generator:sync', 198310764748996609, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/'),
  (207644798130061312, 'tenant:developer:tools:generator:delete', 198310764748996609, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/'),
  (207644798130061314, 'tenant:developer:tools:generator:preview', 198310764748996609, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/'),
  (207644798130061318, 'tenant:developer:tools:generator:edit:delete', 201343651610099712, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/201343651610099712/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/201343651610099712/'),
  (207644798130061323, 'tenant:developer:tools:generator:edit:edit', 201343651610099712, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/201343651610099712/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/201343651610099712/'),
  (207644798130061325, 'tenant:developer:tools:generator:edit:sync', 201343651610099712, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/201343651610099712/198310764748996609/198310764748996608/160833820721938437/', '/160833820721938437/198310764748996608/198310764748996609/201343651610099712/'),
  (215458769570627601, 'tenant:system:defDict:add', 215458769570627596, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/215458769570627596/143911967403278336/', '/143911967403278336/215458769570627596/'),
  (215458769570627602, 'tenant:system:defDict:edit', 215458769570627596, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/215458769570627596/143911967403278336/', '/143911967403278336/215458769570627596/'),
  (215458769570627603, 'tenant:system:defDict:delete', 215458769570627596, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/215458769570627596/143911967403278336/', '/143911967403278336/215458769570627596/'),
  (215458769570627604, 'tenant:system:defDict:copy', 215458769570627596, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/215458769570627596/143911967403278336/', '/143911967403278336/215458769570627596/'),
  (244177274553761796, 'basic:user:employee:rest:pwd', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (249954310509559812, 'tenant:ops:interfaces:property', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (250025856074776576, 'tenant:ops:interfaces:add', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (250025856074776577, 'tenant:ops:interfaces:edit', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (250025856074776578, 'tenant:ops:interfaces:view', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (250025856074776579, 'tenant:ops:interfaces:delete', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (250025856074776580, 'tenant:ops:interfaces:log:delete', 249954310509559810, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559810/249954310509559808/', '/249954310509559808/249954310509559810/'),
  (250025856074776581, 'tenant:ops:interfaces:log:logging:delete', 249954310509559813, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559813/249954310509559810/249954310509559808/', '/249954310509559808/249954310509559810/249954310509559813/'),
  (250025856074776582, 'tenant:ops:template:add', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (250025856074776583, 'tenant:ops:template:edit', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (250025856074776584, 'tenant:ops:template:delete', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (253596752014213210, 'basic:msg:template:delete', 244034011624636417, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/244034011624636417/1449733521265393664/', '/1449733521265393664/244034011624636417/'),
  (253596752014213212, 'basic:msg:template:import', 244034011624636417, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/244034011624636417/1449733521265393664/', '/1449733521265393664/244034011624636417/'),
  (253596752014213214, 'basic:msg:template:edit', 244034011624636417, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/244034011624636417/1449733521265393664/', '/1449733521265393664/244034011624636417/'),
  (337596429604225076, 'link:device:device:edit', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225074/', '/337596429604225074/'),
  (337596429604225077, 'link:device:device:copy', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225074/', '/337596429604225074/'),
  (337596429604225078, 'link:device:device:delete', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225074/', '/337596429604225074/'),
  (337596429604225079, 'link:device:device:view', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225074/', '/337596429604225074/'),
  (337596429604225201, 'link:product:product:add', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225200/', '/337596429604225200/'),
  (337596429604225202, 'link:product:product:edit', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225200/', '/337596429604225200/'),
  (337596429604225203, 'link:product:product:copy', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225200/', '/337596429604225200/'),
  (337596429604225204, 'link:product:product:delete', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225200/', '/337596429604225200/'),
  (337596429604225205, 'link:product:product:view', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, '/336810613797814274/337596429604225200/', '/337596429604225200/'),
  (379966883274686464, 'rule:engine', 0, NULL, NULL, NULL, NULL, '/engine/engine', '/engine/chained', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (404111325396992012, 'rule:alarm', 0, NULL, NULL, NULL, NULL, '/alarm/alarm', '/alarm/channel', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (432835495441989632, 'link:dashboard', 0, NULL, NULL, NULL, NULL, '/dashboard/dashboard', '/dashboard/assetmap', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (449227912437039104, 'link:ota', 0, NULL, NULL, NULL, NULL, '/ota/ota', '/link/otaUpgrades', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200338, 'link:device:device:self', 337596429604225074, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200339, 'link:device:device:company:children', 337596429604225074, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200340, 'link:device:device:company', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200341, 'link:device:device:dept', 337596429604225074, '04', '05', NULL, NULL, NULL, NULL, 1003, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200342, 'link:device:device:dept:children', 337596429604225074, '05', '04', '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200343, 'link:device:device:all', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (524352044412200344, 'link:device:device:custom', 337596429604225074, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (530857146044657664, 'card:dashboard', 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, 0, NULL, NULL, NULL, NULL),
  (530857146044657665, 'card:dashboard:assetmap', 530857146044657664, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, 0, NULL, NULL, NULL, NULL),
  (530857146044657666, 'card:dashboard:assetStats', 530857146044657664, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, 0, NULL, NULL, NULL, NULL),
  (534637872611628032, 'rule:plugin', 0, NULL, NULL, NULL, NULL, '/plugin/plugin', '/plugin/pluginInstance', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (560359130374723694, 'link:operationMaintenance', 0, NULL, NULL, NULL, NULL, '/operationMaintenance/operationMaintenance', '/operationMaintenance/debug/webSocket', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (560359130374723695, 'link:operationMaintenance:debug', 560359130374723694, NULL, NULL, NULL, NULL, '/operationMaintenance/debug/operationMaintenance/debug', '/operationMaintenance/debug/webSocket', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (571418731291661313, 'link:operationMaintenance:cacert', 560359130374723694, NULL, NULL, NULL, NULL, '/link/cacert/link/cacert', '/link/cacert/caCertLicense', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (642255472290591744, 'link:operationMaintenance:accessControl', 560359130374723694, NULL, NULL, NULL, NULL, '/operationMaintenance/accessControl', '/accessControl/deviceAclRule', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (642280108223021129, 'link:accessControl:deviceAclRule:add', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/642255472290591744/642280108223021128/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (642280108223021130, 'link:accessControl:deviceAclRule:edit', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/642255472290591744/642280108223021128/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (642280108223021131, 'link:accessControl:deviceAclRule:copy', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/642255472290591744/642280108223021128/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (642280108223021132, 'link:accessControl:deviceAclRule:delete', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/642255472290591744/642280108223021128/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (642280108223021133, 'link:accessControl:deviceAclRule:view', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/642255472290591744/642280108223021128/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (644799291226148865, 'link:group', 0, NULL, NULL, NULL, NULL, '/group/group', '/group/deviceGroup', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (648629628960583827, 'link:cacert:caCertLicense:add', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (648629628960583829, 'link:cacert:caCertLicense:copy', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (648629628960583830, 'link:cacert:caCertLicense:delete', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (648629628960583831, 'link:cacert:caCertLicense:view', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000000130, 'video:sip:config', 660000000000000240, NULL, NULL, 'SIP接入配置', '国标接入', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000240, 'video:sip', 0, NULL, NULL, 'SIP服务配置', '服务配置', '/video/sip/config', '/sip/config', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000242, 'video:sip:nodes', 660000000000000240, NULL, NULL, NULL, NULL, NULL, NULL, 20, 30, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000250, 'video:sip:config:self', 660000000000000130, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000251, 'video:sip:config:all', 660000000000000130, NULL, NULL, '查看全部', '查看全部数据', NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000252, 'video:sip:config:company:children', 660000000000000130, NULL, NULL, '查看本单位及子级', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000253, 'video:sip:config:company', 660000000000000130, NULL, NULL, '查看本单位', '查看本单位数据', NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000254, 'video:sip:config:dept:children', 660000000000000130, NULL, NULL, '查看本部门及子级', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000255, 'video:sip:config:dept', 660000000000000130, NULL, NULL, '查看本部门', '查看本部门数据', NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000000256, 'video:sip:config:custom', 660000000000000130, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001001, 'video:device:live:self', 660000000000000011, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001002, 'video:device:live:all', 660000000000000011, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001003, 'video:device:live:company:children', 660000000000000011, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001004, 'video:device:live:company', 660000000000000011, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001005, 'video:device:live:dept:children', 660000000000000011, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001006, 'video:device:live:dept', 660000000000000011, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001007, 'video:device:live:custom', 660000000000000011, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000011/'),
  (660000000000001011, 'video:device:info:self', 660000000000000020, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001012, 'video:device:info:all', 660000000000000020, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001013, 'video:device:info:company:children', 660000000000000020, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001014, 'video:device:info:company', 660000000000000020, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001015, 'video:device:info:dept:children', 660000000000000020, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001016, 'video:device:info:dept', 660000000000000020, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001017, 'video:device:info:custom', 660000000000000020, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000020/'),
  (660000000000001021, 'video:device:group:self', 660000000000000038, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001022, 'video:device:group:all', 660000000000000038, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001023, 'video:device:group:company:children', 660000000000000038, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001024, 'video:device:group:company', 660000000000000038, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001025, 'video:device:group:dept:children', 660000000000000038, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001026, 'video:device:group:dept', 660000000000000038, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001027, 'video:device:group:custom', 660000000000000038, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000038/'),
  (660000000000001031, 'video:media:server:self', 660000000000000051, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001032, 'video:media:server:all', 660000000000000051, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001033, 'video:media:server:company:children', 660000000000000051, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001034, 'video:media:server:company', 660000000000000051, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001035, 'video:media:server:dept:children', 660000000000000051, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001036, 'video:media:server:dept', 660000000000000051, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001037, 'video:media:server:custom', 660000000000000051, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000051/'),
  (660000000000001041, 'video:media:proxy:self', 660000000000000061, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001042, 'video:media:proxy:all', 660000000000000061, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001043, 'video:media:proxy:company:children', 660000000000000061, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001044, 'video:media:proxy:company', 660000000000000061, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001045, 'video:media:proxy:dept:children', 660000000000000061, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001046, 'video:media:proxy:dept', 660000000000000061, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001047, 'video:media:proxy:custom', 660000000000000061, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000061/'),
  (660000000000001051, 'video:media:push:self', 660000000000000071, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001052, 'video:media:push:all', 660000000000000071, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001053, 'video:media:push:company:children', 660000000000000071, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001054, 'video:media:push:company', 660000000000000071, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001055, 'video:media:push:dept:children', 660000000000000071, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001056, 'video:media:push:dept', 660000000000000071, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001057, 'video:media:push:custom', 660000000000000071, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000050/', '/660000000000000050/660000000000000071/'),
  (660000000000001061, 'video:record:plan:self', 660000000000000081, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001062, 'video:record:plan:all', 660000000000000081, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001063, 'video:record:plan:company:children', 660000000000000081, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001064, 'video:record:plan:company', 660000000000000081, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001065, 'video:record:plan:dept:children', 660000000000000081, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001066, 'video:record:plan:dept', 660000000000000081, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001067, 'video:record:plan:custom', 660000000000000081, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000080/', '/660000000000000080/660000000000000081/'),
  (660000000000001071, 'video:platform:info:self', 660000000000000091, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001072, 'video:platform:info:all', 660000000000000091, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001073, 'video:platform:info:company:children', 660000000000000091, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001074, 'video:platform:info:company', 660000000000000091, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001075, 'video:platform:info:dept:children', 660000000000000091, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001076, 'video:platform:info:dept', 660000000000000091, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001077, 'video:platform:info:custom', 660000000000000091, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000090/', '/660000000000000090/660000000000000091/'),
  (660000000000001081, 'video:gateway:mapping:self', 660000000000000111, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001082, 'video:gateway:mapping:all', 660000000000000111, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001083, 'video:gateway:mapping:company:children', 660000000000000111, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001084, 'video:gateway:mapping:company', 660000000000000111, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001085, 'video:gateway:mapping:dept:children', 660000000000000111, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001086, 'video:gateway:mapping:dept', 660000000000000111, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001087, 'video:gateway:mapping:custom', 660000000000000111, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000110/', '/660000000000000110/660000000000000111/'),
  (660000000000001101, 'video:device:alarm:ds:self', 660000000000000210, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001102, 'video:device:alarm:ds:all', 660000000000000210, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001103, 'video:device:alarm:ds:company:children', 660000000000000210, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001104, 'video:device:alarm:ds:company', 660000000000000210, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001105, 'video:device:alarm:ds:dept:children', 660000000000000210, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001106, 'video:device:alarm:ds:dept', 660000000000000210, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001107, 'video:device:alarm:ds:custom', 660000000000000210, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000210/'),
  (660000000000001111, 'video:device:alarm:subscription:self', 660000000000000220, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000001112, 'video:device:alarm:subscription:all', 660000000000000220, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000001113, 'video:device:alarm:subscription:company:children', 660000000000000220, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000001114, 'video:device:alarm:subscription:company', 660000000000000220, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000001115, 'video:device:alarm:subscription:dept:children', 660000000000000220, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000001116, 'video:device:alarm:subscription:dept', 660000000000000220, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000001117, 'video:device:alarm:subscription:custom', 660000000000000220, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/660000000000000010/', '/660000000000000010/660000000000000220/'),
  (660000000000002001, 'link:product:product:self', 337596429604225200, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002002, 'link:product:product:all', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002003, 'link:product:product:company:children', 337596429604225200, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002004, 'link:product:product:company', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002005, 'link:product:product:dept:children', 337596429604225200, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002006, 'link:product:product:dept', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002007, 'link:product:product:custom', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 0, 1, '/', '/337596429604225200/'),
  (660000000000002011, 'link:otaUpgrades:self', 450279685503320082, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002012, 'link:otaUpgrades:all', 450279685503320082, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002013, 'link:otaUpgrades:company:children', 450279685503320082, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002014, 'link:otaUpgrades:company', 450279685503320082, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002015, 'link:otaUpgrades:dept:children', 450279685503320082, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002016, 'link:otaUpgrades:dept', 450279685503320082, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002017, 'link:otaUpgrades:custom', 450279685503320082, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320082/'),
  (660000000000002021, 'link:otaUpgradeTasks:self', 450279685503320136, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002022, 'link:otaUpgradeTasks:all', 450279685503320136, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002023, 'link:otaUpgradeTasks:company:children', 450279685503320136, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002024, 'link:otaUpgradeTasks:company', 450279685503320136, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002025, 'link:otaUpgradeTasks:dept:children', 450279685503320136, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002026, 'link:otaUpgradeTasks:dept', 450279685503320136, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002027, 'link:otaUpgradeTasks:custom', 450279685503320136, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/449227912437039104/', '/449227912437039104/450279685503320136/'),
  (660000000000002031, 'link:group:deviceGroup:self', 642256043521245289, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002032, 'link:group:deviceGroup:all', 642256043521245289, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002033, 'link:group:deviceGroup:company:children', 642256043521245289, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002034, 'link:group:deviceGroup:company', 642256043521245289, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002035, 'link:group:deviceGroup:dept:children', 642256043521245289, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002036, 'link:group:deviceGroup:dept', 642256043521245289, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002037, 'link:group:deviceGroup:custom', 642256043521245289, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/644799291226148865/', '/644799291226148865/642256043521245289/'),
  (660000000000002041, 'link:accessControl:deviceAclRule:self', 642280108223021128, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002042, 'link:accessControl:deviceAclRule:all', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002043, 'link:accessControl:deviceAclRule:company:children', 642280108223021128, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002044, 'link:accessControl:deviceAclRule:company', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002045, 'link:accessControl:deviceAclRule:dept:children', 642280108223021128, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002046, 'link:accessControl:deviceAclRule:dept', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002047, 'link:accessControl:deviceAclRule:custom', 642280108223021128, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 2, 3, '/560359130374723694/642255472290591744/', '/560359130374723694/642255472290591744/642280108223021128/'),
  (660000000000002051, 'link:cacert:caCertLicense:self', 648629628960583826, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002052, 'link:cacert:caCertLicense:all', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002053, 'link:cacert:caCertLicense:company:children', 648629628960583826, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002054, 'link:cacert:caCertLicense:company', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002055, 'link:cacert:caCertLicense:dept:children', 648629628960583826, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002056, 'link:cacert:caCertLicense:dept', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002057, 'link:cacert:caCertLicense:custom', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 2, 3, '/560359130374723694/571418731291661313/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (660000000000002061, 'rule:engine:chained:self', 379966883274686465, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002062, 'rule:engine:chained:all', 379966883274686465, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000002063, 'rule:engine:chained:company:children', 379966883274686465, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002064, 'rule:engine:chained:company', 379966883274686465, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002065, 'rule:engine:chained:dept:children', 379966883274686465, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002066, 'rule:engine:chained:dept', 379966883274686465, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002067, 'rule:engine:chained:custom', 379966883274686465, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686465/'),
  (660000000000002071, 'rule:engine:linkage:self', 379966883274686466, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002072, 'rule:engine:linkage:all', 379966883274686466, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002073, 'rule:engine:linkage:company:children', 379966883274686466, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002074, 'rule:engine:linkage:company', 379966883274686466, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002075, 'rule:engine:linkage:dept:children', 379966883274686466, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002076, 'rule:engine:linkage:dept', 379966883274686466, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002077, 'rule:engine:linkage:custom', 379966883274686466, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/379966883274686466/'),
  (660000000000002081, 'rule:alarm:channel:self', 404111325396992013, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002082, 'rule:alarm:channel:all', 404111325396992013, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002083, 'rule:alarm:channel:company:children', 404111325396992013, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002084, 'rule:alarm:channel:company', 404111325396992013, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002085, 'rule:alarm:channel:dept:children', 404111325396992013, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002086, 'rule:alarm:channel:dept', 404111325396992013, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002087, 'rule:alarm:channel:custom', 404111325396992013, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992013/'),
  (660000000000002091, 'rule:alarm:list:self', 404111325396992014, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002092, 'rule:alarm:list:all', 404111325396992014, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002093, 'rule:alarm:list:company:children', 404111325396992014, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002094, 'rule:alarm:list:company', 404111325396992014, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002095, 'rule:alarm:list:dept:children', 404111325396992014, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002096, 'rule:alarm:list:dept', 404111325396992014, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002097, 'rule:alarm:list:custom', 404111325396992014, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992014/'),
  (660000000000002101, 'rule:alarm:record:self', 404111325396992015, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002102, 'rule:alarm:record:all', 404111325396992015, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000002103, 'rule:alarm:record:company:children', 404111325396992015, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002104, 'rule:alarm:record:company', 404111325396992015, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002105, 'rule:alarm:record:dept:children', 404111325396992015, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002106, 'rule:alarm:record:dept', 404111325396992015, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002107, 'rule:alarm:record:custom', 404111325396992015, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/404111325396992012/', '/404111325396992012/404111325396992015/'),
  (660000000000002111, 'rule:plugin:pluginInfo:self', 534644774624075860, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002112, 'rule:plugin:pluginInfo:all', 534644774624075860, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002113, 'rule:plugin:pluginInfo:company:children', 534644774624075860, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002114, 'rule:plugin:pluginInfo:company', 534644774624075860, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002115, 'rule:plugin:pluginInfo:dept:children', 534644774624075860, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002116, 'rule:plugin:pluginInfo:dept', 534644774624075860, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002117, 'rule:plugin:pluginInfo:custom', 534644774624075860, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/534644774624075860/'),
  (660000000000002121, 'rule:plugin:pluginInstance:self', 532798733255731280, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002122, 'rule:plugin:pluginInstance:all', 532798733255731280, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002123, 'rule:plugin:pluginInstance:company:children', 532798733255731280, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002124, 'rule:plugin:pluginInstance:company', 532798733255731280, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002125, 'rule:plugin:pluginInstance:dept:children', 532798733255731280, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002126, 'rule:plugin:pluginInstance:dept', 532798733255731280, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002127, 'rule:plugin:pluginInstance:custom', 532798733255731280, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/534637872611628032/', '/534637872611628032/532798733255731280/'),
  (660000000000002131, 'rule:groovy:ruleGroovyScript:self', 610601430171725915, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000002132, 'rule:groovy:ruleGroovyScript:all', 610601430171725915, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000002133, 'rule:groovy:ruleGroovyScript:company:children', 610601430171725915, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000002134, 'rule:groovy:ruleGroovyScript:company', 610601430171725915, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000002135, 'rule:groovy:ruleGroovyScript:dept:children', 610601430171725915, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000002136, 'rule:groovy:ruleGroovyScript:dept', 610601430171725915, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000002137, 'rule:groovy:ruleGroovyScript:custom', 610601430171725915, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, 1, 2, '/379966883274686464/', '/379966883274686464/610601430171725915/'),
  (660000000000003001, 'basic:user:org:self', 1449738119237599232, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003002, 'basic:user:org:all', 1449738119237599232, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003003, 'basic:user:org:company:children', 1449738119237599232, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003004, 'basic:user:org:company', 1449738119237599232, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003005, 'basic:user:org:dept:children', 1449738119237599232, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003006, 'basic:user:org:dept', 1449738119237599232, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003007, 'basic:user:org:custom', 1449738119237599232, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449738119237599232/1449732267470487552/', '/1449732267470487552/1449738119237599232/'),
  (660000000000003008, 'basic:user:employee:self', 1449738581135327232, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003009, 'basic:user:employee:all', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003010, 'basic:user:employee:company:children', 1449738581135327232, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003011, 'basic:user:employee:company', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003012, 'basic:user:employee:dept:children', 1449738581135327232, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003013, 'basic:user:employee:dept', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003014, 'basic:user:employee:custom', 1449738581135327232, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449738581135327232/1449732267470487552/', '/1449732267470487552/1449738581135327232/'),
  (660000000000003015, 'basic:system:role:self', 1449734450995789824, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003016, 'basic:system:role:all', 1449734450995789824, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003017, 'basic:system:role:company:children', 1449734450995789824, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003018, 'basic:system:role:company', 1449734450995789824, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003019, 'basic:system:role:dept:children', 1449734450995789824, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003020, 'basic:system:role:dept', 1449734450995789824, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003021, 'basic:system:role:custom', 1449734450995789824, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449734450995789824/144313439471271947/', '/144313439471271947/1449734450995789824/'),
  (660000000000003022, 'basic:system:webLog:self', 1449734944434683904, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003023, 'basic:system:webLog:all', 1449734944434683904, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003024, 'basic:system:webLog:company:children', 1449734944434683904, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003025, 'basic:system:webLog:company', 1449734944434683904, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003026, 'basic:system:webLog:dept:children', 1449734944434683904, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003027, 'basic:system:webLog:dept', 1449734944434683904, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003028, 'basic:system:webLog:custom', 1449734944434683904, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449734944434683904/144313439471271947/', '/144313439471271947/1449734944434683904/'),
  (660000000000003029, 'basic:system:loginLog:self', 1449735103088427008, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003030, 'basic:system:loginLog:all', 1449735103088427008, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003031, 'basic:system:loginLog:company:children', 1449735103088427008, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003032, 'basic:system:loginLog:company', 1449735103088427008, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003033, 'basic:system:loginLog:dept:children', 1449735103088427008, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003034, 'basic:system:loginLog:dept', 1449735103088427008, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000003035, 'basic:system:loginLog:custom', 1449735103088427008, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449735103088427008/144313439471271947/', '/144313439471271947/1449735103088427008/'),
  (660000000000004001, 'tenant:tenant:datasourceConfig:self', 137848577387921410, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004002, 'tenant:tenant:datasourceConfig:all', 137848577387921410, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004003, 'tenant:tenant:datasourceConfig:company:children', 137848577387921410, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004004, 'tenant:tenant:datasourceConfig:company', 137848577387921410, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004005, 'tenant:tenant:datasourceConfig:dept:children', 137848577387921410, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004006, 'tenant:tenant:datasourceConfig:dept', 137848577387921410, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004007, 'tenant:tenant:datasourceConfig:custom', 137848577387921410, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/137848577387921410/137848577387921408/', '/137848577387921408/137848577387921410/'),
  (660000000000004008, 'tenant:tenant:tenant:self', 137848577387921411, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004009, 'tenant:tenant:tenant:all', 137848577387921411, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004010, 'tenant:tenant:tenant:company:children', 137848577387921411, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004011, 'tenant:tenant:tenant:company', 137848577387921411, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004012, 'tenant:tenant:tenant:dept:children', 137848577387921411, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004013, 'tenant:tenant:tenant:dept', 137848577387921411, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004014, 'tenant:tenant:tenant:custom', 137848577387921411, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/137848577387921411/137848577387921408/', '/137848577387921408/137848577387921411/'),
  (660000000000004015, 'tenant:tenant:user:self', 137848577387921412, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004016, 'tenant:tenant:user:all', 137848577387921412, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004017, 'tenant:tenant:user:company:children', 137848577387921412, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004018, 'tenant:tenant:user:company', 137848577387921412, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004019, 'tenant:tenant:user:dept:children', 137848577387921412, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004020, 'tenant:tenant:user:dept', 137848577387921412, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004021, 'tenant:tenant:user:custom', 137848577387921412, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/137848577387921412/137848577387921408/', '/137848577387921408/137848577387921412/'),
  (660000000000004022, 'tenant:system:dict:self', 1449391740313141248, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004023, 'tenant:system:dict:all', 1449391740313141248, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004024, 'tenant:system:dict:company:children', 1449391740313141248, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004025, 'tenant:system:dict:company', 1449391740313141248, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004026, 'tenant:system:dict:dept:children', 1449391740313141248, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004027, 'tenant:system:dict:dept', 1449391740313141248, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004028, 'tenant:system:dict:custom', 1449391740313141248, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/1449391740313141248/143911967403278336/', '/143911967403278336/1449391740313141248/'),
  (660000000000004029, 'tenant:ops:interfaces:self', 249954310509559809, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004030, 'tenant:ops:interfaces:all', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000004031, 'tenant:ops:interfaces:company:children', 249954310509559809, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004032, 'tenant:ops:interfaces:company', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004033, 'tenant:ops:interfaces:dept:children', 249954310509559809, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004034, 'tenant:ops:interfaces:dept', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004035, 'tenant:ops:interfaces:custom', 249954310509559809, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/249954310509559809/249954310509559808/', '/249954310509559808/249954310509559809/'),
  (660000000000004036, 'tenant:ops:template:self', 249954310509559811, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (660000000000004037, 'tenant:ops:template:all', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, 999, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (660000000000004038, 'tenant:ops:template:company:children', 249954310509559811, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (660000000000004039, 'tenant:ops:template:company', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (660000000000004040, 'tenant:ops:template:dept:children', 249954310509559811, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (660000000000004041, 'tenant:ops:template:dept', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (660000000000004042, 'tenant:ops:template:custom', 249954310509559811, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, '/249954310509559811/249954310509559808/', '/249954310509559808/249954310509559811/'),
  (1460436856054218752, 'basic:msg:msg:edit', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (1460436934051495936, 'basic:msg:msg:delete', 1449734007292952576, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '/1449734007292952576/1449733521265393664/', '/1449733521265393664/1449734007292952576/'),
  (1900000000000000200, 'rule:integration:datasource:self', 1900000000000000002, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000201, 'rule:integration:datasource:all', 1900000000000000002, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000202, 'rule:integration:datasource:company:children', 1900000000000000002, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000203, 'rule:integration:datasource:company', 1900000000000000002, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000204, 'rule:integration:datasource:dept:children', 1900000000000000002, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000205, 'rule:integration:datasource:dept', 1900000000000000002, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000206, 'rule:integration:datasource:custom', 1900000000000000002, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000210, 'rule:integration:bridge:self', 1900000000000000003, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000211, 'rule:integration:bridge:all', 1900000000000000003, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000212, 'rule:integration:bridge:company:children', 1900000000000000003, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000213, 'rule:integration:bridge:company', 1900000000000000003, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000214, 'rule:integration:bridge:dept:children', 1900000000000000003, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000215, 'rule:integration:bridge:dept', 1900000000000000003, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000216, 'rule:integration:bridge:custom', 1900000000000000003, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000220, 'rule:integration:subscription:self', 1900000000000000005, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000221, 'rule:integration:subscription:all', 1900000000000000005, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000222, 'rule:integration:subscription:company:children', 1900000000000000005, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000223, 'rule:integration:subscription:company', 1900000000000000005, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000224, 'rule:integration:subscription:dept:children', 1900000000000000005, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000225, 'rule:integration:subscription:dept', 1900000000000000005, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000226, 'rule:integration:subscription:custom', 1900000000000000005, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000230, 'rule:integration:log:self', 1900000000000000006, NULL, NULL, '查看个人', '查看个人数据', NULL, NULL, 1000, 1006, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000231, 'rule:integration:log:all', 1900000000000000006, NULL, NULL, NULL, NULL, NULL, NULL, 1005, 1001, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000232, 'rule:integration:log:company:children', 1900000000000000006, NULL, NULL, '查看本单位其子单位数据', '查看本单位及子单位数据', NULL, NULL, 1001, 1002, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000233, 'rule:integration:log:company', 1900000000000000006, NULL, NULL, NULL, NULL, NULL, NULL, 1002, 1003, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000234, 'rule:integration:log:dept:children', 1900000000000000006, NULL, NULL, '查看本部及其子部门数据', '查看本部门及子部门数据', NULL, NULL, 1003, 1004, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000235, 'rule:integration:log:dept', 1900000000000000006, NULL, NULL, NULL, NULL, NULL, NULL, 1004, 1005, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000000236, 'rule:integration:log:custom', 1900000000000000006, NULL, NULL, NULL, NULL, NULL, NULL, 1006, 1007, NULL, NULL, NULL, NULL, NULL, NULL),
  (1900000000000040002, 'link:product:product:publish', 337596429604225200, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 1, NULL, NULL),
  (1921000000000020001, 'link:cacert:caCertLicense:revoke', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (1921000000000020002, 'link:cacert:caCertLicense:downloadPack', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (1921000000000020003, 'link:cacert:caCertLicense:impact', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/'),
  (1921000000000020004, 'link:cacert:caCertLicense:sslTest', 648629628960583826, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 2, 3, '/571418731291661313/648629628960583826/', '/560359130374723694/571418731291661313/648629628960583826/');

UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`data_scope` = IF(NOT (s.before_data_scope <=> s.after_data_scope), s.after_data_scope, r.`data_scope`)
WHERE (NOT (s.before_data_scope <=> s.after_data_scope))
  AND ((s.before_data_scope <=> s.after_data_scope) OR (BINARY r.`data_scope` <=> BINARY s.before_data_scope));
UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`name` = IF(NOT (s.before_name <=> s.after_name), s.after_name, r.`name`)
WHERE (NOT (s.before_name <=> s.after_name))
  AND ((s.before_name <=> s.after_name) OR (BINARY r.`name` <=> BINARY s.before_name));
UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`redirect` = IF(NOT (s.before_redirect <=> s.after_redirect), s.after_redirect, r.`redirect`)
WHERE (NOT (s.before_redirect <=> s.after_redirect))
  AND ((s.before_redirect <=> s.after_redirect) OR (BINARY r.`redirect` <=> BINARY s.before_redirect));
UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`sort_value` = IF(NOT (s.before_sort_value <=> s.after_sort_value), s.after_sort_value, r.`sort_value`)
WHERE (NOT (s.before_sort_value <=> s.after_sort_value))
  AND ((s.before_sort_value <=> s.after_sort_value) OR (r.`sort_value` <=> s.before_sort_value));
UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`state` = IF(NOT (s.before_state <=> s.after_state), s.after_state, r.`state`)
WHERE (NOT (s.before_state <=> s.after_state))
  AND ((s.before_state <=> s.after_state) OR (r.`state` <=> s.before_state));
UPDATE def_resource r JOIN tmp_109_resource_change s
  ON r.id = s.id AND BINARY r.code = BINARY s.code AND r.parent_id <=> s.parent_id
SET r.`tree_path` = IF(NOT (s.before_tree_path <=> s.after_tree_path), s.after_tree_path, r.`tree_path`), r.`tree_grade` = IF(NOT (s.before_tree_grade <=> s.after_tree_grade), s.after_tree_grade, r.`tree_grade`)
WHERE (NOT (s.before_tree_path <=> s.after_tree_path) OR NOT (s.before_tree_grade <=> s.after_tree_grade))
  AND ((s.before_tree_path <=> s.after_tree_path) OR (BINARY r.`tree_path` <=> BINARY s.before_tree_path)) AND ((s.before_tree_grade <=> s.after_tree_grade) OR (r.`tree_grade` <=> s.before_tree_grade));
DROP TEMPORARY TABLE tmp_109_resource_change;

-- 大屏可视化是独立的前端工程，控制台里没有对应页面，但大屏的接口都绑定在这两项资源上，停用后所有账号都打不开大屏。
-- 早期的升级脚本曾误将它们停用，这里恢复为启用；已经升级过的环境重新执行本文件即可。
UPDATE def_resource SET state = 1
WHERE state = 0
  AND ((id = 361593919420497920 AND code = BINARY 'view:project:project')
    OR (id = 361593919420497921 AND code = BINARY 'view:project:template'));

-- 新资源要求所属应用和父资源已存在。相同编码或主键发生冲突时保留部署侧记录。
DROP TEMPORARY TABLE IF EXISTS tmp_109_resource_new;
CREATE TEMPORARY TABLE tmp_109_resource_new LIKE def_resource;
INSERT INTO tmp_109_resource_new (`id`, `application_id`, `code`, `name`, `resource_type`, `parent_id`, `open_with`, `describe_`, `path`, `component`, `link`, `redirect`, `icon`, `is_hidden`, `is_general`, `state`, `sort_value`, `sub_group`, `field_is_secret`, `field_is_edit`, `data_scope`, `custom_class`, `is_def`, `tree_path`, `tree_grade`, `meta_json`) VALUES
  (670000000000000001, 805501698853854208, 'ai:chat', '工作台', '20', 0, '01', '', '/ai/chat', '/ai/chat/index', '', '', 'ant-design:comment-outlined', 0, 0, 0, 10, '', 0, 1, '', '', 0, '/', 0, ''),
  (670000000000000002, 805501698853854208, 'ai:dashboard', '仪表盘', '20', 0, '01', '', '/ai/dashboard', '/ai/dashboard/index', '', '', 'ant-design:dashboard-outlined', 0, 0, 0, 1, '', 0, 1, '', '', 0, '/', 0, ''),
  (660000000000000088, 403369958207127552, 'video:record:playback', '录像回放', '20', 660000000000000080, '01', '', '/record/videoRecordPlayback', '/video/record/playback/index', '', '', 'ant-design:play-circle-outlined', 0, 0, 1, 20, '', 0, 1, '', '', 0, '/660000000000000080/', 1, '{}'),
  (660000000000000241, 403369958207127552, 'video:sip:protocols', '接入协议', '20', 660000000000000240, '01', '', '/sip/protocols', '/video/sip/protocols/index', '', '', 'ant-design:deployment-unit-outlined', 0, 0, 1, 20, '', 0, 1, '', '', 0, '/660000000000000240/', 1, '{}'),
  (670000000000000201, 805501698853854208, 'ai:chat:add', '新建会话', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000202, 805501698853854208, 'ai:chat:send', '发送', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 2, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000203, 805501698853854208, 'ai:chat:edit', '重命名', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 3, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000204, 805501698853854208, 'ai:chat:delete', '删除', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 4, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000205, 805501698853854208, 'ai:chat:model', '切换模型', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 5, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000206, 805501698853854208, 'ai:chat:attach', '上传附件', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 6, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000207, 805501698853854208, 'ai:chat:export', '分享导出', '40', 670000000000000001, '01', '', '', '', NULL, '', '', 0, 0, 1, 7, '', 0, 1, NULL, NULL, NULL, '/670000000000000001/', 1, '{}'),
  (670000000000000301, 805501698853854208, 'ai:dashboard:audit', '查看全部会话', '40', 670000000000000002, '01', '', '', '', NULL, '', '', 0, 0, 1, 1, '', 0, 1, NULL, NULL, NULL, '/670000000000000002/', 1, '{}'),
  (670000000000001001, 805501698853854208, 'ai:chat:ds:self', '查看个人数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1006, '', 0, 1, '06', '', 1, '/670000000000000001/', 1, ''),
  (670000000000001002, 805501698853854208, 'ai:chat:ds:company:children', '查看本单位及子单位数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1002, '', 0, 1, '02', '', 0, '/670000000000000001/', 1, ''),
  (670000000000001003, 805501698853854208, 'ai:chat:ds:company', '查看本单位数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1003, '', 0, 1, '03', '', 0, '/670000000000000001/', 1, ''),
  (670000000000001004, 805501698853854208, 'ai:chat:ds:all', '查看全部数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1001, '', 0, 1, '01', '', 0, '/670000000000000001/', 1, ''),
  (670000000000002001, 805501698853854208, 'ai:dashboard:ds:self', '查看个人数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1006, '', 0, 1, '06', '', 1, '/670000000000000002/', 1, ''),
  (670000000000002002, 805501698853854208, 'ai:dashboard:ds:company:children', '查看本单位及子单位数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1002, '', 0, 1, '02', '', 0, '/670000000000000002/', 1, ''),
  (670000000000002003, 805501698853854208, 'ai:dashboard:ds:company', '查看本单位数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1003, '', 0, 1, '03', '', 0, '/670000000000000002/', 1, ''),
  (670000000000002004, 805501698853854208, 'ai:dashboard:ds:all', '查看全部数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1001, '', 0, 1, '01', '', 0, '/670000000000000002/', 1, ''),
  (698000000001910057, 805501698853854208, 'ai:chat:ds:dept:children', '查看本部门及子部门数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1004, '', 0, 1, '04', '', 0, '/670000000000000001/', 1, ''),
  (698000000001910058, 805501698853854208, 'ai:chat:ds:dept', '查看本部门数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1005, '', 0, 1, '05', '', 0, '/670000000000000001/', 1, ''),
  (698000000001910059, 805501698853854208, 'ai:chat:ds:custom', '查看自定义的数据', '60', 670000000000000001, '01', '', '', '', '', '', '', 0, 0, 1, 1007, '', 0, 1, '07', '', 0, '/670000000000000001/', 1, ''),
  (698000000001910060, 805501698853854208, 'ai:dashboard:ds:dept:children', '查看本部门及子部门数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1004, '', 0, 1, '04', '', 0, '/670000000000000002/', 1, ''),
  (698000000001910061, 805501698853854208, 'ai:dashboard:ds:dept', '查看本部门数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1005, '', 0, 1, '05', '', 0, '/670000000000000002/', 1, ''),
  (698000000001910062, 805501698853854208, 'ai:dashboard:ds:custom', '查看自定义的数据', '60', 670000000000000002, '01', '', '', '', '', '', '', 0, 0, 1, 1007, '', 0, 1, '07', '', 0, '/670000000000000002/', 1, ''),
  (698000000000019101, 343406236160491520, 'card:sim:cardSimInfo:carrierQuery', '查询运营商数据', '40', 512458962140598391, '01', '', '', '', '', '', '', 0, 0, 1, 1, '', 0, 1, '', '', 0, '/512458987910403072/512458962140598391/', 2, '{}'),
  (698000000000019102, 343406236160491520, 'card:sim:cardSimInfo:carrierOperate', '变更运营商业务', '40', 512458962140598391, '01', '', '', '', '', '', '', 0, 0, 1, 1, '', 0, 1, '', '', 0, '/512458987910403072/512458962140598391/', 2, '{}'),
  (698000000001910001, 3, 'link:product:product:quick:self', '查看个人数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910002, 3, 'link:product:product:quick:company:children', '查看本单位及子单位数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910003, 3, 'link:product:product:quick:company', '查看本单位数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910004, 3, 'link:product:product:quick:dept:children', '查看本部门及子部门数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910005, 3, 'link:product:product:quick:dept', '查看本部门数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910006, 3, 'link:product:product:quick:all', '查看全部数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910007, 3, 'link:product:product:quick:custom', '查看自定义的数据', '60', 376804833862090752, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/337596429604225200/376804833862090752/', 2, ''),
  (698000000001910008, 3, 'link:dashboard:assetmap:self', '查看个人数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910009, 3, 'link:dashboard:assetmap:company:children', '查看本单位及子单位数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910010, 3, 'link:dashboard:assetmap:company', '查看本单位数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910011, 3, 'link:dashboard:assetmap:dept:children', '查看本部门及子部门数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910012, 3, 'link:dashboard:assetmap:dept', '查看本部门数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910013, 3, 'link:dashboard:assetmap:all', '查看全部数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910014, 3, 'link:dashboard:assetmap:custom', '查看自定义的数据', '60', 432835495441989633, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/432835495441989632/432835495441989633/', 2, ''),
  (698000000001910015, 3, 'link:dashboard:assetStats:self', '查看个人数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910016, 3, 'link:dashboard:assetStats:company:children', '查看本单位及子单位数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910017, 3, 'link:dashboard:assetStats:company', '查看本单位数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910018, 3, 'link:dashboard:assetStats:dept:children', '查看本部门及子部门数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910019, 3, 'link:dashboard:assetStats:dept', '查看本部门数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910020, 3, 'link:dashboard:assetStats:all', '查看全部数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910021, 3, 'link:dashboard:assetStats:custom', '查看自定义的数据', '60', 435930809652740097, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/432835495441989632/435930809652740097/', 2, ''),
  (698000000001910036, 403369958207127552, 'video:record:playback:self', '查看个人数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910037, 403369958207127552, 'video:record:playback:company:children', '查看本单位及子单位数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910038, 403369958207127552, 'video:record:playback:company', '查看本单位数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910039, 403369958207127552, 'video:record:playback:dept:children', '查看本部门及子部门数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910040, 403369958207127552, 'video:record:playback:dept', '查看本部门数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910041, 403369958207127552, 'video:record:playback:all', '查看全部数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910042, 403369958207127552, 'video:record:playback:custom', '查看自定义的数据', '60', 660000000000000088, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/660000000000000080/660000000000000088/', 2, ''),
  (698000000001910043, 403369958207127552, 'video:dashboard:map:self', '查看个人数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910044, 403369958207127552, 'video:dashboard:map:company:children', '查看本单位及子单位数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910045, 403369958207127552, 'video:dashboard:map:company', '查看本单位数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910046, 403369958207127552, 'video:dashboard:map:dept:children', '查看本部门及子部门数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910047, 403369958207127552, 'video:dashboard:map:dept', '查看本部门数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910048, 403369958207127552, 'video:dashboard:map:all', '查看全部数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910049, 403369958207127552, 'video:dashboard:map:custom', '查看自定义的数据', '60', 660000000000000201, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/660000000000000200/660000000000000201/', 2, ''),
  (698000000001910050, 403369958207127552, 'video:dashboard:stats:self', '查看个人数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910051, 403369958207127552, 'video:dashboard:stats:company:children', '查看本单位及子单位数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910052, 403369958207127552, 'video:dashboard:stats:company', '查看本单位数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910053, 403369958207127552, 'video:dashboard:stats:dept:children', '查看本部门及子部门数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910054, 403369958207127552, 'video:dashboard:stats:dept', '查看本部门数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910055, 403369958207127552, 'video:dashboard:stats:all', '查看全部数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (698000000001910056, 403369958207127552, 'video:dashboard:stats:custom', '查看自定义的数据', '60', 660000000000000202, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/660000000000000200/660000000000000202/', 2, ''),
  (803948982276908032, 2, 'tenant:sop:doc:editApp', '编辑应用', '40', 625950651139229701, '01', '', '', '', '', '', '', 0, 0, 1, 10, '', 0, 1, '', '', 0, '/625950651139229699/625950651139229701/', 2, ''),
  (698000000001910022, 3, 'link:operationMaintenance:debug:webSocket:self', '查看个人数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910023, 3, 'link:operationMaintenance:debug:webSocket:company:children', '查看本单位及子单位数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910024, 3, 'link:operationMaintenance:debug:webSocket:company', '查看本单位数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910025, 3, 'link:operationMaintenance:debug:webSocket:dept:children', '查看本部门及子部门数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910026, 3, 'link:operationMaintenance:debug:webSocket:dept', '查看本部门数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910027, 3, 'link:operationMaintenance:debug:webSocket:all', '查看全部数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910028, 3, 'link:operationMaintenance:debug:webSocket:custom', '查看自定义的数据', '60', 560359130374723696, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/560359130374723694/560359130374723695/560359130374723696/', 3, ''),
  (698000000001910029, 3, 'link:cacert:sslTester:self', '查看个人数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1006, '', 0, 1, '06', NULL, 1, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910030, 3, 'link:cacert:sslTester:company:children', '查看本单位及子单位数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1002, '', 0, 1, '02', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910031, 3, 'link:cacert:sslTester:company', '查看本单位数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1003, '', 0, 1, '03', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910032, 3, 'link:cacert:sslTester:dept:children', '查看本部门及子部门数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1004, '', 0, 1, '04', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910033, 3, 'link:cacert:sslTester:dept', '查看本部门数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1005, '', 0, 1, '05', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910034, 3, 'link:cacert:sslTester:all', '查看全部数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1001, '', 0, 1, '01', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, ''),
  (698000000001910035, 3, 'link:cacert:sslTester:custom', '查看自定义的数据', '60', 1921000000000010001, '01', '', '', '', NULL, '', '', 0, 0, 1, 1007, '', 0, 1, '07', NULL, 0, '/560359130374723694/571418731291661313/1921000000000010001/', 3, '');

INSERT INTO def_resource (`id`, `application_id`, `code`, `name`, `resource_type`, `parent_id`, `open_with`, `describe_`, `path`, `component`, `link`, `redirect`, `icon`, `is_hidden`, `is_general`, `state`, `sort_value`, `sub_group`, `field_is_secret`, `field_is_edit`, `data_scope`, `custom_class`, `is_def`, `tree_path`, `tree_grade`, `meta_json`)
SELECT s.`id`, s.`application_id`, s.`code`, s.`name`, s.`resource_type`, s.`parent_id`, s.`open_with`, s.`describe_`, s.`path`, s.`component`, s.`link`, s.`redirect`, s.`icon`, s.`is_hidden`, s.`is_general`, s.`state`, s.`sort_value`, s.`sub_group`, s.`field_is_secret`, s.`field_is_edit`, s.`data_scope`, s.`custom_class`, s.`is_def`, IF(s.parent_id = 0, '/', CONCAT(p.tree_path, p.id, '/')), IF(s.parent_id = 0, 0, p.tree_grade + 1), s.`meta_json`
FROM tmp_109_resource_new s JOIN def_application app ON app.id = s.application_id
  AND (s.application_id <> 805501698853854208 OR BINARY app.name = BINARY 'AI智能平台')
LEFT JOIN def_resource p ON p.id = s.parent_id
WHERE s.tree_grade = 0 AND (s.parent_id = 0 OR p.id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM def_resource live WHERE live.id = s.id OR BINARY live.code = BINARY s.code);
INSERT INTO def_resource (`id`, `application_id`, `code`, `name`, `resource_type`, `parent_id`, `open_with`, `describe_`, `path`, `component`, `link`, `redirect`, `icon`, `is_hidden`, `is_general`, `state`, `sort_value`, `sub_group`, `field_is_secret`, `field_is_edit`, `data_scope`, `custom_class`, `is_def`, `tree_path`, `tree_grade`, `meta_json`)
SELECT s.`id`, s.`application_id`, s.`code`, s.`name`, s.`resource_type`, s.`parent_id`, s.`open_with`, s.`describe_`, s.`path`, s.`component`, s.`link`, s.`redirect`, s.`icon`, s.`is_hidden`, s.`is_general`, s.`state`, s.`sort_value`, s.`sub_group`, s.`field_is_secret`, s.`field_is_edit`, s.`data_scope`, s.`custom_class`, s.`is_def`, IF(s.parent_id = 0, '/', CONCAT(p.tree_path, p.id, '/')), IF(s.parent_id = 0, 0, p.tree_grade + 1), s.`meta_json`
FROM tmp_109_resource_new s JOIN def_application app ON app.id = s.application_id
  AND (s.application_id <> 805501698853854208 OR BINARY app.name = BINARY 'AI智能平台')
LEFT JOIN def_resource p ON p.id = s.parent_id
  AND BINARY p.code = CASE p.id WHEN 660000000000000080 THEN BINARY 'video:record' WHEN 660000000000000240 THEN BINARY 'video:sip' WHEN 670000000000000001 THEN BINARY 'ai:chat' WHEN 670000000000000002 THEN BINARY 'ai:dashboard' END
WHERE s.tree_grade = 1 AND (s.parent_id = 0 OR p.id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM def_resource live WHERE live.id = s.id OR BINARY live.code = BINARY s.code);
INSERT INTO def_resource (`id`, `application_id`, `code`, `name`, `resource_type`, `parent_id`, `open_with`, `describe_`, `path`, `component`, `link`, `redirect`, `icon`, `is_hidden`, `is_general`, `state`, `sort_value`, `sub_group`, `field_is_secret`, `field_is_edit`, `data_scope`, `custom_class`, `is_def`, `tree_path`, `tree_grade`, `meta_json`)
SELECT s.`id`, s.`application_id`, s.`code`, s.`name`, s.`resource_type`, s.`parent_id`, s.`open_with`, s.`describe_`, s.`path`, s.`component`, s.`link`, s.`redirect`, s.`icon`, s.`is_hidden`, s.`is_general`, s.`state`, s.`sort_value`, s.`sub_group`, s.`field_is_secret`, s.`field_is_edit`, s.`data_scope`, s.`custom_class`, s.`is_def`, IF(s.parent_id = 0, '/', CONCAT(p.tree_path, p.id, '/')), IF(s.parent_id = 0, 0, p.tree_grade + 1), s.`meta_json`
FROM tmp_109_resource_new s JOIN def_application app ON app.id = s.application_id
  AND (s.application_id <> 805501698853854208 OR BINARY app.name = BINARY 'AI智能平台')
LEFT JOIN def_resource p ON p.id = s.parent_id
  AND BINARY p.code = CASE p.id WHEN 376804833862090752 THEN BINARY 'link:product:product:quick' WHEN 432835495441989633 THEN BINARY 'link:dashboard:assetmap' WHEN 435930809652740097 THEN BINARY 'link:dashboard:assetStats' WHEN 512458962140598391 THEN BINARY 'card:sim:cardSimInfo' WHEN 625950651139229701 THEN BINARY 'tenant:sop:doc' WHEN 660000000000000088 THEN BINARY 'video:record:playback' WHEN 660000000000000201 THEN BINARY 'video:dashboard:map' WHEN 660000000000000202 THEN BINARY 'video:dashboard:stats' END
WHERE s.tree_grade = 2 AND (s.parent_id = 0 OR p.id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM def_resource live WHERE live.id = s.id OR BINARY live.code = BINARY s.code);
INSERT INTO def_resource (`id`, `application_id`, `code`, `name`, `resource_type`, `parent_id`, `open_with`, `describe_`, `path`, `component`, `link`, `redirect`, `icon`, `is_hidden`, `is_general`, `state`, `sort_value`, `sub_group`, `field_is_secret`, `field_is_edit`, `data_scope`, `custom_class`, `is_def`, `tree_path`, `tree_grade`, `meta_json`)
SELECT s.`id`, s.`application_id`, s.`code`, s.`name`, s.`resource_type`, s.`parent_id`, s.`open_with`, s.`describe_`, s.`path`, s.`component`, s.`link`, s.`redirect`, s.`icon`, s.`is_hidden`, s.`is_general`, s.`state`, s.`sort_value`, s.`sub_group`, s.`field_is_secret`, s.`field_is_edit`, s.`data_scope`, s.`custom_class`, s.`is_def`, IF(s.parent_id = 0, '/', CONCAT(p.tree_path, p.id, '/')), IF(s.parent_id = 0, 0, p.tree_grade + 1), s.`meta_json`
FROM tmp_109_resource_new s JOIN def_application app ON app.id = s.application_id
  AND (s.application_id <> 805501698853854208 OR BINARY app.name = BINARY 'AI智能平台')
LEFT JOIN def_resource p ON p.id = s.parent_id
  AND BINARY p.code = CASE p.id WHEN 560359130374723696 THEN BINARY 'link:operationMaintenance:debug:webSocket' WHEN 1921000000000010001 THEN BINARY 'link:cacert:sslTester' END
WHERE s.tree_grade = 3 AND (s.parent_id = 0 OR p.id IS NOT NULL)
  AND NOT EXISTS (SELECT 1 FROM def_resource live WHERE live.id = s.id OR BINARY live.code = BINARY s.code);
-- 列出尚未安装的资源，便于检查可选应用、父资源或编号冲突。
SELECT s.code AS missing_resource FROM tmp_109_resource_new s
WHERE NOT EXISTS (SELECT 1 FROM def_resource r WHERE r.id = s.id AND BINARY r.code = BINARY s.code) ORDER BY s.code;
DROP TEMPORARY TABLE tmp_109_resource_new;
COMMIT;

-- 4. 接口登记
-- thinglinks Cloud 1.5.0 默认库。接续上方的敏感接口权限和菜单配置。
-- 按应用、资源编码、HTTP 方法、路径精确匹配。执行前备份；使用遇错停止的 MySQL 客户端。
-- 未在当前库启用或安装的目标资源不新增授权。末尾查询列出缺失的依赖。
SET NAMES utf8mb4;
DROP TEMPORARY TABLE IF EXISTS tmp_109_route_delta;
CREATE TEMPORARY TABLE tmp_109_route_delta (
    op CHAR(1) NOT NULL, route_id BIGINT NOT NULL, app_id BIGINT NOT NULL, method VARCHAR(10) NOT NULL,
    uri VARCHAR(255) NOT NULL, code VARCHAR(255) NOT NULL, controller VARCHAR(255) NOT NULL,
    service_name VARCHAR(255) NOT NULL, label VARCHAR(255) NOT NULL,
    PRIMARY KEY (op,route_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
INSERT INTO tmp_109_route_delta (op,route_id,app_id,method,uri,code,controller,service_name,label) VALUES
    ('A', 698000000001000410, 2, 'DELETE', '/system/defDict', 'tenant:system:defDict:delete', 'DefDictController', 'thinglinks-system-server', '删除'),
    ('A', 698000000001000411, 2, 'DELETE', '/system/defDict', 'tenant:system:dict2:delete', 'DefDictController', 'thinglinks-system-server', '删除'),
    ('A', 698000000001000412, 2, 'POST', '/system/defDict', 'tenant:system:defDict:add', 'DefDictController', 'thinglinks-system-server', '新增'),
    ('A', 698000000001000413, 2, 'POST', '/system/defDict', 'tenant:system:dict2:add', 'DefDictController', 'thinglinks-system-server', '新增'),
    ('A', 698000000001000414, 2, 'PUT', '/system/defDict', 'tenant:system:defDict:edit', 'DefDictController', 'thinglinks-system-server', '修改'),
    ('A', 698000000001000415, 2, 'PUT', '/system/defDict', 'tenant:system:dict2:edit', 'DefDictController', 'thinglinks-system-server', '修改'),
    ('A', 698000000001000416, 2, 'GET', '/system/defDict/check', 'tenant:system:defDict', 'DefDictController', 'thinglinks-system-server', '检测字典标识是否可用'),
    ('A', 698000000001000417, 2, 'GET', '/system/defDict/check', 'tenant:system:dict', 'DefDictController', 'thinglinks-system-server', '检测字典标识是否可用'),
    ('A', 698000000001000418, 2, 'GET', '/system/defDict/check', 'tenant:system:dict2', 'DefDictController', 'thinglinks-system-server', '检测字典标识是否可用'),
    ('A', 698000000001000419, 2, 'POST', '/system/defDict/copy', 'tenant:system:defDict:copy', 'DefDictController', 'thinglinks-system-server', '复制'),
    ('A', 698000000001000421, 2, 'POST', '/system/defDict/page', 'tenant:system:defDict', 'DefDictController', 'thinglinks-system-server', '分页查询'),
    ('A', 698000000001000422, 2, 'POST', '/system/defDict/page', 'tenant:system:dict2', 'DefDictController', 'thinglinks-system-server', '分页查询'),
    ('A', 698000000001000423, 2, 'GET', '/system/defDict/{id}', 'tenant:system:defDict', 'DefDictController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001000424, 2, 'GET', '/system/defDict/{id}', 'tenant:system:dict', 'DefDictController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001000425, 2, 'GET', '/system/defDict/{id}', 'tenant:system:dict2', 'DefDictController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001000426, 2, 'GET', '/system/defDict/{id}', 'tenant:system:dict2:dictItem', 'DefDictController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001000429, 2, 'PUT', '/system/defDictItem', 'tenant:system:dict2:dictItem:edit', 'DefDictItemController', 'thinglinks-system-server', '修改'),
    ('A', 698000000001000430, 2, 'GET', '/system/defDictItem/check', 'tenant:system:dict', 'DefDictItemController', 'thinglinks-system-server', '检测字典项标识是否可用'),
    ('A', 698000000001000431, 2, 'GET', '/system/defDictItem/check', 'tenant:system:dict2:dictItem', 'DefDictItemController', 'thinglinks-system-server', '检测字典项标识是否可用'),
    ('A', 698000000001000432, 2, 'POST', '/system/defDictItem/page', 'tenant:system:defDict', 'DefDictItemController', 'thinglinks-system-server', '分页查询'),
    ('A', 698000000001000433, 2, 'POST', '/system/defDictItem/page', 'tenant:system:dict2:dictItem', 'DefDictItemController', 'thinglinks-system-server', '分页查询'),
    ('A', 698000000001000491, 403369958207127552, 'DELETE', '/video/deviceGroup', 'video:device:group:delete', 'VideoDeviceGroupController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000492, 403369958207127552, 'POST', '/video/deviceGroup', 'video:device:group:add', 'VideoDeviceGroupController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000493, 403369958207127552, 'PUT', '/video/deviceGroup', 'video:device:group:edit', 'VideoDeviceGroupController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000494, 403369958207127552, 'GET', '/video/deviceGroup/detail', 'video:device:group', 'VideoDeviceGroupController', 'thinglinks-video-server', '查询详情'),
    ('A', 698000000001000503, 403369958207127552, 'DELETE', '/video/notifySubscription', 'video:device:alarm:subscription:delete', 'VideoNotifySubscriptionController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000505, 403369958207127552, 'POST', '/video/notifySubscription', 'video:device:alarm:subscription:add', 'VideoNotifySubscriptionController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000506, 403369958207127552, 'PUT', '/video/notifySubscription', 'video:device:alarm:subscription:edit', 'VideoNotifySubscriptionController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000507, 403369958207127552, 'POST', '/video/notifySubscription/page', 'video:device:alarm:subscription', 'VideoNotifySubscriptionController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000511, 403369958207127552, 'DELETE', '/video/platform', 'video:platform:info:delete', 'VideoPlatformController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000513, 403369958207127552, 'POST', '/video/platform', 'video:platform:info:add', 'VideoPlatformController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000515, 403369958207127552, 'PUT', '/video/platform', 'video:platform:info:edit', 'VideoPlatformController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000517, 403369958207127552, 'POST', '/video/platform/page', 'video:platform:info', 'VideoPlatformController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000540, 403369958207127552, 'DELETE', '/video/recordPlan', 'video:record:plan:delete', 'VideoRecordPlanController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000541, 403369958207127552, 'POST', '/video/recordPlan', 'video:record:plan:add', 'VideoRecordPlanController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000542, 403369958207127552, 'PUT', '/video/recordPlan', 'video:record:plan:edit', 'VideoRecordPlanController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000543, 403369958207127552, 'POST', '/video/recordPlan/page', 'video:record:plan', 'VideoRecordPlanController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000544, 403369958207127552, 'POST', '/video/recordPlan/{id}/activate', 'video:record:plan:activate', 'VideoRecordPlanController', 'thinglinks-video-server', '查询启用的录像计划'),
    ('A', 698000000001000545, 403369958207127552, 'POST', '/video/recordPlan/{id}/deactivate', 'video:record:plan:activate', 'VideoRecordPlanController', 'thinglinks-video-server', '激活录像计划'),
    ('A', 698000000001000546, 403369958207127552, 'DELETE', '/video/sipConfig', 'video:sip:config:delete', 'VideoSipConfigController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000547, 403369958207127552, 'POST', '/video/sipConfig', 'video:sip:config:add', 'VideoSipConfigController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000548, 403369958207127552, 'PUT', '/video/sipConfig', 'video:sip:config:edit', 'VideoSipConfigController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000549, 403369958207127552, 'GET', '/video/sipConfig/detail', 'video:sip:config', 'VideoSipConfigController', 'thinglinks-video-server', '查询详情'),
    ('A', 698000000001000550, 403369958207127552, 'POST', '/video/sipConfig/page', 'video:sip:config', 'VideoSipConfigController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000556, 403369958207127552, 'DELETE', '/video/videoChannel', 'video:device:channel:delete', 'VideoChannelController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000558, 403369958207127552, 'POST', '/video/videoChannel', 'video:device:channel:add', 'VideoChannelController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000560, 403369958207127552, 'PUT', '/video/videoChannel', 'video:device:channel:edit', 'VideoChannelController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000563, 403369958207127552, 'POST', '/video/videoChannel/page', 'video:device:channel', 'VideoChannelController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000569, 403369958207127552, 'DELETE', '/video/videoDevice', 'video:device:info:delete', 'VideoDeviceController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000570, 403369958207127552, 'POST', '/video/videoDevice', 'video:device:info:add', 'VideoDeviceController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000571, 403369958207127552, 'PUT', '/video/videoDevice', 'video:device:info:edit', 'VideoDeviceController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000576, 403369958207127552, 'POST', '/video/videoDevice/page', 'video:device:info', 'VideoDeviceController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000579, 403369958207127552, 'DELETE', '/video/videoGatewayMapping', 'video:gateway:mapping:delete', 'VideoGatewayMappingController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000580, 403369958207127552, 'POST', '/video/videoGatewayMapping', 'video:gateway:mapping:add', 'VideoGatewayMappingController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000581, 403369958207127552, 'PUT', '/video/videoGatewayMapping', 'video:gateway:mapping:edit', 'VideoGatewayMappingController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000583, 403369958207127552, 'POST', '/video/videoGatewayMapping/page', 'video:gateway:mapping', 'VideoGatewayMappingController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001000622, 403369958207127552, 'DELETE', '/video/videoStreamPush', 'video:media:push:delete', 'VideoStreamPushController', 'thinglinks-video-server', '删除'),
    ('A', 698000000001000623, 403369958207127552, 'POST', '/video/videoStreamPush', 'video:media:push:add', 'VideoStreamPushController', 'thinglinks-video-server', '新增'),
    ('A', 698000000001000624, 403369958207127552, 'PUT', '/video/videoStreamPush', 'video:media:push:edit', 'VideoStreamPushController', 'thinglinks-video-server', '修改'),
    ('A', 698000000001000630, 403369958207127552, 'POST', '/video/videoStreamPush/page', 'video:media:push', 'VideoStreamPushController', 'thinglinks-video-server', '分页查询'),
    ('A', 698000000001900002, 403369958207127552, 'POST', '/video/mobilePosition/subscribe', 'video:device:position:subscribe', 'VideoDeviceMobilePositionController', 'thinglinks-video-server', '订阅移动位置'),
    ('A', 698000000001900003, 403369958207127552, 'POST', '/video/mobilePosition/unsubscribe', 'video:device:position:unsubscribe', 'VideoDeviceMobilePositionController', 'thinglinks-video-server', '取消订阅移动位置'),
    ('A', 698000000001900009, 403369958207127552, 'GET', '/video/recordPlan/detail', 'video:record:plan', 'VideoRecordPlanController', 'thinglinks-video-server', '查询录像计划详情'),
    ('A', 698000000001900015, 3, 'PUT', '/link/caCertLicense/revoke/{id}', 'link:cacert:caCertLicense:revoke', 'CaCertLicenseController', 'thinglinks-link-server', '吊销CA证书'),
    ('A', 698000000001900024, 343406236160491521, 'POST', '/view/project/page', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '分页查询项目'),
    ('A', 698000000001900025, 343406236160491521, 'POST', '/view/project/saveProject', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '保存项目'),
    ('A', 698000000001900026, 343406236160491521, 'PUT', '/view/project/updateProject', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '修改项目'),
    ('A', 698000000001900027, 343406236160491521, 'GET', '/view/project/getProjectDetails/{projectIdentification}', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '查询项目详情'),
    ('A', 698000000001900028, 343406236160491521, 'PUT', '/view/project/updateProjectStatus/{id}', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '修改项目状态'),
    ('A', 698000000001900029, 343406236160491521, 'DELETE', '/view/project/deleteProject/{id}', 'view:project:project', 'ProjectController', 'thinglinks-view-server', '删除项目'),
    ('A', 698000000001900030, 343406236160491521, 'POST', '/view/projectTemplate/page', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '分页查询模板'),
    ('A', 698000000001900031, 343406236160491521, 'POST', '/view/projectTemplate/saveTemplate', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '保存模板'),
    ('A', 698000000001900032, 343406236160491521, 'PUT', '/view/projectTemplate/updateTemplate', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '修改模板'),
    ('A', 698000000001900033, 343406236160491521, 'GET', '/view/projectTemplate/getProjectTemplateDetails/{templateIdentification}', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '查询模板详情'),
    ('A', 698000000001900034, 343406236160491521, 'PUT', '/view/projectTemplate/updateTemplateStatus/{id}', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '修改模板状态'),
    ('A', 698000000001900035, 343406236160491521, 'DELETE', '/view/projectTemplate/deleteTemplate/{id}', 'view:project:template', 'ProjectTemplateController', 'thinglinks-view-server', '删除模板'),
    ('A', 698000000001900037, 2, 'GET', '/system/defDictItem/{id}', 'tenant:system:defDict', 'DefDictItemController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001900038, 2, 'GET', '/system/defDictItem/{id}', 'tenant:system:dict', 'DefDictItemController', 'thinglinks-system-server', '单体查询'),
    ('A', 698000000001900039, 2, 'GET', '/system/defDictItem/{id}', 'tenant:system:dict2:dictItem', 'DefDictItemController', 'thinglinks-system-server', '单体查询'),
    ('D', 215458769570627595, 2, 'ALL', '/system/defDictItem/**', 'tenant:system:dict2:dictItem', 'DefDictItemController', 'system', '字典项全称'),
    ('D', 215458769570627605, 2, 'ALL', '/system/defDict/**', 'tenant:system:defDict', 'DefDictController', 'thinglinks-system-server', 'test'),
    ('D', 215458769570627606, 2, 'ALL', '/system/defDictItem/**', 'tenant:system:defDict', 'DefDictItemController', 'thinglinks-system-server', 'test'),
    ('D', 622932126660965697, 3, 'PUT', '/rule/groovyScript/updateGroovyScript', 'rule:groovy:ruleGroovyScript:mockDebug', 'RuleGroovyScriptController', 'thinglinks-rule-server', '规则脚本修改规则脚本'),
    ('D', 698000000001000003, 1, 'POST', '/base/baseEmployee/employeeRole', 'basic:user:employee:add', 'BaseEmployeeController', 'thinglinks-base-server', '给员工分配角色'),
    ('D', 698000000001000011, 1, 'DELETE', '/base/baseOrg', 'basic:user:employee:delete', 'BaseOrgController', 'thinglinks-base-server', '删除'),
    ('D', 698000000001000012, 1, 'DELETE', '/base/baseOrg', 'basic:user:position:delete', 'BaseOrgController', 'thinglinks-base-server', '删除'),
    ('D', 698000000001000016, 1, 'POST', '/base/baseOrg/orgRole', 'basic:user:employee:add', 'BaseOrgController', 'thinglinks-base-server', '给机构分配角色'),
    ('D', 698000000001000017, 1, 'POST', '/base/baseOrg/orgRole', 'basic:user:org:add', 'BaseOrgController', 'thinglinks-base-server', '给机构分配角色'),
    ('D', 698000000001000018, 1, 'POST', '/base/baseOrg/orgRole', 'basic:user:position:add', 'BaseOrgController', 'thinglinks-base-server', '给机构分配角色'),
    ('D', 698000000001000027, 1, 'POST', '/base/baseRole/roleEmployee', 'basic:system:role:add', 'BaseRoleController', 'thinglinks-base-server', '给角色分配员工'),
    ('D', 698000000001000028, 1, 'POST', '/base/baseRole/roleResource', 'basic:system:role:add', 'BaseRoleController', 'thinglinks-base-server', '给角色配置资源'),
    ('D', 698000000001000063, 3, 'PUT', '/link/caCertLicense', 'link:cacert:caCertLicense', 'CaCertLicenseController', 'thinglinks-link-server', '修改'),
    ('D', 698000000001000064, 3, 'PUT', '/link/caCertLicense', 'link:cacert:caCertLicense:detail', 'CaCertLicenseController', 'thinglinks-link-server', '修改'),
    ('D', 698000000001000163, 3, 'POST', '/link/otaUpgradeTasks/sendDeviceOtaUpgradeCommand', 'basic:link:otaUpgradeTasks:add', 'OtaUpgradeTasksController', 'thinglinks-link-server', '发送OTA升级命令'),
    ('D', 698000000001000164, 3, 'POST', '/link/otaUpgradeTasks/sendDeviceOtaUpgradeCommand', 'link:otaUpgradeTasks:detail:records', 'OtaUpgradeTasksController', 'thinglinks-link-server', '发送OTA升级命令'),
    ('D', 698000000001000396, 1, 'GET', '/sopadmin/sopIsvInfo/getKeys', 'basic:open:accessKey', 'SopIsvInfoController', 'thinglinks-sop-admin-server', 'getKeys'),
    ('D', 698000000001000445, 2, 'DELETE', '/system/defResource', 'tenant:application:application:delete', 'DefResourceController', 'thinglinks-system-server', '删除'),
    ('D', 698000000001000446, 2, 'POST', '/system/defResource', 'tenant:application:application:add', 'DefResourceController', 'thinglinks-system-server', '新增'),
    ('D', 698000000001000447, 2, 'PUT', '/system/defResource', 'tenant:application:application:edit', 'DefResourceController', 'thinglinks-system-server', '修改'),
    ('D', 698000000001000458, 2, 'POST', '/system/defTenant/updateState', 'tenant:tenant:tenant:edit', 'DefTenantController', 'thinglinks-system-server', '修改租户状态'),
    ('D', 698000000001000459, 2, 'POST', '/system/defTenantApplicationRel/cancel', 'tenant:tenant:tenant:add', 'DefTenantApplicationRelController', 'thinglinks-system-server', '取消授权'),
    ('D', 698000000001000469, 1, 'PUT', '/system/defUser/resetPassword', 'basic:user:employee:edit', 'DefUserController', 'thinglinks-system-server', '重置密码'),
    ('D', 698000000001000470, 2, 'PUT', '/system/defUser/resetPassword', 'tenant:tenant:user:edit', 'DefUserController', 'thinglinks-system-server', '重置密码'),
    ('D', 698000000001000545, 403369958207127552, 'POST', '/video/recordPlan/{id}/deactivate', 'video:record:plan:add', 'VideoRecordPlanController', 'thinglinks-video-server', '激活录像计划');

START TRANSACTION;
DELETE api FROM def_resource_api api
JOIN def_resource r ON r.id = api.resource_id
JOIN tmp_109_route_delta d ON d.op = 'D' AND d.app_id = r.application_id AND BINARY d.code = r.code
    AND BINARY d.uri = api.uri AND BINARY d.method = UPPER(api.request_method);

INSERT INTO def_resource_api (id,resource_id,controller,spring_application_name,request_method,name,uri,is_input,created_time,updated_time)
SELECT d.route_id,r.id,d.controller,d.service_name,d.method,d.label,d.uri,1,NOW(),NOW()
FROM tmp_109_route_delta d
JOIN def_resource r ON r.application_id = d.app_id AND BINARY r.code = d.code AND r.state = 1
WHERE d.op = 'A' AND NOT EXISTS (
    SELECT 1 FROM def_resource_api api WHERE api.resource_id = r.id
      AND BINARY api.uri = d.uri AND BINARY UPPER(api.request_method) = d.method
);
COMMIT;

SELECT DISTINCT d.app_id,d.code AS missing_or_disabled_resource
FROM tmp_109_route_delta d LEFT JOIN def_resource r
  ON r.application_id = d.app_id AND BINARY r.code = d.code AND r.state = 1
WHERE d.op = 'A' AND r.id IS NULL ORDER BY d.app_id,d.code;
DROP TEMPORARY TABLE tmp_109_route_delta;
