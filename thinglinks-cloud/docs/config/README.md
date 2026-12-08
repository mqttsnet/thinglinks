# Nacos Configuration Management / Nacos 配置管理

## Overview / 概述

This directory contains the Nacos configuration templates for all ThingLinks microservices. These files are meant to be imported into Nacos as the initial configuration for new environments.

本目录包含所有 ThingLinks 微服务的 Nacos 配置模板。用于新环境部署时导入 Nacos 作为初始配置。

## Directory Structure / 目录结构

```
config/
└── nacos/
    └── DEFAULT_GROUP/
        ├── common.yml                    # Shared config (feign, OpenAI, security keys)
        ├── database.yml                  # MySQL / TDengine / Druid connection config
        ├── redis.yml                     # Redis connection config
        ├── rabbitmq.yml                  # RabbitMQ connection config
        ├── kafka.yml                     # Kafka connection config
        ├── dynamictp.yml                 # Dynamic thread pool config
        └── thinglinks-*-server.yml       # Per-service config (28 files)
```

## Security Notice / 安全须知

Supply template credentials such as `${MYSQL_PASSWORD:}` through the environment or secret store of each consuming service. Configure middleware hosts to be reachable from the application containers before importing the templates.

模板使用应用进程的环境变量，例如 `MYSQL_PASSWORD`。按服务在部署环境注入所需凭据，并在 Nacos 配置中填写该服务可达的中间件地址。使用 Docker Compose 时，可在本地 override 文件中为相应服务配置 `environment` 或 `env_file`。

内部 Kafka Topic、Consumer Group、DLT 和 Kafka-only 发布顺序见
[KAFKA_INTERNAL_TOPICS.md](../../thinglinks-public/thinglinks-common/KAFKA_INTERNAL_TOPICS.md)。

## Change Log / 变更记录

When modifying Nacos configuration templates, please follow these guidelines:

修改 Nacos 配置模板时，请遵循以下规范：

### Rules / 规范

1. **Record every change** — Update the table below when adding, modifying, or removing configuration items
2. **Specify scope** — Clearly indicate which services are affected
3. **Backward compatibility** — Mark breaking changes with `[BREAKING]`
4. **Test first** — Verify in test environment before updating templates

| Date | File | Change | Affected Services | Author |
|------|------|--------|-------------------|--------|
| 2026-03-23 | common.yml | Replace hardcoded credentials with placeholders | All | mqttsnet |
| 2026-03-23 | database.yml | Replace MySQL password with placeholder | All | mqttsnet |
| 2026-03-23 | redis.yml | Replace Redis password with placeholder | All | mqttsnet |
| 2026-03-23 | rabbitmq.yml | Replace RabbitMQ password with placeholder | All | mqttsnet |
| 2026-07-29 | kafka.yml | Remove default consumer group; listeners use common business group constants | Kafka consumers | mqttsnet |
| 2026-07-29 | rocketmq.yml | Remove obsolete internal RocketMQ configuration after Kafka migration | All | mqttsnet |

### How to Import into Nacos / 导入方法

1. Log in to Nacos Console (`http://<nacos-ip>:18848/nacos`)
2. Select target namespace
3. Go to **Configuration Management** > **Configurations**
4. Use **Import** feature to bulk import, or create configurations manually
5. Set Group to `DEFAULT_GROUP`
6. Keep the complete filename as the Data ID (e.g., `common.yml`, `database.yml`).
