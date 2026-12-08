# thinglinks-gateway —— 平台网关

> 所有控制台 / 客户端请求的统一入口:鉴权、身份上下文注入、路由、灰度、跨域、异常兜底。
> 基于 **Spring Cloud Gateway(WebFlux)+ Sa-Token**,不连业务库。

本目录下有**两个互不相干的网关**:

| 模块 | 面向谁 | 端口 | 协议 |
|---|---|---|---|
| [thinglinks-gateway-server](thinglinks-gateway-server/) | 自家控制台 / App / MCP 客户端 | `18760`,context-path `/api` | 普通 HTTP + Sa-Token 登录态 |
| [thinglinks-sop-gateway-server](thinglinks-sop-gateway-server/README.md) | 第三方 ISV | `18750` | 开放平台协议(`app_id` + `method` + `sign`)→ Dubbo 泛化调用 |

本文说的是前者。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-gateway-server` |
| 端口 / 前缀 | `18760`,`server.servlet.context-path: /api`（[thinglinks-gateway-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-gateway-server.yml)） |
| 启动入口 | [GatewayServerApplication](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/GatewayServerApplication.java) |
| 子模块 | `thinglinks-gateway-biz`(只有两个 bean)· `thinglinks-gateway-server`(全部过滤器与配置)· `thinglinks-sop-gateway-server`(开放网关,独立服务) |

---

## 1. 过滤器链

顺序集中定义在 [OrderedConstant](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/OrderedConstant.java),
**顺序本身就是语义**,加过滤器前先看这张表:

| order | 过滤器 | 做什么 |
|---|---|---|
| `HIGHEST_PRECEDENCE` | [TraceFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/TraceFilter.java) | 生成链路 traceId 并写进 header,全链路日志靠它串 |
| `-1050` | [McpCredentialFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/McpCredentialFilter.java) | 只作用于 MCP 路径:把 `Authorization: Bearer tl_mcp_xxx` 凭证还原成一组身份请求头 |
| `-1000` | [TokenContextFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/TokenContextFilter.java) | 清理外部身份和数据源路由头，保留可信 MCP 凭证身份 |
| `-500` | [AuthenticationSaInterceptor](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/AuthenticationSaInterceptor.java) | 核验登录会话并重建下游身份头，执行 URI 授权和内部路由拦截 |
| `1` | [MySwaggerXForwardedHeadersFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/MySwaggerXForwardedHeadersFilter.java) | 聚合各服务 OpenAPI 文档时修正转发头 |
| `10150` | [GrayscaleReactiveLoadBalancerClientFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/GrayscaleReactiveLoadBalancerClientFilter.java) | 灰度选实例 |

⭐ **MCP 凭证过滤器必须早于 token 过滤器**:MCP 客户端不持有 Sa-Token 会话,只带一个凭证;
它先把身份头写进请求,后面的链路就跟普通 Web 请求完全一致 —— 下游服务不需要为 MCP 单开一条路。
`Authorization` 头同时还承载前端的 `Base64(clientId:clientSecret)`,按 `Bearer ` 前缀分流,不要互相踩。

---

## 2. 鉴权

[AuthenticationSaInterceptor](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/AuthenticationSaInterceptor.java) 里有几条容易踩的约定:

### 2.1 `/inner/**` 是拒绝表,不是放行表

服务间内部接口(`/inner/**`)命中后**直接抛 `NotPermissionException`**,不是跳过鉴权。
内部调用走 HTTP Interface 客户端经 Nacos 直连,根本不经过网关,所以网关这边一律拒。

内部路由优先于免登录名单。

### 2.2 路径必须经 `SaHolder` 取

Sa-Token 的 `getRequestPath()` 会额外做 `cutPathPrefix`。若一处从 `SaHolder` 取、另一处自己从
`exchange` 推导,两处判定的输入就不同,**会放过本该鉴权的请求**。判定异常时一律回落完整鉴权流程 ——
这条链路上放行比拒绝危险得多。

### 2.3 上下文必须成对清理

阻塞鉴权在 `boundedElastic` 上执行，只在同步 RPC 期间从本请求已认证的身份建立独立 `ContextUtil`，结束时清理 ThreadLocal、恢复 MDC。旧会话没有绑定租户时，客户端需刷新令牌或重新登录。

### 2.4 权限数据从哪来

网关**不连业务库**:身份自己解析(token session + 上下文),权限数据向 oauth 服务取
([StpInterfaceServiceImpl](thinglinks-gateway-biz/src/main/java/com/mqttsnet/thinglinks/gateway/service/StpInterfaceServiceImpl.java))。
早期直接注入 oauth-biz 在网关内查库,把 base-biz / system-biz / mybatis 整条链都拖进了网关进程,已经改掉。

接口清单走 [ResourceApiLocalCache](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/cache/ResourceApiLocalCache.java):
服务就绪后预热，定时从权威来源刷新。成功读取的空表立即生效，刷新失败继续使用上次成功加载的规则(只推迟登记变更生效，不会因 system 服务故障拒绝全部请求)。冷启动尚未取得快照时直查，取数失败拒绝本次请求。个人权限码按员工缓存 10 秒，角色调整最多延迟 10 秒生效；停用、移出员工由会话版本即时拦截。

网关拒绝所有未登记的接口。如需短期兼容，在 `thinglinks.ignore.unregisteredApis` 中按 HTTP 方法列出路径模式(写法与 anyone 等名单相同，支持 `{id}`、`**`)，名单内且未登记的接口只要求登录；补齐登记后清空。敏感操作始终需要明确的资源权限登记。旧配置项 `notConfigUriAllow` 已移除。网关默认每 60 秒刷新路由权限。

---

## 3. 路由

路由写在 Nacos 的 [thinglinks-gateway-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-gateway-server.yml),
一律 `lb://服务名` + `StripPrefix=1`:

| 前缀 | 目标 | | 前缀 | 目标 |
|---|---|---|---|---|
| `/oauth/**` | oauth-server | | `/rule/**` | rule-server |
| `/system/**` | system-server | | `/tds/**` | tds-server |
| `/base/**` | base-server | | `/video/**` · `/wsVideo/**` | video-server |
| `/generator/**` | generator-server | | `/broker/**` · `/wsBroker/**` | broker-server |
| `/card/**` | card-server | | `/view/**` | view-server |
| `/link/**` · `/wsLink/**` | link-server | | `/monitor/**` | monitor-server |
| `/mobile/**` | mobile-server | | `/base-executor/**` · `/iot-executor/**` | 两个 xxl-job 执行器 |
| `/mqs/**` · `/wsMqs/**` | mqs-server | | `/sopadmin/**` | sop-admin-server |
| `/wsMsg/**` | base-server(WebSocket) | | `/ai/**` | ai-server |

WebSocket 路由用 `lb:ws://`。新增服务时**三处要一起改**:Nacos 路由、该服务的 `spring.application.path`、
以及该服务 README 里的网关前缀。

`discovery.locator.enabled: true` 是开着的,但请显式写路由 —— 靠服务发现自动生成的路径不稳定。

---

## 4. 灰度

| 类 | 作用 |
|---|---|
| [GrayscaleLoadBalancer](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/rule/GrayscaleLoadBalancer.java) / [GrayVersionLoadBalancer](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/rule/GrayVersionLoadBalancer.java) | 按实例元数据 `gray_version` 选节点 |
| [GrayscaleLoadBalancerClientConfig](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/config/GrayscaleLoadBalancerClientConfig.java) | 装配 |

各服务在 `spring.cloud.nacos.discovery.metadata.gray_version` 上报自己的灰度标。

---

## 5. 其他配置

| 关注点 | 类 / 配置 |
|---|---|
| 跨域 | [CorsConfiguration](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/config/CorsConfiguration.java) |
| 统一异常 / 降级 | [JsonExceptionHandler](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/config/JsonExceptionHandler.java) · [FallbackController](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/fallback/FallbackController.java) |
| 响应包装 | [CommonResponseDecorator](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/CommonResponseDecorator.java) |
| 聚合 API 文档 | [OpenApi3Controller](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/config/OpenApi3Controller.java) —— 各服务的 springdoc group 汇总到网关 |
| context-path 兼容 | [ContextPathFilter](thinglinks-gateway-server/src/main/java/com/mqttsnet/thinglinks/gateway/filter/ContextPathFilter.java) —— WebFlux 没有 ContextPath,这是给历史 `/api` 前缀兜的底,**不推荐依赖**,生产请在 nginx 转发 |
| 在线服务排除 | `server.servlet.excludedOnline.services`(默认排除 `thinglinks-monitor-server`) |
| 数据源 | 网关**不建业务连接池**:`spring.autoconfigure.exclude` 排掉了 `DataSourceAutoConfiguration` |

---

## 6. 排查

| 现象 | 先看 |
|---|---|
| 请求 401 / 无权限 | 该路径是否在 anyUser / anyone 清单;`ResourceApiLocalCache` 是否预热成功(启动日志);权限数据取自 oauth,oauth 挂了会整体失败 |
| `/inner/**` 返回无权限 | **这是预期行为**,内部接口不许经网关。要调它请从服务内部走 HTTP Interface 客户端 |
| MCP 客户端 401 | 凭证是否有效;路径是否命中 `McpConstant.MCP_PATH`;凭证校验链路不可用时返回 503 + `Retry-After`,不要去重置一把有效的凭证 |
| 日志里 traceId / tenantId 串了请求 | 池化线程上的 MDC 没清干净,见第 2.3 节 |
| 新服务路由 404 | Nacos 路由、服务 `spring.application.path`、`StripPrefix` 三者是否一致 |
| 灰度不生效 | 目标服务实例的 `gray_version` 元数据是否上报 |

---

## 7. 相关 README

- [thinglinks-oauth](../thinglinks-oauth/README.md) —— 登录与权限数据来源
- [thinglinks-sop-gateway-server](thinglinks-sop-gateway-server/README.md) —— 面向第三方的开放网关
- [thinglinks-ai](../thinglinks-ai/README.md) —— MCP 凭证链路的下游
