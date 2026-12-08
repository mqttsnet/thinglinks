# thinglinks-public —— 平台公共模块

> 各微服务共用的**平台内**基础能力:常量与缓存键、公共配置装配、数据权限、多租户数据源、
> Sa-Token 扩展、WebSocket 集群扩展、登录用户解析、文件附件、通用模型。
>
> 注意区分:**跨项目复用的框架能力位于同仓的 [thinglinks-util](../../thinglinks-util)**(`com.mqttsnet.basic.*`),
> 本目录放的是**只对 ThingLinks 平台有意义**的东西。协议/业务特有逻辑不要往 util starter 塞。

本目录不是一个可启动的服务,只有 jar。

---

## 1. 模块一览

| 模块 | 内容 | 谁依赖 |
|---|---|---|
| [thinglinks-common](thinglinks-common/) | 常量、缓存键表、锁键表、Kafka topic / group 常量、公共枚举、属性类、工具 | 几乎所有服务 |
| [thinglinks-common-config](thinglinks-common-config/) | 全局异常处理、Web 配置、日志切面、Actuator 安全 | 所有 server |
| [thinglinks-datasource-config](thinglinks-datasource-config/) | MyBatis 与多租户数据源装配 | 所有连库的服务 |
| [thinglinks-data-scope-sdk](thinglinks-data-scope-sdk/) | 数据权限(按组织范围过滤 SQL) | 连库并需要数据权限的服务 |
| [thinglinks-tenant-datasource-init](thinglinks-tenant-datasource-init/) | 租户库初始化与动态数据源注册 | system(建租户)、各服务(启动注册池) |
| [thinglinks-login-user-facade](thinglinks-login-user-facade/) | 从请求头还原登录用户,`@LoginUser` 参数解析 | 所有 controller |
| [thinglinks-sa-token-ext](thinglinks-sa-token-ext/) | Sa-Token 在本平台的适配(上下文注册、请求头 ThreadLocal、只读拦截) | 所有 server |
| [thinglinks-websocket-ext](thinglinks-websocket-ext/) | WebSocket 握手鉴权 + 跨节点定向推送(Redis 注册表 + Stream) | broker / base / 其他有 WS 的服务 |
| [thinglinks-file-sdk](thinglinks-file-sdk/) | 业务附件(`Appendix`)的通用读写 | 需要附件的业务服务 |
| [thinglinks-model](thinglinks-model/) | 与业务无关的通用 VO / 枚举 / 常量 | 全部 |

---

## 2. thinglinks-common:先看这三张表

| 位置 | 作用 |
|---|---|
| [CacheKeyTable](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/cache/CacheKeyTable.java) + `cache/` 下的 key builder | **所有 Redis key 的登记处**。新加缓存先在这里登记,不要在业务代码里拼字符串 |
| [LockKeyTable](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/lock/LockKeyTable.java) | 分布式锁键 |
| [KafkaTopicConstant](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaTopicConstant.java) / [KafkaConsumerGroupConstant](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/mq/KafkaConsumerGroupConstant.java) | Topic 与消费组**统一常量**,监听器不从 Nacos 默认值读。清单与发布顺序见 [KAFKA_INTERNAL_TOPICS.md](thinglinks-common/KAFKA_INTERNAL_TOPICS.md) |

其他常用常量:

| 常量 | 内容 |
|---|---|
| [DsConstant](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/constant/DsConstant.java) | 数据源 key:`DEFAULTS="0"` 基础库、`TDS_DEFAULTS="1"` 扩展库、`BASE_TENANT` / `EXTEND_TENANT` 动态切换表达式 |
| [BizConstant](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/constant/BizConstant.java) | `BUSINESS_PACKAGE` / `UTIL_PACKAGE` —— **生成的服务组件扫描必须含这两个包**,否则缺拦截器与异常处理 |
| [DeviceActionTypeEnum](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/enums/DeviceActionTypeEnum.java) | 设备动作类型,broker / mqs / rule / link 共用的跨服务字典 |
| [McpConstant](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/constant/McpConstant.java) / [McpScope](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/constant/McpScope.java) / [McpCredentialHasher](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/utils/McpCredentialHasher.java) | MCP 路径、作用域与凭证哈希 |
| [IgnoreProperties](thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/properties/IgnoreProperties.java) | 网关的免登录 / anyone / **inner 拒绝表** |

> **缓存 VO 不能直接当出网 VO**:给 MCP / 开放接口用的投影要单独建一个 VO。
> 在缓存 VO 上加 `@JsonIgnore` 会把 Redis 里存的值一起改掉。

---

## 3. 数据权限(thinglinks-data-scope-sdk)

`@DataScope` 注解 + [DataScopeInnerInterceptor](thinglinks-data-scope-sdk/src/main/java/com/mqttsnet/thinglinks/datascope/interceptor/DataScopeInnerInterceptor.java)
在 SQL 上拼组织范围条件,范围由 `provider/` 下的实现给(本人 / 本公司 / 本部门及以下等)。

⚠️ **两个必须知道的边界**:

1. 数据范围是**按页面路径**判定的(`def_resource_data_scope`)。取不到页面配置就**不拼 where** ——
   MCP / 开放接口这类没有页面路径的链路上,数据权限**等于不生效**,看到的是本企业全部数据。
   所以这些链路的接口描述里**不要写「已按数据范围过滤」**。
2. `DataScopeHelper.startDataScope()` 是**一次性**的:开启后**任何一次查询**都会消耗掉它,
   不一定是你想过滤的那一条。

---

## 4. 多租户

平台模式是 `DATASOURCE_COLUMN`:租户之间靠**动态数据源**隔离,租户内再按 `created_org_id` 列区分组织。

| 组件 | 作用 |
|---|---|
| [DynamicDataSourceServiceImpl](thinglinks-tenant-datasource-init/src/main/java/com/mqttsnet/thinglinks/tenant/service/impl/DynamicDataSourceServiceImpl.java) | 为租户注册连接池;扩展库池全部克隆自数据源 `"1"` |
| [InitDatabaseOnStarted](thinglinks-tenant-datasource-init/src/main/java/com/mqttsnet/thinglinks/tenant/context/InitDatabaseOnStarted.java) | 启动时按 `thinglinks.database.initDatabasePrefix` 建池 |
| `dynamic/processor/` | `@DS` 表达式的求值:从请求头或线程上下文取池名 |
| [DatasourceColumnAutoConfiguration](thinglinks-datasource-config/src/main/java/com/mqttsnet/thinglinks/common/config/DatasourceColumnAutoConfiguration.java) | 租户列拦截器等装配 |

> `initDatabasePrefix` 全局只留基础库;**只有真正要连扩展库的服务**(tds 查询、system 建库)在自己的
> Nacos 配置里追加 `thinglinks_extend`,其余服务不必为每个租户建扩展池。

---

## 5. WebSocket 集群扩展

[thinglinks-websocket-ext](thinglinks-websocket-ext/) 把「谁持有这条连接」做成了通用能力:

| 组件 | 作用 |
|---|---|
| [WebSocketAuthHandshakeInterceptor](thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/WebSocketAuthHandshakeInterceptor.java) / [WebSocketAuthGuard](thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/WebSocketAuthGuard.java) | 握手鉴权 |
| `cluster/WsNodeRegistry` 与 [WsRegistryRenewer](thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/cluster/WsRegistryRenewer.java) | Redis 注册表登记「设备 → 节点」,带 TTL 周期续期,节点异常退出靠过期收敛 |
| [WsClusterPusher](thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/cluster/WsClusterPusher.java) / [WsStreamConsumer](thinglinks-websocket-ext/src/main/java/com/mqttsnet/thinglinks/common/ws/cluster/WsStreamConsumer.java) | 跨节点定向投递:每节点一条 Redis Stream,只有持有连接的节点会收到 |

用法见 [thinglinks-broker](../thinglinks-broker/README.md) 的 WS 下行章节。

---

## 6. 相关 README

- [thinglinks-common/KAFKA_INTERNAL_TOPICS.md](thinglinks-common/KAFKA_INTERNAL_TOPICS.md) —— 内部 Topic / 消费组 / DLT 清单
- [thinglinks-model](thinglinks-model/README.md) —— 通用模型
- [thinglinks-gateway](../thinglinks-gateway/README.md) —— `IgnoreProperties` 的使用方
- [thinglinks-system](../thinglinks-system/README.md) —— 租户与数据源的数据主体
