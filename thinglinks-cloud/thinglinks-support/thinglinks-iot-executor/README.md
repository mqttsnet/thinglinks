## 关注点

### 调用流程

1. 定时器采用的是 thinglinks-xxx-boot-impl 的实现类，所以需要引入 thinglinks-xxx-boot-impl 依赖(
   不走远程客户端调用已注册的微服务)；
2. 定时任务采用boot-impl 的实现方式，主要是考虑到，
   单独启动iot-executor服务作为执行器，目的就是为了减轻xxx服务的压力，所以定时任务也应该在iot-executor中执行，而不是在xxx微服务中执行。
3. JobHandler中的业务涉及到的调用其他服务，thinglinks-xxx-boot-impl FacadeImpl 必须要实现，否则会报错；具体原因如上。

GB28181 设备订阅是例外：executor 保留 `video-boot-impl` 完成在线设备与 Dialog 扫描，
但 SUBSCRIBE 发送必须在装配 SIP 协议栈的 video-server 进程执行，因此通过
`video-cloud-impl` 调用 `/inner/videoSubscriptionOpen/renew`。executor 不得引入 `video-biz-protocol`。

GB28181 出站 RTP 恢复也是同一边界：现有 `ssrcPoolReconcileJobHandler` 先调用
`/inner/videoOutboundRtpRecovery/recover`，让 video-server 恢复 WAIT_ACK / STARTING / SENDING /
terminal durable 会话，再在 executor 本地执行资源池对账。两步独立执行并聚合结果，任一步失败都让
当前租户任务失败；不新增第二个 Handler，也不在 executor 引入 SIP 协议层。

### GB28181 出站 RTP 恢复与资源对账

| JobHandler | 建议 Cron | 路由策略 | 阻塞策略 | 说明 |
| --- | --- | --- | --- | --- |
| `ssrcPoolReconcileJobHandler` | `0/60 * * * * ?` | 第一个（FIRST） | 单机串行 | 复用现有任务；远程 session recovery 与本地 pool reconcile 均按租户执行，失败聚合 |

出站租约采用 165 秒保护窗。只有调度中心实际周期为 60 秒、该租户本轮成功且无额外排队时，
孤儿回收名义约 225 秒；连续失败、远程超时或租户排队时不存在有限硬上界。本文只给推荐配置，
上线前仍须在现有 XXL 控制台只读核对任务为 ACTIVE、实际 Cron、路由和阻塞策略。

### GB28181 设备订阅续订任务

| JobHandler | 建议 Cron | 路由策略 | 阻塞策略 | 说明 |
| --- | --- | --- | --- | --- |
| `refreshDeviceSubscriptionJobHandler` | `0 0/5 * * * ?` | 第一个（FIRST） | 单机串行 | `loadTenant()` 未实现分片，不得用分片广播；按租户扫描在线 GB28181 设备，仅处理 Catalog / Alarm / MobilePosition |

### Rule 业务日志清理任务

场景联动执行日志和北向桥接执行日志由现有 `RuleJob` 提供两个独立的 XXL-Job Handler，便于设置不同的执行时间、保留期和告警策略，无需额外创建 Job Bean。两个任务均由 IoT Executor 遍历正常租户，Rule 业务层只处理当前租户。每个租户只计算一次截止时间，先物理删除明细、再物理删除主日志；各条 DELETE 独立提交，避免高频大批量清理形成跨表大事务，失败的数据由下一次任务继续清理。

| 日志场景 | JobHandler | 建议 Cron | 清理顺序 |
| --- | --- | --- | --- |
| 场景联动执行日志 | `sceneExecutionLogCleanupJobHandler` | `0 10 2 * * ?` | condition → action → execution |
| 北向桥接执行日志 | `bridgeTraceCleanupJobHandler` | `0 40 2 * * ?` | step → trace |

两个 Handler 使用相同的可选 JSON 参数：

```json
{
  "retentionDays": 90
}
```

- 参数为空时默认保留 90 天，任务使用 `当前时间 - retentionDays` 作为统一清理截止时间。
- 安全范围：`retentionDays=7..3650`。
- 建议路由策略使用“分片广播”，任务会按租户 ID 稳定分片；单节点执行时会自动处理全部租户。
- 建议阻塞策略使用“单机串行”，避免同一个 Handler 的两次调度重叠。
- 任一租户清理失败时仍会继续处理其他租户，但本次 XXL-Job 最终会标记失败，便于触发告警和人工重试。
