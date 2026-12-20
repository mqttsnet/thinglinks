# thinglinks-rule —— 规则引擎 / 告警 / 数据桥接 / 插件

> 消费 mqs 投出来的设备事件,做四件事:**按规则外推到第三方系统**(数据桥接)、
> **实时评估场景联动并执行动作**(命令下发 / 告警 / 转发)、**跑 Groovy 规则脚本**、
> **用 pf4j 动态加载插件实例**。
>
> 改代码请同步改本文。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-rule-server` |
| 端口 | `18786`;插件集群心跳 `18787`([thinglinks-rule-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-rule-server.yml)) |
| 网关前缀 | `/rule` |
| 启动入口 | [RuleServerApplication](thinglinks-rule-server/src/main/java/com/mqttsnet/thinglinks/RuleServerApplication.java) |
| 上游 | Kafka `thinglinks-device-event`(mqs 出站,两个消费组各收全量)· Kafka `thinglinks-bridge-ingress`(第三方入站)· 外部订阅源(Kafka / MQTT / RocketMQ / RabbitMQ / Redis / MySQL / HTTP / WebHook) |
| 下游 | 第三方 sink · 告警通道(钉钉 / 企微 / 飞书 / 站内信)· broker(命令下发)· DB 各类日志与记录表 |

---

## 1. 子模块

| 子模块 | 职责 | 关键包 |
|---|---|---|
| [thinglinks-rule-entity](thinglinks-rule-entity/) | 实体 / DTO / VO / 枚举 | `entity.{bridge,plugin,linkage,alarm}` · `dto.bridge` · `dto.linkage` · `enumeration.{bridge,linkage,alarm,plugin,script}` |
| [thinglinks-rule-facade](thinglinks-rule-facade/) | 对外契约 + 两种实现(boot / cloud) | [RuleOpenInnerFacade](thinglinks-rule-facade/thinglinks-rule-api/src/main/java/com/mqttsnet/thinglinks/rule/facade/RuleOpenInnerFacade.java) · [RuleMcpFacade](thinglinks-rule-facade/thinglinks-rule-api/src/main/java/com/mqttsnet/thinglinks/rule/facade/RuleMcpFacade.java) · [RuleJobHandlerFacade](thinglinks-rule-facade/thinglinks-rule-api/src/main/java/com/mqttsnet/thinglinks/rule/facade/RuleJobHandlerFacade.java) |
| [thinglinks-rule-biz](thinglinks-rule-biz/) | 核心实现 | `bridge/`(匹配 / 出站 / trace / 重试)· `service/{execution,linkage,alarm,script,plugin,dashboard,bridge}` |
| [thinglinks-rule-biz-bridge](thinglinks-rule-biz-bridge/) | Kafka 消费 + 订阅源生命周期 | [BridgeDeviceEventConsumer](thinglinks-rule-biz-bridge/src/main/java/com/mqttsnet/thinglinks/bridge/consumer/BridgeDeviceEventConsumer.java) · [RuleTriggerEventConsumer](thinglinks-rule-biz-bridge/src/main/java/com/mqttsnet/thinglinks/bridge/consumer/RuleTriggerEventConsumer.java) · [SubscriptionSourceLifecycleManager](thinglinks-rule-biz-bridge/src/main/java/com/mqttsnet/thinglinks/bridge/source/SubscriptionSourceLifecycleManager.java) |
| [thinglinks-rule-controller](thinglinks-rule-controller/) | REST 端点(见第 8 节) | `bridge/controller` · `linkage/controller` · `alarm/controller` · `plugin/controller` · `inner/controller` |
| [thinglinks-rule-server](thinglinks-rule-server/) | 启动 + 配置 | 启动 main |

**cloud-impl 走 Spring HTTP Interface**(本仓已无 `@FeignClient`):`@HttpExchange` 接口 +
[RuleServerHttpServiceConfiguration](thinglinks-rule-facade/thinglinks-rule-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/RuleServerHttpServiceConfiguration.java)
里的 `@ImportHttpServices` / `@HttpServiceFallback`。

---

## 2. 两个消费组,两条完全不同的链路

同一个 `thinglinks-device-event` topic,两个消费组各收**全量**事件,互不影响:

```
mqs ── Kafka thinglinks-device-event(key = deviceIdentification)──┬── BridgeDeviceEventConsumer ── 数据桥接(第 3 节)
                                                                   └── RuleTriggerEventConsumer  ── 场景联动(第 4 节)
```

两条链路各有独立开关,**不要混用**:

| 开关 | 作用 |
|---|---|
| `thinglinks.rule.bridge.enabled` | 数据桥接消费。关闭时 Kafka 容器只注册不启动,不订阅 topic。与 mqs 侧 `thinglinks.mqs.bridge.enabled` 配套 —— mqs 停出站后这里同步停,避免空转 poll |
| `thinglinks.rule.trigger.enabled` | 场景联动消费 |

消费失败:`AbstractBridgeEventKafkaConsumer` 从 envelope 恢复 `tenantId` / `traceId`,单条处理后清理 `ContextUtil`;
失败记录经 [BridgeDltPublisher](thinglinks-rule-biz-bridge/src/main/java/com/mqttsnet/thinglinks/bridge/consumer/BridgeDltPublisher.java) 进 `<原 topic>.DLT`。

Topic 与消费组统一引用
[KafkaTopicConstant](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaTopicConstant.java) /
[KafkaConsumerGroupConstant](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaConsumerGroupConstant.java),
不从 Nacos 默认值读。

---

## 3. 数据桥接

### 3.1 出站链路

```
Kafka thinglinks-device-event
  ▼ BridgeDeviceEventConsumer(消费组 = 桥接组)
BridgeRuleMatcher.match(envelope)
  │  从缓存/DB 取启用的 data_bridge_rule
  ▼ BridgeMatchStrategyChain —— 按 @Order 链式匹配,任一 MISS 即不命中
SinkDispatcher.dispatch(rule, envelope)
  │  取数据源 → 解析策略 → 规则级 RateLimiter 限流 → Groovy 转换
  │  → 构造 payload/config → Sink 发送 + 指数退避重试 → 失败死信(可选)
  │  → 累积 trace → 异步落库
  ▼
第三方系统
```

`SinkDispatcher` 内部**同步**跑重试链 —— 调用方已经在 Kafka 消费线程或 dynamictp 池上,再套一层异步只会无限嵌套。

### 3.2 匹配策略链

顺序见 [BridgeMatchOrder](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/BridgeMatchOrder.java),
配置结构见 [BridgeMatchConfig](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/matcher/BridgeMatchConfig.java)(序列化自 `data_bridge_rule.match_config_json`)。

| 策略 | 维度 | 配置字段 |
|---|---|---|
| [ProductMatchStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/ProductMatchStrategy.java) | 产品标识 | `productIdentifications`(支持 `["*"]`) |
| [ActionTypeMatchStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/ActionTypeMatchStrategy.java) | 设备动作 | `actionTypes`(支持 `["*"]`) |
| [TopicMatchStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/TopicMatchStrategy.java) | topic 模式 | `topicPatterns`(MQTT 通配 + 平台占位符) |
| [DeviceFilterStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/DeviceFilterStrategy.java) | 设备维度 | `deviceFilter` |
| [PayloadFilterStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/PayloadFilterStrategy.java) | 报文内容(JSONPath / SpEL / Groovy) | `payloadFilter` |
| [TimeWindowStrategy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/match/strategy/TimeWindowStrategy.java) | 时间窗口 | `timeWindow` |

⭐ **全部是字符串匹配**,不引用 mqs 的 `DeviceActionTypeEnum` —— enum 改名不需要动 rule 的代码,
但**历史配置里的字面量要 DBA 迁移**(见第 9 节)。

### 3.3 连接器(数据源 / Sink)

连接器不在本服务实现,统一走公共包 `thinglinks-databridge-starter` 的 SPI
(`ConnectorRegistry` / `Sink` / `ConnectorType` / `ConnectorConfig`)。
本服务只存配置、选类型、发数据。可选类型见 [BridgeSourceTypeEnum](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/enumeration/bridge/BridgeSourceTypeEnum.java):

`KAFKA` · `REDIS` · `ROCKETMQ` · `RABBITMQ` · `MYSQL` · `HTTP` · `WEBHOOK`(HTTP + HMAC 签名)· `MQTT`

> 数据桥接的连接器**独立直连**,不受平台 MQ 可选启用开关(`<ns>.enabled`)影响。

### 3.4 入站链路

```
外部系统 ──(SubscriptionSource 配置)──▶ SubscriptionSourceLifecycleManager 拉起对应订阅
  ▼
Kafka thinglinks-bridge-ingress
  ▼ mqs BridgeIngressKafkaConsumer 按 envelope.targetHandler 分流
    MQTT_FORWARD → 复用 mqs 的解码持久化(不计上行、不出站)
    RAW_INSERT   → 直写 device_action
    RULE_TRIGGER → 回调 rule 触发规则
```

还有一条 HTTP 入口:[BridgeIngressOpenAnyUserController](thinglinks-rule-controller/src/main/java/com/mqttsnet/thinglinks/bridge/controller/anyuser/BridgeIngressOpenAnyUserController.java) `/anyUser/bridge/ingress`,
给只能主动 POST 的第三方用。

### 3.5 执行轨迹(trace)

一条事件从进来到出站的每一步都记在 `rule_bridge_execution_trace` / 步骤明细表里:

| 类 | 作用 |
|---|---|
| [BridgeTraceBuilder](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/trace/BridgeTraceBuilder.java) | 累积一条轨迹 |
| [BridgeStepType](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/trace/BridgeStepType.java) | 步骤类型 |
| [BridgeTraceCompletedEvent](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/trace/BridgeTraceCompletedEvent.java) → [BridgeTraceEventListener](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/listener/BridgeTraceEventListener.java) | 异步落库 |
| [BridgeMaintenanceScheduler](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/bridge/scheduler/BridgeMaintenanceScheduler.java) | 桥接健康检查 + trace 历史清理(xxl-job 调度线程没有 LocalMap,任务里必须先 set tenantId 再切库) |

查询端点:`/bridgeExecutionTrace`(链路回放)与 `/bridgeExecutionStep`(步骤明细)。
**排查「某条事件为什么没出站」就查 trace**,看哪一步 MISS、原因是什么。

---

## 4. 场景联动(实时触发)

### 4.1 事件驱动,不再轮询

[RuleTriggerEventConsumer](thinglinks-rule-biz-bridge/src/main/java/com/mqttsnet/thinglinks/bridge/consumer/RuleTriggerEventConsumer.java)
**设备事件到达即评估**,取代了早期「XXL-Job 轮询 + 数据收集池」的准实时模型:

| 事件 | 处理 |
|---|---|
| `PUBLISH` + `THING_MODEL` | 维护设备最新快照 → 反查设备属性触发规则 → 逐规则评估(左值取消息内的值) |
| `PUBLISH` + `RAW` | **跳过** —— 同一次上报的另一形态,避免双评估 |
| 生命周期事件(CONNECT / DISCONNECT / …) | 反查设备动作触发规则 → 逐规则评估(取值沿用设备动作池,池由 link 在动作落库时维护,不在 mqs 热路径) |

单规则评估失败**不抛出** —— 抛了会触发 MQ 重投,动作重放的风险大于漏评估;排查靠执行日志。

### 4.2 触发索引:事件 → 候选规则

[RuleTriggerIndexService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/RuleTriggerIndexService.java)
是两级 hash 桶 + 读穿 + 进程内 TTL 缓存:

- **桶结构**:产品桶收「全部设备」范围的规则(条件左值 device = all),设备桶收绑定具体设备的规则;消费端取两桶并集。空结论写占位防穿透。
- **一致性是纯 TTL 模型**:规则增删改后最迟一个桶 TTL 生效;桶只在回源时设 TTL,**命中不续期** —— 设备持续上报会持续读桶,续期等于桶永不过期;条件改绑产品后的旧桶残留只造成无效评估(评估时详情已是新条件,不匹配即短路),随桶过期自愈。
- **回源**:`rule_condition` 按 `(conditionType + 启用 + conditionScheme LIKE product)` 粗筛,内存里解析 `conditionScheme` 精确匹配 `(product, device)`,再按规则启用状态过滤。**LIKE 只发生在桶 miss 时**,不在消息热路径。
- 进程内缓存 TTL:`thinglinks.rule.trigger.index-local-cache-seconds`(默认 30s,置 0 只走 Redis)。排查脏索引时改 Nacos 即时生效,不用重启。

### 4.2.1 候选规则按上报属性收窄

索引除了产品桶 / 设备桶，还有**属性桶**与**跨设备兜底桶**：

```
rule_trigger_index:bucket:obj:property:{conditionType}:{product}:{deviceScope}:{serviceCode.propertyCode}
rule_trigger_index:bucket:obj:cross:{conditionType}:{product}
```

`deviceScope` 取 `all` 或具体设备标识，与产品桶 / 设备桶同一套维度。

消费端从已解析的物模型取出本次上报的 `(serviceCode, propertyCode)` 集合，候选 = **各属性桶 ∪ 跨设备兜底桶**。
候选集规模与「引用了本次上报属性的规则数」成正比，不再与产品下的规则总数成正比 ——
产品挂 500 条规则、本次只报一个温度值时，评估的是引用温度的那几条。

两条**正确性约束**，漏一条就是线上漏触发且不报错：

| 约束 | 为什么 |
|---|---|
| 跨设备条件必须进 `cross` 兜底桶 | 条件左值可以指向别的产品/设备，取值走快照而不是事件内值，不能按「本次上报了什么」筛 |
| 属性键拼法两端必须一致 | 建索引用 `RuleTriggerIndexService.propertyKey`，消费端也必须用它；拼法不一致的表现是桶恒 miss、候选恒空、规则完全不触发 |
| 属性桶不能省设备维度 | 省了的话，绑定在 D2 上的规则会成为 D1 上报的候选，评估时落到快照分支读 D2 的值，可能在 D2 没上报的时刻触发动作 |
| 快照写入按**未收窄**的口径判断 | 快照的读者是定时规则与跨设备条件，它们读的属性未必是本次上报的这几个；用收窄后的集合判会漏写 |

属性集合为空时（设备动作触发、或物模型没解析出属性）退回产品桶 ∪ 设备桶的老口径，宁可多评估也不漏。

### 4.2.2 每条消息的开销

规则配置是分钟级变更，评估是毫秒级发生。装配时把 Bean 拷贝与三段 JSON 解析做完，评估只剩内存读取：

| | 优化前(候选 R 条) | 现在 |
|---|---|---|
| 规则详情 Redis GET | R 次 | 0（L1 命中）|
| VO→DTO 反射深拷贝 | R 次 | 0 |
| `conditionScheme` / `antiShakeScheme` / `appointContent` 解析 | 每条规则 3 段 | 0 |
| 快照 GET+SET | 每条上报 2 次 | 无规则引用该产品属性时 0 |
| 同一评估内重复读同一设备快照 | 每个条件 1 次 | 1 次 |

编译产物见 [RuleCompiler](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/support/RuleCompiler.java)，
挂在 `RuleConditionPolicyDTO.compiled` 上，类型是 sealed 的
[CompiledCondition](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/dto/linkage/execution/CompiledCondition.java)
（`DeviceProperties` / `DeviceAction` / `WithoutGroups`）——每种条件类型的条件组结构不同，
用模式匹配分派，新增类型时少写一个分支编译期就会报。
**编译产物跨评估共享，评估链路只读不改** —— 需要按次修改时请拷贝一份。
L1 缓存 TTL 是 `RuleServiceImpl.COMPILED_RULE_CACHE_TTL_MS`(10s),规则改动的最大生效延迟 = 它 + Redis 详情 TTL。

`conditionScheme` 的解析<b>一律走</b>
[RuleConditionSchemeParser](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/dto/linkage/condition/group/RuleConditionSchemeParser.java)：
fastjson2 把 JSON 对象按数组解析**不抛异常**，回的是一个字段全空的单元素清单。
自己直接调 `JSON.parseArray` 的话，坏 scheme 会编译出一个空壳条件组，评估时既不报错也不触发。

索引侧的读与回源已拆开：[RuleTriggerIndexService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/RuleTriggerIndexService.java)
只管桶怎么读、怎么缓存，[RuleConditionIndexLoader](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/RuleConditionIndexLoader.java)
只管桶 miss 时从哪儿取、怎么筛。加一类收窄维度时只需在前者加一个 key + 一个判据。

进程内缓存（触发索引桶、规则编译产物）都用 Caffeine 按 LRU 逐条驱逐，不做整体清空 ——
整体清空会把那一瞬间的全部查询同时推给 Redis，未命中的还要走 DB 的 LIKE 粗筛。

### 4.3 触发类型与策略

[ConditionTypeEnum](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/enumeration/linkage/ConditionTypeEnum.java) → `service/execution/policy/`:

| 条件类型 | 策略实现 | 说明 |
|---|---|---|
| `DEVICE_PROPERTIES_TRIGGER` 设备属性触发 | [DevicePropertiesPolicy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/policy/DevicePropertiesPolicy.java) | 唯一**强类型** `conditionScheme` 的类型 |
| `DEVICE_ACTION_TRIGGER` 设备动作触发 | [DeviceActionTriggerPolicy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/policy/DeviceActionTriggerPolicy.java) | 上下线等生命周期动作 |
| `TIMING_TRIGGER` 定时触发 | [TimingTriggerPolicy](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/policy/TimingTriggerPolicy.java) | 属性值取 [DeviceLatestSnapshotService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/DeviceLatestSnapshotService.java) 的最新快照 |
| `CUSTOM_API_TRIGGER` 自定义 API 触发 | **无** | 只占位。保存侧按 `ConditionTypeEnum.SUPPORTED_COLLECTION` 直接拒绝;运行期遇到(存量数据)跳过该条条件并记 error,**不牵连同规则下的其它条件** |

`conditionScheme` 里的 `"all"` 是**字面量**,表示「全部设备」,当前不展开成设备清单,按设备筛选时做精确匹配。
粗筛用 LIKE 的前提是:凡命中的规则,其 `conditionScheme` 一定含该产品字面量。

设备最新快照写入有**乱序防回退**:并发消费下同设备两条消息可能乱序,写前按 `eventUtc` 比较
(GET-比较-SET 两次往返;竞争窗口极小,最坏丢一次快照更新,下一条上报即恢复 —— 为此上 Lua 不划算)。

### 4.4 五道闸:防抖 / 持续时长 / 边沿 / 冷却 / 生效窗口

事件驱动后,条件持续满足时**每条上报都会评估通过**,不加闸就是动作风暴(告警轰炸、命令重复下发)。
求值顺序:防抖(取哪条报文)→ 持续时长(组够不够久)→ 边沿(是不是新发生的)→ 冷却(离上次够不够远)→ 动作。

| 闸 | 类 | 语义 |
|---|---|---|
| 防抖 | [AntiShakeCounterService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/AntiShakeCounterService.java) | 窗口 T 秒内事件数 ≥ count 才放行;取值按 `occurrence.first`(窗口首条)/ `last`(当前条)。**达标放行后计数清零重开窗**。每事件 1 次 INCR,没配防抖的条件零 Redis 操作 |
| 冷却 | [ActionCooldownService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/ActionCooldownService.java) | 执行动作前的最小间隔。窗口取 `appointContent.cooldownSeconds` → 回落 `frequency` → 再回落 60s,存量规则的「执行频率」语义无缝转成「动作最小间隔」。key 按 `(rule, condition, device)`,**事件路径与定时任务路径共用同一把闸**,先到者执行,天然防重复 |
| 持续时长 | [ConditionDurationService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/ConditionDurationService.java) | 条件组级 `durationSeconds`:本组整体成立并**连续稳住 N 秒**才算成立,中间断一次从头计时。与防抖的区别是它按时间判定 —— 防抖的「窗口内 N 次」门槛会跟着设备采样周期漂,同一个 N 在 1s 与 5s 上报下代表的时长差五倍。未配置零 Redis 操作 |
| 边沿 | [ConditionEdgeStateService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/ConditionEdgeStateService.java) | 条件级 `triggerMode=EDGE`:只在「不成立 → 成立」那一次放行,持续成立期间不再放行,回落后重新武装。默认 `LEVEL`(成立即放行,历史行为),零 Redis 操作。**用「键存在与否」表示是否成立**:成立走 `INCR`(返回 1 = 上升沿),不成立走 `DEL`(返回 1 = 下降沿)——两个方向都是单条原子命令,与冷却闸同一套惯用法。先 GET 再 SET 的写法在并发下会让同设备两条消息都报上升沿,告警重复开单 |
| 生效窗口 | [RuleEffectiveWindowChecker](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/trigger/RuleEffectiveWindowChecker.java) | `effectiveType=1` 时按周几勾选 + 时段判断。解析失败**一律放行**(宁多评估不漏触发),只记 warn。**事件 / 调度 / API 三条路径同判据** —— 判断用服务端时区,跨时区租户要留意 |

冷却用 `INCR` 判权:返回 1 = 拿到执行权(补 EXPIRE),> 1 = 冷却中,顺带自愈没有 TTL 的孤儿键
(防 INCR 与 EXPIRE 之间进程崩溃导致永久闸死)。

**边沿与冷却不是二选一**:边沿判「是不是新发生的一次」,冷却判「最小间隔」。值在阈值附近抖动时会
反复跨越边沿,这时仍要靠冷却兜住。边沿模式下**条件不成立的那一次也要写状态**,否则回落后无法重新武装
——所以这一步不能塞进「条件成立」的短路里。

**缓存故障时两道闸的兜底方向相反**,这是刻意的:边沿闸按「上次不成立」处理(宁可多报一次,
不能因为 Redis 抖动漏掉告警),持续时长闸按「未达标」处理(它本来就是压制误报的,放行等于把闸架空)。

配置落在哪:`durationSeconds` 在 `rule_condition.condition_scheme` 的**条件组**对象上,
`triggerMode` 在 `rule_condition.anti_shake_scheme` 里(那本来就是「什么才算一次触发」的配置容器)。
两者都不需要加列。注意 `anti_shake_scheme` 的**解析与防抖开关解耦** —— 只配触发模式、不开防抖是常见搭配。
配了 `durationSeconds` 的条件组**必须有 uuid**(运行期拿它做计时 key),保存侧已校验。

### 4.5 动作

[RuleActionTypeEnum](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/enumeration/linkage/RuleActionTypeEnum.java) →
[RuleConditionActionEventPublisher](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/event/action/publisher/RuleConditionActionEventPublisher.java)
发 Spring 事件 → [RuleConditionActionEventListener](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/event/action/listener/RuleConditionActionEventListener.java) 执行:

| 动作 | 事件 | 落到哪 |
|---|---|---|
| `COMMAND` 命令下发 | `CommandActionEvent` | 经 link / broker 下发设备 |
| `ALERT` 触发告警 | `AlertActionEvent` | 解析通知模板配置 → `RuleAlarmRecordService.triggerDeviceAlarm`(第 5 节) |
| `FORWARD` 数据转发 | `ForwardActionEvent` | **尚未实现**,监听器显式抛出 —— 空实现会让动作执行日志记成"成功",等于谎报。要外推数据请用数据桥接(第 3 节) |

动作执行结果**以监听器抛不抛异常为准**:命令下发要同时看下游 `R.isSuccess`(设备离线只回业务失败、不抛异常),监听器吞掉异常就会让 `rule_action_execution_log.result` 恒为 true。单个动作失败只影响它自己的那条日志,同条件下的其它动作照常执行。

### 4.6 执行日志

`ExecutionLogEventPublisher` 发事件 → `ExecutionLogEventListener` 异步落库
(`@Async("ruleBridgeLogExecutor")`,与桥接 trace 共用日志入库池:`DiscardOldestPolicy` + 深队列,
日志可以丢但绝不能反压主链路):

| 表 | 内容 |
|---|---|
| `rule_execution_log` | 规则级执行 |
| `rule_condition_execution_log` | 条件级评估(每条件 + 每条件组各一行) |
| `rule_action_execution_log` | 动作级执行 |

**执行路径的顺序靠 `extendParams.seq`,不是时间戳也不是主键**。主键是异步落库时按写入完成顺序分配的,
而规则级用的还是另一个发号器,与子表主键根本不可比;时间戳在同一次执行里也常常分不出先后。
顺序只在发布侧的暂存区里有,所以在 `flushBuffer` 里盖章带下来 ——
规则级固定 `seq=0`(整次执行的总览,耗时包住全部子步骤),其余按真实的评估 → 动作顺序。
展示侧 `seq` 缺失时(老数据)回落 `(开始时间, 主键)`。

三张表的 `start_time` / `end_time` 是 **`datetime(3)`** 毫秒精度。原来是秒精度,
一次规则执行通常在同一秒内跑完,`TIMESTAMPDIFF` 算出来恒为 0 —— 子步骤耗时只能靠
`extendParams.latencyMs`,那一路缺失就只能显示 0ms。存量库升级见
[1.5.0 租户结构升级脚本](../docs/db/mysql/tenant/migration/V1.5.0__apply_schema.sql)
第 3 节(**改列精度要重建表**,大表先跑清理任务或挑窗口)。

**日志事件先攒后发**,不是边评估边写 —— 见
[ExecutionLogBuffer](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/event/executionlog/ExecutionLogBuffer.java)。
理由是事件驱动下每条上报都会评估一遍命中的规则,而「条件不满足」是绝对多数:一台 1s 上报的设备配一条规则,
全量落库每天就是几十万行。攒到执行结束才知道有没有动作/异常,才能取舍:

**只落「真的发生了什么」的执行** —— 触发过动作,或评估抛了异常;未命中的评估一行不写。
判据写死在 `ExecutionLogEventPublisher.flushBuffer`,没有开关。
**代价是排查「规则为什么没触发」时拿不到未命中的评估过程** —— 需要时改那一处放行全部,重新发布。

暂存区是 ThreadLocal,由
[RuleExecutionService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/execution/service/RuleExecutionService.java)
的 `finally` 成对 open/flush,漏掉就会在池线程上残留到下一次执行。

评估过程的日志一律 `DEBUG`(一次评估十几行 INFO 会把线上日志淹掉);热路径上唯一保留的 `INFO`
是动作真的执行时的那一行 `[RuleAction] executed`,量级与动作执行次数同阶。

### 4.7 运维必建的 xxl-job 任务

联动规则的调度任务由 [RuleTimingJobSynchronizer](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/linkage/support/RuleTimingJobSynchronizer.java) 自动对账,
但下面两个清理任务**要人工在 job-admin 建**,不建就是日志表无限增长(执行器 `thinglinks-iot-executor`):

| JobHandler | 作用 | 建议 cron | 任务参数 |
|---|---|---|---|
| `sceneExecutionLogCleanupJobHandler` | 清理 `rule_execution_log` 及其子表 | 每天凌晨 | `{"retentionDays":30}` |
| `bridgeTraceCleanupJobHandler` | 清理 `rule_bridge_execution_trace` 及步骤明细 | 每天凌晨 | `{"retentionDays":30}` |

两者都按租户遍历执行,任务里会先 set tenantId 再切库。

---

## 5. 告警

告警不是独立的消费链路,而是**联动规则的一种动作**(`ALERT`)。没有 `thinglinks-alarm-realtime` 这条 topic。

```
RuleTriggerEventConsumer 评估命中 → AlertActionEvent
  ▼ RuleNotificationTemplateService.parseActionConfig(动作配置)
  ▼ RuleAlarmRecordService.triggerDeviceAlarm
     ├─ 写 rule_alarm_record(审计 / 查询)
     └─ 按 rule_alarm 绑定的告警通道下发
```

| 服务 | 职责 |
|---|---|
| [RuleAlarmService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/alarm/RuleAlarmService.java) | 告警规则 CRUD,规则与通道的绑定关系 |
| [RuleAlarmChannelService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/alarm/RuleAlarmChannelService.java) | 告警通道 CRUD(配置加密存储) |
| [RuleAlarmRecordService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/alarm/RuleAlarmRecordService.java) | 触发告警 + 告警记录 |
| [RuleNotificationTemplateService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/alarm/RuleNotificationTemplateService.java) | 通知模板解析与渲染 |

通道类型见 [AlarmChannelTypeEnum](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/enumeration/alarm/AlarmChannelTypeEnum.java):
**钉钉 / 企业微信 / 飞书 / 站内信**(各对应一个消息模板编码)。

告警通知里的「查看联动规则」跳转链接靠 `thinglinks.console-url` 拼:留空则只给相对路径。
该项支持热更新,换域名改完 Nacos 即时生效。

> **注意**:告警记录里存的是规则与设备维度的信息,**通知有没有真的送达不在这张表里** ——
> 「某条告警的通知发没发」这个问题,平台数据回答不了。

---

## 6. Groovy 脚本

| 粒度 | 服务 | 用途 |
|---|---|---|
| 规则级 | [RuleGroovyScriptService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/script/RuleGroovyScriptService.java) | 桥接 transform / payload filter / 自定义动作 |
| 产品级 | [GroovyScriptProductService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/script/GroovyScriptProductService.java) | 产品维度的脚本绑定(设备上行前置转换在 mqs 侧执行) |

普通 CRUD 与自定义保存、修改、删除接口共用脚本服务。数据库事务提交后刷新运行时缓存。批量删除使用同一事务，遇到失效的 ID 或删除失败时整批回滚。

`POST /groovyScript/copy?id=...` 返回可编辑的副本，响应的 `id` 为空。填写新的业务标识并保存后生成新 ID。旧版管理端在表单中编辑副本后调用 `saveGroovyScript`，沿用这一流程。

引擎参数在 Nacos `thinglinks.groovy.engine.*`:轮询周期、缓存容量与过期、Redis / MySQL 两种 loader 开关。

外部调脚本执行走 [RuleOpenInnerFacade](thinglinks-rule-facade/thinglinks-rule-api/src/main/java/com/mqttsnet/thinglinks/rule/facade/RuleOpenInnerFacade.java)
的 `executeScript`(按脚本 ID)/ `executeScriptContent`(直接编译内容)。

> 脚本执行在 `SecureASTCustomizer` 黑名单沙箱内,不是无限制的 Groovy。加能力前先看沙箱配置。

---

## 7. 插件实例(pf4j)

| 概念 | 实体 |
|---|---|
| 插件元信息 | [PluginInfo](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/entity/plugin/PluginInfo.java) |
| 运行实例 | [PluginInstance](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/entity/plugin/PluginInstance.java) |
| 实例 ↔ 设备/产品映射 | [PluginInstanceMapping](thinglinks-rule-entity/src/main/java/com/mqttsnet/thinglinks/entity/plugin/PluginInstanceMapping.java) |
| 实例心跳 | `PluginInstanceHeartbeatService` + `/pluginInstanceHeartbeat` |

流程:[PluginScanService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/plugin/PluginScanService.java) 扫描插件目录
→ [PluginInfoService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/plugin/PluginInfoService.java) 注册元信息
→ [PluginInstanceService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/plugin/PluginInstanceService.java) 起实例并分配端口
→ [PluginClientService](thinglinks-rule-biz/src/main/java/com/mqttsnet/thinglinks/service/plugin/PluginClientService.java) 提供调用入口。

Nacos 侧配置(见 [thinglinks-rule-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-rule-server.yml)):
`exp_enable` · `plugins_path`(默认 `exp-plugins`)· `plugins_work_dir` · `plugin.server.port`(`18787`,插件集群间心跳)。

---

## 8. REST 端点一览

| 域 | 路径 |
|---|---|
| 数据桥接 | `/dataBridge` · `/dataSource` · `/subscriptionSource` · `/bridgeExecutionTrace` · `/bridgeExecutionStep` · `/anyUser/bridge/ingress` |
| 场景联动 | `/rule` · `/ruleInstance` · `/ruleCondition` · `/ruleConditionAction` · `/ruleExecutionLog` |
| 告警 | `/ruleAlarm` · `/ruleAlarmChannel` · `/ruleAlarmRecord` · `/ruleNotification` |
| 脚本 | `/groovyScript` |
| 插件 | `/pluginInfo` · `/pluginInstance` · `/pluginInstanceMapping` · `/pluginInstanceHeartbeat` |
| 统计 | `/ruleDashboardStats` |
| 内部 | `/inner/ruleOpen`(服务间)· `/inner/mcp/rule`(MCP 只读) |

`/inner/**` 经网关会被拒绝,只供服务间直连。

### MCP 只读接口

[RuleMcpFacade](thinglinks-rule-facade/thinglinks-rule-api/src/main/java/com/mqttsnet/thinglinks/rule/facade/RuleMcpFacade.java) 给 AI 服务用:

| 方法 | 回什么 |
|---|---|
| `listRules` | 规则清单与启停状态 |
| `listRuleConditions` | 条件与阈值(把阈值和物模型量纲并排给出,用来复核「规则条件配错量纲」这类误报) |
| `listAlarmRecords` | 告警记录 |
| `getRuleTriggerStats` | 触发统计 |

改这些方法要同步 ai 服务的工具描述与 `instructions` —— 工具清单与描述不同步会当场表现为路由错。

---

## 9. mqs 改了动作类型之后

rule 这边**不硬编码** mqs 的 enum,代码零改动;但**历史配置里的字面量**要迁移:

```sql
-- 例:PUBLISH_ERROR / DISTRIBUTION_ERROR 统一改名成 DISPATCH_ERROR 之后
UPDATE data_bridge_rule
SET match_config_json = REPLACE(REPLACE(match_config_json, 'DISTRIBUTION_ERROR', 'DISPATCH_ERROR'), 'PUBLISH_ERROR', 'DISPATCH_ERROR')
WHERE match_config_json LIKE '%DISTRIBUTION_ERROR%' OR match_config_json LIKE '%PUBLISH_ERROR%';
```

配了已删除动作值的规则**永远不会命中,而且不报错** —— 静默失效,只能靠 trace 的 MISS 原因发现。

字典 `RULE_CONDITION_DEVICE_ACTION_TIRGGER_TYPE` 决定 UI 上可选的触发动作,改 enum 要通知 DBA 同步字典。

---

## 10. 排查

| 现象 | 先看 |
|---|---|
| mqs 发了事件 rule 没收到 | topic 是否已创建;两个消费组的 Kafka lag;两个 `enabled` 开关是不是关着 |
| 收到了但规则没匹配 | `rule_bridge_execution_trace` 按 traceId 查 `step_type=MATCH` 的 `match_result`,MISS 会带原因 |
| 命中但 sink 投递失败 | `SinkDispatcher` 异常日志 + trace 里 `step_type=DISPATCH` 的失败记录;确认限流与重试策略 |
| 历史规则突然不命中 | 配置里的动作字面量是不是已改名(第 9 节) |
| 联动规则不触发 | ① 触发索引:改完规则最多等一个桶 TTL;排查时把 `index-local-cache-seconds` 临时置 0 ② 生效时间窗(事件/调度/API 三条路径都校验) ③ 防抖没攒够 ④ 冷却窗口内被闸住 ⑤ 条件里的属性这次上报没带值 —— 事件内值只含本次报文命中的服务与属性,跨报文的多属性 AND 条件不会成立 |
| 查不到执行日志 | **未命中的评估本来就不落库**(第 4.6 节),别误判成"规则没跑";要看未命中过程得改 `flushBuffer` 的判据后重新发布 |
| 日志表越来越大 | `sceneExecutionLogCleanupJobHandler` / `bridgeTraceCleanupJobHandler` 这两个清理任务要人工在 job-admin 建(第 4.7 节) |
| 动作日志显示成功但设备没反应 | 先确认动作类型:`FORWARD` 尚未实现(会记失败);`COMMAND` 看 `rule_action_execution_log` 的 `result` 与 extendParams —— 下游返回业务失败也会记 false |
| 联动规则触发太频繁 | 冷却窗口没配(回落到 60s);防抖 count 太小;告警类规则建议改 `triggerMode=EDGE`,一次异常报一条而不是每个冷却窗口报一条 |
| 告警没下发 | 先看 `rule_alarm_record` 有没有记录:没记录是没触发,有记录是通道配置问题(token / SMTP / 模板) |
| Groovy 脚本不生效 | `rule_groovy_script.state`;Redis 缓存是否加载(`RedisScriptLoader`);脚本是不是被沙箱拦了 |
| 插件实例起不来 | `PluginScanService` 扫描日志 / `PluginInstanceService` 启动日志;端口占用 |
| 切到错租户 | `AbstractBridgeEventKafkaConsumer` 是否从 envelope 恢复了 tenantId;xxl-job 任务里有没有先 set tenantId |

---

## 11. 改动时要同步什么

| 改了什么 | 同步 |
|---|---|
| `BridgeMatchConfig` 字段增减 | 第 3.2 节 + 前端配置表单 |
| 新增连接器类型 | `BridgeSourceTypeEnum` + 公共包 databridge starter 的 SPI 实现 + 第 3.3 节 |
| trace 步骤类型 | `BridgeStepType` / `BridgeStepTypeEnum` + 第 3.5 节 |
| 新增触发条件类型 | `ConditionTypeEnum` + `SUPPORTED_COLLECTION` + 一个 policy 实现 + `RulePolicyStrategyFactory.resolvePolicy` 分支 + 触发索引回源逻辑 + 第 4.3 节 |
| 新增动作类型 | `RuleActionTypeEnum` + 事件 + 监听器分支 + 第 4.5 节 |
| 新增触发闸 | `service/execution/trigger/` 下一个 service + 两个 policy 的求值顺序 + 第 4.4 节 + 前端条件编辑表单 |
| 告警通道类型 | `AlarmChannelTypeEnum` + 对应消息模板编码 + 第 5 节 |
| Kafka topic / 消费组 | common 常量 + 第 2 节 + mqs README |
| MCP 接口增删 | `RuleMcpFacade` + `RuleOpenInnerFacade` + ai 服务的工具描述与 instructions |

### 相关 README

- [thinglinks-mqs](../thinglinks-mqs/README.md) —— 设备事件 producer,本服务是 consumer 视角
- [thinglinks-link](../thinglinks-link/README.md) —— 设备元数据 / 物模型 / 命令下发
- [thinglinks-ai](../thinglinks-ai/README.md) —— MCP 只读接口的调用方
