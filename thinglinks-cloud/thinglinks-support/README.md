# thinglinks-support —— 支撑服务

> 三个不承载业务域、但少了跑不起来的服务:两个 **XXL-Job 执行器** 和一个 **Spring Boot Admin 监控端**。

| 模块 | 服务名 | 端口 | 网关前缀 |
|---|---|---|---|
| [thinglinks-base-executor](thinglinks-base-executor/README.md) | `thinglinks-base-executor` | HTTP `18900`,执行器 `18901`（[配置](../docs/config/nacos/DEFAULT_GROUP/thinglinks-base-executor.yml)） | `/base-executor` |
| [thinglinks-iot-executor](thinglinks-iot-executor/README.md) | `thinglinks-iot-executor` | HTTP `18910`,执行器 `18911`（[配置](../docs/config/nacos/DEFAULT_GROUP/thinglinks-iot-executor.yml)） | `/iot-executor` |
| thinglinks-monitor-server | `thinglinks-monitor-server` | `18762` | `/monitor` |

调度中心(xxl-job-admin)是**独立部署**的,不在本仓库;它的 Nacos 配置模板是
[thinglinks-job-admin.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-job-admin.yml)。

---

## 1. 执行器为什么单独拆出来

定时任务如果跑在业务服务里,调度压力和业务请求抢同一份资源,而且业务服务扩缩容会连带影响任务。
拆成独立执行器后:资源隔离、可独立扩缩容、任务失败不拖垮在线链路。

### ⭐ 执行器默认用 boot-impl，协议边界使用远程调用

执行器默认**引入各业务服务的 `thinglinks-xxx-boot-impl`**,在自己进程里直接调 `FacadeImpl` 的本地实现。
只有必须留在业务服务进程的协议能力例外：GB28181 SUBSCRIBE 与 durable 出站 RTP 会话恢复都需要
video-server 的 SIP/媒体协议能力。iot-executor 通过 `video-cloud-impl` 调用 video-server 内部接口；
资源池对账仍在 executor 本地执行，远程恢复失败也不能跳过本地对账。

由此产生两条硬约束:

1. JobHandler 里要用到的每一个 Facade,**boot-impl 里必须有实现** —— 缺了启动就报 bean 找不到。
2. boot-impl 会把该服务的 biz 整条依赖链拉进执行器进程,所以执行器需要该服务的 Nacos 配置(数据源、Redis 等),
   否则装配阶段就炸。

> 反过来的坑:**协议层不能进执行器**。比如 video 的 `video-biz-protocol` 含 `SipLayer` 这类
> `CommandLineRunner`,一旦被引入执行器就会在执行器里启动 SIP 监听。iot-executor 引入
> `video-boot-impl` 和只含 HTTP 客户端的 `video-cloud-impl`，不引入 `video-biz-protocol`。

### 租户遍历

`AbstractTenantJob` 是两个执行器共同的基类:**执行器负责遍历正常租户并切库**,业务层只处理当前租户。
`AbstractTenantJob.loadTenant()` 本身不会读取 XXL-Job 分片参数；使用它且没有额外分片代码的任务应选
「第一个（FIRST）」路由，避免每个执行器副本重复跑全部租户。只有显式读取 `getShardIndex/getShardTotal`
并按租户过滤的 Handler（例如两类 Rule 日志清理）才使用「分片广播」。阻塞策略统一选「单机串行」。

xxl-job 的调度线程**没有 LocalMap**,任务里要先 `set tenantId` 再切库 —— 这是最常见的「跑批写错租户」原因。

---

## 2. 现有 JobHandler

### iot-executor

| 来源 | JobHandler | 做什么 |
|---|---|---|
| [LinkJob](thinglinks-iot-executor/src/main/java/com/mqttsnet/thinglinks/iot/executor/service/jobhandler/LinkJob.java) | `flushAnyTenantDeviceCacheJobHandler` · `flushAnyTenantProductCacheJobHandler` · `flushAnyTenantProductModelCacheJobHandler` | 刷设备 / 产品 / 物模型缓存 |
| | `flushProductVersionPublishRetryJobHandler` | 产品版本发布失败重试(与事件入口共享同一份编排逻辑) |
| | `syncAnyTenantDeviceConnectionStatusJobHandler` | 设备在线状态与 broker session 对账 |
| | `processOtaUpgradeTasksJobHandler` | 推进未完成的 OTA 任务 |
| [RuleJob](thinglinks-iot-executor/src/main/java/com/mqttsnet/thinglinks/iot/executor/service/jobhandler/RuleJob.java) | `sceneLinkageRuleJobHandler` | 场景联动的定时触发类规则 |
| | `flushAnyTenantGroovyScriptCacheJobHandler` | 刷 Groovy 脚本缓存 |
| | `sceneExecutionLogCleanupJobHandler` · `bridgeTraceCleanupJobHandler` | 两类执行日志清理(见下) |
| [VideoJob](thinglinks-iot-executor/src/main/java/com/mqttsnet/thinglinks/iot/executor/service/jobhandler/VideoJob.java) | `zlmMediaServerHeartbeatJobHandler` · `ablMediaServerHeartbeatJobHandler` | 流媒体节点心跳 |
| | `executeRecordPlanScheduleJobHandler` · `cleanExpiredRecordFilesJobHandler` | 录像计划调度 / 过期录像清理 |
| | `refreshMediaServerCacheJobHandler` · `refreshSipTenantConfigCacheJobHandler` | 刷流媒体 / SIP 租户配置缓存 |
| | `deviceKeepaliveTimeoutCheckJobHandler` · `ssrcPoolReconcileJobHandler` | 设备保活超时检查 / 远程恢复 durable 出站 RTP 会话后，对账本地入站 SSRC、出站 SSRC 与发送端口 |
| | `refreshDeviceSubscriptionJobHandler` | 扫描在线 GB28181 设备，续订 Catalog / Alarm / MobilePosition；建议 Cron `0 0/5 * * * ?` |

### base-executor

| 来源 | JobHandler | 做什么 |
|---|---|---|
| [BaseJob](thinglinks-base-executor/src/main/java/com/mqttsnet/thinglinks/base/executor/service/jobhandler/BaseJob.java) | `smsSendJobHandler` · `publishMsgJobHandler` | 短信发送 / 消息推送 |

两边的 `SampleXxlJob` 是 xxl-job 官方样例(demo / sharding / command / http),**不是业务任务**,
生产上不要在调度中心给它们配任务。

### 执行日志清理任务的参数

`sceneExecutionLogCleanupJobHandler` 与 `bridgeTraceCleanupJobHandler` 共用一份可选 JSON 参数:

```json
{ "retentionDays": 90 }
```

- 留空默认 90 天,安全范围 `7..3650`,截止时间 = `当前时间 - retentionDays`。
- 每个租户只算一次截止时间,先删明细再删主表:场景联动是 `condition → action → execution`,桥接是 `step → trace`。
- **各条 DELETE 独立提交**,不攒成跨表大事务;删失败的数据留给下一次任务继续清理。
- 单个租户失败会继续处理其他租户,但本次调度最终标记失败,便于告警与人工重试。

建议 Cron:场景联动 `0 10 2 * * ?`,桥接 `0 40 2 * * ?` —— 错开,别撞在一起。

---

## 3. 加一个定时任务

1. 在对应的 `*Job` 里加一个 `@XxlJob("xxxJobHandler")` 方法(需要遍历租户就继承 `AbstractTenantJob` 的能力);
2. 业务逻辑写在**业务服务的 biz 里**,执行器只做调度与租户遍历 —— 不要把业务实现写进 Job 类;
3. 确认该业务的 Facade 在 `boot-impl` 有实现,执行器 pom 引了对应 `boot-impl`;
4. 在调度中心新建任务,填 JobHandler 名、Cron、路由与阻塞策略;
5. 本文第 2 节的表**同步加一行**。

---

## 4. monitor-server

Spring Boot Admin 服务端,聚合各服务的 actuator 端点。默认被网关的
`server.servlet.excludedOnline.services` 排除在「在线服务」检测之外。
安全配置在 `monitor/configurer/`(`SecurityConfig` / `ActuatorSecurityConfig`) —— 生产别裸奔。

---

## 5. 相关 README

- [thinglinks-base-executor/README.md](thinglinks-base-executor/README.md) · [thinglinks-iot-executor/README.md](thinglinks-iot-executor/README.md)
- [thinglinks-link](../thinglinks-link/README.md) · [thinglinks-rule](../thinglinks-rule/README.md) · [thinglinks-video](../thinglinks-video/README.md) —— 任务真正干活的地方
