# 设备事件字段契约（协议接入 → Kafka → mqs）

本模块定义所有「设备协议事件」的实体（`entity.protocol.base.*`）。事件由**协议接入层**产出、经 **Kafka** 投递、由 **mqs bus 流水线
**消费。本文档统一各字段定义,并**区分协议场景与事件类型场景**,供接入端(broker / BifroMQ 插件)与消费端(mqs)对齐。

**这份是接入契约的唯一权威版本。** 第三方 broker / 自定义协议要接进平台,按本文构造 JSON 投对应 topic,
mqs 即零改动消费,走完 `device_action` 落库 / 时序入库 / 物模型解析 / 北向桥接全部下游链路。
mqs 内部的流水线怎么跑见 [mqs 服务 README](../README.md),启动与配置见
[thinglinks-mqs-server](../thinglinks-mqs-server/README.md)。

> 改字段前先读本文 + `DeviceActionTypeEnum`(事件类型↔topic↔连接状态影响的权威表)。
> 改契约要同步:BifroMQ 插件的 `*EventProcessor`、broker 的 WS 接入 handler、
> `KafkaTopicConstant`、以及本文。

---

## 1. 事件流与生产者(协议场景)

```
                          ┌──────────────────────────── 同一套字段契约 ───────────────────────────┐
MQTT  设备 ── BifroMQ ── BifroMQ event-collector 插件 ──┐
WS    设备 ── broker  ── DeviceOpenAccessProtocolWebSocketHandler ───┼── Kafka(每事件类型独立 topic)── mqs bus 流水线
TCP   设备 ── (接入端未在本仓落地) ─────────────────────┘                 ProtocolKafkaPayloadParser → … → DeviceEventHook/Processor
```

| 协议       | 生产者                         | `eventHlc`/`eventUtc` 来源                                                                           |
|----------|-----------------------------|----------------------------------------------------------------------------------------------------|
| **MQTT** | BifroMQ event-collector 插件  | 插件 report 入口同步抓 `Event.hlc()` / `Event.utc()`(BifroMQ 内核时钟)                                        |
| **WS**   | broker [DeviceOpenAccessProtocolWebSocketHandler](../../thinglinks-broker/thinglinks-broker-controller/src/main/java/com/mqttsnet/thinglinks/broker/ws/endpoint/DeviceOpenAccessProtocolWebSocketHandler.java)(Spring `WebSocketHandler`,**不是** JSR-356 `@ServerEndpoint`) | `BaseEvent` 的 `@Builder.Default`:`HybridLogicalClockUtil.nextHlc()` / `System.currentTimeMillis()` |
| **TCP**  | **接入端尚未在本仓落地** —— mqs 侧消费与归一链路已就绪,按同一契约投 `tcp.*` 即可接上 | 同 WS(走 `BaseEvent` 默认盖戳) |

**关键**:接入端只管「产出事件 + 盖时钟」,mqs `ProtocolKafkaPayloadParser` **协议中立直读** `eventHlc`/`eventUtc`,不按协议特判。

### 1.1 mqs 协议层统一事件入口(bus inbound,三协议对称)

mqs 不持有连接,只在 bus 传输层消费 Kafka。**每协议 1 个 inbound 消费者 + 一组 `@TopicRoute` edge adapter**,把事件归并成 4
组投同一条流水线。MQTT / TCP 各 4 个 adapter,**WS 只有 3 个** —— 它没有订阅模型,不存在 `WsControlAckEdgeAdapter`。除这一处外三协议结构对称,改一个协议的参数不影响另一个:

| 事件组      | edge adapter                          | 收的 topic(WS 示例,MQTT/TCP 同构换前缀 `mqtt.`/`tcp.`)                                                           | 归并事件                                         |
|----------|---------------------------------------|---------------------------------------------------------------------------------------------------------|----------------------------------------------|
| **生命周期** | `{Mqtt\|Ws\|Tcp}LifecycleEdgeAdapter` | `*.client.connected` · `*.client.disconnect` · `*.server.disconnect` · `*.device.kicked` · `*.ping.req` | CONNECT / DISCONNECT / CLOSE / KICKED / PING |
| **数据上行** | `{…}DeviceDataEdgeAdapter`            | `*.distribution.completed`                                                                              | PUBLISH                                      |
| **分发失败** | `{…}DistributionEdgeAdapter`          | `*.distribution.error`                                                                                  | DISPATCH_ERROR                               |
| **订阅确认** | `{Mqtt\|Tcp}ControlAckEdgeAdapter`     | `*.subscription.acked` · `*.unsubscription.acked`                                                       | SUBSCRIBE / UNSUBSCRIBE(**WS 没有这一组**)      |

链路:`{Mqtt\|Ws\|Tcp}KafkaInboundConsumer`(恢复 traceId/tenantId)→ `BusPipelineDispatcher` → 命中 `@TopicRoute` 的
adapter `canonicalize` → `DeviceProtocolEvent` → PRE 富化(`DeviceCacheEnricher`)→ CORE 组装派发 → 处理器 / 钩子(
连接状态 / 心跳 / 落库)。

> 接入端只要往**对应前缀 + 后缀**的 topic 投符合下文结构的 JSON,mqs 即零改动消费;新增协议照搬这几组 adapter 即可(有订阅语义才需要 ControlAck 那一组)。

---

## 2. 通用字段(所有事件,`BaseEvent`)

| 字段         | 类型     | 含义                                                 | 备注                                           |
|------------|--------|----------------------------------------------------|----------------------------------------------|
| `tenantId` | String | 租户 ID                                              | 连接时带入;Kafka header 也透传一份                     |
| `clientId` | String | 设备客户端标识(含 `@租户` 后缀)                                | 分区 key / 设备查找                                |
| `event`    | String | 事件类型(`DeviceActionTypeEnum`,如 `CONNECT`/`PUBLISH`) | 插件侧 JSON 字段名 `eventType`;mqs 解析时缺省按 topic 兜底 |
| `success`  | String | 结果 `success` / `failure`                           |                                              |
| `traceId`  | String | 全链路追踪 ID                                           | **不在 `BaseEvent` 里**,只走 Kafka header;接入端生成,贯穿 mqs→rule→sink |

### 2.1 三个时间字段（语义分离,务必区分）

| 字段                        | 类型              | 语义                                                   | 用途                                                                                                       | 禁忌                                     |
|---------------------------|-----------------|------------------------------------------------------|----------------------------------------------------------------------------------------------------------|----------------------------------------|
| `timestamp` / `eventTime` | Long(epoch ms)  | **处理/构建时刻**(接入端 build 事件 / 插件 worker 取值的 wall clock) | debug / 调度时延观测                                                                                           | 非事件真实发生时间                              |
| `eventUtc`                | Long(epoch ms)  | **事件真实发生瞬间**(物理 UTC 锚点)                              | 业务展示、时序入库、桥接下游数据源时间字段一律用它                                                                                | —                                      |
| `eventHlc`                | Long(**远超 ms**) | **因果时钟 HLC**,严格单调递增                                  | 下游 `DeviceConnectStatusSyncHook` / `DevicePingProcessor` 做 **event-time LWW CAS 单调写键**,防异步/乱序/抖动重连导致状态回退 | **禁止当 epoch ms 用**,误写 datetime/时序索引会撑爆 |

---

## 3. HLC 编码（一致性保证）

两侧**编码完全一致**,保证同一设备的事件可单调比较:

```
HLC = (物理毫秒 << 16) | 16 位逻辑计数器
```

| 来源       | 实现                                                                 | 编码                                 |
|----------|--------------------------------------------------------------------|------------------------------------|
| MQTT     | `com.baidu.bifromq.basehlc.HLC`                                    | `物理ms << 16 \| 16位logical`         |
| WS / TCP | `com.mqttsnet.basic.utils.HybridLogicalClockUtil`（util 工程,与雪花算法同处) | `物理ms << 16 \| 16位counter`（**同款**) |

- 数值约为 epoch ms 的 6.5 万倍,**远超 ms** —— 与 `eventUtc`(真实 ms)严格区分。
- 同一毫秒内多事件靠低 16 位计数器保证严格递增。
- 一台设备只走一种协议 → 单一 HLC 源 → 每设备单调,CAS 成立。

---

## 4. 按事件类型（业务场景）

业务事件类型见 `DeviceActionTypeEnum`;每类有**对称的 mqtt.* / websocket.* topic**:

| 业务类型                      | MQTT topic                                                          | WS topic                                 | 影响连接状态     | 兜底状态    | 实体                      |
|---------------------------|---------------------------------------------------------------------|------------------------------------------|------------|---------|-------------------------|
| `CONNECT` 连接成功            | `mqtt.client.connected.topic`                                       | `websocket.client.connected.topic`       | ✅          | ONLINE  | `ClientConnectedEvent`  |
| `DISCONNECT` 主动断开         | `mqtt.client.disconnect.topic`                                      | `websocket.client.disconnect.topic`      | ✅          | OFFLINE | `ClientDisconnectEvent` |
| `CLOSE` 服务端关闭             | `mqtt.server.disconnect.topic`                                      | `websocket.server.disconnect.topic`      | ✅          | OFFLINE | `ClientDisconnectEvent` |
| `KICKED` 被踢线              | `mqtt.device.kicked.topic`                                          | `websocket.device.kicked.topic`          | ✅          | OFFLINE | `KickedEvent`           |
| `PING` 心跳                 | `mqtt.ping.req.topic`                                               | `websocket.ping.req.topic`               | ❌（续命,不改状态） | —       | `PingReqEvent`          |
| `PUBLISH` 数据上行            | `mqtt.distribution.completed.topic`                                 | `websocket.distribution.completed.topic` | ❌          | —       | `DistedEvent`           |
| `DISPATCH_ERROR` 分发失败     | `mqtt.distribution.error.topic`                                     | `websocket.distribution.error.topic`     | ❌          | —       | `DistErrorEvent`        |
| `HEART_TIMEOUT` 心跳超时      | —(MQTT keepalive 超时归 CLOSE)                                         | `websocket.server.disconnect.topic`(broker `afterConnectionClosed` 按 `WsCloseReason.HEART_TIMEOUT` 分流) | ✅          | OFFLINE | `ByServerDisconnectEvent` |
| `ERROR` 协议异常              | —                                                                   | `websocket.distribution.error.topic`(broker `handleTransportError`) | ✅          | OFFLINE | `DistErrorEvent`        |
| `SUBSCRIBE`/`UNSUBSCRIBE` | `mqtt.subscription.acked.topic` / `mqtt.unsubscription.acked.topic` | **WS 无**(订阅模型不适用)                        | ❌          | —       | `SubAckedEvent` / `UnsubAckedEvent` |

`DeviceActionTypeEnum` 还有两个值不由协议接入产出,本表因此没有它们:`INBOUND` 由 rule 的
`SubscriptionSourceLifecycleManager` 在第三方订阅源回灌时写 `device_action` 用;`UNKNOWN` 是解析兜底。

> **连接状态 / 心跳的写入,统一走 `eventHlc` HLC CAS 单调写**(`last_status_event_hlc < eventHlc`
> 才覆盖,防迟到/乱序把已离线翻回在线):
> - **生命周期事件**(`affectsConnectionStatus()=true`:CONNECT/DISCONNECT/CLOSE/KICKED/HEART_TIMEOUT/ERROR)→
    `DeviceConnectStatusSyncHook` → 据 `eventHlc` CAS 写 `device.connect_status`。
> - **PING** → `DevicePingProcessor` → `reportDeviceHeartbeat`:`last_heartbeat_time` 每条 PING 无条件续;
    `connect_status=ONLINE` 走 `eventHlc` CAS(60s 节流避免每条都写)。`eventHlc` 缺失则只续心跳不动状态。
> - ⭐ 全链路**无任何「直写状态」**:迟到 PING(hlc < 已写 DISCONNECT 的 hlc)被 CAS 拒绝,不会错把已离线设备翻回在线。

---

## 5. 各事件实体特有字段

| 实体                      | 特有字段                                                                                                                       | 说明                                                                                        |
|-------------------------|----------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------|
| `ClientConnectedEvent`  | `version` / `userId` / `address` / `channelId` / `keepAliveTimeSeconds`                                                    | 连接握手信息;`keepAliveTimeSeconds` 仅 MQTT 有                                                    |
| `ClientDisconnectEvent` | `version` / `address` / `channelId`                                                                                        | DISCONNECT 与 CLOSE 共用                                                                     |
| `DistedEvent`(PUBLISH)  | `topic` / `messageId` / `qos` / `expiryInterval` / `payload`(Base64) / `payloadHex` / `encoding` / `originalSize` | 设备上行数据;**WS 统一协议**:报文体 `{"topic","payload"}`,`payload` 为统一消息体 JSON 字符串 → `DistedEvent.payload`=Base64(原始报文) |
| `PingReqEvent`(PING)    | `version` / `userId` / `address` / `channelId`                                                                             | 心跳续命                                                                                      |
| `DistErrorEvent`        | `reqId` / `code` / `errorMessage`                                                                                          | 主要场景:下行投设备失败(离线 / inbox 满 / QoS 路径异常);WS 侧的 `ERROR` 也用它                                |
| `KickedEvent`(KICKED)   | `address` / `kickReason`                                                                                                   | 同 clientId 重复接入被顶掉                                                                       |
| `SubAckedEvent` / `UnsubAckedEvent` | `messageId` / `topic` / `address`                                                                              | 订阅 / 退订确认,只有 MQTT 与 TCP 有                                                                |
| `ByServerDisconnectEvent` | `address` / `disconnectCode` / `reason`                                                                                  | 服务端主动关连接;WS 的心跳超时走它                                                                     |
| `ByClientDisconnectEvent` | `address`                                                                                                                | 客户端主动断,当前 WS 走 `ClientDisconnectEvent`,本类留给接入端按需使用                                       |

### 5.1 各事件 Kafka 报文结构(信封 + 特异字段)

每条 Kafka 消息 = **公共信封**(第 2 节:`tenantId` `clientId` `event` `success` `eventHlc` `eventUtc` `timestamp`;
`traceId` 走 Kafka header)+ 下列特异字段。MQTT 由 BifroMQ 插件产出、WS/TCP 由 broker 产出,**字段名一致**;topic 换协议前缀即可。

**连接 CONNECT** · `*.client.connected.topic` · `ClientConnectedEvent`

```json
{
    "tenantId": "1",
    "clientId": "3752151419551744@1",
    "event": "CONNECT",
    "success": "success",
    "eventHlc": 114413000000000,
    "eventUtc": 1746521094000,
    "timestamp": 1746521094123,
    "version": "v1",
    "userId": "dev001",
    "address": "10.0.0.5:51632",
    "channelId": "id-xxx",
    "keepAliveTimeSeconds": 60
}
```

**断开 DISCONNECT** · `*.client.disconnect.topic` ／ **服务端断开 CLOSE** · `*.server.disconnect.topic` ·
`ClientDisconnectEvent`

```json
{
    "tenantId": "1",
    "clientId": "3752151419551744@1",
    "event": "DISCONNECT",
    "success": "success",
    "eventHlc": 114413000000200,
    "eventUtc": 1746521098000,
    "version": "v1",
    "address": "10.0.0.5:51632",
    "channelId": "id-xxx"
}
```

**心跳 PING** · `*.ping.req.topic` · `PingReqEvent`

```json
{
    "tenantId": "1",
    "clientId": "3752151419551744@1",
    "event": "PING",
    "success": "success",
    "eventHlc": 114413000000300,
    "eventUtc": 1746521124000,
    "version": "v1",
    "userId": "dev001",
    "address": "10.0.0.5:51632",
    "channelId": "id-xxx"
}
```

> WS PING 报文是 `{"type":"PING"}`,不带 `heartbeatTime` → mqs 取 `eventUtc` 作心跳时间;MQTT 由插件带 `heartbeatTime`
> 字段。心跳与连接状态的 CAS 写入详见第 4 节末说明。

**数据上行 PUBLISH** · `*.distribution.completed.topic` · `DistedEvent`

```json
{
    "tenantId": "1",
    "clientId": "3752151419551744@1",
    "event": "PUBLISH",
    "success": "success",
    "eventHlc": 114413000000400,
    "eventUtc": 1746521130000,
    "topic": "/v1/devices/3752151419551744/datas",
    "messageId": 123,
    "qos": 0,
    "encoding": "UTF-8",
    "originalSize": 98,
    "payload": "<Base64(原始报文)>",
    "payloadHex": "7b22..."
}
```

> WS 统一协议:设备发 `{"topic":"...","payload":"..."}` → broker 取 `topic`→`DistedEvent.topic`、`payload`→`DistedEvent.payload`=Base64(原始报文)。

**分发失败 DISPATCH_ERROR** · `*.distribution.error.topic` · `DistErrorEvent`

```json
{
    "tenantId": "1",
    "clientId": "3752151419551744@1",
    "event": "DISPATCH_ERROR",
    "success": "success",
    "eventHlc": 114413000000500,
    "eventUtc": 1746521131000,
    "reqId": "req-xxx",
    "code": 1,
    "errorMessage": "device offline"
}
```

---

## 6. 协议场景差异速查

| 维度                    | MQTT(BifroMQ)                          | WS(broker)                                                                             |
|-----------------------|----------------------------------------|----------------------------------------------------------------------------------------|
| 时钟产出                  | 内核 `Event.hlc()/utc()`,插件 report 入口同步抓 | `BaseEvent @Builder.Default`(`HybridLogicalClockUtil.nextHlc()` / `currentTimeMillis`) |
| keepalive             | 协议级,超时归 `CLOSE`                        | 无;broker 应用层心跳超时归 `HEART_TIMEOUT`,投 `websocket.server.disconnect.topic` |
| SUBSCRIBE/UNSUBSCRIBE | 有(SUB_ACKED / UNSUB_ACKED)             | 无                                                                                      |
| 上行报文                  | DISTED payload 带完整 PUBLISH 报文          | `{"topic","payload"}` 统一协议(topic 决定路由,payload 为数据载荷)                                   |
| 被动断细分                 | 18 种(BY_SERVER + 17)统一归 `CLOSE`        | `afterConnectionClosed` 按 `WsCloseReason` 三分流:HEART_TIMEOUT / KICKED / 其余归 `DISCONNECT`;`handleTransportError` 归 `ERROR` |

---

## 7. 接入端硬规约

### 7.1 `payload` 必须是 Base64,与 `encoding` 无关

上行报文是任意字节序列。直接以 String 塞进 JSON 时,UTF-8 解码器会把不合法字节(如 `0xE6`)
替换成替代字符 `0xEF 0xBF 0xBD`,**原始数据被永久破坏**,而且解出来的是一串问号,
看着像设备发错了。

每条 PUBLISH 必须同时带四个字段:

| 字段 | 要求 |
| --- | --- |
| `payload` | **Base64 编码字符串**,原始字节的 Base64 |
| `payloadHex` | 十六进制字符串(无 `0x`,小写),给人工调试与二进制脚本用 |
| `originalSize` | 原始字节数,下游可用 `Base64.decode(payload).length == originalSize` 校验 |
| `encoding` | 原始字节的字符集名,broker WS 侧填 `"UTF-8"` |

> ⚠ **`encoding` 不是开关。** 下游 `InboundScriptTransformer#decodeBody` 无条件执行
> `Base64.decode(payload)`,从不读 `encoding`;全链路也没有任何一处按它分支,它只是透传给脚本的说明字段。
> 所以把 `encoding` 写成 `"base64"` 或不写,都不会改变解码行为 —— 但 `payload` 没做 Base64
> 就会解出乱码,而且不报错。

接入端伪码:

```java
byte[] raw = frame.getPayloadBytes();
event.setPayload(Base64.encode(raw));
event.setPayloadHex(HexUtil.encodeHexStr(raw));
event.setOriginalSize(raw.length);
event.setEncoding(StandardCharsets.UTF_8.name());
```

### 7.2 `tenantId` 谁说了算

事件体里的 `tenantId` 与 Kafka header 里的都只是**临时值**。PRE 阶段
`DeviceCacheEnricher` 拿到设备缓存后,以**缓存里的 tenantId 为权威**无条件覆盖,
后续切库、落库、桥接用的都是它。

接入端仍必须带上 `tenantId`(设备查找要用),但不要指望用它来指定数据落到哪个租户库。
缓存查不到设备时只 warn 不阻塞,后续 stage 自行 null check。

### 7.3 `clientId` 格式

`{deviceIdentification}@{tenantId}`,例如 `3752151419551744@1` ——
**租户在 `@` 后面**,与 link 认证接口同源。MQTT v3.1.1 有 23 字节限制,新场景直接走 v5。

### 7.4 新协议接入验收清单

topic 前缀换成自己的协议标识,其余 1:1 对齐(见第 1.1 节),然后逐条验:

- [ ] 设备上线 → `*.client.connected.topic` 有 CONNECT,`device.connect_status` 变 ONLINE
- [ ] 设备发数据 → `*.distribution.completed.topic` 有 PUBLISH,
      且 `Base64.decode(payload).length == originalSize`
- [ ] `device_action` 表新增 type=PUBLISH,时序库收到解析后的属性
- [ ] 心跳 → `*.ping.req.topic` 有 PING,状态保持 ONLINE
- [ ] 设备断开 → `*.client.disconnect.topic` 有 DISCONNECT,状态变 OFFLINE
- [ ] 拔网线等异常断 → 走到对应的 CLOSE / KICKED / HEART_TIMEOUT topic,而不是全归 DISCONNECT
- [ ] 桥接联调:配一条产品 = 该协议设备、事件类型 = PUBLISH 的桥接规则,
      第三方下游收到的 envelope 与 MQTT 完全一致
- [ ] 有订阅语义才验 `*.subscription.acked` / `*.unsubscription.acked`;没有就不必补这两个 topic

`eventType` 一律用 `DeviceActionTypeEnum` 的标准值,不要用协议原生事件名。
`ProtocolKafkaPayloadParser#inferEventType` 的顺序是 **JSON `eventType` 显式 → topic 查表 → 兜底 `PUBLISH`**:
写了个认不出来的名字并不会报错,而是**静默退回按 topic 判**;topic 也不在表里就当成 `PUBLISH`。
表现是一条 CONNECT 被当数据上行处理掉,日志干净。

---

> **新增协议接入端**:产出 `BaseEvent` 子类即可,`eventHlc/eventUtc/timestamp` 由 `@Builder.Default` 自动盖戳,无需手动设;mqs
> 侧零改动(协议中立直读)。
