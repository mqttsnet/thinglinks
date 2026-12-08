# thinglinks-mobile —— 移动端「空间」

> 面向 App / 小程序的一层轻业务:把设备按**空间**(家 / 车间 / 门店)组织起来,
> 空间里可以拉人(成员)和绑设备,靠二维码邀请加入。
>
> 设备与产品的事实数据仍在 [thinglinks-link](../thinglinks-link/README.md),本服务只维护「空间—成员—设备」这三层关系。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-mobile-server` |
| 端口 | `18798`（[thinglinks-mobile-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-mobile-server.yml)） |
| 网关前缀 | `/mobile` |
| 启动入口 | [MobileServerApplication](thinglinks-mobile-server/src/main/java/com/mqttsnet/thinglinks/MobileServerApplication.java) |

---

## 1. 三个域

| 域 | 实体 | 服务 |
|---|---|---|
| 空间 | [MobileSpace](thinglinks-mobile-entity/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespace/entity/MobileSpace.java) | [MobileSpaceService](thinglinks-mobile-biz/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespace/service/MobileSpaceService.java) |
| 空间成员 | [MobileSpaceMember](thinglinks-mobile-entity/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespacemember/entity/MobileSpaceMember.java) | [MobileSpaceMemberService](thinglinks-mobile-biz/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespacemember/service/MobileSpaceMemberService.java) |
| 空间设备 | [MobileSpaceDevice](thinglinks-mobile-entity/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespacedevice/entity/MobileSpaceDevice.java) | [MobileSpaceDeviceService](thinglinks-mobile-biz/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespacedevice/service/MobileSpaceDeviceService.java) |

成员角色见 [SpaceMemberTypeEnum](thinglinks-mobile-entity/src/main/java/com/mqttsnet/thinglinks/mobile/mobilespacemember/enumeration/SpaceMemberTypeEnum.java):
`MEMBER` 普通成员 / `ADMIN` 管理员 / `OWNER` 所有者。

---

## 2. REST 端点

| 路径 | 内容 |
|---|---|
| `/mobileSpace/saveMobileSpace` · `/updateMobileSpace` · `/deleteMobileSpaceById/{id}` | 空间增删改(**删除是解绑,不是物理删设备**) |
| `/mobileSpace/getMobileSpaceById/{id}` | 空间详情 = 空间信息 + 产品信息 + 设备信息 |
| `/mobileSpace/getMobileSpaceListForMine` | 我的空间列表 |
| `/mobileSpace/saveMobileSpaceMember` | 空间加人 |
| `/mobileSpace/updateMobileSpaceDevice` | 空间绑设备 |
| `/spaceQrcode/generateMobileSpaceQrcode` | 生成带 Logo 的空间二维码(邀请入口) |

---

## 3. 注意

- **`thinglinks-mobile-facade` 是空壳**:三个子模块都没有类,本服务当前不被其他服务调用。
- 空间详情里的设备与产品信息来自 link,本服务只存标识关系;link 那边删了设备,这里的绑定关系需要业务侧自己清理。
- 二维码只是邀请入口,真正的入会判定在 `saveMobileSpaceMember`,别把「扫到码」当成「已入会」。

---

## 4. 相关 README

- [thinglinks-link](../thinglinks-link/README.md) —— 设备与产品的事实数据
