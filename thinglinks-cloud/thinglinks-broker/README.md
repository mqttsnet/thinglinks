# thinglinks-broker · 协议接入适配层

> ThingLinks IoT 云平台 5 个核心微服务之一(broker / [link](../thinglinks-link/README.md) / [mqs](../thinglinks-mqs/README.md) / [rule](../thinglinks-rule/README.md) / tds)。
> **本服务不是 MQTT broker 本体**:真正的 MQTT broker 是外部独立部署的 [BifroMQ](https://bifromq.io);本服务是 **broker 适配层 + 平台自带的 WebSocket broker 集群实现**。

---

## 🚀 快速导航

| 我想... | 直接看 |
| --- | --- |
| 看 MQTT 适配怎么发消息 / 踢线 / 查 session | [MqttBrokerService](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/MqttBrokerService.java) · [Impl](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/impl/MqttBrokerServiceImpl.java) |
| 看 WS broker 集群下行命令定向投递 | [WebSocketBrokerServiceImpl](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/service/impl/WebSocketBrokerServiceImpl.java) · [WsDeviceClusterHolder](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WsDeviceClusterHolder.java) · [WsDeviceSessionRegistry](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/common/session/WsDeviceSessionRegistry.java) |
| 看 WS 设备接入(建连 / 上行 / 关闭) | [DeviceOpenAccessProtocolWebSocketHandler](thinglinks-broker-controller/src/main/java/com/mqttsnet/thinglinks/broker/ws/endpoint/DeviceOpenAccessProtocolWebSocketHandler.java) · [WsDeviceHandshakeInterceptor](thinglinks-broker-controller/src/main/java/com/mqttsnet/thinglinks/broker/ws/endpoint/WsDeviceHandshakeInterceptor.java) |
| 看 WS 心跳超时 / 在线续期 | [WsHeartbeatTracker](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/heartbeat/WsHeartbeatTracker.java) · [WsHeartbeatTimeoutChecker](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/heartbeat/WsHeartbeatTimeoutChecker.java) |
| 调本服务的远程接口(其它服务用) | [thinglinks-broker-api](thinglinks-broker-facade/thinglinks-broker-api/) |
| 看启动类 / 端口 / Nacos 配置 | [BrokerServerApplication](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/BrokerServerApplication.java) · [application.yml](thinglinks-broker-server/src/main/resources/application.yml) · [thinglinks-broker-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-broker-server.yml) |
| 看容器化部署 | [Dockerfile](thinglinks-broker-server/Dockerfile) |

---

## 1. 服务定位 / 5 子模块分工

`thinglinks-broker` 是 **协议接入适配层**,只做两件事:

1. **MQTT broker 适配** —— 把外部 BifroMQ 的 HTTP 管理 API 封装成平台统一的 `MqttBrokerService` + Facade,业务侧(link / mqs / rule / 上层 OpenAPI)看不见 BifroMQ。
2. **WebSocket broker(平台自带,集群分布式)** —— 平台自实现的 WS broker,持有 ws 设备 session、通过 Redis 注册表定位 + Stream 定向投递下发命令,让多副本部署下任一节点都能把命令送到设备所在节点。

| 子模块 | 角色 | 关键依赖 |
| --- | --- | --- |
| [thinglinks-broker-entity](thinglinks-broker-entity/) | DTO / VO / 枚举,被 facade / biz / controller 共用 | 无 |
| [thinglinks-broker-facade](thinglinks-broker-facade/) | 三态部署的 Facade(api 接口 + boot/cloud 实现) | 见 第 5 节 |
| [thinglinks-broker-biz](thinglinks-broker-biz/) | 核心业务实现 ── MQTT 适配 + WS broker | BifroMQ HTTP API · Redis · Kafka |
| [thinglinks-broker-controller](thinglinks-broker-controller/) | REST + WebSocket 端点暴露 | spring-websocket · Spring Web |
| [thinglinks-broker-server](thinglinks-broker-server/) | Spring Boot 启动器 | 见 [BrokerServerApplication](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/BrokerServerApplication.java) |

---

## 2. 两大业务维度俯瞰

| 维度 | MQTT broker 适配 | WebSocket broker(平台自带) |
| --- | --- | --- |
| **broker 在哪** | 外部 ── BifroMQ 进程 | 本服务进程内(spring-websocket) |
| **本服务承担** | HTTP API 客户端 + 业务封装 | session 持有 + 集群路由 + 心跳 |
| **session 持有方** | BifroMQ 自己 | 本服务([WebSocketSubject.Holder](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WebSocketSubject.java) 内存表) |
| **设备上行入口** | BifroMQ → mqs(BifroMQ rule) | `handleTextMessage` → Kafka → mqs |
| **下行命令入口** | `MqttBrokerService.publishMessage` → BifroMQ `/pub` | `WebSocketBrokerService.publishMessage` → 注册表定位 → 持有 session 的节点 → socket |
| **集群协作** | BifroMQ 自身集群 | Kafka 独立实例 Group 广播 + Redis session 信息(多节点共享在线 / 渠道) |

⭐ 两个维度共用同一 spring boot 进程,但代码完全按包路径隔离:`broker.mqtt.*` vs `broker.ws.*`,公共能力放 `broker.common.*`。

---

## 3. MQTT broker 适配(对接 BifroMQ 外部 broker)

### 3.1 调用链

```
业务侧 (link / mqs / openapi)
  → MqttBrokerOpenInnerFacade           (HTTP Interface / boot)
    → /inner/mqttBrokerOpen/...         (REST,controller)
      → MqttBrokerService                 (业务编排,本服务 biz)
        → BifroMqFacade                   (BifroMQ HTTP API 包装)
          → BifroMQApi HTTP Interface     ── url 由 spring.http.serviceclient.bifromq-api.base-url 配置
            → BifroMQ HTTP API (:18091)
```

### 3.2 核心能力(8 个方法,见 [MqttBrokerService](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/MqttBrokerService.java))

| 方法 | BifroMQ HTTP | 用途 |
| --- | --- | --- |
| `publishMessage` | `POST /pub` | 下行发消息到设备 topic |
| `getSessionInfo` | `GET /session` | 查 MQTT session 详情 |
| ⭐ `isOnline` | `GET /session` | **三态在线判定**(在线 / 离线 / 不确定),是设备 status 同步核心 |
| `expireSession` | `DELETE /session` | 按租户批量过期持久 session |
| `killClientConnection` | `DELETE /kill` | 踢线 |
| `addTopicSubscription` | `PUT /sub` | 给 session 加订阅 |
| `removeTopicSubscription` | `DELETE /unsub` | 取消订阅 |
| `retainMessage`(仅 [BifroMqFacade](thinglinks-broker-facade/thinglinks-broker-api/src/main/java/com/mqttsnet/thinglinks/broker/BifroMqFacade.java)) | `POST /retain` | 保留消息(retain) |

### 3.3 三态在线判定(`isOnline`)

⭐ **关键设计**:不要把 broker 异常误判成"离线",否则设备状态机会被刷脏。实现见 [MqttBrokerServiceImpl#isOnline](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/impl/MqttBrokerServiceImpl.java)。

| 来源 | 语义 | 返回 |
| --- | --- | --- |
| `getSessionInfo` 2xx + 非空 | 在线 | `R.success(true)` |
| HTTP 404 → [SessionNotFoundException](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/exception/SessionNotFoundException.java) | 离线 | `R.success(false)` |
| 任意其它异常(网络 / 反序列化 / 5xx) | **不确定** | `R.fail(...)` ── 调用方必须保留现状,不许写库 |

依赖方:见 [DeviceSyncInnerServiceImpl](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/device/service/impl/DeviceSyncInnerServiceImpl.java) 的 broker session 探活对账。

### 3.4 下行 payload 处理

`publishMessage` 已经在 [PublishMessageRequestVO](thinglinks-broker-entity/src/main/java/com/mqttsnet/thinglinks/vo/query/PublishMessageRequestVO.java) 里支持 `forceBase64Decode`,实现细节见 [MqttBrokerServiceImpl#callPublishBifromqApi](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/impl/MqttBrokerServiceImpl.java);BifroMQ 强制要二进制 payload,不能直接发 String。

---

## 4. WebSocket broker(平台自带,集群分布式)

### 4.1 角色分工

| 角色 | 在哪 |
| --- | --- |
| WS 设备接入处理器(Spring `WebSocketHandler`) | [DeviceOpenAccessProtocolWebSocketHandler](thinglinks-broker-controller/src/main/java/com/mqttsnet/thinglinks/broker/ws/endpoint/DeviceOpenAccessProtocolWebSocketHandler.java) |
| 租户口径收口(会话 / Redis / 集群路由三处共用) | [WsTenantResolver](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WsTenantResolver.java) |
| 上行越权门(设备只能写自己名下 topic) | [WsTopicOwnership](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WsTopicOwnership.java) |
| 设备事件投 Kafka(按 clientId 分区 + 链路头) | [WsDeviceEventPublisher](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/kafka/WsDeviceEventPublisher.java) |
| 节点内 session 表 | [WebSocketSubject.Holder](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WebSocketSubject.java)(ConcurrentHashMap) |
| WS 设备 session 信息(Redis,多节点共享) | [WsDeviceSessionRegistry](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/common/session/WsDeviceSessionRegistry.java)(存 [WsDeviceSessionInfo](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/cache/broker/ws/WsDeviceSessionInfo.java),TTL 90s) |
| 集群路由登记 + 定向投递 | [WsDeviceClusterHolder](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WsDeviceClusterHolder.java)(Redis 注册表定位节点,跨节点走 Redis Stream) |
| 端点注册(`@EnableWebSocket` + `WebSocketConfigurer`) | [WebSocketConfig](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/broker/config/WebSocketConfig.java) ── ⚠ **必须放 broker-server 主应用模块**(挨着启动类):注册 handler 要注入 controller 层 Bean,放 biz 会成环 |
| 集群消费侧(读本节点 Stream + 注册项续期) | [WebSocketClusterConfig](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/broker/config/WebSocketClusterConfig.java) |

### 4.2 上行链路(设备 → mqs)

**连接地址**(经网关 `wsBroker` 路由):
`ws://<gw>/wsBroker/anyUser/deviceOpenSocket/accessProtocol/socket/{tenantId}/{clientId}?username=&password=`
— 租户优先取路径段 `{tenantId}`,缺失时退到 `clientId` 的 `@租户` 后缀(与 link 认证接口同源,见 `WsTenantResolver`);username/password 走 query 做账号认证。

**报文统一协议**:业务帧 `{"topic":"<ThingLinks Topic>","payload":"<统一消息体JSON字符串>"}`(topic、payload 都在报文里);心跳帧 `{"type":"PING"}`。

```
设备 ─── ws 握手 ──▶ broker-A.WsDeviceHandshakeInterceptor
                  └─ 从 query 取 username/password 存握手属性(每连接一份,不再是端点级共享 map)

                 ▶ broker-A.afterConnectionEstablished
                  ├─ 同步调 link 设备认证 (DeviceOpenAnyTenantFacade.clientConnectionAuthentication, ACCOUNT_MODE)
                  │  ⭐ 必须同步:容器保证本回调跑完才派发消息,异步认证会让设备的第一帧被鉴权门丢掉
                  ├─ 顶掉本节点同 clientId 的旧连接(发 KICK 帧 → close),与 MQTT「一机一连接」对齐
                  ├─ 构建 WsDeviceSessionInfo{clientId,tenantId,username,deviceIdentification,productIdentification,protocol,channelId,connectTime}
                  │            存入 session attributes ── ⭐「信息存在 == 已认证」,替代独立 wsAuthenticated 标记
                  ├─ WebSocketSubject.Holder.registerSession() + WsDeviceClusterHolder.register()(集群路由登记)
                  ├─ WsDeviceSessionRegistry.save()(写 Redis 供多节点共享)
                  └─ Kafka → websocket.client.connected.topic → mqs

设备 ─── 报文 ──▶ broker-A.handleTextMessage(只收 text;clientId/租户 全从会话信息取,无需重复解析)
                  ├─ 鉴权门:取不到会话信息 → 丢弃,杜绝冒充灌数据
                  ├─ WsHeartbeatTracker.update()  ── 任何报文都刷本地 lastActiveTime(节点内存级存活)
                  ├─ PING 帧(按 type 字段严格判定)→ 回 PONG + Kafka websocket.ping.req.topic
                  │                                  ── 经 DevicePingProcessor 平台续命 + CAS 在线校准(与 BifroMQ PING 对齐)
                  └─ 业务帧 {topic,payload}
                       ├─ 越权门 WsTopicOwnership ── 平台 topic 的设备段必须是本连接认证过的设备,否则丢弃
                       └─ Kafka websocket.distribution.completed.topic(topic 决定下游路由,payload 为数据载荷)

设备 ─── close ──▶ broker-A.afterConnectionClosed
                  ├─ WsDeviceSessionRegistry.removeIfChannel()      ── 只删本连接那条,避免重连时误删新连接的记录
                  ├─ 按关闭动因投 Kafka(仅认证通过的会话发,未认证不发配对事件):
                  │    设备自己断/网络断 → websocket.client.disconnect.topic   (DISCONNECT)
                  │    心跳超时被服务端关 → websocket.server.disconnect.topic   (HEART_TIMEOUT)
                  │    同 clientId 被顶   → websocket.device.kicked.topic       (KICKED)
                  └─ WebSocketSubject.unregisterSession();无其它 session 时才 removeSubject + 集群注销
```

> ⚠ **越权门为什么在接入层**:下游 `AbstractMessageHandler#resolveDeviceCache` 是按 **topic 里的设备段**回源的 ──
> 设备 A 往 `/v1/devices/B/datas` 发一帧,数据就落到 B 名下。消息到了 mqs 已无从判断作者是谁,只有持有会话的接入层知道。
> 网关代子设备上报走的是**网关自己**的 topic(子设备在 payload 的 `devices[].deviceId` 里枚举),不会被误伤。
> 与 MQTT 的差异:MQTT 由 BifroMQ 插件做完整 ACL 规则匹配且**没配规则即拒绝**;WS 这里只做归属校验,
> 照搬"没规则就拒"会把没配 ACL 的存量设备直接挡死。规则级对齐是后续项。

> ⚠ **文本帧上限**:容器默认只有 8192 字节,超了 Tomcat 直接以 1009 关连接(设备侧只看到"连上就断")。
> 已在 [WebSocketConfig](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/broker/config/WebSocketConfig.java)
> 抬到 32KB,可用 `thinglinks.ws.max-text-message-size` 覆盖。**缓冲区按连接预分配**,
> 单连接常驻约 `文本上限 × 2 + 二进制上限` 字节,上调前先算内存。

> ⭐ 事件投 Kafka 统一走 [WsDeviceEventPublisher](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/kafka/WsDeviceEventPublisher.java):
> **key = clientId**(同设备事件落同分区才谈得上顺序,与 MQTT 侧插件分区口径一致)+ 带 `X-Trace-Id` / `X-Tenant-Id`
> 两个头(mqs 入站消费者据此串链路、预置租户上下文)。

> ⭐ 事件统一带时钟:broker 产出的 `ClientConnectedEvent` / `PingReqEvent` / `DistedEvent` 等均继承 `BaseEvent`,
> 经 `@Builder.Default` 自动盖 `eventHlc`(`HybridLogicalClockUtil`,编码同 BifroMQ 内核 HLC)/ `eventUtc`,
> 下游 mqs 据此做连接状态 / 心跳的单调写,详见 [事件字段契约](../thinglinks-mqs/thinglinks-mqs-entity/README.md)。

### 4.3 下行命令定向投递(⭐ 集群分布式核心)

业务侧调任一 broker 节点,该节点查集群注册表定位持有连接的节点:本节点持有就直推 socket,否则投一条 Redis Stream 给目标节点。实现见 [WebSocketBrokerServiceImpl#publishMessage](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/service/impl/WebSocketBrokerServiceImpl.java) + [WsDeviceClusterHolder](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/session/WsDeviceClusterHolder.java)。

```
业务侧 → broker-B(入口任一节点).WebSocketBrokerService.publishMessage(vo)
  ① 租户口径:WsTenantResolver.resolve(请求租户, clientId) ── 必须与建连登记时同源,否则查不到
  ② 在线校验:WsDeviceSessionRegistry.isOnline(tenant, clientId) → 查 Redis session 信息;不在线 → throw BizException("设备不在线")
  ③ 编码:WsCommandProtocolEncoder.encodeDown(topic, payload, messageId)(一次性编码,各路径共用同一份)
  ④ 定位:WsNodeRegistry.lookup(BROKER, ws.command.downlink, {tenant, clientId}) → 目标节点集合
        ├─ 目标是本节点 ──▶ publishLocal() ──▶ WebSocketSubject.notify(json) ──▶ socket(不绕 Redis)
        └─ 目标是别的节点 ──▶ Redis Stream(每节点一条流) ──▶ 该节点 WsStreamConsumer ──▶ publishLocal()
```

⭐ 这取代了早期两版方案:"Redis 存 owner ip:port + RestTemplate 反向调用"(容器换 IP / 端口不可达就断)与 "Kafka 全量广播 + 各节点自行过滤"(为让每个节点都收到,得用 assign 模式绕开消费组、把分区区间写死在代码里,N 个节点即 N 倍无效投递)。注册表定位后只有持有连接的节点会收到,WS 扇出也不再依赖 Kafka。注册项带 TTL 并由 [WsRegistryRenewer](../thinglinks-public/thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/cluster/WsRegistryRenewer.java) 周期续期,节点异常退出靠过期收敛。

### 4.4 心跳与超时

| 组件 | 角色 |
| --- | --- |
| [WsHeartbeatTracker](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/heartbeat/WsHeartbeatTracker.java) | 设备任意上行报文都调一次,只刷本地 `lastActiveTime`。设备 ws 连接只存在于一个节点,本方法也只在该节点被调用,无需跨节点广播 |
| [WsHeartbeatTimeoutChecker](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/heartbeat/WsHeartbeatTimeoutChecker.java) | 节点本地 ScheduledExecutor,每 30s 扫一次:未超时的会话重写 Redis session(续 TTL + 自愈);`now - lastActiveTime > 90s` 的打 `HEART_TIMEOUT` 标记后 `session.close()` → 触发关闭回调链路 |

参数(默认值)可在 nacos 覆盖:`thinglinks.ws.heartbeat.timeout-ms=90000` · `thinglinks.ws.heartbeat.check-interval-ms=30000`。

⭐ **两层心跳,各司其职**(别混):

| 层 | 触发 | 作用 | 写哪 |
| --- | --- | --- | --- |
| broker 内存级存活 | 任何报文(`WsHeartbeatTracker`) | 防 90s 超时关连接 | 本地 `lastActiveTime`(连接只在一个节点,无需跨节点同步) |
| Redis session 信息续期 | 任何报文(端点 `touchHeartbeat` → `save`) | 续 90s TTL + 自愈 + 刷 `lastActiveTime`,与本地存活同节奏,保证多节点在线判断准 | Redis `def_ws_session:{clientId}` |
| 平台 DB `last_heartbeat_time` | **仅 PING 帧** → Kafka PING topic → mqs `DevicePingProcessor` | 业务展示心跳时间 + CAS 校准在线 | link `device.last_heartbeat_time`(无条件续)+ `connect_status`(走 eventHlc CAS 单调写) |

即:数据帧只刷内存存活(不更新 DB 心跳时间),与 MQTT 一致;DB 心跳时间只由 PING 推进。下游处理见 [thinglinks-mqs/README.md](../thinglinks-mqs/README.md)。

---

## 5. Facade 三态部署(api / boot-impl / cloud-impl)

ThingLinks 通用 facade 拆分:**接口在一个 jar**,**进程内实现在另一个 jar**,**远程实现在第三个 jar**。其它服务按部署形态(单体 / 微服务)二选一引入实现 jar。

| 子模块 | 内容 | 何时引入 |
| --- | --- | --- |
| [thinglinks-broker-api](thinglinks-broker-facade/thinglinks-broker-api/) | Facade 接口定义 | 总是引入(只依赖接口) |
| [thinglinks-broker-boot-impl](thinglinks-broker-facade/thinglinks-broker-boot-impl/) | 直接调本进程 `MqttBrokerService` / `WebSocketBrokerService` | 单体部署(broker 与调用方同 JVM) |
| [thinglinks-broker-cloud-impl](thinglinks-broker-facade/thinglinks-broker-cloud-impl/) | 通过 Spring HTTP Interface 调远端 broker REST;客户端与降级在 [BrokerServerHttpServiceConfiguration](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/BrokerServerHttpServiceConfiguration.java) 统一注册 | 微服务部署(默认) |

四个对外 Facade:

| Facade | 接口 | boot 实现 | cloud 客户端 | 降级 |
| --- | --- | --- | --- | --- |
| DeviceDownlink | [DeviceDownlinkFacade](thinglinks-broker-facade/thinglinks-broker-api/src/main/java/com/mqttsnet/thinglinks/broker/DeviceDownlinkFacade.java) ⭐ | [boot](thinglinks-broker-facade/thinglinks-broker-boot-impl/src/main/java/com/mqttsnet/thinglinks/broker/DeviceDownlinkFacadeImpl.java) | [Api](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/DeviceDownlinkApi.java) + [cloud Impl](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/facade/impl/DeviceDownlinkFacadeImpl.java) | [Fallback](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/fallback/DeviceDownlinkApiFallback.java) |
| MqttBroker | [MqttBrokerOpenInnerFacade](thinglinks-broker-facade/thinglinks-broker-api/src/main/java/com/mqttsnet/thinglinks/broker/MqttBrokerOpenInnerFacade.java) | [boot](thinglinks-broker-facade/thinglinks-broker-boot-impl/src/main/java/com/mqttsnet/thinglinks/broker/MqttBrokerOpenInnerFacadeImpl.java) | [Api](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/MqttBrokerOpenInnerApi.java) + [cloud Impl](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/facade/impl/MqttBrokerOpenInnerFacadeImpl.java) | [Fallback](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/fallback/MqttBrokerOpenInnerApiFallback.java) |
| WebSocketBroker | [WebSocketBrokerOpenInnerFacade](thinglinks-broker-facade/thinglinks-broker-api/src/main/java/com/mqttsnet/thinglinks/broker/WebSocketBrokerOpenInnerFacade.java) | [boot](thinglinks-broker-facade/thinglinks-broker-boot-impl/src/main/java/com/mqttsnet/thinglinks/broker/WebSocketBrokerOpenInnerFacadeImpl.java) | [Api](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/WebSocketBrokerOpenInnerApi.java) + [cloud Impl](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/facade/impl/WebSocketBrokerOpenInnerFacadeImpl.java) | [Fallback](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/fallback/WebSocketBrokerOpenInnerApiFallback.java) |
| BifroMQ 原生 API | [BifroMqFacade](thinglinks-broker-facade/thinglinks-broker-api/src/main/java/com/mqttsnet/thinglinks/broker/BifroMqFacade.java) | [boot](thinglinks-broker-facade/thinglinks-broker-boot-impl/src/main/java/com/mqttsnet/thinglinks/broker/BifroMqFacadeImpl.java) | [Api](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/BifroMQApi.java) + [cloud Impl](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/facade/impl/BifroMqFacadeImpl.java) | [Fallback](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/fallback/BifroMQApiFallback.java) |

⭐ `DeviceDownlinkFacade` 是 link / mqs 的统一下行入口,由 broker 按设备协议分流。`BifroMqFacade` 是给 **job / 任务调度** 直接用的"裸 BifroMQ API";一般业务请优先走 `DeviceDownlinkFacade`,需要 MQTT session 三态探活时再用 `MqttBrokerOpenInnerFacade`。

### 5.1 下行分流

调用方组装协议无关的 [DownlinkCommand](thinglinks-broker-entity/src/main/java/com/mqttsnet/thinglinks/vo/query/DownlinkCommand.java),
由 [DeviceDownlinkDispatchService](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/DeviceDownlinkDispatchService.java)
按 `protocolType` 选一个 [DownlinkChannelSender](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/DownlinkChannelSender.java) 实现:

| 协议 | 实现 | 状态 |
| --- | --- | --- |
| `MQTT` | [MqttDownlinkSender](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/MqttDownlinkSender.java) | 经 BifroMQ `/pub`,按 topic 路由 |
| `WEBSOCKET` | [WebSocketDownlinkSender](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/WebSocketDownlinkSender.java) | 按 clientId 定位持有 session 的节点(第 4.3 节) |
| `TCP` | [TcpDownlinkSender](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/TcpDownlinkSender.java) | **占位实现** —— broker 尚无 TCP session 推送通道,调用返回失败并打 `[downlink.tcp]` 告警,不阻断业务 |

协议取值定义在 [DownlinkProtocols](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/downlink/DownlinkProtocols.java),
与 link 的 `ProtocolTypeEnum#getValue()` 对齐 —— broker-biz 刻意不依赖 link 的枚举,用字符串常量承载。

---

## 6. 跨服务联动

### 6.1 mqs 主动调 broker(下行)

mqs 收到设备上行消息后,经常需要回写响应到设备(如 OTA 升级 / 命令回执 / 时间同步)。典型场景:

| mqs 处理器 | 调用 | 用途 |
| --- | --- | --- |
| [TimeSyncRequestHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/TimeSyncRequestHandler.java) | `DeviceDownlinkFacade.dispatch` | 时间同步响应 |
| [OtaCommandResponseHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/OtaCommandResponseHandler.java) | 同上 | OTA 命令响应 |
| [CommandResponseHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/CommandResponseHandler.java) | 同上 | 通用命令响应 |
| [DeviceDatasHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/DeviceDatasHandler.java) / [QueryDeviceHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/QueryDeviceHandler.java) / [SecretKeyHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/SecretKeyHandler.java) 等 | 同上 | 各类 ack / 推送 |

mqs 处理器统一通过 [AbstractMessageHandler](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/uplink/handler/factory/AbstractMessageHandler.java) 持有 `DeviceDownlinkFacade` 引用,组装协议无关的 `DownlinkCommand` 后交给 broker 分流。

### 6.2 link 调 broker(踢人 / 命令下发)

| link 服务 | 调用 | 用途 |
| --- | --- | --- |
| [DeviceActionServiceImpl](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/device/service/impl/DeviceActionServiceImpl.java) | `mqttBrokerOpenInnerFacade.closeConnection` | 设备禁用 / 解绑时主动踢线 |
| [DeviceCommandServiceImpl](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/device/service/impl/DeviceCommandServiceImpl.java) | `DeviceDownlinkFacade.dispatch` | 统一命令下发(按设备协议路由 MQTT / WS) |
| [OtaTaskExecutionHandler](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/ota/service/statemachine/event/handler/OtaTaskExecutionHandler.java) | `MqttBrokerOpenInnerFacade` + `WebSocketBrokerOpenInnerFacade` | OTA 状态机执行任务下发 |

### 6.3 broker 调 link(认证)

WS 设备连接建立时,broker 同步反向调 link 做认证 —— 认证完成前不放行任何上行。

| 调用方 | 远程接口 | 用途 |
| --- | --- | --- |
| [DeviceOpenAccessProtocolWebSocketHandler](thinglinks-broker-controller/src/main/java/com/mqttsnet/thinglinks/broker/ws/endpoint/DeviceOpenAccessProtocolWebSocketHandler.java) | `DeviceOpenAnyTenantFacade.clientConnectionAuthentication`(ACCOUNT_MODE,认证结果带回 deviceInfoResult 用于建会话上下文) | 认证失败 → `session.close(NOT_ACCEPTABLE)` |

> ⚠ **依赖**:`DeviceOpenAnyTenantFacade` 的实现(`@Service` + HTTP Interface)在 `thinglinks-link-cloud-impl`,broker-server 必须引它(broker-biz 只引了 link-api 接口);缺它启动期 handler 就注入不到 bean。

### 6.4 broker → Kafka → mqs(WS 上行事件结构)

broker WS 端点把上行事件封装成 `BaseEvent` 子类投 Kafka。每条 = **公共信封** + 特异字段;信封里 `eventHlc`(因果时钟,CAS 单调写键,数值远超 ms)/ `eventUtc`(真实发生 epoch ms)/ `timestamp` 由 `BaseEvent @Builder.Default` **自动盖戳**(`eventHlc` 走 `HybridLogicalClockUtil`,编码同 BifroMQ 内核 HLC)。

| 事件 | Kafka topic(`MqsWebSocket.*`,实际值)| 触发 | 实体 | 特异字段(信封外) |
| --- | --- | --- | --- | --- |
| CONNECT | `websocket.client.connected.topic` | 连接建立且认证通过 | `ClientConnectedEvent` | `version` `userId` `address` `channelId` `keepAliveTimeSeconds` |
| PING | `websocket.ping.req.topic` | 上行 `{"type":"PING"}`(同时回 PONG) | `PingReqEvent` | `version` `userId` `address` `channelId` |
| PUBLISH | `websocket.distribution.completed.topic` | 上行 `{topic,payload}` | `DistedEvent` | `topic` `messageId` `qos` `payload`=Base64(原始报文) `payloadHex` `encoding` `originalSize` |
| DISCONNECT | `websocket.client.disconnect.topic` | 连接关闭(仅认证通过)| `ClientDisconnectEvent` | `version` `address` `channelId` |
| HEART_TIMEOUT | `websocket.server.disconnect.topic` | 心跳超时被服务端关 | `ByServerDisconnectEvent` | `address` `reason` |
| KICKED | `websocket.device.kicked.topic` | 同 clientId 重复接入,旧连接被顶 | `KickedEvent` | `address` `kickReason` |
| DISPATCH_ERROR | `websocket.distribution.error.topic` | `@OnError` | `DistErrorEvent` | `reqId` `code` `errorMessage` |

示例(CONNECT / PUBLISH):

```json
// CONNECT → websocket.client.connected.topic
{ "tenantId":"1", "clientId":"3752151419551744@1", "event":"CONNECT", "success":"success",
  "eventHlc":114413000000000, "eventUtc":1746521094000, "timestamp":1746521094123,
  "version":"v1", "userId":"dev001", "address":"10.0.0.5:51632", "channelId":"id-xxx", "keepAliveTimeSeconds":60 }

// PUBLISH → websocket.distribution.completed.topic(设备发 {"topic","payload"} → topic/payload)
{ "tenantId":"1", "clientId":"3752151419551744@1", "event":"PUBLISH", "success":"success",
  "eventHlc":114413000000400, "eventUtc":1746521130000,
  "topic":"/v1/devices/3752151419551744/datas", "messageId":123, "qos":0,
  "encoding":"UTF-8", "originalSize":98, "payload":"<Base64(原始报文)>", "payloadHex":"7b22…" }
```

> Topic 统一定义在 `KafkaTopicConstant`;WS 主题与 MQTT `mqtt.*` 一一对称(`websocket.*`)。**全部 5 类事件的完整 JSON + 字段语义 + 三协议对称入口**见 [事件字段契约 第 5.1 节 / 第 1.1 节](../thinglinks-mqs/thinglinks-mqs-entity/README.md)。下游消费见 [thinglinks-mqs/README.md](../thinglinks-mqs/README.md)。

---

## 7. 部署与配置

### 7.1 启动

| 项 | 值 |
| --- | --- |
| 主类 | [BrokerServerApplication](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/BrokerServerApplication.java) |
| 服务名 | `thinglinks-broker-server`(注册到 Nacos) |
| Context path | `/broker`(网关路由 predicates 必须对齐) |
| HTTP 端口 | `18790`(见 [Nacos 配置](../docs/config/nacos/DEFAULT_GROUP/thinglinks-broker-server.yml)) |
| JDK | 25(容器基镜 `temurin:25-jdk`,GC = 分代 ZGC) |

### 7.2 Nacos 配置加载(顺序见 [application.yml](thinglinks-broker-server/src/main/resources/application.yml))

`common.yml` · `redis.yml` · `database.yml` · `kafka.yml` · `dynamictp.yml` · `thinglinks-broker-server.yml`

### 7.3 关键外部依赖

| 依赖 | 配置 key | 用途 |
| --- | --- | --- |
| BifroMQ HTTP API | `spring.http.serviceclient.bifromq-api.base-url`（默认 `http://127.0.0.1:18091`） | MQTT 适配 第 3 节 |
| Redis | `redis.yml`(Nacos) | ws session 信息(多节点共享在线 / 渠道,TTL 90s) |
| Kafka | `kafka.yml`(Nacos) | ws 上行事件投 mqs + 下行命令与心跳跨节点广播 |
| Nacos | `bootstrap.*` / `application.yml` | 配置中心 + 服务发现 |

### 7.4 容器化

镜像构建与运行参数见 [Dockerfile](thinglinks-broker-server/Dockerfile)(JVM Xms=4g / Xmx=8g / ZGC / HeapDumpOnOOM)。健康检查 `GET /actuator/health`。

### 7.5 集群部署要点

⭐ 多副本部署 broker 时必须保证:

- **Kafka 必须可用且各 broker 节点接同一套集群** ── 下行命令与心跳 Topic 统一定义在 [KafkaTopicConstant](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaTopicConstant.java)，每实例广播 Group 定义在 [KafkaConsumerGroupConstant](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaConsumerGroupConstant.java)；生产需预创建 Topic。
- Redis 必须可用 ── 设备 session 信息存 Redis(在线判断 / 多节点共享渠道信息);不再需要节点间 IP 反向可达(广播下发不依赖任何节点地址)。
- broker 节点不再需要互相 IP 可达,也不存任何节点地址 —— 下行走 Redis 注册表 + Stream,与节点 IP 无关。

---

## 8. 排查路径

| 症状 | 先看 |
| --- | --- |
| MQTT 发消息失败 | broker 日志 `Preparing to publish message` / `Response from BifroMQApi` → 再查 BifroMQ HTTP 日志 |
| 设备 `isOnline` 一直返回 fail | [MqttBrokerServiceImpl#isOnline](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/mqtt/service/impl/MqttBrokerServiceImpl.java) 异常分支 → 检查 BifroMQ HTTP 可达性 + 鉴权配置 |
| WS 握手 404(落到 `/error`) | 端点没注册 → 确认 [WebSocketConfig](thinglinks-broker-server/src/main/java/com/mqttsnet/thinglinks/broker/config/WebSocketConfig.java) 在 **broker-server** 且有 `@EnableWebSocket`、Configurator 是**顶层类**;URL 用新格式 `socket/{tenantId}/{clientId}`(topic 在报文里,不在路径) |
| WS 建连鉴权报 facade 无 bean | broker-server 缺 `thinglinks-link-cloud-impl` 依赖,见 第 6.3 节 |
| WS 设备连不上 / 不显示在线 | broker 日志 `连接成功` 后是否 `认证成功`(否→查 link 认证:认证方式=账号、username/password=设备字段);在线状态由 mqs 据 `eventHlc` CAS 写,见 mqs README |
| WS 设备 30~90s 内自动断开 | [WsHeartbeatTimeoutChecker](thinglinks-broker-biz/src/main/java/com/mqttsnet/thinglinks/broker/ws/heartbeat/WsHeartbeatTimeoutChecker.java) 日志 `timeout clientId=... idleMs=...` → 确认设备 PING 帧格式 `{"type":"PING"...}` |
| WS 下行命令报"设备不在线: xxx" | Redis 查 `broker:{tenant}:def_ws_session:id:{clientId}` 是否存在 → 不存在则设备真的不在线(或 session 信息已过期 TTL) |
| WS 下行命令发了但设备没收到 | ① 下行请求的租户与建连时是否同源(见 `WsTenantResolver`,对不齐会直接判"设备不在线");② 各节点是否接同一套 Redis;③ `server.port` 是否固定(随机端口下 nodeId 退化为随机值,注册项定位不到);④ 查 [WsStreamConsumer](../thinglinks-public/thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/cluster/WsStreamConsumer.java) 与 producer 日志 |
| 连接关闭后 mqs 收不到 disconnect 事件 | ① 该会话是否真的认证通过过(未认证不发配对事件);② 看 `websocket.client.disconnect.topic` 是否积压;③ broker 日志 `[ws-event] 投递 Kafka 失败` |

---

## 9. 文档维护索引

- 兄弟服务 README:
  - [thinglinks-mqs/README.md](../thinglinks-mqs/README.md) ── 消息接入(Kafka 消费 + 协议解析 + 桥接旁路)
  - [thinglinks-link/README.md](../thinglinks-link/README.md) ── 设备元数据 / 产品 / 物模型 / 命令编排
  - [thinglinks-rule/README.md](../thinglinks-rule/README.md) ── 规则引擎
- BifroMQ HTTP API 契约:见 [BifroMQApi](thinglinks-broker-facade/thinglinks-broker-cloud-impl/src/main/java/com/mqttsnet/thinglinks/broker/api/BifroMQApi.java) 注解(`/pub` `/retain` `/session` `/kill` `/sub` `/unsub`)
- Nacos broker 段配置:[`docs/config/nacos/DEFAULT_GROUP/thinglinks-broker-server.yml`](../docs/config/nacos/DEFAULT_GROUP/thinglinks-broker-server.yml)
- 改 entity / VO 后需要同步:见 [thinglinks-broker-entity](thinglinks-broker-entity/src/main/java/com/mqttsnet/thinglinks/) ── facade api / boot / cloud 三处实现都依赖它
