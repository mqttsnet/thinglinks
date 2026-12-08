# thinglinks-oauth —— 认证与鉴权取数

> 登录发令牌、退出、注册、切企业、验证码,以及**给网关提供权限数据**。
> 平台的登录态用 **Sa-Token**,不是 OAuth2 标准协议 —— 服务名叫 oauth 是历史原因。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-oauth-server` |
| 端口 | `18773`（[thinglinks-oauth-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-oauth-server.yml)） |
| 网关前缀 | `/oauth` |
| 启动入口 | [OauthServerApplication](thinglinks-oauth-server/src/main/java/com/mqttsnet/thinglinks/OauthServerApplication.java) |

---

## 1. 子模块

| 子模块 | 职责 |
|---|---|
| [thinglinks-oauth-entity](thinglinks-oauth-entity/) | 登录参数 / 结果 VO、[GrantType](thinglinks-oauth-entity/src/main/java/com/mqttsnet/thinglinks/oauth/enumeration/GrantType.java) 等枚举 |
| [thinglinks-oauth-biz](thinglinks-oauth-biz/) | 登录策略(granter)、身份解析、权限取数、验证码、字典/参数查询 |
| [thinglinks-oauth-controller](thinglinks-oauth-controller/) | REST 端点 |
| [thinglinks-oauth-facade](thinglinks-oauth-facade/) | 对外契约 + boot / cloud 两种实现(cloud 走 Spring HTTP Interface) |
| [thinglinks-oauth-server](thinglinks-oauth-server/) | 启动入口 |

---

## 2. 登录:策略模式

[TokenGranterBuilder](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/TokenGranterBuilder.java)
按 `grantType` 挑一个 [TokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/TokenGranter.java) 实现:

| grantType | 实现 | 说明 |
|---|---|---|
| `PASSWORD` | [PasswordTokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/PasswordTokenGranter.java) | 账号(用户名 / 邮箱 / 身份证)+ 密码 |
| `CAPTCHA` | [CaptchaTokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/CaptchaTokenGranter.java) | 图形验证码 |
| `MOBILE` | [MobileTokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/MobileTokenGranter.java) | 手机号 + 短信码 |
| `REFRESH_TOKEN` | [RefreshTokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/RefreshTokenGranter.java) | 刷新令牌 |

不传 `grantType` 回落 `PASSWORD`;传了不认识的值直接抛业务异常(不静默回落)。
公共流程在 [AbstractTokenGranter](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/granter/AbstractTokenGranter.java),
新增登录方式 = 加一个 granter 实现 + 加一项 `GrantType`,不用改 builder。

登录成功发 [LoginEvent](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/event/LoginEvent.java),
由 [LoginListener](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/event/listener/LoginListener.java) 异步记登录日志。

### 身份解析

[LoginIdentityService](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/service/LoginIdentityService.java)
由「用户 + 租户」解析出员工、单位、部门,并校验员工与企业状态。

⭐ **登录发令牌与 MCP 凭证校验共用这一个服务** —— 两处各写一套判定必然漂。
MCP 那条链路见 [thinglinks-gateway](../thinglinks-gateway/README.md) 的 `McpCredentialFilter`。

---

## 3. 给网关提供权限数据

网关不连业务库,权限向本服务取:

| 端点 | 用途 |
|---|---|
| `/inner/stpPermission` ([StpPermissionInnerController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/inner/controller/StpPermissionInnerController.java)) | Sa-Token 的角色 / 权限清单 |
| `/inner/loginIdentity` ([LoginIdentityInnerController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/inner/controller/LoginIdentityInnerController.java)) | 由凭证还原登录身份 |

实现在 [StpInterfaceBiz](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/biz/StpInterfaceBiz.java)。

反向权限查询(「谁有这个权限」)的出参组装刻意放在
[PermissionHolderSupport](thinglinks-oauth-biz/src/main/java/com/mqttsnet/thinglinks/oauth/support/PermissionHolderSupport.java) 而不是 biz 里 ——
`StpPermissionInnerController`(cloud 路径)与 `StpPermissionFacadeImpl`(boot 路径)的 classpath 不重叠,
各写一遍就会漂。员工实名一次批量取回,不逐个查(一个权限可能挂着几十号人)。

---

## 4. REST 端点

| Controller | 路径 | 内容 |
|---|---|---|
| [RootController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/RootController.java) | `/anyTenant/login` · `/anyTenant/refresh` · `/anyUser/logout` · `/anyone/switchTenantAndOrg` · `/anyTenant/verify` · `/anyTenant/registerByMobile` · `/anyTenant/registerByEmail` · `/anyTenant/checkMobile` | 登录 / 刷新 / 退出 / 切企业 / 注册 |
| [ResourceController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/ResourceController.java) | 资源 / 菜单 / 应用 | 登录后拉菜单与按钮权限 |
| [UserInfoController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/UserInfoController.java) | `/anyone` | 当前用户基本信息 |
| [GeneralController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/GeneralController.java) | 字典 / 枚举 / 参数 | 前端通用下拉数据 |
| [CaptchaController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/CaptchaController.java) | `/anyTenant` | 验证码 |
| [WebLogController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/WebLogController.java) | 系统访问日志 | |
| [EchoController](thinglinks-oauth-controller/src/main/java/com/mqttsnet/thinglinks/oauth/controller/EchoController.java) | `/echo` | 字典回显取数,不建议前端直接调 |

三种前缀语义:`/anyTenant/**` 不需要登录但需要租户;`/anyUser/**` 需要登录不校验 URI 权限;
`/anyone/**` 需要登录、不校验 URI 权限但要有身份。`/inner/**` 经网关一律拒绝。

---

## 5. 对外 Facade

| Facade | 给谁用 |
|---|---|
| [LoginIdentityFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/LoginIdentityFacade.java) | 网关(MCP 凭证还原身份) |
| [StpPermissionFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/StpPermissionFacade.java) | 网关鉴权、ai 服务的「我能不能 / 谁有这个权限」 |
| [DictFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/DictFacade.java) · [OrgFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/OrgFacade.java) · [PositionFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/PositionFacade.java) | 字典 / 组织 / 岗位取数 |
| [CaptchaFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/CaptchaFacade.java) · [LogFacade](thinglinks-oauth-facade/thinglinks-oauth-api/src/main/java/com/mqttsnet/thinglinks/oauth/facade/LogFacade.java) | 验证码 / 日志 |

cloud-impl 是 `@HttpExchange` 接口 + 降级类,统一在
[OauthServerHttpServiceConfiguration](thinglinks-oauth-facade/thinglinks-oauth-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/OauthServerHttpServiceConfiguration.java) 注册。

---

## 6. 排查

| 现象 | 先看 |
|---|---|
| 登录报「grantType 不支持」 | 传的值不在 `GrantType` 里 —— 它不会静默回落 |
| 登录成功但菜单为空 | `ResourceController` 取数与角色绑定;确认企业 / 员工状态是启用 |
| 网关整体 401 | oauth 挂了会让网关取不到权限,先看本服务健康 |
| 切企业后数据还是旧租户 | `switchTenantAndOrg` 之后前端要重新取 token 与菜单 |
| MCP 凭证认证失败 | 凭证有效性在 system 侧,身份解析在本服务的 `LoginIdentityService`,两段分开看 |

---

## 7. 相关 README

- [thinglinks-gateway](../thinglinks-gateway/README.md) —— 鉴权链路的调用方
- [thinglinks-system](../thinglinks-system/README.md) —— 用户 / 企业 / 应用 / 资源的数据主体
- [thinglinks-base](../thinglinks-base/README.md) —— 员工 / 组织 / 角色
