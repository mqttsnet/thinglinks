# thinglinks Cloud MySQL

## 全新安装

从 `docs/db/mysql` 目录启动 MySQL 客户端，连接目标 MySQL 8.0.16 或更新版本。使用新的空库，基线含有重建表语句。导入前准备以下参数。

| SQL 会话变量 | 新装用途 |
| --- | --- |
| `@thinglinks_admin_password` | 初始管理员 `admin` 的登录密码，至少 12 个字符。 |
| `@thinglinks_aes_key`、`@thinglinks_aes_iv` | 分别与部署环境的 `THINGLINKS_SECURITY_AES_KEY`、`THINGLINKS_SECURITY_AES_IV` 相同。密钥长 16、24 或 32 字节，IV 长 16 字节。 |
| `@thinglinks_web_client_secret` | 管理端 `thinglinks_web` 的客户端注册值，与该 Web 工程的 `VITE_GLOB_CLIENT_SECRET` 相同。 |
| `@thinglinks_view_client_secret` | 大屏端 `thinglinks_view` 的客户端注册值，与大屏工程的 `VITE_GLOB_CLIENT_SECRET` 相同。 |

将参数写入只有部署账号可读、位于仓库外的 SQL 文件，例如 `/secure/thinglinks-bootstrap.sql`，内容为对应的 `SET @变量名 = '实际值';`。两个前端的注册值各自使用最长 32 个字符的随机值。留空时基线分别随机生成，数据库管理员可从 `def_client` 读取后配置到对应前端。浏览器构建会包含客户端注册值，用户身份和接口访问权限由服务端验证。

从本目录按顺序执行。第一条命令仅创建新库，名称已存在时先核实环境。第二条命令将私有参数及默认库基线交给同一个批处理会话，遇到输入或 SQL 错误会退出。

```bash
mysql -u root -p -e 'CREATE DATABASE thinglinks_ds_c_defaults CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci; CREATE DATABASE thinglinks_base_1 CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;'
cat /secure/thinglinks-bootstrap.sql default/baseline/thinglinks_ds_c_defaults.sql | mysql -u root -p thinglinks_ds_c_defaults
mysql -u root -p thinglinks_base_1 < tenant/baseline/thinglinks_base_1.sql
```

启动服务后用 `admin` 和设置的初始密码登录。启用消息渠道、外部数据源及开放平台接入方时，通过管理界面登记本环境的参数和凭据。历史部署继续使用现场的数据库加密密钥、用户账户及 OAuth 注册值。

## 从 v1.4.0 升级到 1.5.0

适用于以社区 1.4.0 基线创建的已有环境。对于已执行过 1.0.9 结构或数据迁移的历史私有部署，先核对已执行项。备份并停止相关服务后，在本目录运行下列命令。各库先执行结构脚本，再执行数据脚本。已经做过本版结构升级的环境可以单独执行数据脚本。

| 数据库 | 结构升级（只执行一次） | 数据升级（可重复执行） |
| --- | --- | --- |
| 默认库 `thinglinks_ds_c_defaults` | [default/migration/V1.5.0__apply_schema.sql](default/migration/V1.5.0__apply_schema.sql) | [default/migration/V1.5.0__seed_data.sql](default/migration/V1.5.0__seed_data.sql) |
| 租户库 `thinglinks_base_{tenantId}` | [tenant/migration/V1.5.0__apply_schema.sql](tenant/migration/V1.5.0__apply_schema.sql) | [tenant/migration/V1.5.0__seed_data.sql](tenant/migration/V1.5.0__seed_data.sql) |

## 默认库

```bash
mysql -u root -p thinglinks_ds_c_defaults < default/migration/V1.5.0__apply_schema.sql
mysql -u root -p thinglinks_ds_c_defaults < default/migration/V1.5.0__seed_data.sql
```

结构升级新增 MCP 接入凭证表，并为资源表增加两个索引。数据升级按产品配置、敏感接口权限、菜单及数据范围、接口登记的顺序执行，每部分独立提交。如果中途失败，修正原因后可重新执行整个数据脚本。

- 新增 AI 应用时，在本环境生成凭据。清理的四项废弃视频协议只涉及仍保留出厂配置的字典行。如果预置应用编号被占用或已有同名应用，先核对归属。
- 补充桥接规则“数据形态”下拉的字典 `BRIDGE_PAYLOAD_KIND`（原始报文、物模型数据）。缺少时下拉为空，规则只能转发原始报文。已经执行过数据升级的环境，重新执行数据脚本即可补上，刷新页面后生效；手工建过同名字典的保留原有条目。
- 更正字典的 97 条英文翻译，例如“执行成功”“未连接”。只更新英文仍为出厂值的条目，改过翻译的保持不变。字典缓存不会过期，页面上也没有刷新入口，执行后需要删除 Redis 中的字典缓存 `<缓存前缀>:system:def_dict:id:string:*`（前缀默认为 `lc`），下次读取时会从数据库重新加载。
- 大屏可视化的资源 `view:project:project`、`view:project:template` 保持启用，并登记大屏的 12 个接口。早期的数据脚本误将它们停用，也没有登记接口，所有账号打开大屏都提示“获取数据失败”。已经执行过数据升级的环境，重新执行数据脚本即可恢复，网关默认 60 秒内生效；确实不需要大屏时，执行后再到资源管理里停用。
- 菜单及权限资源从 856 项增至 941 项，新增 85 项并更新 376 项旧配置，保留已自定义的字段。43 个已有页面和 10 个新增页面的显式默认范围均为“个人”。执行后核对脚本列出的缺失资源、父资源及编号冲突，并按实例配置刷新菜单缓存。
- [接口权限差异清单](default/migration/route-review.tsv)包含新增 740 条、移除 4 条。67 项由敏感接口权限部分维护，78 项确认新增，20 项过宽授权被精确清理，4 项旧映射被移除，1 项改用录像计划启停专权。其余 574 项留待审核。从 v1.4.0 升级时应按启用模块验证页面和角色。曾导入试验补丁的环境会保留已有的待审映射。

## 租户库

以下示例使用租户 1。实际升级时按租户逐库执行并记录结果。结构升级包含视频通道预置位、两张 AI 表和存量表调整。租户数据脚本仅处理现场已有的 ZLM 节点，没有员工、角色分配、设备等测试数据。

普通升级使用以下命令。

```bash
mysql -u root -p thinglinks_base_1 < tenant/migration/V1.5.0__apply_schema.sql
mysql -u root -p thinglinks_base_1 < tenant/migration/V1.5.0__seed_data.sql
```

配套部署本仓库视频服务时，使用下面这一组命令替代上面两条。两个 mysql 客户端各自建立会话，所以两条命令都要设置开关。结构步将 `video_media_server.auto_config` 的列默认值设为 1，数据步为已关闭自动配置的 ZLM 节点启用配置。ABL 节点保留现场设置。普通升级保留原列默认值和节点配置。

```bash
mysql --init-command="SET @thinglinks_upgrade_zlm = 1" -u root -p thinglinks_base_1 < tenant/migration/V1.5.0__apply_schema.sql
mysql --init-command="SET @thinglinks_upgrade_zlm = 1" -u root -p thinglinks_base_1 < tenant/migration/V1.5.0__seed_data.sql
```

## 比对口径与权限说明

升级以社区 1.4.0 的默认库和租户库为起点。新租户通过服务自带的 MySQL 模板创建空业务表，初始化角色后由平台分配组织和员工。新开租户的媒体节点自动配置沿用服务模板默认值 1，普通存量升级保留现场设置。增量迁移保留现场账户、客户端注册值及现有业务记录。

调整默认库页面的数据范围之前，核对各租户已有的数据角色，尤其是管理员的可见范围。

- 运营页面原来的“绑定用户”会把新员工设为租户管理员。两条管理员操作保留 `tenant:tenant:tenant:bindUser`，只负责解绑的运营员使用已有 `tenant:tenant:tenant:view:unBind`。企业审核页面使用已有的 `tenant:tenant:tenant:toExamine`，通过审核时按原流程将申请人设为管理员。运营端状态更新沿用审核或初始化数据源权限。企业数据库初始化沿用 `tenant:tenant:tenant:initData`。自助撤回及重新申请仍走原自助接口。普通员工邀请使用原邀请接口。
- 在线用户列表和设备列表沿用 `tenant:system:online`，强制注销和踢人下线分别需要原来的 `tenant:system:online:logout` 和 `tenant:system:online:kickout`。
- 页面接口登记：查询类接口登记到所在菜单，新增、编辑、删除等写操作登记到对应按钮，没有按钮的菜单登记到菜单本身；作为选择器嵌入其它页面的列表不带出写操作。字典的 `ALL /system/defDict/**`、`ALL /system/defDictItem/**` 通配规则改为逐条登记后删除。
- 已开通物联卡查看或编辑功能的企业首次升级时会分别获得运营商查询或操作资源。企业管理员为需要接入的普通角色分配 `card:sim:cardSimInfo:carrierQuery` 或 `card:sim:cardSimInfo:carrierOperate`。调用方使用登录令牌并将旧的 `/card/anyTenant/cardSimOpen/` 前缀改为 `/card/cardSimOpen/`。两档权限各自独立。新企业开通公共应用后，平台管理员须单独授予所需的运营商能力。
- 脚本列表、详情、执行统计和新增、复制、编辑、删除沿用脚本模块的现有角色权限。前端复制后保存使用新增接口，因此该接口接受新增或复制权限。持久化的脚本可在设备处理过程中执行，仅向受信任的脚本维护人员授予新增、复制、编辑权限。脚本调试复用 `rule:groovy:ruleGroovyScript:mockDebug`。
- 网关默认拒绝未登记接口。从 v1.4.0 升级时，需按启用的模块筛选差异清单中的“待审”项，核对角色后再登记。场景联动、告警等依赖这些映射的页面应在开放给用户前按角色验收。
- MQS 的 Kafka 手工发送和总线测试接口已删除，不再登记。
- 数据脚本的权限检查会列出本环境缺失或禁用的资源码。核对已部署模块的资源后升级全部网关和服务。新版网关直接刷新系统权限清单，默认每 60 秒更新。在各实例验证原运营角色可执行已授权操作，普通角色会被拒绝。
