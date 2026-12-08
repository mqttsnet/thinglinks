# thinglinks-dependencies-parent —— 业务父 POM

> 本仓所有模块的父 POM:统一版本号、依赖版本管理、编译与打包插件。
> 只有 `pom.xml`,没有代码。

| 项 | 值 |
|---|---|
| 坐标 | `com.mqttsnet.thinglinks:thinglinks-dependencies-parent` |
| 父 POM | `com.mqttsnet.basic:thinglinks-parent`(来自同仓的 [thinglinks-util](../../thinglinks-util)) |
| 本仓版本 | `${revision}` |
| util 基础库版本 | `${thinglinks-util.version}` |

---

## 1. 两层父 POM

```
com.mqttsnet.basic:thinglinks-parent          ← thinglinks-util 目录,框架层
        ▲ 管 Spring Boot / Cloud / JDK / 编译器 / 通用三方库版本
        │
com.mqttsnet.thinglinks:thinglinks-dependencies-parent  ← 本文件,业务层
        ▲ 管 com.mqttsnet.basic:* 各 starter 的版本 + 本仓特有依赖
        │
     各业务模块
```

**新环境第一次构建必须先装 `thinglinks-util`** —— `com.mqttsnet.basic:*` 不在任何公开仓,
拿不到父 POM 连解析都过不了。

---

## 2. 这里管什么版本

| 类别 | 说明 |
|---|---|
| `com.mqttsnet.basic:*` starter | 全部用 `${thinglinks-util.version}` 统一:core / boot / cloud-starter / cache / databases / kafka / rabbitmq / rocketmq / databridge / groovy-engine / tds / protocol / echo / easyexcel / scan / swagger2 / uid / validator / xss / dinger / condition / statemachine / dynamic-tp / chatgpt 等 |
| `fastjson2` | **刻意覆盖**已发布 util 父 POM 里的旧版本,保证 Cloud 独立构建也用到安全修复版 |
| `mcp-bom` | MCP Java SDK,只有 ai 服务的 mcp 模块用 |
| 直接依赖 | Lombok / slf4j-api / hutool / guava / mockito 等全模块共用的 |

> **属性覆盖只对「继承」有效,对 `import` 进来的 BOM 无效。** 想改一个 import BOM 里的版本,
> 必须在 `dependencyManagement` 里显式声明该坐标;只改 `<properties>` 是死配置。
> `import` 的解析规则是**先声明者胜**,顺序本身可以当排序守卫用。

---

## 3. 编译与构建约定

| 配置 | 为什么 |
|---|---|
| `<release>${maven.compiler.release}</release>` | **统一用 `release`,不用 `source`/`target`** |
| `<proc>full</proc>` | JDK 23+ 不再自动发现 classpath 上的注解处理器,**缺这项 Lombok 会静默失效** —— 表现是一大批「找不到符号」,看着像代码写错了 |
| `-parameters` | Spring 的构造器参数名绑定依赖它,不能去掉 |
| `spring-boot-maven-plugin` `repackage` | 各 server 模块打可执行 jar |
| `versions-maven-plugin` | 一键改子模块版本号(`generateBackupPoms=false`) |

**构建默认执行单元测试**,全局 `skipTests` 已删。连真实中间件的手工用例请在 surefire 的 `excludes` 里逐个排,
**禁止整模块 `skipTests=true`**。

> 编译基线改动会外溢到其他仓库:`thinglinks-parent` 改 `release` 会影响 cloud 与 job-pro。
> core + annotation(BifroMQ 宿主)、sdk(客户端)、job-pro 必须钉住低版本。

---

## 4. 改版本号

不要手工逐个 pom 改:

```bash
./scripts/bump-version.sh <新版本>
```

它转调 `scripts/product-config.sh set-component-version`,同时维护产品清单。
根 POM 在 `validate` 阶段会跑 `product-config.sh check` 校验清单一致性 —— 版本对不上时构建直接失败。

---

## 5. 常见构建问题

| 现象 | 原因 |
|---|---|
| 解析父 POM 失败 | 没先 install `thinglinks-util`(第 1 节) |
| 大批「找不到符号」,全是 Lombok 生成的方法 | `proc:full` 没生效,或 Lombok 版本与当前 JDK 不匹配 |
| 同样的报错但只在单模块构建时出现 | `mvn -pl <模块>` 漏了 `-am` |
| 改了属性但依赖版本没变 | 那个坐标是从 import BOM 来的,属性覆盖无效(第 2 节) |
| 产品清单校验失败 | 用 `scripts/bump-version.sh` 改版本,别手工改 pom |
