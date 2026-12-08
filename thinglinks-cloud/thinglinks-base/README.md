# thinglinks-base —— 租户内基础域

> 一个企业(租户)内部的通用能力:**组织、员工、岗位、角色与授权、字典、参数、操作日志、
> 文件存储、消息与通知、Nacos 运维接口**,外加一条给控制台用的站内信 WebSocket。
>
> 与 [thinglinks-system](../thinglinks-system/README.md) 的分工:`Def*` 是平台级(跨租户),
> `Base*` 是租户内。两边都有「字典」「参数」不是重复,是两个层级。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-base-server` |
| 端口 | `18764`（[thinglinks-base-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-base-server.yml)） |
| 网关前缀 | `/base`;WebSocket `/wsMsg` |
| 启动入口 | [BaseServerApplication](thinglinks-base-server/src/main/java/com/mqttsnet/thinglinks/BaseServerApplication.java) |

---

## 1. 子模块

| 子模块 | 职责 |
|---|---|
| [thinglinks-base-entity](thinglinks-base-entity/) | 实体 / VO / 枚举 |
| [thinglinks-base-biz](thinglinks-base-biz/) | `service` → `manager` → `mapper`;mapper XML 在 `resources/mapper_base`、`mapper_msg` |
| [thinglinks-base-controller](thinglinks-base-controller/) | REST 端点 |
| [thinglinks-base-facade](thinglinks-base-facade/) | 对外契约 + boot / cloud 两种实现 |
| [thinglinks-base-server](thinglinks-base-server/) | 启动入口 |

biz 里的五个业务包:

| 包 | 内容 |
|---|---|
| `base/service/user` | 组织 [BaseOrgService](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/base/service/user/BaseOrgService.java)、员工、岗位,以及员工-组织 / 员工-角色 / 组织-角色三张关系 |
| `base/service/system` | 角色、角色-资源授权、操作日志 |
| `base/service/common` | 字典、字典项、参数 |
| `file/` | 文件存储(多云策略)+ 分片续传 |
| `msg/` | 消息与通知(多通道策略)+ 站内信 WebSocket |

---

## 2. 文件存储:策略模式,五种后端

[FileStrategy](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/file/strategy/FileStrategy.java) +
[FileContext](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/file/strategy/FileContext.java),
实现在 `file/strategy/impl/` 下:

| 类型 | 目录 |
|---|---|
| `LOCAL` | `impl/local` |
| `MIN_IO` | `impl/minio` |
| `ALI_OSS` | `impl/ali` |
| `HUAWEI_OSS` | `impl/huawei` |
| `QINIU_OSS` | `impl/qiniu` |

选哪个由 Nacos 的 `thinglinks.file.storageType` 决定,各家的 key / bucket / endpoint 也在同一段配置里
(密钥全部走环境变量占位符,**不要把真实密钥写进模板**)。

`thinglinks.file.suffix` 是**后缀白名单** —— 加新格式要改它,否则上传直接被拒。

分片续传走 [FileChunkStrategy](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/file/strategy/FileChunkStrategy.java)
与 `/chunk` 端点,四个方法要配合使用(单独调其中一个没有意义),前端配 webuploader。

---

## 3. 消息:策略模式,多通道

[MsgStrategy](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/msg/strategy/MsgStrategy.java) +
[MsgContext](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/msg/strategy/MsgContext.java),
实现在 `msg/strategy/impl/`:站内通知(`NoticeMsgStrategyImpl`)、邮件(`mail/`)、短信(`sms/`),
外加一个测试用实现。模板与通道配置在 [thinglinks-system](../thinglinks-system/README.md) 的
`def_msg_template` / `def_interface`。

站内信实时推送走 `msg/ws/`:[WebSocketSubject](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/msg/ws/WebSocketSubject.java)
持有本节点会话,[WsMsgClusterConfig](thinglinks-base-biz/src/main/java/com/mqttsnet/thinglinks/msg/ws/WsMsgClusterConfig.java)
负责多节点广播 —— 网关路由 `/wsMsg/**`。

---

## 4. REST 端点

| 域 | 路径 |
|---|---|
| 组织架构 | `/baseOrg` · `/baseEmployee` · `/basePosition` |
| 角色权限 | `/baseRole` |
| 字典参数 | `/baseDict` · `/baseDictItem` · `/baseParameter` |
| 日志 | `/baseOperationLog` · 登录日志 |
| 文件 | `/file` · `/chunk`(续传+秒传)· `/anyone/file`(上传)· `/anyone`(业务附件) |
| 消息 | `/extendMsg` · `/extendMsgTemplate` · `/anyone/extendNotice` · `/extendInterfaceLog` · `/extendInterfaceLogging` |
| 运维 | `/inner/nacos`(Nacos 服务查询)· `/anyone/dinger`(消息推送连通性测试) |
| 内部 | `/inner/baseEmployee` · `/inner/baseOperationLog` · `/inner/file` · `/inner`(消息模板) |

`/inner/**` 经网关一律拒绝,只供服务间直连。

> **操作日志的坑**:`base_operation_log.user_name` 从来没写过值,操作人记在 `created_by`。
> 按 `user_name` 筛永远是 0 条。

---

## 5. 对外 Facade

| Facade | 给谁用 |
|---|---|
| [BaseEmployeeFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/base/facade/BaseEmployeeFacade.java) | 员工信息查询(oauth 登录、ai 的组织成员查询) |
| [BaseOperationLogFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/base/facade/BaseOperationLogFacade.java) | 写 / 查操作日志 |
| [FileFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/file/facade/FileFacade.java) | 上传下载(OTA 包、导入导出等) |
| [MsgFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/msg/facade/MsgFacade.java) | 发消息 / 通知(告警通道等) |
| [NacosFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/nacos/facade/NacosFacade.java) | 查 Nacos 服务与实例(运维页面) |
| [JobFacade](thinglinks-base-facade/thinglinks-base-api/src/main/java/com/mqttsnet/thinglinks/job/facade/JobFacade.java) | 操作 xxl-job 任务 |

cloud-impl 走 Spring HTTP Interface,客户端与降级统一在
[BaseServerHttpServiceConfiguration](thinglinks-base-facade/thinglinks-base-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/BaseServerHttpServiceConfiguration.java) 注册。

> [JobApi](thinglinks-base-facade/thinglinks-base-cloud-impl/src/main/java/com/mqttsnet/thinglinks/job/api/JobApi.java)
> 是**直连 url**(xxl-job admin 不在 Nacos 里),不走服务发现 —— 别拿它当服务间调用的样板。

---

## 6. 排查

| 现象 | 先看 |
|---|---|
| 上传报「不支持的文件类型」 | `thinglinks.file.suffix` 白名单 |
| 上传成功但下载 404 | `storageType` 与各家配置是否匹配;LOCAL 模式要配好 nginx 静态代理与 `urlPrefix` |
| 分片续传失败 | `/chunk` 四个接口是否按顺序调;`FileLock` 是否残留 |
| 站内信收不到 | `/wsMsg` 路由是否通;多节点是否共享同一套广播配置 |
| 操作日志查不到人 | 按 `created_by` 查,不是 `user_name`(见第 4 节) |
| 消息发不出去 | 通道配置在 system 的 `def_interface`,先确认模板与通道都启用 |

---

## 7. 相关 README

- [thinglinks-system](../thinglinks-system/README.md) —— 平台级的企业 / 用户 / 应用 / 资源 / 消息模板
- [thinglinks-oauth](../thinglinks-oauth/README.md) —— 登录与鉴权取数
- [thinglinks-support](../thinglinks-support/README.md) —— base-executor / iot-executor 定时任务执行器
