# thinglinks-simple-sdk —— 北向接口的业务封装

**直接给 ISV 用的那一层。** 每个开放接口在这里是三个类，协议细节由
[thinglinks-sdk-core](../thinglinks-sdk-core/README.md) 承担。

接口清单与新增流程见 [sdk 总 README](../README.md)。

---

## 1. 三件套的分工（容易搞反）

| 包 | 角色 | 里面写什么 |
| --- | --- | --- |
| `param/` | **接口声明** | 继承 `BaseParam<XxxRequest, XxxResponse>`，重写 `method()` 返回接口名；不放业务字段 |
| `request/` | **业务入参** | 平铺的字段类，会被序列化进 `biz_content` |
| `response/` | **业务出参** | 平铺的字段类，从响应的 `data` 节点还原 |

也就是说 **`param` 是壳、`request` 是内容**，不是反过来。以设备数据上报为例：

```java
// request/device/IotNorthboundDeviceDataReportRequest.java —— 业务字段
@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class IotNorthboundDeviceDataReportRequest {
    private List<DeviceData> devices;
    // 嵌套的 DeviceData / ServiceData 也定义在同一个类里
}

// param/device/IotNorthboundDeviceDataReportParam.java —— 只声明接口名
public class IotNorthboundDeviceDataReportParam
        extends BaseParam<IotNorthboundDeviceDataReportRequest,
                          IotNorthboundDeviceDataReportResponse> {
    @Override
    protected String method() {
        return "iot.northbound.device.dataReport";
    }
}
```

`BaseParam` 的第二个泛型是运行期反射取的（见 [sdk-core 第 3.3 节](../thinglinks-sdk-core/README.md)），
所以两个实参都必须写实。

---

## 2. 已封装的 18 个接口

方法名与服务端 [thinglinks-openapi](../../thinglinks-openapi/README.md) 的 `@Open` 一一对应，
当前**双向无差集**。

| 域 | 接口名（`iot.northbound.` 前缀省略） |
| --- | --- |
| device（9） | `device.create` · `device.getDetail` · `device.query` · `device.updateStatus` · `device.queryShadow` · `device.dataReport` · `device.issueCommand` · `device.deleteSubDevice` · `device.updateSubDeviceConnectStatus` |
| ota（7） | `ota.report` · `ota.pull` · `ota.readResponse` · `ota.confirmTask` · `ota.rejectTask` · `ota.getAvailableUpgradeVersions` · `ota.saveUpgradeRecord` |
| product（2） | `product.getDetail` · `product.getThingModel` |

三个包的根目录下还躺着 `PayTradeWapPay*` / `DemoFileUpload*` / `DemoFileDownload*` /
`GetBaseEmployee*` / `GetProductResponse` —— 这些是 **SOP 框架自带的样例**，
不是平台能力，照着写没有对应的服务端接口。新增接口一律进 `device/` `ota/` `product/` 子包。

---

## 3. 怎么跑通一次调用

用法以 [src/test](src/test/java/com/mqttsnet/thinglinks/sdk/) 下的四个类为准：

| 类 | 覆盖 |
| --- | --- |
| `IotNorthboundDeviceManagerTest` | 设备域 |
| `IotNorthboundProductManagerTest` | 产品域 |
| `IotNorthboundOtaUpgradeTest` | OTA 域 |
| `SdkTest` / `HttpPostTest` | 基础调用与裸 HTTP 对照 |

调用形状固定是三步：

```java
OpenClient client = new OpenClient(url, appId, privateKeyIsv, publicKeyPlatform);

IotNorthboundProductGetDetailRequest request = new IotNorthboundProductGetDetailRequest();
request.setProductIdentification("1656177939456000");

IotNorthboundProductManagerGetDetailParam param = new IotNorthboundProductManagerGetDetailParam();
param.setBizModel(request);

Result<IotNorthboundProductGetDetailResponse> result = client.execute(param);
if (result.isSuccess()) {
    IotNorthboundProductGetDetailResponse data = result.getData();
} else {
    // 业务错误看 subCode / subMsg，不是 code / msg
    System.out.println(result.getSubCode() + " " + result.getSubMsg());
}
```

`url` 指向 sop-gateway（本地 `http://localhost:18750/api`）；
`appId`、ISV 私钥、平台公钥在 [thinglinks-sop-admin](../../thinglinks-sop-admin/README.md)
的「ISV 管理 → 密钥管理」里生成。

> **这四个测试不参与构建。** 它们对着真实网关发签名请求，构建机上必然失败，
> 已在 [pom.xml](pom.xml) 的 surefire `excludes` 里排除。要跑就从 IDE 里点单个方法 ——
> IDE 不走 surefire 的 excludes。别为了让它们跑起来去删 excludes，
> 那会把整条流水线变红。
