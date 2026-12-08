# thinglinks-card —— 物联网卡服务

> 管物联网卡(SIM)的档案、与设备的绑定关系,以及**对接三大运营商开放平台**取卡状态、用量、停复机等。
> 卡本身不产生设备数据 —— 设备侧的事在 [thinglinks-link](../thinglinks-link/README.md) / [thinglinks-mqs](../thinglinks-mqs/README.md)。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-card-server` |
| 端口 | `18794`（[thinglinks-card-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-card-server.yml)） |
| 网关前缀 | `/card` |
| 启动入口 | [CardServerApplication](thinglinks-card-server/src/main/java/com/mqttsnet/thinglinks/CardServerApplication.java) |

---

## 1. 子模块

| 子模块 | 职责 |
|---|---|
| [thinglinks-card-entity](thinglinks-card-entity/) | 实体 / VO / 枚举 |
| [thinglinks-card-biz](thinglinks-card-biz/) | `service` → `manager` → `mapper`,加上运营商适配的 strategy / supports / utils |
| [thinglinks-card-controller](thinglinks-card-controller/) | REST 端点 |
| [thinglinks-card-facade](thinglinks-card-facade/) | 三段式占位 —— [CardFacade](thinglinks-card-facade/thinglinks-card-api/src/main/java/com/mqttsnet/thinglinks/card/CardFacade.java) **当前是空接口**,本服务暂不被其他服务调用 |
| [thinglinks-card-server](thinglinks-card-server/) | 启动入口 |

---

## 2. 数据模型

| 表 / 服务 | 内容 |
|---|---|
| [CardSimInfoService](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/service/sim/CardSimInfoService.java) | 卡档案:ICCID / MSISDN / IMSI、状态、套餐、用量 |
| [CardSimDeviceService](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/service/sim/CardSimDeviceService.java) | 卡 ↔ 设备绑定关系 |
| [CardChannelInfoService](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/service/channel/CardChannelInfoService.java) | 渠道(运营商账号)信息 |
| [CardChannelInfoConfigService](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/service/channel/CardChannelInfoConfigService.java) | 渠道的接口地址 / 密钥 / 参数配置 |

---

## 3. 对接运营商:模板方法 + 策略

[AbstractCard](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/abstrac/AbstractCard.java)
是运营商卡数据的抽象模板,**默认按移动 v5 的数据格式**。接第三方接口就继承它、实现对应方法、把数据适配过来。

现成的三家实现:

| 运营商 | 实现 | 报文解析工具 |
|---|---|---|
| 中国移动(OneLink) | [ChinaMobileCardStrategy](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/strategy/ChinaMobileCardStrategy.java) | [OnelinkDataParsingUtil](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/utils/analysisUtil/OnelinkDataParsingUtil.java) · [chinamobile/](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/utils/chinamobile/) |
| 中国联通 | [ChinaUnicomCardStrategy](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/strategy/ChinaUnicomCardStrategy.java) | [LtDataParsingUtil](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/utils/analysisUtil/LtDataParsingUtil.java) |
| 中国电信 | [ChinaTelecomCardStrategy](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/strategy/ChinaTelecomCardStrategy.java) | — |

选哪一家由 [DefaultSupportManager](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/supports/DefaultSupportManager.java)
按渠道配置分派([DefaultSupplierStrategy](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/supports/DefaultSupplierStrategy.java) /
[OfficialProvider](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/supports/OfficialProvider.java))。
号段与渠道的对应关系在 [ChannelItems](thinglinks-card-biz/src/main/java/com/mqttsnet/thinglinks/card/utils/msisdn/ChannelItems.java)。

**接一家新运营商**:继承 `AbstractCard` 写一个 strategy → 在 supports 里注册 → 渠道配置里填接口地址与密钥。
不用改上层 service。

---

## 4. REST 端点

| 路径 | 内容 |
|---|---|
| `/cardSimInfo` | 卡档案 |
| `/cardSimDevice` | 卡与设备的绑定 |
| `/cardChannelInfo` · `/cardChannelInfoConfig` | 渠道与渠道配置 |
| `/cardSimOpen` | 物联卡查询和变更，网关路径为 `/card/cardSimOpen`。调用方使用有相应权限的登录身份，租户取自会话。旧请求体可保留 tenantId。响应保留 resultMap 和 resultObjct 等业务字段。 |

设备列表侧的卡信息展示受**数据权限**约束,查询要落在当前用户可见的组织范围内。

---

## 5. 排查

| 现象 | 先看 |
|---|---|
| 卡状态不刷新 | 渠道配置的密钥 / 接口地址;运营商侧限流与配额 |
| 号段识别错渠道 | `ChannelItems` 的号段表 |
| 新运营商返回值解析异常 | 该家的 `*DataParsingUtil` 与 `AbstractCard` 的字段映射 —— 默认按移动 v5 格式,别家要自己适配 |
| 卡查不到绑定设备 | `card_sim_device` 关系是否落;设备侧标识与卡侧标识是否同源 |
