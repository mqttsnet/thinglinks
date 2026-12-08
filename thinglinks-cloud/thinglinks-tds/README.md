# thinglinks-tds —— 扩展库（时序库）适配服务

> 平台所有**设备遥测数据**的库/表 DDL 与写入、查询，统一从本服务出口。其他业务服务不直接连时序库，
> 也不感知底下装的是哪个引擎。
>
> **支持三种引擎**：TDengine（默认）、ClickHouse、Apache IoTDB（仅 2.x 表模型）。
> 切换只改 Nacos 里数据源 `"1"` 引用的那一行 anchor，业务代码零改动。
>
> **主要调用方**：`thinglinks-mqs`（物模型解码后批量写入）、`thinglinks-link`（产品版本发布建表、设备影子、
> 时序查询与统计）、`thinglinks-system`（新租户开通时建扩展库）。

| 维度 | 值 |
|---|---|
| 服务名 | `thinglinks-tds-server` |
| 端口 | `18788`（[thinglinks-tds-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-tds-server.yml)） |
| 网关前缀 | `/tds`（`spring.application.path`，须与网关路由一致） |
| 启动入口 | [TdsServerApplication](thinglinks-tds-server/src/main/java/com/mqttsnet/thinglinks/TdsServerApplication.java) |
| 内部接口 | `/inner/tds/**`，经网关命中 `/inner/**` 会被拒绝 |

---

## 1. 分层：一份业务逻辑 + 每引擎一个 SPI 实现

多引擎不是「每个引擎抄一份服务实现」。守卫、切库、库名补齐、子表寻址、出参归一**只写在 `TdsServiceImpl` 一层**，
引擎实现只负责「发对的 SQL、回原始行」。

```
Controller (/tds, /inner/tds)
   └─ TdsService  ← 唯一实现 TdsServiceImpl，引擎无关
        ├─ TdsSqlGuard        标识符/窗口/列数白名单校验
        ├─ SubTableResolver   子表名 → TableRef
        ├─ TdsRowNormalizer   出参归一
        └─ TdsEngineManager   SPI，按引擎选一个实现
             ├─ TDengineManager   → mapper_tds/TDengineMapper.xml
             ├─ ClickHouseManager → mapper_tds/ClickHouseMapper.xml
             └─ IoTDbManager      → mapper_tds/IoTDbMapper.xml
```

引擎实现方的契约写在 [TdsEngineManager](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/engine/TdsEngineManager.java) 的注释里，三条硬约束：

- 不得声明 `@DS`、不得切线程 —— 切库 key 在 ThreadLocal 栈上；
- 内部缓存必须按 `db` 分片 —— 同名超表每个租户库都有一份；
- 不做守卫 / 异常包装 / 出参归一 —— 那些是上一层的事。

新增一个引擎：写一个标 `@Component` 的 `TdsEngineManager` 实现 + 在 `TdsEngineType` 加一项，装配类不用改。

### 1.1 子模块分工

| 子模块 | 职责 | 关键类 |
|---|---|---|
| [thinglinks-tds-entity](thinglinks-tds-entity/) | 跨模块共用的 VO / 枚举 | [SuperTableDescribeVO](thinglinks-tds-entity/src/main/java/com/mqttsnet/thinglinks/tds/vo/result/SuperTableDescribeVO.java) 表结构描述<br>[TimeseriesQueryParamVO](thinglinks-tds-entity/src/main/java/com/mqttsnet/thinglinks/tds/vo/param/TimeseriesQueryParamVO.java) / [TimeseriesStatsParamVO](thinglinks-tds-entity/src/main/java/com/mqttsnet/thinglinks/tds/vo/param/TimeseriesStatsParamVO.java) 查询与统计入参<br>[OperationEnum](thinglinks-tds-entity/src/main/java/com/mqttsnet/thinglinks/tds/enumeration/OperationEnum.java) 物模型属性变更类型 |
| [thinglinks-tds-facade](thinglinks-tds-facade/) | 跨服务契约 + 两种调用实现 | [TdsFacade](thinglinks-tds-facade/thinglinks-tds-api/src/main/java/com/mqttsnet/thinglinks/tds/facade/TdsFacade.java) 接口<br>[boot-impl](thinglinks-tds-facade/thinglinks-tds-boot-impl/src/main/java/com/mqttsnet/thinglinks/tds/facade/impl/TdsFacadeImpl.java) 进程内直调<br>[cloud-impl](thinglinks-tds-facade/thinglinks-tds-cloud-impl/src/main/java/com/mqttsnet/thinglinks/tds/facade/impl/TdsFacadeImpl.java) 走 HTTP |
| [thinglinks-tds-biz](thinglinks-tds-biz/) | 业务实现、引擎 SPI、SQL | [TdsServiceImpl](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/service/impl/TdsServiceImpl.java)、[TdsEngineConfiguration](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/config/TdsEngineConfiguration.java)、`engine/impl/*Manager`、`mapper/*Mapper` |
| [thinglinks-tds-controller](thinglinks-tds-controller/) | REST 端点 | [TDengineController](thinglinks-tds-controller/src/main/java/com/mqttsnet/thinglinks/tds/controller/TDengineController.java) `/tds/**` 鉴权接口<br>[TdsInnerController](thinglinks-tds-controller/src/main/java/com/mqttsnet/thinglinks/inner/controller/TdsInnerController.java) `/inner/tds/**` 服务间接口 |
| [thinglinks-tds-server](thinglinks-tds-server/) | 启动入口 + Nacos 配置 | [TdsServerApplication](thinglinks-tds-server/src/main/java/com/mqttsnet/thinglinks/TdsServerApplication.java) |

依赖关系：`server → controller → biz → entity`；`facade-api ← entity`；`boot-impl → biz`；`cloud-impl → 仅依赖 facade-api`。

### 1.2 Facade 双实现

调用方只看到 `TdsFacade` 接口，装哪个实现决定走进程内还是走 HTTP：

```
调用方 pom.xml ──┬── thinglinks-tds-api            契约，必装
                └── thinglinks-tds-cloud-impl      分布式部署（走 HTTP）
                    或 thinglinks-tds-boot-impl    同进程部署（本地直调）

代码：  @Autowired private TdsFacade tdsApi;
```

**cloud-impl 已从 OpenFeign 迁到 Spring HTTP Interface**（本仓已无 `@FeignClient`）：

- [TdsApi](thinglinks-tds-facade/thinglinks-tds-cloud-impl/src/main/java/com/mqttsnet/thinglinks/tds/api/TdsApi.java) 标 `@HttpExchange("/inner/tds")`，方法用 `@PostExchange` / `@GetExchange`；
  Spring MVC 的 `@GetMapping` 家族在 HTTP Interface 上**完全无效**，加方法别抄错注解。
- [TdsServerHttpServiceConfiguration](thinglinks-tds-facade/thinglinks-tds-cloud-impl/src/main/java/com/mqttsnet/thinglinks/http/TdsServerHttpServiceConfiguration.java)
  用 `@ImportHttpServices(group = "thinglinks-tds-server")` 注册客户端，`@HttpServiceFallback` 挂
  [TdsApiFallback](thinglinks-tds-facade/thinglinks-tds-cloud-impl/src/main/java/com/mqttsnet/thinglinks/tds/api/fallback/TdsApiFallback.java)（全部返回 `R.timeout()`）。
- fallback 类走反射实例化，**不是 Spring bean**，里面不能注入东西。

---

## 2. 引擎选型与判定

### 2.1 判定发生在哪

[TdsEngineConfiguration](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/config/TdsEngineConfiguration.java) 是**全进程唯一的引擎判定点**：

1. 先看显式配置 `thinglinks.database.extend.engine`（留给将来的非 JDBC 引擎）；
2. 没配就按扩展库数据源 `spring.datasource.dynamic.datasource.1.url` 的前缀识别（`jdbc:p6spy:` 包装会先剥掉）；
3. 都拿不到回落 TDengine。

判定可以是全局单点，因为所有租户扩展池都克隆自 `"1"`，不会出现租户间引擎不一致。启动日志里有一行
`[tds-engine] 扩展库引擎 = XXX（来源：...）, 实现 = XXXManager`，环境不对先看它。

### 2.2 三个引擎的差异

| | TDengine | ClickHouse | IoTDB |
|---|---|---|---|
| URL 前缀 | `jdbc:taos-rs:` / `jdbc:taos-ws:` / `jdbc:taos:` | `jdbc:clickhouse:` / `jdbc:ch:` | `jdbc:iotdb:`（`sql_dialect=table`） |
| 超级表 | 原生 STable | MergeTree 宽表 | 表模型的表 |
| 子表 | **物理对象**，子表名可直接寻址 | 逻辑概念：`device_identification` 取值 + 排序键聚簇 | 同 CH，逻辑概念 |
| 建库选项 | `tdengineCreateDatabaseOptions` | `clickhouseCreateDatabaseOptions`（单机留空） | `iotdbCreateDatabaseOptions`（留空） |
| 时间精度 | 建库时 `precision 'ns'` | 列类型决定 | **server 级配置**，部署前必须设成 `ns`，初始化后不可改 |
| 备注 | 默认引擎 | UInt64 计数需归一成 long | 不兼容 p6spy，池级必须 `p6spy: false`；探活语句要换成 `SHOW VERSION` |

`describe()` 的返回**一律回填 TDengine 类型名**。link 的 `TdSchemaInspector` 按 TD 类型名查字节数算 rowBytes，
给引擎原生类型名会全部查不到 —— 类型映射器（`ChTypeMapper` / `IoTDbTypeMapper`）为此必须可逆。

### 2.3 子表寻址

子表名是 `超表名 + "_" + 设备标识` 拼出来的，设备标识本身可能含下划线，**反向拆分不可靠**。
逻辑子表引擎因此需要 [SubTableResolver](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/support/SubTableResolver.java) 三级寻址：

```
L1 进程内缓存（key = 库名 + '\0' + 子表名，必须带库名，否则串租户且不报错）
 └─ L2 引擎侧索引（写入路径登记；IoTDB 不建索引表）
      └─ L3 元数据最长前缀匹配兜底（listSuperTables）
```

TDengine 是物理子表引擎，`resolve` 直接返回子表名本身，不查缓存也不查索引。

---

## 3. 数据模型对照

| 概念 | 平台映射 | 命名（由公共包 `basic.tds.utils.TdsUtils` 生成） |
|---|---|---|
| Database | 每租户一个独立扩展库 | `thinglinks_extend_{tenantCode}` |
| SuperTable | 一个产品的一个 service | `super_{productType}_{productIdentification}_{serviceCode}` |
| SubTable | 一台设备的一个 service | `{超表名}_{deviceIdentification}`（超长时哈希） |
| Tag | 设备维度，默认必带 `device_identification` | — |
| Field | 时序数值列，首列固定 `ts` | — |

---

## 4. Facade API 速查

方法定义见 [TdsFacade](thinglinks-tds-facade/thinglinks-tds-api/src/main/java/com/mqttsnet/thinglinks/tds/facade/TdsFacade.java)，返回统一为 `R` / `R<T>`。

### 4.1 DDL

| 方法 | 用途 |
|---|---|
| `createDatabase(dataBaseName)` | 新租户开通时建扩展库；建库选项按引擎从 `extendSqlParameters` 取 |
| `createSuperTable(superTableName)` | 只建空骨架，少用 |
| `createSuperTableAndColumn(SuperTableDTO)` | **主用** —— 产品版本发布时由 link 调用，需 `IF NOT EXISTS` 幂等（发布 Job 会重跑） |
| `batchCreateSuperTable(Map)` | 一次请求建多张超表 |
| `createSubTable(TableDTO)` | 建子表；逻辑子表引擎在此只登记寻址关系，不建物理对象 |
| `batchCreateSubTable(Map)` | 一次请求建多张子表 |
| `dropSuperTable(superTableName)` | 产品删除时调用 |
| `alterSuperTableColumn` / `dropSuperTableColumn` | 物模型属性增删 |
| `alterSuperTableTag` / `dropSuperTableTag` / `alterSuperTableTagRename` | 设备维度增删改名；充当设备标识的那一列不允许删 |

### 4.2 元数据

| 方法 | 返回 |
|---|---|
| `describeSuperOrSubTable(tableName)` | `R<List<SuperTableDescribeVO>>` —— 字段名 / TD 类型名 / 长度 / note（`TAG` 标识设备标识列）；表不存在返回空列表 |

用于版本发布、结构校验与运维查询。遥测主写路径**不预查子表结构**。

### 4.3 写入

| 方法 | 说明 |
|---|---|
| `insertTableData(TableDTO)` | 单条写入；带 `tagsFieldValues` 时用 `USING/TAGS` 自动补建缺失子表 |
| `batchInsertTableData(List<TableDTO>)` | **设备遥测主写入路径** —— 一次上报的多张子表合成一次调用；写失败不整批重试（跨节点批量写可能部分成功，重投会重复） |

### 4.4 查询

| 方法 | 何时用 |
|---|---|
| `getDataInRangeOrLastRecord(tableName, startTime, endTime)` | 区间内**全部原始行**；两个时间都为空时退化成「查最后一条」—— 设备影子取最新值走这条。注意它是 `select *` 且**没有 LIMIT**，区间一大会把整段拉回来 |
| `queryRawRange(TimeseriesQueryParamVO)` | 原始点，但**强制裁列 + 条数上限**；截断时丢的是区间前段，返回 ts 升序 |
| `queryDownsampledRange(TimeseriesQueryParamVO)` | 按 `INTERVAL` 分窗聚合，一窗一行；秒级上报设备的一天是 86400 行，几小时以上的区间用这条。无数据的窗口不出现在结果里 |
| `queryTimeseriesStats(TimeseriesStatsParamVO)` | 区间统计。**带 `compareTableNames` 时**按 `tbname` 分组做跨设备统计（`queryStatsGroupedByTable`），否则单表区间统计（`queryRangeStats`） |

两条不能省的约束：

- **区间均值不能从降采样序列反推** —— 各窗口点数不等，avg 的 avg 是错的，所以区间统计单独一条 SQL；
- **跨子表统计按 `tbname` 分组**，不按 tag（建表时 tag 名拼错了，且 `tbname` 不能加别名）；
  `tbname` 取值是 `byte[]`，必须 UTF-8 解码 —— 不解就会跨 HTTP 变成 Base64，看起来像「全是 null 的没数据」。

---

## 5. 出参与报错

[TdsRowNormalizer](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/support/TdsRowNormalizer.java) 只处理两类「不处理一定是错的」值：

- `byte[]`（TD 的 BINARY 列）→ UTF-8 字符串；
- `BigInteger`（CH 的 UInt64 计数）→ long。

刻意**不改列名大小写**（影子按 propertyCode 原名取值），也**不改时间列的 Java 类型**（会变动线上出参格式）。

[TdsErrors](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/support/TdsErrors.java) 把异常收敛成一句话再回给调用方：
单行、不含 SQL、保留引擎错误码，完整堆栈仍在日志里。它**不维护「错误码 → 含义」对照表** —— 驱动版本一变就漂，
猜错含义比不猜更糟。需要给出「表不存在」这类明确结论时，直接再 describe 一次那张表，不从错误码反推。

[TdsSqlGuard](thinglinks-tds-biz/src/main/java/com/mqttsnet/thinglinks/tds/service/impl/TdsSqlGuard.java) 挡的是**标识符**
（库名 / 表名 / 列名 / 标签名）—— 它们在 SQL 里不能用占位符绑定，只能拼接；值类字段由 mapper 的 `#{}` 负责。
另外还卡两件事：降采样窗口字面量只放行 `s/m/h/d/w`（`b/u/a` 没有降采样意义，`n/y` 窗口长度不固定会算错跨度）、
单次降采样查询的列数上限。

---

## 6. 跨服务联动

### 6.1 mqs —— 设备遥测写入（主流量）

协议总线解出物模型结果后，[DeviceDataProcessingServiceImpl](../thinglinks-mqs/thinglinks-mqs-biz/src/main/java/com/mqttsnet/thinglinks/mqs/service/impl/DeviceDataProcessingServiceImpl.java)
按设备绑定版本解析物模型，攒出一批带 `USING/TAGS` 的写入计划，一次 `batchInsertTableData` 落库。

写失败**必须上抛**：静默 return 会让这条 record 被判成功并 ACK，设备数据无声无息丢掉；抛出后由上游 consumer 隔离进 DLT，可查可重投。
后置处理器（桥接等）只消费已成功落库的数据，避免下游收到「幽灵事件」。

### 6.2 link —— 建表、影子与时序查询

| 场景 | 调用 | 入口 |
|---|---|---|
| 产品版本发布 / 回滚，建改删超表 | `createSuperTableAndColumn` / `describeSuperOrSubTable` / `dropSuperTable` | [ProductVersionPublishOrchestrator](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/productversion/publish/orchestrator/ProductVersionPublishOrchestrator.java) |
| 设备影子（最新值 / 时间范围） | `getDataInRangeOrLastRecord` | [DeviceShadowServiceImpl](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/device/service/impl/DeviceShadowServiceImpl.java) |
| 设备时序曲线与统计 | `queryRawRange` / `queryDownsampledRange` / `queryTimeseriesStats` | [DeviceTimeseriesServiceImpl](../thinglinks-link/thinglinks-link-biz/src/main/java/com/mqttsnet/thinglinks/device/service/impl/DeviceTimeseriesServiceImpl.java) |

### 6.3 system —— 租户开通

新租户初始化时建扩展库。注意：本服务的 Nacos 配置把 `thinglinks_extend` 加回了
`thinglinks.database.initDatabasePrefix` —— 全局 [database.yml](../docs/config/nacos/DEFAULT_GROUP/database.yml) 里只有基础库，
只有真正要连扩展库的服务（tds 查询、system 建库）才追加，其余服务不必为每个租户建这些连接池。

---

## 7. 配置

| 配置项 | 位置 | 说明 |
|---|---|---|
| `spring.datasource.dynamic.datasource."1"` | [database.yml](../docs/config/nacos/DEFAULT_GROUP/database.yml) | 扩展库连接。三个 anchor（`db-taosdata` / `db-clickhouse` / `db-iotdb`）三选一，**切引擎只改这一行** |
| `thinglinks.database.extend.engine` | 同上（可选） | 显式指定引擎，留空按 URL 识别 |
| `thinglinks.database.extendSqlParameters.*CreateDatabaseOptions` | 同上 | 三个引擎的建库子句互不兼容，各配各的 |
| `thinglinks.database.initDatabasePrefix` | [thinglinks-tds-server.yml](../docs/config/nacos/DEFAULT_GROUP/thinglinks-tds-server.yml) | 本服务追加 `thinglinks_extend` |
| `server.port` | 同上 | `18788` |

数据源 key 常量见 [DsConstant](../thinglinks-public/thinglinks-common/src/main/java/com/mqttsnet/thinglinks/common/constant/DsConstant.java)：
`TDS_DEFAULTS = "1"` 是类级 `@DS`，`EXTEND_TENANT = "#thread.xxx"` 是方法级动态切换。

> `@DS` 选的是**连接池**，SQL 里的 `库.表` 用的是 `ContextUtil.getDataBase()` 的**库名**，两者都对才落对库。

---

## 8. 常见排查

| 现象 | 排查点 |
|---|---|
| 启动报 `No DataSource registered for "1"` | database.yml 里 `datasource."1"` 是否完整；对应引擎的驱动 jar 在不在 classpath |
| 启动日志里引擎不是预期的那个 | 看 `[tds-engine]` 那行的「来源」：显式配置了 `thinglinks.database.extend.engine` 会盖过 URL 识别 |
| 连接失败 | TD：`curl http://{host}:6041/rest/sql -u... -d "show databases"`；CH：8123 端口；IoTDB：6667 + `sql_dialect=table` |
| IoTDB 池拿不出连接 | 全局探活语句 `SELECT 1` 在表模型下报「From clause must not be empty」，该池必须配 `validation-query: SHOW VERSION` |
| IoTDB 写入报 701 | server 端 `timestamp_precision` 不是 `ns`。平台写的是纳秒时间戳，这项初始化后改不了，只能重建实例 |
| `Table does not exist` | 1) 产品版本是否已发布（超表是发布时建的）2) 批量 SQL 是否带对 `USING/TAGS` 3) 租户切库是否正确 |
| 查询返回一堆 Base64 / 看起来「没数据」 | `tbname` 之类的 `byte[]` 列没解码。归一在 `TdsRowNormalizer`，绕过它自己拼返回值就会踩 |
| 跨设备统计结果全空 | 分组键写成了 tag 名；必须按 `tbname` 分组，且 `tbname` 不能加别名 |
| 多租户写错库 | 1) 上游调用有没有带租户 header 2) `ContextUtil.getDataBase()` 的值 3) `@DS(EXTEND_TENANT)` 有没有被覆盖 |
| 写入慢 / 批量超时 | 单批表数、SQL 长度、连接池与引擎侧负载；引擎对单条 SQL 长度也有上限 |

---

## 9. 测试

| 测试 | 守什么 |
|---|---|
| `AbstractEngineSqlContractTest` + 三个引擎的 `*MapperSqlTest` | 同一份契约跑三遍，保证三个引擎的 SQL 行为一致 |
| `RenderedSqlDumpTest` | 渲染后的 SQL 快照 |
| `TypeMapperRoundTripTest` | 类型映射必须可逆（`describe` 要回 TD 类型名） |
| `SubTableResolverTest` / `TdsUtilsSubTableTest` | 子表寻址与命名 |
| `TdsSqlGuardTest` / `TdsErrorsTest` | 注入防护与报错收敛 |
| `ClickHouseManagerIT` | 连真实 ClickHouse 的集成测试 |

构建默认执行单元测试（全局 `skipTests` 已删）。连真实中间件的手工用例走 surefire `excludes` 排除，
**不要**整模块 `skipTests=true`。

---

## 10. 改动时要同步什么

| 改了什么 | 必须同步 |
|---|---|
| 新增 / 修改 `TdsFacade` 方法 | ① 本文第 4 节 ② `TdsApi` 加 `@PostExchange`/`@GetExchange` ③ `TdsApiFallback` 加兜底 ④ boot-impl 与 cloud-impl 两个 `TdsFacadeImpl` ⑤ `TDengineController` + `TdsInnerController` |
| 新增 / 修改 `TdsService` 方法 | `TdsServiceImpl` 实现 + `TdsEngineManager` SPI（如需）+ 三个引擎实现与 mapper XML |
| 新增引擎 | `TdsEngineType` 加一项 + 一个 `@Component` 的 manager + 一个 mapper XML + 类型映射器 + 引擎契约测试；`database.yml` 加 anchor 与建库选项 |
| 改命名规则（库 / 超表 / 子表） | 本文第 3 节 + 公共包 `TdsUtils` + mqs / link 调用方 |
| 改 TDengine / CH / IoTDB 连接 | 本文第 7 节 + `database.yml` |

### 相关 README

- [thinglinks-mqs](../thinglinks-mqs/README.md) —— 主写入方
- [thinglinks-link](../thinglinks-link/README.md) —— 建表、影子、时序查询调用方
- [thinglinks-system](../thinglinks-system/README.md) —— 租户开通时建扩展库
