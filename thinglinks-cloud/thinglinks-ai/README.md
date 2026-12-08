# thinglinks-ai —— MCP Server

把 ThingLinks 的平台与物联网数据，以 [Model Context Protocol](https://modelcontextprotocol.io) 工具的形式
开放给 AI 客户端（Claude Desktop、Codex、Cursor、DeepSeek Harness 等）。

配好一个凭证和一行地址，就可以直接问「我能不能删除产品」「这台设备现在什么状态」，
由客户端的模型自行选择并调用工具。

> **本服务只读。** 不修改任何数据、不向设备下发命令、不执行脚本。

服务标识 `thinglinks-ai-server`，端口 `18800`，网关路由 `/ai/**`。

---

## 一、接入

### 1. 生成凭证

控制台 → **个人中心 → MCP 凭证** → 新建，得到形如 `tl_mcp_xxxxxxxx` 的字符串。

凭证与**你本人 + 当前企业**绑定：调用者身份、租户、数据范围都由服务端按凭证还原，
客户端无法指定查谁。凭证只在创建时可见一次，请妥善保存；泄露后到同一页面吊销。

### 2. 配置客户端

```json
{
  "mcpServers": {
    "thinglinks": {
      "url": "https://<你的域名>/api/ai/mcp",
      "headers": {
        "Authorization": "Bearer tl_mcp_xxxxxxxx"
      }
    }
  }
}
```

传输协议选 **Streamable HTTP**（不是 SSE）。本服务是无状态的，不需要会话保持。

本地开发时 URL 为 `http://127.0.0.1:18760/ai/mcp`（网关端口）。

### 3. 验证

```bash
curl -s -X POST https://<你的域名>/api/ai/mcp \
  -H "Authorization: Bearer tl_mcp_xxxxxxxx" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

能列出工具即接入成功。也可以在客户端里直接问一句「你能帮我查 ThingLinks 的什么」。

连不上时按这个顺序看：路径不对（服务端日志会是干净的）→ 凭证问题（401，带 `WWW-Authenticate`）
→ 校验链路暂时不可用（503，带 `Retry-After`，**不要去重置一把有效的凭证**）
→ 客户端缓存了旧的工具清单（重连或重启客户端）。

---

## 二、能力范围

工具清单以运行中的 `tools/list` 为准，当前 36 个，分布在这些域：

| 域 | 管什么 |
| --- | --- |
| 身份与权限 | 我是谁、我能不能做某事、谁能做某事、企业与应用到期 |
| 组织与成员 | 组织架构、成员在职状态、按组织找人 |
| 审计与消息 | 谁改的、我改过什么、登录记录、站内信 |
| 设备与物模型 | 设备详情与清单、分组、物模型、设备影子、命令历史、命令参数定义、地理位置 |
| 时序与统计 | 变化过程、区间统计、多设备横向对比 |
| 规则与告警 | 规则清单与启停状态、条件与阈值、告警记录、执行统计、数据桥接 |
| OTA 与版本 | 升级任务与逐设备结果、升级包、设备版本分布 |
| 可视化 | 大屏项目清单与结构摘要 |

**范围是本企业。** 租户隔离由数据源切换保证；平台按组织的数据权限依赖前端页面路径判定，
在 MCP 这条链路上不生效，所以看到的是本企业全部数据 —— 回答里不要出现「已按你的数据范围过滤」。

有几类问题**平台数据接不上，答不了**：某条告警的通知发没发、某次修改改成了什么值、
哪个大屏在看某台设备、规则失败了多少次、成员联系方式、设备接入凭据。
完整清单与标准回应见下面的 skill。

---

## 三、怎么让模型用好这套工具

工具本身不决定回答质量。**什么问题选哪个工具、怎么串、返回字段到底什么意思、什么绝对不能说**，
写在 [`thinglinks-ai` skill](https://github.com/mqttsnet/thinglinks-skills/tree/main/skills/thinglinks-ai)：

```bash
npx skills add mqttsnet/thinglinks-skills@thinglinks-ai -g
```

- `orchestration/` —— 问题归域、跨工具串联、每个能力域选哪个工具
- `boundaries/` —— 只读、身份注入、可见范围、答不了什么
- `workflows/` —— 设备离线、数据不更新、阈值复核、异常交叉验证、故障分诊等场景流程
- `server/` —— **要改这个服务的人看这里**：分层、协议契约、加工具的硬规则、下游 `/inner/mcp` 约定、构建与测试

服务端的 `SERVER_INSTRUCTIONS` 只保留身份声明与能力索引（随代码走）；
排查顺序与判据在 skill 里，按场景取 —— 全量塞进系统提示会挤占每一轮对话的上下文。

---

## 四、要改这个服务

先读 skill 的 `server/` 那一组，尤其 `development/hard-rules.md` —— 那八条违反了都是**静默错误**：
编译通过、运行不报错、行为是错的。

### 模块与边界

| 模块 | 装什么 | 看得见 MCP SDK |
| --- | --- | --- |
| `thinglinks-ai-biz` | 工具的全部实现：能力域、取数、异常分流、度量、工具目录 | **否** |
| `thinglinks-ai-biz-mcp` | 协议适配：Server 装配、传输、工具规格转换、Origin 校验 | 是 |
| `thinglinks-ai-entity` | 工具出参 VO（`vo/result/*ResultVO`） | 否 |
| `thinglinks-ai-controller` | 接入链路自检接口 | 否 |
| `thinglinks-ai-server` | 启动类、`application.yml`、下游 Facade 装配 | —— |
| `thinglinks-ai-facade` | 空壳占位：本服务不对外暴露 Facade | —— |

「能力层看不见协议」这条边界由 Maven 依赖方向在编译期强制，不靠注释和自觉：
`ai-biz` 的 pom 里没有 MCP SDK，在能力层写一句 `McpSchema.` 就编不过。
这样做是为了第二个出口（控制台聊天台）不必跟着依赖 MCP SDK，也不必自己抄一份工具清单。

- **`ToolCatalog` 是唯一的工具目录。** 名字、描述、入参 schema 只有这一份，
  每个出口都从它取清单，不允许各自维护。工具名重复会在启动期抛异常 —— 放过去的话两组各注册一次，
  编译与启动都不报错，客户端只看到一份，另一份静默失效，而没人会去工具清单里逐个数。
- **`McpToolAdapter` 是全服务唯一一处工具与协议接触的地方。** 中立的 `ToolDefinition`
  在这里转成 `McpSchema.Tool`，协议升级要改的只有这一个类。两个坑：没声明 `outputSchema`
  的工具不能传 null 进去（一旦声明，SDK 会强制校验 `structuredContent`）；
  作用域从请求头直读而不走 ThreadLocal，前提是工具回调跑在 servlet 线程上
  （装配时 `immediateExecution(true)`），改成异步执行的症状是「所有凭证都当成全开」，
  不报错也查不出来。
- **`McpScopedTransport` 按凭证作用域裁 `tools/list`。** 调用侧的拦截在 `ToolCatalog#invoke`，
  那才是安全边界；这一层管的是别把用不上的工具列给模型 —— 只拦调用不裁清单，
  模型会照着清单去调，每次拿回一句拒绝。它包的是 JSON-RPC 层的类型化结果，不解析响应体；
  不要这个功能时整个类删掉，SDK 行为原样回来。
- **`ToolInvoker` 按异常类型分流，并逐次留痕。** 五类结局 `ok` / `bad_argument` /
  `business` / `unavailable` / `failure`，要传达给模型的下一步彼此相反：下游超时只能稍后重试，
  业务原因换个问法还有希望，非预期异常重试同样的入参没有意义。
  因此下游超时或熔断一律用 `ToolErrors.downstreamUnavailable(...)` 抛 ——
  直接 `BizException.wrap("规则服务暂时不可用")` 会掉进 `business` 那一档，
  真机上出过一次 rule 卡死 30 秒被记成业务原因，故障就被藏起来了。
  每条 `done` 日志带 `elapsed` 与 `chars`，后者是模型实际读进上下文的量 ——
  物模型、设备影子这类工具单次上千 token，没有度量就不知道该裁哪个字段。

### 接入链路自检

`GET /ai/mcp/whoami` 把凭证还原出的身份、租户、数据源原样回显。
这条链路（网关 `McpCredentialFilter` → `TokenContextFilter` → `HeaderThreadLocalInterceptor`
→ `ContextUtil`）任一环出问题的表现都是「查出来的数据不对」而不是报错，
接真实 MCP 客户端之前先拿它确认一遍。`dataBase` 为空说明没切到租户库，后续任何查询都打在默认库上；
`clientId` 用于确认这次请求确实走了 MCP 凭证而不是普通登录态。

路径挂在 `/mcp` 下是必要的而非随意：网关过滤器只拦 `/ai/mcp` 前缀，放在别处既不触发凭证校验，
也不在 `common.yml` 的 anyUser 清单里。

### 构建

新环境必须先构建安装 `thinglinks-util`，`com.mqttsnet.basic:*` 不在任何公开仓。
`mvn -pl <模块> test` 一定要带 `-am`，漏了的报错与 Lombok 注解处理失效一模一样。
