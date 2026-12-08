# thinglinks-system —— 平台运营域

> 平台级(SaaS 运营方)的数据主体:**企业(租户)、用户、应用、资源与接口、数据源、字典、参数、地区、
> 客户端、登录日志、消息模板、MCP 接入凭证**。
>
> 记住一条就不会找错服务:**`Def*` 开头的表在本服务(平台级、跨租户),`Base*` 开头的表在
> [thinglinks-base](../thinglinks-base/README.md)(租户内)。** 两边都有「字典」「参数」不是重复,是两个层级。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-system-server` |
| 端口 | `18778`（[thinglinks-system-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-system-server.yml)） |
| 网关前缀 | `/system` |
| 启动入口 | [SystemServerApplication](thinglinks-system-server/src/main/java/com/mqttsnet/thinglinks/SystemServerApplication.java) |

---

## 1. 子模块与分层

| 子模块 | 职责 |
|---|---|
| [thinglinks-system-entity](thinglinks-system-entity/) | 实体 / VO / 枚举 |
| [thinglinks-system-biz](thinglinks-system-biz/) | `service` → `manager` → `mapper` 三层;mapper XML 在 `resources/mapper_system/{base,ext}` |
| [thinglinks-system-controller](thinglinks-system-controller/) | REST 端点 |
| [thinglinks-system-facade](thinglinks-system-facade/) | 对外契约 + boot / cloud 两种实现 |
| [thinglinks-system-server](thinglinks-system-server/) | 启动入口 |

三个业务包:

| 包 | 管什么 |
|---|---|
| `system/**/tenant` | 企业、用户、用户-企业关系、数据源配置与租户绑定 |
| `system/**/application` | 应用、资源(菜单/按钮)、资源 API、租户授权应用 / 资源、用户应用、授权记录 |
| `system/**/system` | 字典与字典项、参数、地区、客户端、登录日志 |
| `msg/**` | 消息模板、接口(通道)、接口属性 |
| `mcp/**` | MCP 接入凭证 |

---

## 2. 多租户与数据源

平台的多租户模式是 **`DATASOURCE_COLUMN`**:租户之间靠**动态数据源**隔离,租户内再靠
`created_org_id` 列区分组织(见 [database.yml](../docs/config/nacos/DEFAULT_GROUP/database.yml) 的
`thinglinks.database.multiTenantType` / `tenantIdColumn`)。

本服务是**租户开通的执行方**:建租户库、注册数据源、初始化数据。所以它的 Nacos 配置里把
`thinglinks_extend` 加回了 `initDatabasePrefix` —— 全局默认只有基础库,只有真正要连扩展库的服务
(本服务建库、[tds](../thinglinks-tds/README.md) 查询)才追加。

具体的连接池注册与切换在公共模块
[thinglinks-tenant-datasource-init](../thinglinks-public/thinglinks-tenant-datasource-init/):
`DynamicDataSourceServiceImpl` 负责为每个租户注册池,所有租户扩展池都克隆自数据源 `"1"`。

相关表:`def_tenant`、`def_datasource_config`、`def_tenant_datasource_config_rel`、`def_user_tenant_rel`。

---

## 3. 应用与资源(权限的数据源头)

```
def_application            应用
  └─ def_resource          资源:菜单 / 按钮 / 视图
       └─ def_resource_api 资源关联的后端接口(method + uri)
def_tenant_application_rel 企业买了哪些应用
def_tenant_resource_rel    企业被授予哪些资源
def_user_application       用户能用哪些应用
def_tenant_application_record 授权记录(到期时间等)
```

网关鉴权用的「接口 → 需要什么权限」这张表,来源就是 `def_resource_api`,经
[DefResourceFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefResourceFacade.java)`#listAllApi()`
给网关,网关侧再做本地缓存(见 [thinglinks-gateway](../thinglinks-gateway/README.md))。

> 改了资源 API 之后,网关最迟一个刷新周期才生效;缓存刷新失败时网关保留上一份快照,不会突然全拒。

---

## 4. MCP 接入凭证

`def_mcp_credential` 存 MCP 客户端凭证:**哈希 + 密文两份**,页面只在创建时展示一次明文。

| 组件 | 位置 |
|---|---|
| 服务 | [DefMcpCredentialService](thinglinks-system-biz/src/main/java/com/mqttsnet/thinglinks/mcp/service/DefMcpCredentialService.java) |
| 对外契约 | [DefMcpCredentialFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefMcpCredentialFacade.java) |
| 用户端 | `/defMcpCredential`(控制台「个人中心 → MCP 凭证」) |
| 内部 | `/inner/defMcpCredential`(网关校验凭证时调) |

凭证与**用户本人 + 当前企业**绑定,身份解析复用 oauth 的登录身份服务 —— 调用方无法指定查谁。
链路全貌见 [thinglinks-ai](../thinglinks-ai/README.md) 与 [thinglinks-gateway](../thinglinks-gateway/README.md)。

---

## 5. REST 端点

| 域 | 路径 |
|---|---|
| 企业 | `/defTenant` · `/anyone/defTenant`(我的企业) |
| 用户 | `/defUser` |
| 应用与资源 | `/defApplication` · `/defResource` · `/defTenantApplicationRel` · `/defTenantApplicationRecord` |
| 数据源 | `/defDatasourceConfig` |
| 字典 / 参数 | `/defDict` · `/defDictItem` · `/defParameter` |
| 地区 / 客户端 | `/defArea` · `/defClient` |
| 日志 / 监控 | `/defLoginLog` · `/defServer` |
| 消息 | `/defMsgTemplate` · `/defInterface` · `/defInterfaceProperty` |
| MCP | `/defMcpCredential` |
| 其他 | `/anyone`(需登录不校验 URI 权限)· `/echo`(字典回显取数,不建议前端直接调) |
| 内部 | `/inner/defTenant` · `/inner/defUser` · `/inner/defApplication` · `/inner/defResource` · `/inner/defLoginLog` · `/inner/defMcpCredential` |

`/inner/**` 经网关一律拒绝,只供服务间直连。

---

## 6. 对外 Facade

| Facade | 主要调用方 |
|---|---|
| [DefResourceFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefResourceFacade.java) | 网关(接口权限表) |
| [DefTenantFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefTenantFacade.java) · [DefUserFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefUserFacade.java) | oauth 登录、ai 的身份与组织查询 |
| [DefApplicationFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefApplicationFacade.java) | 应用与到期查询 |
| [DefLoginLogFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefLoginLogFacade.java) | oauth 记登录日志、ai 查登录记录 |
| [DefMcpCredentialFacade](thinglinks-system-facade/thinglinks-system-api/src/main/java/com/mqttsnet/thinglinks/system/facade/DefMcpCredentialFacade.java) | 网关校验 MCP 凭证 |

cloud-impl 是 `@HttpExchange` 接口 + 降级类,统一在
[SystemServerHttpServiceConfiguration](thinglinks-system-facade/thinglinks-system-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/SystemServerHttpServiceConfiguration.java) 注册。

> **加 Facade 方法时**:api 接口 + boot-impl + cloud-impl(`@HttpExchange` 方法 + 降级类)+ inner controller 端点,
> 四处都要动。少了 cloud-impl,依赖方 biz 能编过,server 启动才炸。

---

## 7. 排查

| 现象 | 先看 |
|---|---|
| 新租户开通后连不上库 | `def_datasource_config` 与 `def_tenant_datasource_config_rel` 是否建好;本服务 `initDatabasePrefix` 是否含 `thinglinks_extend` |
| 用户登录后没有菜单 | `def_tenant_resource_rel` / `def_user_application` 授权是否落;应用是否到期 |
| 网关鉴权全放行 / 全拒绝 | `def_resource_api` 数据是否为空;网关的本地缓存是否预热成功 |
| 字典回显是编码不是名称 | 出参 VO 有没有 `@Echo`,controller 与 boot-impl 两处都要调 `echoService.action` |
| MCP 凭证一直 401 | 凭证是否被吊销;凭证绑定的企业与当前请求是否一致 |

---

## 8. 相关 README

- [thinglinks-base](../thinglinks-base/README.md) —— 租户内的组织 / 员工 / 角色 / 文件 / 消息
- [thinglinks-oauth](../thinglinks-oauth/README.md) —— 登录与鉴权取数
- [thinglinks-gateway](../thinglinks-gateway/README.md) —— 接口权限表的消费方
- [thinglinks-tds](../thinglinks-tds/README.md) —— 扩展库(时序库)的另一个使用方
