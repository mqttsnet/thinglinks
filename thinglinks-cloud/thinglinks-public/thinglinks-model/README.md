# thinglinks-model —— 通用模型

> 跨服务共用、**与具体业务域无关**的实体、枚举、VO 与常量。被几乎所有模块依赖,
> 所以往这里加东西要克制:只放「多个服务都要用、而且短期不会变」的类型。

只有 jar,没有代码逻辑(除了枚举自带的取值方法)。

---

## 1. 内容

| 包 | 内容 |
|---|---|
| `entity/base` | [SysEmployee](src/main/java/com/mqttsnet/thinglinks/model/entity/base/SysEmployee.java) · `SysOrg` · `SysPosition` · `SysRole` —— 租户内组织架构的只读投影 |
| `entity/system` | [SysUser](src/main/java/com/mqttsnet/thinglinks/model/entity/system/SysUser.java) · `SysResource` —— 平台级用户与资源的只读投影 |
| `enumeration` | 通用:[BooleanEnum](src/main/java/com/mqttsnet/thinglinks/model/enumeration/BooleanEnum.java) · `StateEnum` · `Sex` · `HttpMethod` · `AuditStatusEnum` |
| `enumeration/base` | 租户内:`ActiveStatusEnum` · `UserStatusEnum` · `OrgTypeEnum` · `RoleCategoryEnum` · `FileType` · `DateType` · `MsgTemplateCodeEnum` |
| `enumeration/system` | 平台级:`DefTenantStatusEnum` · `TenantConnectTypeEnum` · `ResourceTypeEnum` · `DictClassifyEnum` · `DictDataTypeEnum` · `DataTypeEnum` |
| `vo/save` | 高频入参:`IdVO` / `IdsVO` / `StatusUpdateVO` / `StatusUpdateBatchVO` / `AppendixSaveVO` / `AudioVO` |
| `vo/result` | 高频出参:`Option`(下拉项)/ `ResourceApiVO` / `LoginIdentityResultVO` / `AppendixResultVO` / `UserQuery` |
| `vo` | [AuditableResultVO](src/main/java/com/mqttsnet/thinglinks/model/vo/AuditableResultVO.java)(带创建/更新审计字段的出参基类)· `BaseEventVO` |
| [constant/](src/main/java/com/mqttsnet/thinglinks/model/constant/) | 字典回显相关常量,见下 |

> VO 命名跟包走:`vo/result` 一律 `XxxResultVO`,`vo/save` 用 `XxxSaveVO`,分页查询用 `XxxPageQuery`。
> 新建前先看同目录的多数派怎么写。

---

## 2. 字典回显常量

[EchoApi](src/main/java/com/mqttsnet/thinglinks/model/constant/EchoApi.java) ·
[EchoDictType](src/main/java/com/mqttsnet/thinglinks/model/constant/EchoDictType.java) ·
[EchoRef](src/main/java/com/mqttsnet/thinglinks/model/constant/EchoRef.java) 三个常量类,
配合 `@Echo` 注解把编码回显成名称。

**代码生成器会往这三个文件里追加常量**,有三个已知问题(详见
[constant/README.md](src/main/java/com/mqttsnet/thinglinks/model/constant/README.md)):

1. 重复生成同一张表时,已存在的常量会**重复生成**;
2. 批量生成多张表时,生成的常量**可能被覆盖**;
3. 生成的 `EchoApi` 常量只保证编译通过,**值需要按业务改成真实的实现类标识**。

所以生成完之后一定要人工过一遍这三个文件,别直接提交。

> 出参 VO 挂了 `@Echo` 还不够:controller 与 boot-impl **两处都要调 `echoService.action`**,
> 少一处调用方拿到的还是编码。
