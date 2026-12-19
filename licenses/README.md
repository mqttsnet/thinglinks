# Component licenses

The root [Apache License 2.0](../LICENSE) covers project-owned code offered under it. Copyright remains with MqttsNet and the respective contributors and upstream rights holders. Preserve relevant file headers, mark changed files and include applicable license texts and notices when distributing.

自有代码中采用 Apache License 2.0 的部分可以商用、白标和提供收费服务。Job 和 Util 内的 XXL-JOB 核心采用 GPLv3。Web 随附的播放器、编辑器和大屏素材依各自声明分发。交付时按实际包含的组件核对下表。品牌与归属示例见[品牌使用](../TRADEMARKS.md)。

| Component | License and redistribution information |
| --- | --- |
| [Cloud](../thinglinks-cloud), [Web](../thinglinks-web), [visualization](../thinglinks-web-visualize), [BifroMQ plugins](../bifromq-plugin) | Apache-2.0 for project-owned code. Bundled libraries, frontend assets, drivers, upstream files and service terms apply separately. |
| [Web assets](../thinglinks-web/public/licenses/NOTICE.txt) and [visualization assets](../thinglinks-web-visualize/public/licenses/NOTICE.txt) | The bundled Jessibuca player is GPLv3 and TinyMCE 5.10.9 is LGPL 2.1. Vben and GoView retain their MIT notices. Production builds include a list of bundled packages and their notices. Keep provider attribution on maps. |
| [Util](../thinglinks-util) | Apache-2.0 for project-owned modules. See [Util NOTICE](../thinglinks-util/NOTICE) and individual file headers. |
| [Job](../thinglinks-job/LICENSE), [XXL-JOB core in Util](../thinglinks-util/thinglinks-xxl-job-core/LICENSE) | GPLv3, derived from XXL-JOB. Retain the original notices. Job also bundles web assets including AdminLTE, CKEditor and Font Awesome under their respective terms. When conveying covered binaries, make their corresponding source, local changes and required build materials available under the GPL. The Cloud base and IoT executors consume this core; review the actual executables and images being shipped. |
| TDengine, BifroMQ and SLF4J | The [TDengine server license](tdengine-license.txt), [BifroMQ license](bifromq-license.txt) and [SLF4J license](slf4j-license.txt) document distinct upstream components. Determine the license of the actual driver, server or plugin included in a distribution. |

For the corresponding source of an official build, use the Git tag matching that build. Redistributors of modified binaries should provide the matching modified source where required. Keep third-party notices with the assets or distribution. The code license grants no official endorsement. See the [Apache License 2.0](../LICENSE), [brand usage](../TRADEMARKS.md) and [project attribution](../NOTICE).

## 运行环境中间件 / Runtime middleware

以下中间件由使用方自行部署，不随本项目分发，适用各自的许可证。表中为各项目官方标注的许可证，部署时请按实际使用的版本核对。
The middleware below is deployed separately by the user and is not distributed with this project. Check the license of the exact version you deploy.

| 中间件 / Middleware | 用途 / Purpose | 许可证 / License |
| --- | --- | --- |
| MySQL 社区版 | 业务数据库 | GPL v2（附加许可） |
| 达梦数据库（可选） | 业务数据库 | 厂商商业许可 |
| Redis | 缓存 | 7.2 及以前为 BSD-3-Clause；7.4 起为 RSALv2 / SSPLv1；8.0 起可另选 AGPL v3 |
| Nacos | 注册与配置中心 | Apache License 2.0 |
| Seata | 分布式事务 | Apache License 2.0 |
| Sentinel | 流量控制 | Apache License 2.0 |
| Kafka、RocketMQ | 消息队列 | Apache License 2.0 |
| RabbitMQ | 消息队列 | MPL 2.0 |
| BifroMQ | MQTT 消息服务 | Apache License 2.0 |
| TDengine | 时序数据库 | 服务端社区版为 AGPL v3 |
| IoTDB、ClickHouse（可选） | 时序与分析数据库 | Apache License 2.0 |
| PostgreSQL（可选） | 数据桥接目标 | PostgreSQL License |
| ZLMediaKit | 流媒体服务 | MIT |
| MinIO（可选） | 对象存储 | 服务端为 AGPL v3 |

## 随服务包分发的驱动与客户端 / Bundled drivers and clients

| 组件 / Component | 许可证 / License | 说明 / Note |
| --- | --- | --- |
| MySQL Connector/J | GPL v2（附 Universal FOSS Exception） | 与闭源软件一并对外分发前，请评估其许可要求；也可改用 MariaDB Connector/J（LGPL 2.1） |
| TDengine JDBC（taos-jdbcdriver） | MIT | — |
| PostgreSQL JDBC | BSD-2-Clause | 数据桥接，可选 |
| 达梦 JDBC（DmJdbcDriver18） | 达梦许可 | 可选 |
| IoTDB JDBC、ClickHouse JDBC、MinIO Java SDK、Redisson | Apache License 2.0 | — |
