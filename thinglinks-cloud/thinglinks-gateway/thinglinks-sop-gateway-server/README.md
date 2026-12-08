# thinglinks-sop-gateway-server —— 开放平台网关

> **和平台业务网关 [thinglinks-gateway-server](../thinglinks-gateway-server/) 是两套东西,别混。**
> 业务网关面向自家控制台(Sa-Token 登录态、`/api` 路由到各微服务);本网关面向**第三方 ISV**,
> 走 `app_id + method + sign` 的开放平台协议,把请求泛化调用到 [thinglinks-openapi](../../thinglinks-openapi/README.md) 的 Dubbo 服务。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-sop-gateway-server` |
| 端口 | `18750`（[thinglinks-sop-gateway-server.yml](../../docs/config/nacos/DEFAULT_GROUP/thinglinks-sop-gateway-server.yml)） |
| `spring.application.path` | `/sopgateway` |
| 对外入口 | `gateway.path: /api`(标准形式)、`gateway.rest: /rest`(REST 形式) |
| 启动入口 | [SopGatewayApplication](src/main/java/com/gitee/sop/gateway/SopGatewayApplication.java) |
| 代码归属 | 包名 `com.gitee.sop.*` —— 基于开源 SOP 框架,是**框架代码的定制版**,不是 ThingLinks 自研业务 |

---

## 1. 请求怎么走

```
第三方 ISV
  │  POST /api   app_id / method / sign / sign_type / timestamp / version / biz_content …
  ▼
ApiValidator ── 参数完整性 → 时间戳(timeout-seconds 300s)→ 签名验签 → ISV 状态 → 接口权限 → IP 黑名单
  ▼
RouteService ── 按 method 找到已注册的 ApiInfo
  ▼
GenericServiceInvoker ── Dubbo 泛化调用 openapi-server 的 @Open 方法
  ▼
ResultWrapper ── 统一响应信封(成功/错误码/子错误码)
```

参数名不是写死的,全部可配(`api.*`):`app_id` / `method` / `format` / `charset` / `sign_type` / `sign` /
`timestamp` / `version` / `notify_url` / `app_auth_token` / `biz_content`。改了要同步告诉 ISV。

关键类:

| 关注点 | 类 |
|---|---|
| 校验总入口 | [ApiValidator](src/main/java/com/gitee/sop/gateway/service/validate/ApiValidator.java) |
| 签名 | [AbstractSigner](src/main/java/com/gitee/sop/gateway/service/validate/AbstractSigner.java) · [PlatformSigner](src/main/java/com/gitee/sop/gateway/service/validate/sign/PlatformSigner.java) · [SignEncipherMD5](src/main/java/com/gitee/sop/gateway/service/validate/SignEncipherMD5.java) |
| 路由 | [RouteServiceImpl](src/main/java/com/gitee/sop/gateway/service/impl/RouteServiceImpl.java) · [RestRouteServiceImpl](src/main/java/com/gitee/sop/gateway/service/impl/RestRouteServiceImpl.java) |
| Dubbo 调用 | [GenericServiceInvoker](src/main/java/com/gitee/sop/gateway/service/GenericServiceInvoker.java) |
| 响应封装 | [ResultWrapperImpl](src/main/java/com/gitee/sop/gateway/service/impl/ResultWrapperImpl.java) |
| 错误码 | [ErrorEnum](src/main/java/com/gitee/sop/gateway/message/ErrorEnum.java) · [CodeEnum](src/main/java/com/gitee/sop/gateway/message/CodeEnum.java) · `i18n/` |
| 拦截扩展点 | [RouteInterceptor](src/main/java/com/gitee/sop/gateway/interceptor/RouteInterceptor.java)(顺序见 [RouteInterceptorOrders](src/main/java/com/gitee/sop/gateway/interceptor/RouteInterceptorOrders.java)) |

---

## 2. 四类缓存与刷新

ISV、密钥、接口清单、ISV 接口权限各有一个 Manager,实现分 `Local` 与 `Redis` 两套,
由 `gateway.manager.cache-type` 选(默认 `local`):

| Manager | 作用 | 本地实现 / Redis 实现 |
|---|---|---|
| [IsvManager](src/main/java/com/gitee/sop/gateway/service/manager/IsvManager.java) | ISV 基本信息与状态 | `LocalIsvManagerImpl` / `RedisIsvManagerImpl` |
| [SecretManager](src/main/java/com/gitee/sop/gateway/service/manager/SecretManager.java) | 验签用的密钥 | `LocalSecretManagerImpl` / `RedisSecretManager` |
| [ApiManager](src/main/java/com/gitee/sop/gateway/service/manager/ApiManager.java) | 开放接口清单 | `LocalApiManagerImpl` / `RedisApiManagerImpl` |
| [IsvApiPermissionManager](src/main/java/com/gitee/sop/gateway/service/manager/IsvApiPermissionManager.java) | ISV 能调哪些接口 | `LocalIsvApiPermissionManagerImpl` / `RedisIsvApiPermissionManagerImpl` |
| [IpBlacklistManager](src/main/java/com/gitee/sop/gateway/service/manager/IpBlacklistManager.java) | IP 黑名单 | `IpBlacklistManagerImpl` |

刷新由 [thinglinks-sop-admin](../../thinglinks-sop-admin/README.md) 改完数据后经 Dubbo 调
[RefreshServiceImpl](src/main/java/com/gitee/sop/gateway/service/dubbo/RefreshServiceImpl.java) 触发。

⚠️ **多实例部署必须把 `cache-type` 换成 `redis`**:sop-admin 的刷新是 Dubbo 单播,`local` 缓存下
只有被选中的那个网关实例会刷新,其他节点继续拿旧的 ISV / 权限。

接口清单的登记走 [ApiRegisterServiceImpl](src/main/java/com/gitee/sop/gateway/service/dubbo/ApiRegisterServiceImpl.java) —— 服务提供方启动时上报自己的 `@Open` 方法。

---

## 3. 配置

配置已经**从 Nacos 读**([application.yml](src/main/resources/application.yml) `spring.config.import` 拉
`common.yml` / `redis.yml` / `thinglinks-sop-gateway-server.yml`),不需要再手工改本地文件。

需要注意的几项:

| 配置 | 说明 |
|---|---|
| `spring.datasource` / `spring.data.redis` | 本服务在 Nacos 里**单独写了一份连接**(`mysql.*` 锚点),不复用 `database.yml` 的动态数据源 —— 它用的是 fastmybatis,不走平台的多租户切库。改库地址要记得两边都改 |
| `gateway.manager.cache-type` | `local` / `redis`,见第 2 节 |
| `gateway.serialize.json-formatter` | `fastjson2` |
| `api.timeout-seconds` | 请求时间戳允许的偏差,默认 300 秒 |
| `dubbo.protocol.payload` | 10MB,泛化调用的报文上限 |
| `upload.*` | 单文件 10MB / 总量 50MB |

---

## 4. 相关 README

- [thinglinks-sop-admin](../../thinglinks-sop-admin/README.md) —— ISV / 密钥 / 权限 / 接口 / 文档的管理面
- [thinglinks-openapi](../../thinglinks-openapi/README.md) —— 北向业务接口实现
- [thinglinks-gateway](../README.md) —— 平台自身的业务网关
