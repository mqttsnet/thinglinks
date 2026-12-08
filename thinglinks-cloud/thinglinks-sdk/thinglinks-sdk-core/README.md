# thinglinks-sdk-core —— 开放平台协议的客户端实现

ISV 侧的协议层：把业务对象拼成 `app_id / method / version / timestamp / sign / biz_content`
这套表单，签名后发给 [sop-gateway](../../thinglinks-gateway/thinglinks-sop-gateway-server/README.md)，
再把响应还原成业务对象。

**这个模块不含任何平台业务。** 具体接口的封装在
[thinglinks-simple-sdk](../thinglinks-simple-sdk/README.md)，接口清单与新增流程见
[sdk 总 README](../README.md)。

依赖 okhttp（网络）、fastjson2（JSON）、commons-logging（日志）、commons-io、lombok，无 Spring。

---

## 1. 包一览

| 包 | 内容 |
| --- | --- |
| `client/` | [OpenClient](src/main/java/com/mqttsnet/thinglinks/sdkcore/client/OpenClient.java)（唯一入口）· `OpenRequest`（okhttp 封装）· `OpenHttp` |
| `param/` | [BaseParam](src/main/java/com/mqttsnet/thinglinks/sdkcore/param/BaseParam.java) 请求对象父类 · `DownloadRequest` / `DownloadAware` |
| `common/` | [OpenConfig](src/main/java/com/mqttsnet/thinglinks/sdkcore/common/OpenConfig.java) 协议字段名与超时 · `Result` / `FileResult` / `RequestForm` / `UploadFile` / `SopSdkErrors` |
| `sign/` | [SignUtil](src/main/java/com/mqttsnet/thinglinks/sdkcore/sign/SignUtil.java) —— 签名串拼装、RSA/RSA2 签名与验签、加解密 |
| `util/` | Base64 / Hex / MD5 / 文件 / 泛型反射（`ClassUtil`） |
| `exception/` | `SdkException`（对外）· `SopSignException`（签名内部） |

---

## 2. 一次调用发生了什么

```
XxxParam (extends BaseParam<XxxRequest, XxxResponse>)
  │  method() 决定 method 字段；setBizModel(XxxRequest) 决定 biz_content
  ▼
BaseParam.createRequestForm(openConfig)   拼公共参数 + biz_content(JSON)
  ▼
OpenClient.execute                        补 app_id / app_auth_token
  │  SignUtil.getSignContent(form)        按 key 字典序拼待签名串(跳过 null 值)
  │  SignUtil.rsaSign(..., signType)      ISV 私钥签名 → sign
  ▼
OpenRequest.request → okhttp POST 表单
  ▼
OpenClient.parseResponse
  │  ① 有 sign 且构造时给了平台公钥 → 验签，失败返回 CHECK_RESPONSE_SIGN_ERROR
  │  ② 取根节点(见 3.2)→ 转成 param 的第二个泛型
  ▼
Result<XxxResponse>：isSuccess() / getData() / getSubCode() / getSubMsg()
```

下载类接口（`param` 实现 `DownloadAware`）走 `OpenRequest.download`，
拿回的是 [FileResult](src/main/java/com/mqttsnet/thinglinks/sdkcore/common/FileResult.java)（字节 + 响应头），
不解析 JSON，也不验签。

---

## 3. 三处容易踩的地方

### 3.1 不传平台公钥 = 不验响应签名

`OpenClient` 有四个构造，其中

```java
new OpenClient(url, appId, privateKeyIsv)                     // 只签请求，不验响应
new OpenClient(url, appId, privateKeyIsv, publicKeyPlatform)  // 双向
```

少传第四个参数**不会报错、不会告警**，请求照发、结果照返，只是响应验签整段被跳过
（`parseResponse` 里要求 `sign` 与 `publicKeyPlatform` 同时非空才验）。
接生产一律用四参构造。

### 3.2 响应根节点固定是 `data`

`OpenConfig.DATA_NAME_BUILDER` 用的是 `CustomDataNameBuilder`，`build(method)` 恒返回 `"data"`，
对应平台的 `{"code":"0","msg":"success","data":{…},"sign":"…"}`。

框架里另有一个 `DefaultDataNameBuilder`（`story.get` → `story_get_response`，支付宝那套），
**本平台不用它**。换了根节点名的表现是 `result.getData()` 恒为 null 而 `isSuccess()` 为真 ——
看起来像「接口返回了空数据」。

### 3.3 泛型必须写实，不能擦除

`BaseParam<Req, Resp>` 的 `Resp` 由 `ClassUtil.getSuperClassGenricType(getClass(), 1)`
在运行期反射取，取的是**直接父类声明上的**实参。所以 Param 子类必须写成
`extends BaseParam<XxxRequest, XxxResponse>`，中间再套一层泛型父类会取不到真实类型。

---

## 4. OpenConfig 能改什么

字段名（`app_id` / `method` / `biz_content` / `sign` …）、签名算法（默认 `RSA2`）、
字符集（`UTF-8`）、默认版本号（`1.0`）、时间戳格式（`yyyy-MM-dd HH:mm:ss`）、
三个超时（连接 / 读 / 写，均 60 秒）都在
[OpenConfig](src/main/java/com/mqttsnet/thinglinks/sdkcore/common/OpenConfig.java) 里。

改这些等于改协议，**必须与网关侧同步改**，否则表现是验签失败而不是字段缺失。
正常接入不需要动它，用默认即可。
