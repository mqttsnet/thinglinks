# thinglinks-generator —— 代码与工程生成器

> 两件事:**从一张表生成后端 + 前端代码**,以及**从零生成一个符合平台分层约定的微服务工程**。
> 模板是 FreeMarker,全部放在 `thinglinks-generator-controller/src/main/resources/templates`。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-generator-server` |
| 端口 | `18780`（[thinglinks-generator-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-generator-server.yml)） |
| 网关前缀 | `/generator` |
| 启动入口 | [GeneratorServerApplication](thinglinks-generator-server/src/main/java/com/mqttsnet/thinglinks/GeneratorServerApplication.java) |
| 子模块 | entity / biz / controller / server(**没有 facade** —— 生成器不被其他服务调用) |

---

## 1. 代码生成(一张表 → 一套代码)

### 流程

```
导入表结构(/defGenTable/importTable)
  ▼ def_gen_table + def_gen_table_column
在页面上配字段:Java 类型、查询方式、是否必填、字典/枚举回显、前端组件
  ▼
预览 / 批量生成 / 批量下载(/defGenTable/preview · /batchGenerator · /batchDownload)
```

表结构变了用 **同步字段**(`/defGenTable/syncColumn`):只新增或删除,不改已存在字段的配置 —— 不会覆盖你调过的东西。

### 生成什么

| 分类 | 模板目录 |
|---|---|
| 后端 Java | `templates/backend/java/` —— entity / mapper / manager(+Impl)/ service(+Impl)/ controller / 四种 VO(save / update / pageQuery / result)/ enum |
| MyBatis XML | `templates/backend/xml/mapper.xml.ftl` |
| 菜单 SQL | `templates/backend/sql/menu.sql.ftl` |
| 前端 Vben | `templates/web/vben/` —— `simple`(单表)、`tree`(树)、`mainSub`(主子表)三套 |

VO 分四类是平台约定,**命名跟包走**:`vo/result` 一律 `XxxResultVO`,`vo/query` 分页用 `XxxPageQuery`。

### 类型映射与命名

| 关注点 | 类 |
|---|---|
| 数据库类型 → Java 类型 | [TypeConverts](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/converts/TypeConverts.java) + MySQL / Oracle / SqlServer 三个实现 |
| 命名策略(下划线转驼峰等) | [NamingStrategy](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/rules/NamingStrategy.java) |
| 字典 / 枚举回显 | [EchoDict](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/rules/echo/EchoDict.java) · [EnumType](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/rules/enumeration/EnumType.java) |
| 各层生成开关与包名 | `generator/config/` 下的 `EntityConfig` / `MapperConfig` / `ManagerConfig` / `ServiceConfig` / `ControllerConfig` / `WebVbenConfig` / [PackageInfoConfig](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/config/PackageInfoConfig.java) |
| 覆盖策略 | [FileOverrideStrategy](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/config/FileOverrideStrategy.java) |

> 生成的字段若挂了字典,**出参 VO 要带 `@Echo`**,并且 controller 与 boot-impl 两处都要调 `echoService.action`,
> 否则调用方只能拿到编码。

---

## 2. 工程生成(从零起一个服务)

[DefGenProjectController](thinglinks-generator-controller/src/main/java/com/mqttsnet/thinglinks/generator/controller/DefGenProjectController.java):
`/getDef` 取默认配置 → `/generator` 生成 → `/download` 打包下载。

生成的是**工程骨架 + pom**,不含业务代码:

```
templates/project/
├── xml/    root.pom · entity.pom · biz.pom · controller.pom · server.pom
│           facade.pom · api.pom · boot-impl.pom · cloud-impl.pom
├── java/   ServerApplication.java.ftl
├── yml/    application.yml · service-server.yml · gateway-server.yml
└── docker/ Dockerfile
```

支持 `CLOUD`(微服务,含 facade 三段)与 `BOOT`(单体)两种形态。

### ⭐ 组件扫描不能少这两个包

[ProjectUtils](thinglinks-generator-biz/src/main/java/com/mqttsnet/thinglinks/generator/utils/ProjectUtils.java)
给生成的启动类算 `@ComponentScan` 范围时,**除了项目自身的包,必须带上
`BizConstant.BUSINESS_PACKAGE` 与 `BizConstant.UTIL_PACKAGE`**:

- 全局异常处理与 Web 配置由 `thinglinks-common-config` 提供;
- MyBatis 与数据源配置由 `thinglinks-datasource-config` 提供;
- 两者的配置类都在这两个包下**靠组件扫描生效**。

扫不到 → 生成的服务缺数据权限拦截器、租户列拦截器和全局异常处理,而且**编译期完全看不出来**。

同理,能对上常量的包名一律生成**常量引用而不是字面量** —— 写死字符串以后常量改了,已生成的服务扫不到新包。

> 共享配置集中化之后,**不再给每个服务单独生成 Web / Exception / MyBatis 三个配置类**(会重复装配)。

---

## 3. REST 端点

| 路径 | 内容 |
|---|---|
| `/defGenTable` | 分页 / 导入检测 / 导入表结构 / 同步字段 / 预览 / 批量生成 / 批量下载 / 字段模板映射 / 覆盖默认配置 |
| `/defGenTableColumn` | 字段配置 |
| `/defGenProject` | 工程生成:默认配置 / 生成 / 下载 |
| `/defGenTestSimple` · `/defGenTestTree` | **生成器自测用**的样例表接口(单表 / 树),不是业务功能 |

---

## 4. 排查

| 现象 | 先看 |
|---|---|
| 导入表失败 | 目标库连接配置(`GenDefDatasourceConfigMapper` 读的是 `def_datasource_config`);账号要有 information_schema 读权限 |
| 生成的代码类型不对 | 对应库的 `*TypeConvert` 映射 |
| 生成的服务启动缺拦截器 / 异常处理 | `@ComponentScan` 是否含 BUSINESS_PACKAGE / UTIL_PACKAGE(第 2 节) |
| 生成的服务连不上库 / 不切租户 | 同上 —— 数据源配置也靠这两个包的组件扫描 |
| 覆盖了手改过的文件 | 生成前确认 `FileOverrideStrategy` |
