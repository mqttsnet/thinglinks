# thinglinks-video —— 视频流服务

支持浏览器无插件播放摄像头视频。
支持国标设备（摄像机、平台、NVR 等）接入。
支持 RTSP / ONVIF 设备接入，充分利旧。
支持国标级联、多平台级联、跨网视频预览。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-video-server` |
| HTTP 端口 | `18796`（[thinglinks-video-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-video-server.yml)） |
| SIP 端口 | `5060`（UDP + TCP，**全局共享**，所有租户的设备共用；租户可在 `video_sip_config` 覆盖注册间隔等） |
| 网关前缀 | `/video`；WebSocket `/wsVideo` |
| 启动入口 | [VideoServerApplication](thinglinks-video-server/src/main/java/com/mqttsnet/thinglinks/VideoServerApplication.java) |

### SIP 入站报文大小保护

Nacos `thinglinks-video-server.yml` 提供两层字节上限：

- `user-settings.sip-stack-max-message-size-bytes`：整条 SIP 报文上限，默认 `1048576`（1 MiB），允许 `524288`–`4194304`；启动时写入 NIST JAIN-SIP 的 `gov.nist.javax.sip.MAX_MESSAGE_SIZE`。
- `user-settings.sip-message-body-max-size-bytes`：`MESSAGE` XML body 上限，默认 `524288`（512 KiB），必须大于 0 且不超过栈上限。

`MESSAGE` 的 `Content-Length` 缺失但实际有 body、负数、与实际字节数不一致或超过业务上限时，服务在租户路由、缓存/数据库访问和 XML 解析前返回 SIP `413`。正常空 body 仍由既有逻辑返回 `400`。拒绝日志只包含长度元数据，不记录 SIP body。修改任一阈值后需重启 `thinglinks-video-server`，保证 SIP 栈与业务层同时使用新值。

---

## 模块结构

```
thinglinks-video/
├── thinglinks-video-entity/            # 实体层：VO、Entity、DTO、枚举、缓存对象
├── thinglinks-video-biz/               # 核心业务层：Service、Manager、Mapper、流媒体管理、缓存、事件监听
├── thinglinks-video-biz-protocol/      # 协议层：GB28181/JT1078 协议栈及依赖协议的播放/控制服务
├── thinglinks-video-controller/        # 控制器层：REST 接口
├── thinglinks-video-facade/            # Facade 层
│   ├── thinglinks-video-api/           #   Facade 接口定义
│   ├── thinglinks-video-boot-impl/     #   单体版实现（executor 本地调用）
│   └── thinglinks-video-cloud-impl/    #   微服务版实现（HTTP Interface 远程调用）
└── thinglinks-video-server/            # 启动模块：SpringBoot Application
```

## 模块职责

### video-entity

实体层，包含所有数据模型，不含任何业务逻辑。

- `entity/` — 数据库实体（MyBatis-Plus）
- `vo/` — 请求/响应视图对象
- `dto/` — 数据传输对象
- `enumeration/` — 枚举（字典）
- `cache/` — Redis 缓存对象（CacheVO）

### video-biz

核心业务层，包含与协议无关的纯业务逻辑。**executor 通过 boot-impl 依赖此模块。**

- `service/` — 业务服务（ServiceImpl，标注 `@DS(DsConstant.BASE_TENANT)` 实现多租户数据源路由）
- `manager/` — 数据访问层（ManagerImpl → Mapper）
- `mapper/` — MyBatis Mapper 接口
- `media/` — 流媒体节点管理（ZLM/ABL 心跳、指标采集、上下线事件）
- `config/` — 配置类（SipConfig、UserSetting 等）
- `cache/` — 缓存管理（SSRC、StreamInfo、RTP 端口）
- `listener/` — 事件监听器（录像 Hook、设备上下线）
- `common/` — 通用工具

### video-biz-protocol

协议层，包含所有**进程绑定**的协议栈和依赖协议的上层服务。仅 video-server 依赖此模块，**executor 不依赖**，因此协议类不会出现在 executor 的 classpath 中。

- `gb28181/` — GB/T 28181 SIP 协议栈
  - `SipLayer` — SIP 服务初始化（CommandLineRunner，监听端口）
  - `transmit/` — SIP 消息收发（Request/Response 处理器）
  - `cmd/` — SIP 指令构建（SipMessageBuilder、各 Commander）
  - `session/` — SIP 会话管理（SSRC、Invite Session）
  - `auth/` — SIP 摘要认证
  - `device/` — 厂商设备适配（海康、大华、宇视等）
  - `event/` — SIP 生命周期事件（注册、播放、PTZ、告警）
- `jt1078/` — JT/T 1078 协议栈（车载视频）
  - `codec/` — JT808 报文 + 1078 音视频包编解码
  - `server/` — JT808 信令服务端（Netty，默认关闭）
  - `media/` — 收流、帧重组、PS 封装、RTP 转推
  - `session/`、`handler/`、`cmd/`、`event/`
- `onvif/` — ONVIF 协议栈（发现、SOAP 控制、PTZ、录像检索、事件订阅）
- `protocol/` — 多协议适配层（DeviceAccessProtocol 接口 + 各协议实现）
- `service/stream/` — 播放/回放/下载/广播服务（依赖 SIPSender）
- `service/device/` — 设备控制/PTZ 服务（依赖 Commander）

### video-controller

REST 控制器层，对外暴露 HTTP 接口。

### video-facade

Facade 层，为其他模块提供调用入口。

- **video-api** — Facade 接口定义（如 `VideoJobHandlerFacade`）
- **video-boot-impl** — 单体版实现，依赖 video-biz（不依赖 video-biz-protocol），供 iot-executor 本地调用
- **video-cloud-impl** — 微服务版 HTTP Interface 实现。当前用于设备订阅续订：executor 在本地扫描到期 Dialog，再调用 video-server 的 `/inner/videoSubscriptionOpen/renew`，使 SIP 协议栈始终留在 video-server 进程

### video-server

SpringBoot 启动模块，聚合所有子模块。

## 依赖关系

```
video-server
  └─ video-controller     → video-biz + video-biz-protocol
  └─ video-biz-protocol   → video-biz
  └─ video-biz            → video-entity

iot-executor（XXL-Job 执行器）
  ├─ video-boot-impl      → video-biz（本地扫描与到期判断）
  └─ video-cloud-impl     → video-server `/inner` HTTP Interface

video-biz-protocol 不在 iot-executor classpath；SUBSCRIBE 的构建、发送和 Dialog 状态机由 video-server 执行。
```

## 运行时链路拓扑

以 GB/T 28181 + ZLMediaKit 为参考拓扑，四个角色之间是**单向可达**关系——只要下列方向通即可，不要求互通：

```
摄像头 ── ① RTP (UDP/TCP) ─────▶ ZLM ── ② Hook (HTTP) ──▶ 后端 video
  ▲                               ▲                          │
  │                               │                          │ WebSocket 推送
  └─── ③-a SIP (UDP/TCP) ─────────┴─── ③-b openAPI (HTTP) ───┤
                                                              ▼
                                                            前端
                                                              │  ④ HTTP-FLV / WS-FLV / HLS / WebRTC
                                                              ▼
                                                             ZLM
```

| # | 方向 | 协议 | 作用 |
|---|------|------|------|
| ① | 摄像头 → ZLM | RTP (UDP/TCP) | 音视频推流 |
| ② | ZLM → 后端 | HTTP 回调 | 流上下线、录像完成等事件 |
| ③ | 后端 → 摄像头 / ZLM | SIP + HTTP openAPI | INVITE/BYE/PTZ 信令 + 流代理/查询等控制 |
| ④ | 浏览器 → ZLM | HTTP-FLV / WS-FLV / HLS / WebRTC | 前端拉流，不经过后端 |

### 部署要点

> 多副本 / K8s 部署另见 [doc/集群部署.md](doc/集群部署.md)：每个副本要有设备可达的独立地址，且 JT/T 1078 目前只能单副本。

- **端口最小集**：SIP 5060（UDP+TCP）、JT/T 1078 信令 5061 与媒体 5062（TCP，启用 1078 时）、ZLM HTTP API（默认 8080）、ZLM RTP 端口段（默认 30000–30500 UDP）、后端 Gateway 接收 Hook 的 HTTP 端口
- **NAT / 跨网段**：摄像头与 ZLM 跨 NAT 时需放通 UDP 端口段；必要时在"媒体服务器 → SDP地址 / 流播放地址"填设备/浏览器实际可达的 IP
- **Hook 回调地址**：ZLM 必须能访问后端 Gateway；集群可 per-ZLM 在"媒体服务器 → Hook 回调地址"覆盖（留空走 Nacos 全局 `media.hook-domain-prefix`）。各 hook 端点在这个前缀后面拼 `/on_play`、`/on_publish` 等，接收端是 [ZlmHookAnyTenantController](thinglinks-video-controller/src/main/java/com/mqttsnet/thinglinks/video/controller/anytenant/ZlmHookAnyTenantController.java)

### 三种典型拓扑

| 拓扑 | 适用 | Hook 回调地址 | 注意事项 |
|------|------|--------------|---------|
| **全内网** | 开发 / 内部部署 | 后端内网 IP，如 `http://192.168.1.84:18760/video/anyTenant/zlmHook/index/hook` | 三方同网段，直接跑 |
| **ZLM + 后端同机云端** | 生产推荐 | `http://127.0.0.1:<gateway-port>/video/anyTenant/zlmHook/index/hook` | 摄像头出公网推 ZLM，Hook 走 loopback；带宽全部走云端 |
| **ZLM 公网 / 后端内网** | 本地开发跨公网 ZLM | 内网穿透公网 URL（frp/ngrok/cpolar 等） | Mac 内网 IP 公网访问不到，必须穿透；下面给 frp 模板 |

#### frp 内网穿透样板（ZLM 公网 → 后端 Mac）

`frpc.toml`（运行在本地 Mac）：

```toml
serverAddr = "your-frps-host.com"
serverPort = 7000
auth.method = "token"
auth.token = "your-token"

[[proxies]]
name = "thinglinks-gateway"
type = "tcp"
localIP = "127.0.0.1"
localPort = 18760     # 后端 Gateway 端口
remotePort = 18080    # 公网端口
```

启动：`frpc -c frpc.toml`，然后在"媒体服务器 → Hook 回调地址"填：

```
http://your-frps-host.com:18080/video/anyTenant/zlmHook/index/hook
```

ZLM 用此公网 URL 回调，链路打通。

### 常见故障定位

| 现象 | 可能原因 | 快速排查 |
|------|---------|---------|
| INVITE 10s 超时 | SIP 链路不通 / 设备不在线 | 抓 SIP 端口看有没有 200 OK |
| INVITE 200 OK 后前端持续转圈 | 摄像头没推 RTP，或 Hook 回不到后端 | ZLM 抓 `udp port <rtp>` 看有无包；查后端日志是否收到 `on_stream_changed` |
| RTSP/ONVIF 设备添加成功但点播失败 | 设备 URL 不可达 / 凭据错误 / ZLM `addStreamProxy` 失败 | 用 ffplay 直接拉一次 RTSP URL 验证；后端日志搜 `[RTSP拉流]` |
| 前端拿到流地址但播放失败 | 浏览器 → ZLM 端口不通 / 协议不匹配 | 浏览器 Network 看 FLV/HLS/WS 请求状态码 |

## 多协议接入

平台通过 `DeviceAccessProtocol` 抽象统一不同接入协议，业务层（PlayController 等）只看 `accessProtocol` 字段路由到对应实现，新增协议无需改任何上层代码。

| 协议 | 模型 | 媒体面走谁 | 主要落点 |
|------|------|------|---------|
| **GB/T 28181** | 设备 REGISTER → SIP INVITE 协商 | 设备直推流媒体节点 | `gb28181/`, `protocol/Gb28181AccessProtocol` |
| **RTSP** | 平台主动 `addStreamProxy` 拉流 | 流媒体节点去拉 | `protocol/RtspAccessProtocol`, `service/stream/RtspPlayService` |
| **ONVIF** | WS-Discovery 发现 → SOAP 取 StreamUri → 走 RTSP | 同 RTSP | `onvif/`, `protocol/OnvifAccessProtocol` |
| **JT/T 1078** | TCP 信令 + 平台自己收流转封装 | **平台转封装后推给流媒体节点** | `jt1078/`, `protocol/Jt1078AccessProtocol` |

**四种协议都不需要厂商原生库**，这是有意的选择：

- GB28181、RTSP、ONVIF 的媒体面完全由流媒体节点承担，平台只做信令；
- JT/T 1078 与 JT/T 808 都是公开的交通行业标准，报文格式可查，协议栈自研。

反过来，海康 ISUP、大华 NetSDK 这类**厂商私有协议**只能靠厂商提供的动态库
（JNA + 数百 MB 的 `.so`/`.dll`，且受平台与许可限制），平台不接入这一类。
海康、大华的绝大多数设备本身支持 GB28181，按国标接入即可。

### RTSP 接入

1. **设备表达**：`access_protocol = "RTSP"` + `host:port` + `protocol_config.streamSource`（`url` / `username` / `streamPath` / `rtpType`）。完整 URL 优先，否则后端用 `rtsp://user:pass@host:port/path` 拼装。
2. **拉流时序**：
   ```
   前端 POST /play/start ──▶ PlayController（按 accessProtocol 路由）
                              ▼
                          RtspAccessProtocol → RtspPlayService
                              ▼
                          ZLM addStreamProxy(rtsp_url, app=rtp, stream=<md5>)
                              ▼
                          构建 StreamInfo（含多协议 URL）返回前端
                              ▼
                          浏览器 → ZLM HTTP-FLV/HLS/WebRTC 拉流
   ```
3. **Stop 行为**：`closeStreams` + `delStreamProxy`，避免无人观看时占用 ZLM 资源。
4. **streamId 设计**：MD5(deviceIdentification + channelIdentification) 前 16 位前缀 `rtsp_`，同设备同通道多次点播复用同一路流。
5. **字典前置**：在系统字典 `VIDEO_DEVICE_ACCESS_PROTOCOL` 中确保有 `RTSP` 选项；前端表单按 `accessProtocol` 动态显示 `streamSourceUrl/Username/Path/RtpType`。

### ONVIF 接入

实现思路：发现层 + 控制层（SOAP）+ 取流层（RTSP），三层串起来。

1. **发现**（`OnvifDiscoveryService`）：UDP 组播 `239.255.255.250:3702` 发送 WS-Discovery Probe，监听 ProbeMatch；典型 3-5 秒收齐局域网内所有 ONVIF 摄像头，按 EndpointReference 去重。
2. **SOAP 控制**（`OnvifSoapClient`）：手写 SOAP envelope（不引入 CXF），核心调用 `GetDeviceInformation` / `GetProfiles` / `GetStreamUri`，认证用 `OnvifAuthenticator` 生成 WS-Security UsernameToken（`base64(sha1(nonce + created + password))`）。
3. **导入**（`OnvifService.importDevice`）：取 RTSP URL → 注入凭据 → 落到 `protocol_config.streamSource.url`，通用 save 入口走完 RTSP 设备校验和默认通道；后续点播自动复用 `RtspPlayService` 流程。
4. **REST**：
   - `POST /video/onvif/discover` 扫描
   - `POST /video/onvif/profiles?xaddr=...&username=...&password=...` 取主/子码流
   - `POST /video/onvif/import?xaddr=...&profileToken=...&mediaIdentification=...` 导入为设备
5. **已接出的控制能力**：PTZ（`OnvifPtzService`）、设备控制（`OnvifDeviceControlService`）、
   录像检索（`OnvifRecordingSearchService`）、事件订阅与告警轮询
   （`OnvifEventSubscriptionManager` / `OnvifAlarmPollScheduler`）。
   订阅是**节点内的运行期状态**，进程重启后需要重新订阅。
6. **设备侧回放不做**：起止时间只能靠 RTSP `Range: clock=` 头传给设备，
   而流媒体节点的 `addStreamProxy` 传不了自定义 RTSP 头。云端回放（对象存储上的 MP4）
   与协议无关，本来就能用。

### JT/T 1078 接入

车载视频，与其余三种协议最大的不同是**媒体流必须经过平台**：

```
终端 ──1078/TCP──▶ 平台 media-port ──解包·重组·PS 封装·RTP 打包──▶ 流媒体节点 ──▶ 播放
  ▲                                                                    ▲
  └── 0x9101 下发平台的 media-port ── 平台 signal-port          openRtpServer
```

流媒体节点不认 1078 裸流，所以转封装这一步由平台自己做，这也是四种协议里唯一需要
平台承载媒体面的一种。

1. **协议栈**（`jt1078/`）
   - `codec/` — JT808 报文与 1078 音视频包编解码
   - `session/` — 终端会话与注册表
   - `handler/` — 上行消息处理（注册 0x0100、鉴权 0x0102、心跳 0x0002、注销 0x0003、通用应答 0x0001）
   - `server/` — JT808 信令服务端（Netty）
   - `media/` — 媒体管线：帧重组 → PS 封装 → RTP 打包 → 转推
   - `cmd/` — 下行指令（实时预览 0x9101、回放 0x9201、资源查询 0x9205 等）
2. **端口**：`signal-port` 走信令，`media-port` 收音视频，两者分开。
3. **最容易搞错的一点**：下发给终端的 `0x9101` 里带的是**平台自己的** `media-port`，
   不是流媒体节点的端口。混淆会让终端把 1078 裸流直推流媒体节点，
   那边既不报错也出不了画面。
4. **先建档后接入**：平台不做自动建档，未建档的终端注册时按标准返回 `0x04`
   （数据库中无该终端）。否则任何知道手机号格式的连接都能凭空生成设备。
5. **在线状态**：注册/心跳/下线都走 `updateDeviceLiveness` 这个唯一入口，
   与国标同一口径，由 HLC 事件时钟定序。超时置离线由独立定时任务负责，
   接入链路本身不做超时判断。

### 国标级联

下级平台向上级平台注册并推送目录 / 流,已落地:

| 组件 | 位置 |
|---|---|
| 级联平台管理 / 目录 / 通道 | [VideoPlatformController](thinglinks-video-controller/src/main/java/com/mqttsnet/thinglinks/video/controller/platform/VideoPlatformController.java) · `VideoPlatformCatalogController` · `VideoPlatformChannelController` |
| 业务服务 | `video-biz` 的 `service/platform/` |
| SIP 侧 | `video-biz-protocol` 的 [gb28181/platform/](thinglinks-video-biz-protocol/src/main/java/com/mqttsnet/thinglinks/video/gb28181/platform/) —— `PlatformRegisterService`(向上级注册,失败按 `sip.register-time-interval` 重试)、`PlatformCascadeCommander`(级联指令) |

### 设备侧录像回放

四个接入协议都支持从设备起播，取流方式各不相同：

| 协议 | 回放怎么起 |
| --- | --- |
| GB28181 | SIP `INVITE` 带 `Play Back` 会话，设备把码流推给流媒体节点 |
| ONVIF | Profile G：先 `FindRecordings` 检索时段，再 `GetReplayUri` 取回放地址，流媒体节点去拉 |
| RTSP | 按设备上配的 `playbackUrlTemplate` 渲染出带时间的地址（`{startTime}` / `{endTime}` 占位），流媒体节点去拉 |
| JT/T 1078 | `0x9201` 下发回放指令，终端推流 |

能力位分两层：`supportsPlayback()` 回答「本协议实现了没有」，
`supportsPlayback(deviceIdentification)` 回答「这台设备支持不支持」——
ONVIF 的 Profile G 是可选功能、RTSP 要看有没有配模板，逐台不同。
前端按后者决定要不要给出入口。

RTSP 不猜厂商格式：没配模板就如实报「不支持」。
猜错拼出来的地址不会报错，只会让用户对着黑屏排查。

### 后续扩展

- JT/T 1078：资源列表、远程抓拍的终端侧联调（平台侧下行指令已写好）
- 跨网闸平台互联

**不打算做的**：海康 ISUP、大华 NetSDK 等厂商私有协议的原生 SDK 接入，以及语音对讲。
判据是协议公不公开——公开的（GB28181、RTSP、ONVIF、JT/T 1078）自己实现，
私有的只能吃厂商动态库，代价是平台限制、几百 MB 体积、JNA 结构体逐字段转写、
以及只有真机才能验证。这两家的设备绝大多数支持 GB28181，按国标接入即可；
私有 SDK 的增量价值只在国标覆盖不到的能力上（厂商特有的智能事件、更细的参数配置）。

## REST 端点一览

| 域 | 路径 |
|---|---|
| 设备与通道 | `/videoDevice` · `/videoChannel` · `/deviceGroup` · `/deviceGroupRelation` · `/mobilePosition` · `/deviceAlarm` |
| 播放与录像 | `/play` · `/playback` · `/download` · `/recordFile` · `/recordPlan` · `/broadcast` · `/streamMonitor` |
| 控制 | `/ptz` · `/deviceControl` |
| 流媒体 | `/videoMediaServer` · `/videoStreamProxy` · `/videoStreamPush` · `/admin/video/ssrc`(SSRC 池) |
| 级联 | `/platform` · `/platformCatalog` · `/platformChannel` |
| 接入与配置 | `/onvif` · `/sipConfig` · `/videoGatewayMapping`(网关协议映射) · `/notifySubscription`(通知订阅) |
| ZLM 回调 | `/anyTenant/zlmHook/index/hook/**` —— 跨租户端点,由 ZLM 主动回调 |

告警通知模板里的 `${sys.domain}` 取 Nacos `notify.domain`,留空则渲染成空串(模板其余部分不受影响),支持热更新。

## 核心架构约定

### 分层调用规范

```
Controller / Listener / Commander
        ↓
    ServiceImpl（@DS 多租户数据源路由）
        ↓
    ManagerImpl
        ↓
      Mapper
```

所有数据库操作必须经过 ServiceImpl 层（标注 `@DS(DsConstant.BASE_TENANT)`），禁止跨层直接调用 Manager 或 Mapper。

### 协议层隔离原则

- **进程绑定的组件**（端口监听、协议栈、SIP 指令收发）→ `video-biz-protocol`
- **纯业务逻辑**（CRUD、缓存管理、流媒体节点管理）→ `video-biz`
- 判断标准：如果一个类需要 `SIPSender`、`Commander`、`SipLayer` 等协议 Bean，它属于 `video-biz-protocol`
- **协议中立的组件不要放在某个协议包下**：多协议共用的东西（如 `service/stream/SsrcPoolService`）
  放在协议包里会让第二个协议为了用它而 import 第一个协议的包，
  直接违反 `ProtocolIsolationTest` 的跨协议 import 守卫

### 事件架构

项目采用 Spring Event 进行模块间解耦通信，事件分布遵循分层隔离原则：

#### 事件定义层次

| 层级 | 事件类型 | 示例 | 说明 |
|------|---------|------|------|
| **entity** | 通用领域事件 | `MediaServerOnlineEvent`、`DeviceInfoOnlineEvent` | 协议无关的抽象事件，供 biz 和 protocol 共用 |
| **biz** | 流媒体 Hook 事件 | `MediaArrivalEvent`、`MediaRecordMp4Event` | ZLM/ABL Hook 回调触发的流媒体事件 |
| **biz-protocol** | 协议专属事件 | `SipCommandSentEvent`、`InviteSessionCreatedEvent`、`Jt1078DeviceOnlineEvent` | GB28181/JT1078 协议栈内部事件 |

#### 事件隔离规则

- **协议事件严禁往下渗透**：所有 SIP、GB28181、JT1078 相关的事件（定义、发布、监听）必须在 `video-biz-protocol` 内闭环，不得出现在 `video-biz` 中
- **Biz 层事件必须协议无关**：`video-biz` 中的事件和监听器不得依赖任何协议 Bean（`SIPSender`、`Commander`、`SipLayer` 等）
- **跨层通信通过 entity 事件**：协议层需要通知业务层时，使用 entity 层定义的通用事件（如 `DeviceInfoOnlineEvent`），而非协议专属事件

#### executor 中的事件安全性

`iot-executor` 通过 `boot-impl` 依赖 `video-biz`，因此 biz 层的事件监听器会被加载到 executor 进程中。安全性保证：

- **`MediaServerStatusEventListener`**（监听 Online/Offline 事件）：StatusManager 在 Job 执行时会触发，监听器调用 `videoMediaServerService.serverOnline/Offline()` 做 DB 状态更新，有 `@DS` 路由，**安全**
- **Hook 类监听器**（`HookZlmServerKeepaliveEventListener` 等）：executor 中没有 ZLM Hook 回调源，**不会被触发**
- **`MediaRecordMp4EventListener`**：executor 中没有录像 Hook 回调源，**不会被触发**
- **`HookSubscribe`**：内存订阅管理，executor 中无订阅注册，**空转无副作用**

### 数据源路由规范

所有数据库操作必须经过 `ServiceImpl` 层，并标注 `@DS(DsConstant.BASE_TENANT)` 实现多租户数据源路由。

- `ServiceImpl` 是数据源切换的唯一入口，**禁止跨层直接调用 Manager 或 Mapper**
- `ManagerImpl` 不标注 `@DS`（全模块统一规范，与 Link 模块一致）
- `StatusManager`（如 `ZLMMediaServerStatusManager`）作为 executor Job 调用链的首个入口 Bean，也需要标注 `@DS`，确保 ThreadLocal 数据源在调用 ServiceImpl 前已正确设置

### 新增协议接入指引

1. 在 `video-biz-protocol` 中创建协议包（如 `onvif/`）
2. 实现 `DeviceAccessProtocol` 接口
3. 在 `protocol/` 包中注册协议适配器
4. 协议相关的事件（定义、发布、监听）全部放在协议包内，严禁渗透到 `video-biz`
5. 无需修改 executor 或其他模块 — 协议代码天然隔离在 protocol 模块中
6. 协议之间**不能互相 import**，共用的东西上提到协议包之外，由 `ProtocolIsolationTest` 守住
7. 在线状态统一走 `updateDeviceLiveness`，不要在协议包里自己写库；
   超时置离线由独立定时任务负责，接入链路不做超时判断

### 注意事项

1. **禁止在 executor 引入协议模块**：`iot-executor` 只依赖 `video-boot-impl` → `video-biz`，绝不能引入 `video-biz-protocol`，否则 SipLayer 等 `CommandLineRunner` 会在 executor 中启动导致 NPE
2. **新增 @Scheduled 任务需评估归属**：如果定时任务是纯业务逻辑（CRUD、缓存刷新），应迁移到 `iot-executor` 通过 XXL-Job 调度；如果是进程绑定的协议逻辑（SIP 消息队列、Hook 超时清理），保留在 `video-server` 本地
3. **事件监听器不得依赖协议 Bean**：`video-biz` 中的 `@EventListener` 方法只能注入 Service/Manager/Factory 等业务 Bean，不得注入 `SIPSender`、`Commander` 等协议组件
4. **Controller 引用协议层服务**：`video-controller` 直接依赖 `video-biz-protocol`（PlayService、PtzService 等），这是合理的 — Controller 运行在 `video-server` 进程中，协议 Bean 可用
5. **测试依赖**：子模块只在自身存在单测时声明 `spring-boot-starter-test`；不要依赖启动模块的测试传递
