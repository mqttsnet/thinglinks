# thinglinks-view —— 可视化大屏

> 存大屏**项目**与**模板**的元数据(名称、标识、状态、画布配置 JSON)。
> 渲染在前端可视化工程,本服务只管数据。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-view-server` |
| 端口 | `18792`（[thinglinks-view-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-view-server.yml)） |
| 网关前缀 | `/view` |
| 启动入口 | [ViewServerApplication](thinglinks-view-server/src/main/java/com/mqttsnet/thinglinks/ViewServerApplication.java) |

---

## 1. 两个域

| 域 | 服务 | 状态枚举 |
|---|---|---|
| 项目 | [ProjectService](thinglinks-view-biz/src/main/java/com/mqttsnet/thinglinks/project/service/ProjectService.java) | [ProjectStatusEnum](thinglinks-view-entity/src/main/java/com/mqttsnet/thinglinks/project/enumeration/ProjectStatusEnum.java) |
| 模板 | [ProjectTemplateService](thinglinks-view-biz/src/main/java/com/mqttsnet/thinglinks/template/service/ProjectTemplateService.java) | [TemplateStatusEnum](thinglinks-view-entity/src/main/java/com/mqttsnet/thinglinks/template/enumeration/TemplateStatusEnum.java) |

分层是标准的 `service` → `manager` → `mapper`。

---

## 2. REST 端点

| 路径 | 内容 |
|---|---|
| `/project` | 项目 CRUD(控制台) |
| `/projectTemplate` | 模板 CRUD |
| `/anyUser/project` | 需要登录但不校验 URI 权限 —— 给大屏预览页拉项目清单用 |
| `/inner/mcp/view` | MCP 只读接口,经网关会被拒绝 |

---

## 3. MCP 只读接口

给 [thinglinks-ai](../thinglinks-ai/README.md) 用,只有两个方法
([ViewProjectMcpFacade](thinglinks-view-facade/thinglinks-view-api/src/main/java/com/mqttsnet/thinglinks/view/facade/ViewProjectMcpFacade.java)):

| 方法 | 回什么 |
|---|---|
| `listProjects(projectName, status, limit)` | 大屏项目清单 |
| `getProjectDetail(projectIdentification)` | 项目详情与结构摘要;不存在时 `data` 为 null |

出参由 [ViewProjectMcpConverter](thinglinks-view-entity/src/main/java/com/mqttsnet/thinglinks/converter/ViewProjectMcpConverter.java) 就地组装,
**刻意不复用控制台的 VO** —— 控制台 VO 会带上不该出网的字段。改这里请一并看
[ViewProjectMcpConverterTest](thinglinks-view-entity/src/test/java/com/mqttsnet/thinglinks/converter/ViewProjectMcpConverterTest.java)。

> 大屏里「哪个组件在看哪台设备」这类问题,本服务的数据**答不了** —— 画布配置是前端结构,
> 没有做设备维度的反向索引。

cloud-impl 走 Spring HTTP Interface,客户端与降级在
[ViewServerHttpServiceConfiguration](thinglinks-view-facade/thinglinks-view-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/ViewServerHttpServiceConfiguration.java) 注册。

---

## 4. 相关 README

- [thinglinks-ai](../thinglinks-ai/README.md) —— MCP 只读接口的调用方
