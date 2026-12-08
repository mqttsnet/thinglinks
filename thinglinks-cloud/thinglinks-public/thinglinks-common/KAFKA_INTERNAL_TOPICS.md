# Kafka 内部契约与消费组迁移

Kafka Topic 统一定义在 `KafkaTopicConstant`，Consumer Group 统一定义在
`KafkaConsumerGroupConstant`。业务代码不得硬编码或自行拼接 Topic、Group。

## 消费组

| Group | 消费范围 |
|---|---|
| `CID_THINGLINKS_BUS` | MQTT、TCP、WebSocket 协议事件 |
| `CID_THINGLINKS_AUDIT` | MQTT Session 启停及未授权审计事件 |
| `CID_THINGLINKS_DEVICE_EVENT_BRIDGE` | 设备事件数据桥接 |
| `CID_THINGLINKS_DEVICE_EVENT_RULE_TRIGGER` | 设备事件规则触发 |
| `CID_THINGLINKS_BRIDGE_INGRESS` | 外部订阅源回灌 |
| `CID_THINGLINKS_BUS_DLT_ALERT` | 协议总线死信告警 |

WebSocket 心跳和下行命令是节点广播语义，每个 Broker 实例使用带稳定实例标识的独立 Group。

## BUS/AUDIT 合并上线要求

`CID_THINGLINKS_BUS_MQTT`、`CID_THINGLINKS_BUS_TCP`、`CID_THINGLINKS_BUS_WEBSOCKET`
合并为 `CID_THINGLINKS_BUS`；三个旧审计 Group 合并为 `CID_THINGLINKS_AUDIT`。
Group ID 变更不会自动继承旧消费位点，生产发布前必须完成以下操作：

1. 停止全部旧版本消费者，禁止新旧 Group 滚动并行消费。
2. 在 Kafka 管理端预创建两个新 Group。
3. 按 Topic、Partition 导出旧 Group 的 committed offset，并写入对应新 Group。
4. 确认所有新 Group 分区位点已初始化后再启动新版本。
5. 对比新旧位点、Consumer Lag 和业务侧重复数据指标，确认无历史重放后再完成发布。

全局 `auto.offset.reset=earliest` 只用于位点确实不存在时兜底，不能替代上述迁移。
如果业务明确需要历史重放，应使用独立回放 Group，不得复用在线消费 Group。
