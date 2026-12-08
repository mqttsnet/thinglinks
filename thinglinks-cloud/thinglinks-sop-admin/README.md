# thinglinks-sop-admin —— 开放平台管理端

> SOP（Simple Open Platform）开放平台体系的**管理面**:管 ISV(第三方应用)、密钥、接口清单、分组权限、
> 回调通知与在线文档。运行面(验签、鉴权、路由)在 [thinglinks-sop-gateway-server](../thinglinks-gateway/thinglinks-sop-gateway-server/README.md),
> 业务接口在 [thinglinks-openapi](../thinglinks-openapi/README.md)。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-sop-admin-server` |
| 端口 | `18765`（[thinglinks-sop-admin-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-sop-admin-server.yml)） |
| 网关前缀 | `/sopadmin` |
| 启动入口 | [SopAdminServerApplication](thinglinks-sop-admin-server/src/main/java/com/mqttsnet/thinglinks/SopAdminServerApplication.java) |
| 额外协议 | Dubbo(`protocol.port: -1` 随机端口,注册到 Nacos) —— 与 SOP 网关、openapi 同一套注册中心 |

---

## 1. 开放平台三件套

```
第三方 ISV ──HTTP(app_id / method / sign)──▶ sop-gateway (18750, /api)
                                              │ 读 sop-admin 维护的 ISV / 密钥 / 权限 / API 清单
                                              ▼ Dubbo 泛化调用
                                         openapi-server 的 @Open 方法

                        sop-admin (18765) ── 管这些数据 + 在线文档 + 回调
```

| 服务 | 管什么 |
|---|---|
| **sop-admin**(本服务) | ISV 与密钥、接口信息、分组与权限、系统配置、回调、文档 |
| [sop-gateway](../thinglinks-gateway/thinglinks-sop-gateway-server/README.md) | 运行期:验签、ISV 鉴权、IP 黑名单、路由到 Dubbo 服务 |
| [openapi](../thinglinks-openapi/README.md) | 真正的业务接口实现(`@Open` + Dubbo) |

---

## 2. 子模块

| 子模块 | 职责 |
|---|---|
| [thinglinks-sop-admin-entity](thinglinks-sop-admin-entity/) | 实体 / VO / 枚举 |
| [thinglinks-sop-admin-biz](thinglinks-sop-admin-biz/) | service / manager / mapper / 变更事件 |
| [thinglinks-sop-admin-controller](thinglinks-sop-admin-controller/) | REST 端点 |
| [thinglinks-sop-admin-facade](thinglinks-sop-admin-facade/) | 对外契约 —— 只有一个 [NotifyFacade](thinglinks-sop-admin-facade/thinglinks-sop-admin-api/src/main/java/com/mqttsnet/thinglinks/sop/facade/NotifyFacade.java)(业务侧发起回调),cloud-impl 走 Spring HTTP Interface |
| [thinglinks-sop-admin-server](thinglinks-sop-admin-server/) | 启动入口 |

---

## 3. REST 端点

| 域 | 路径 | 说明 |
|---|---|---|
| ISV | `/sopIsvInfo` | 第三方应用信息与密钥 |
| 接口 | `/sopApiInfo` | 开放接口清单(`method` 名、状态、是否需要授权) |
| 权限 | `/sopPermGroup` · `/sopPermGroupPermission` | 分组 + 组内接口权限,ISV 挂到组上 |
| 系统 | `/sopSysConfig` | 平台级配置 |
| 回调 | `/sopNotifyInfo` · `/notify` | 回调记录 与 回调触发入口 |
| 文档 | `/sopDocApp` · `/sopDocInfo` · `/sopDocContent` · `/sopHelpDoc` | 在线文档的应用 / 目录 / 正文 / 帮助 |
| 门户 | `/anyTenant/website` | 开放平台门户读取接口信息(跨租户) |

---

## 4. 改了数据怎么让网关生效

网关侧的 ISV、密钥、权限、API 清单都带缓存(`gateway.manager.cache-type`,可选 `local` / `redis`)。
sop-admin 改完数据后发 Spring **事务事件**,由
[ChangeApiListener](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/listener/ChangeApiListener.java)
通过 `@DubboReference RefreshService` 调网关刷新:

| 事件 | 触发场景 | 调用 |
|---|---|---|
| [ChangeApiInfoEvent](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/event/ChangeApiInfoEvent.java) | 接口信息变更 | `refreshApi(apiIds)` |
| [ChangeIsvInfoEvent](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/event/ChangeIsvInfoEvent.java) | ISV 信息变更 | 先查出 appId,再 `refreshIsv(appIds)` |
| [ChangeIsvKeyEvent](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/event/ChangeIsvKeyEvent.java) | 密钥变更 | `refreshSecret(isvIds)` |
| [ChangeIsvPermEvent](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/event/ChangeIsvPermEvent.java) | ISV 分组权限变更 | `refreshIsvPerm(isvIds)` |

两个坑:

- 监听器用的是 `@TransactionalEventListener` —— **事务提交后才刷新**,事务回滚就不刷。
- `@DubboReference` 默认是**单播**(failover 挑一个 provider)。网关配 `cache-type: local` 且多实例部署时,
  只有被挑中的那个实例刷新,其余节点还是旧数据。多实例请把网关缓存换成 `redis`。

---

## 5. 回调

[NotifyService](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/service/NotifyService.java)
把平台事件推给 ISV 配置的回调地址:参数用平台私钥做 **RSA2** 签名,ISV 用平台公钥(`sop_isv_keys.public_key_platform`)验签。

- 每条回调落 `sop_notify_info`,失败按 `notifyProperties.timeLevel` 退避重投,默认 `1m,5m,10m,30m,1h,2h,5h`,**次数用完就不再重试**。
- 重试由 [NotifySchedule](thinglinks-sop-admin-server/src/main/java/com/mqttsnet/thinglinks/schedule/NotifySchedule.java) 每分钟扫一次,内部用
  [MultiThreadTaskProcessor](thinglinks-sop-admin-biz/src/main/java/com/mqttsnet/thinglinks/sop/service/impl/MultiThreadTaskProcessor.java) 并发处理。
- 它是 `@Scheduled` 而不是 xxl-job,**多实例部署会重复扫**,上生产前要么加分布式锁,要么只让一个实例开这个调度。

业务服务要发回调时注入 `NotifyFacade`,不要自己拼 HTTP。

验签的写法可以照抄 openapi 里的样例
[NotifyCallbackController](../thinglinks-openapi/thinglinks-openapi-controller/src/main/java/com/mqttsnet/thinglinks/openapi/controller/NotifyCallbackController.java)。

---

## 6. 相关 README

- [thinglinks-openapi](../thinglinks-openapi/README.md) —— 北向接口实现与开发规范
- [thinglinks-sop-gateway-server](../thinglinks-gateway/thinglinks-sop-gateway-server/README.md) —— 开放网关运行面
- [thinglinks-gateway](../thinglinks-gateway/README.md) —— 平台自身的业务网关(与开放网关是两套)
