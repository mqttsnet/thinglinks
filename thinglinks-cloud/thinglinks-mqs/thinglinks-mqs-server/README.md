# thinglinks-mqs-server —— 启动模块

只有两个文件：启动类和 `application.yml`。业务代码一行没有 —— 传输层在
`thinglinks-mqs-biz-bus`，领域层在 `thinglinks-mqs-biz`，见
[mqs 服务 README](../README.md)。

设备事件的字段契约（接入端要按什么结构投 Kafka）在
[thinglinks-mqs-entity/README.md](../thinglinks-mqs-entity/README.md)，那份是权威版本。

---

## 1. 服务坐标

| 项 | 值 |
| --- | --- |
| 服务名 | `thinglinks-mqs-server` |
| 端口 | `18784`（在 Nacos 的 [thinglinks-mqs-server.yml](../../docs/config/nacos/DEFAULT_GROUP/thinglinks-mqs-server.yml)，不在本模块） |
| 网关路由 | `/mqs/**` → `StripPrefix=1` |
| 内部路径前缀 | `spring.application.path: /mqs`，供 `thinglinks-scan-starter` 拼接接口 URI，**必须与网关前缀一致** |

网关里另有一条 `/wsMqs/**` → `lb:ws://thinglinks-mqs-server` 的历史路由，
但本服务已经没有任何 WebSocket 端点 —— 设备 WS 接入在
[thinglinks-broker](../../thinglinks-broker/README.md)，mqs 只消费 Kafka。

---

## 2. 启动类打开了什么

[MqsServerApplication](src/main/java/com/mqttsnet/thinglinks/MqsServerApplication.java)
继承 `ServerApplication`，注解各自的作用：

| 注解 | 打开什么 | 漏了会怎样 |
| --- | --- | --- |
| `@ComponentScan({UTIL_PACKAGE, BUSINESS_PACKAGE})` | 同时扫框架包与业务包 | 少 `BUSINESS_PACKAGE` 则共享配置类不装配 |
| `@EnableKafkaStarter` | util 的 Kafka 装配 | 所有 inbound 消费者不注册，**启动不报错**，只是没人消费 |
| `@EnableDynamicTp` | dynamictp 线程池托管 | `mqsBus*Executor` 退回默认池，Nacos 上的调参失效 |
| `@EnableFormValidator` | 表单校验 | 参数校验注解不生效 |
| `@EnableAspectJAutoProxy(exposeProxy = true)` | `AopContext.currentProxy()` | 自调用走不到代理，事务/切面静默失效 |

---

## 3. 配置从哪来

`application.yml` 本身几乎不含业务值，只做两件事：把 Maven filter 的占位符
（`@nacos.ip@` 等，来自 [src/main/filters](../../src/main/filters)）填进去，然后 import 一串 Nacos dataId：

| dataId | `refreshEnabled` | 内容 |
| --- | --- | --- |
| `common.yml` | true | 全局公共配置、anyUser / inner 清单 |
| `redis.yml` | true | 缓存与锁 |
| `database.yml` | true | 多租户数据源 |
| `kafka.yml` | **false** | Kafka 客户端与消费者容器 |
| `dynamictp.yml` | true | 线程池，与 `BusConstants.Pool` 同名 |
| `thinglinks-mqs-server.yml` | true | 端口、桥接总开关 `thinglinks.mqs.bridge.enabled` |

`refreshEnabled` 是**逐 dataId** 的。`kafka.yml` 是这里唯一一个 `false`：
改了它必须重启进程，热推没有任何效果，且不会有报错或告警提示你改的东西没生效。

---

## 4. 为什么依赖那么多 cloud-impl

pom 里成对出现 `thinglinks-<服务>-api` 与 `thinglinks-<服务>-cloud-impl`
（rule / base / broker / link / tds / system / oauth）。

biz 层只需要 `-api` 的接口，所以**少了 `-cloud-impl` 照样编译通过**，
问题在启动时才炸：HTTP Interface 代理没人装配。

`-cloud-impl` 提供的是 `<服务>ServerHttpServiceConfiguration`，本模块的
[HttpServiceContractsTest](src/test/java/com/mqttsnet/thinglinks/http/HttpServiceContractsTest.java)
就是守这条的：它把七个 `*ServerHttpServiceConfiguration` 一起装起来，
断言 27 个 `*Api` 各自恰好产出一个代理 bean。加下游依赖时记得成对加，并把新接口补进这份清单。

---

## 5. 本地起服务

先确认 Nacos 上有第 3 节那六个 dataId，然后：

```bash
mvn -pl thinglinks-mqs/thinglinks-mqs-server -am spring-boot:run
```

`-am` 不能漏 —— 缺了的报错与 Lombok 注解处理失效一模一样（大批「找不到符号」）。

服务起来后不会主动做任何事：它等 Kafka 事件。要手工走一遍完整流水线，
用设备或 MQTT 客户端经 BifroMQ 上报一条报文，或直接跑本模块的流水线测试；调试端点见
[mqs README 第 9 节](../README.md)。

---

## 6. 本模块的两个测试

| 测试 | 守什么 |
| --- | --- |
| `HttpServiceContractsTest` | 27 个 `*Api` 的 HTTP Interface 代理都能装配出来（见第 4 节） |
| `HttpServiceEchoRequestParamTest` | 可序列化的 `@Echo` id 在 HTTP 边界上正确序列化 |

两个都只用 `ApplicationContextRunner`，不连 Kafka / 数据库 / Nacos，随构建正常跑。
