# thinglinks-sdk —— 开放接口 Java SDK

> 给 ISV(第三方接入方)用的客户端:封装 `app_id / method / sign` 那套开放平台协议,
> 调用 [thinglinks-sop-gateway-server](../thinglinks-gateway/thinglinks-sop-gateway-server/README.md) 暴露的接口。
> 服务端的接口实现在 [thinglinks-openapi](../thinglinks-openapi/README.md)。

两个模块,都是 jar,不是可启动服务:

| 模块 | 内容 |
|---|---|
| [thinglinks-sdk-core](thinglinks-sdk-core/README.md) | SDK 基础设施:请求信封、签名、序列化、HTTP、上传下载、配置([OpenConfig](thinglinks-sdk-core/src/main/java/com/mqttsnet/thinglinks/sdkcore/common/OpenConfig.java)) |
| [thinglinks-simple-sdk](thinglinks-simple-sdk/README.md) | 面向业务的 `param` / `request` / `response` 三件套,**直接给 ISV 用** |

依赖三个 jar:okhttp(网络)、fastjson(JSON)、commons-logging(日志)。

---

## 1. 已封装的接口

按域分包,与 openapi 的 `@Open` 方法一一对应:

| 域 | 覆盖 |
|---|---|
| `*/device/` | 建设备、查详情、分页查询、改状态、查影子、数据上报、下发命令、子设备增删与连接状态 |
| `*/product/` | 产品详情、物模型 |
| `*/ota/` | 版本上报、拉包、读取回执、确认 / 拒绝任务、可升级版本清单、写升级记录 |

三件套的分工容易搞反:`param/` 是**接口声明**(继承 `BaseParam`,只重写 `method()`,不放业务字段),
`request/` 是**业务入参**(序列化进 `biz_content`),`response/` 是**业务出参**(从响应的 `data` 节点还原)。
当前共 18 个接口,与服务端 `@Open` 双向无差集。
根包下的 `PayTradeWapPay*` / `DemoFileUpload*` / `GetBaseEmployee*` 是 **SOP 框架的样例**,不是平台能力。

---

## 2. 怎么用

**用法以 [thinglinks-simple-sdk/src/test](thinglinks-simple-sdk/src/test/java/com/mqttsnet/thinglinks/sdk/) 下的示例为准**
(它们对着真实网关发签名请求,已在 surefire `excludes` 里排除,不参与构建;要跑从 IDE 里点):

| 测试 | 覆盖 |
|---|---|
| `IotNorthboundDeviceManagerTest` | 设备域 |
| `IotNorthboundProductManagerTest` | 产品域 |
| `IotNorthboundOtaUpgradeTest` | OTA 域 |
| `SdkTest` / `HttpPostTest` | 基础调用与裸 HTTP 对照 |

跑测试前要有:网关地址、`app_id`、ISV 私钥、平台公钥 —— 这几项在
[thinglinks-sop-admin](../thinglinks-sop-admin/README.md) 里创建 ISV 时生成。

---

## 3. 新增一个接口的封装

服务端加完 `@Open` 方法后,SDK 这边:

1. `request/<域>/` 加一个 Request 类,字段与服务端入参对齐;
2. `response/<域>/` 加一个 Response 类;
3. `param/<域>/` 加一个 Param 类,`extends BaseParam<XxxRequest, XxxResponse>`,
   重写 `method()` 返回接口名(与 `@Open` 的 value 逐字一致);要指定版本号再重写 `version()`;
4. 补一条调用示例 —— 这是唯一的用法文档。

`method` 写错**不会编译报错**,只会在运行期被网关判为「接口不存在」,所以第 3 步必须逐字对照服务端的 `@Open`。

---

## 4. 相关 README

- [thinglinks-openapi](../thinglinks-openapi/README.md) —— 服务端接口实现与命名规范
- [thinglinks-sop-gateway-server](../thinglinks-gateway/thinglinks-sop-gateway-server/README.md) —— 验签与路由
- [thinglinks-sop-admin](../thinglinks-sop-admin/README.md) —— ISV / 密钥 / 权限管理

## SDK 联调测试

这些测试会向指定端点发送真实业务请求。仅在联调环境设置 `THINGLINKS_SDK_TEST_URL`、`THINGLINKS_SDK_TEST_APP_ID`、`THINGLINKS_SDK_TEST_PRIVATE_KEY` 和 `THINGLINKS_SDK_TEST_PLATFORM_PUBLIC_KEY`。未配置端点及签名信息时，Maven 跳过现场联调用例。
