<div align="center">

<a href="https://mqttsnet.com"><img src="https://avatars.githubusercontent.com/u/94173946?s=200&v=4" alt="thinglinks" width="160"></a>

# thinglinks-util

**thinglinks IoT Platform — Core Utility Library**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | [한국어](README.ko.md)

[![JDK](https://img.shields.io/badge/JDK-25-orange?style=flat-square&logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-green?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
</div>

---

## About

`thinglinks-util` is the foundational core dependency library for the [thinglinks](https://mqttsnet.com) IoT platform. It provides 35 reusable modules covering database, messaging, security, caching, protocol parsing, and more.

Product metadata is available in the root [`.thinglinks-product.env`](.thinglinks-product.env) manifest.
Common maintenance commands are documented in the [product configuration quick guide](docs/产品配置快捷操作.md).

## Module Overview

### Foundation

| Module | Description |
|--------|-------------|
| `thinglinks-parent` | Parent POM — third-party dependency version management |
| `thinglinks-bom` | Bill of Materials — centralized version control for all util modules |
| `thinglinks-annotation` | Custom annotations (Swagger, database, logging, echo, response) |
| `thinglinks-core` | Core utilities (AES/SM encryption, QR code, JSON, exception handling, base entities) |
| `thinglinks-boot` | Spring Boot common configurations, server handlers, utilities |
| `thinglinks-mvc` | Base CRUD controllers (SuperController, PageController, SaveController, etc.) |
| `thinglinks-all` | Aggregator — collects all dependencies for boot/cloud profiles |

### Data & Database

| Module | Description |
|--------|-------------|
| `thinglinks-databases` | Database abstraction (Druid, MyBatis Plus, multi-tenant, dynamic SQL, SQL injection prevention) |
| `thinglinks-tds-starter` | TDengine time-series database integration (IoT metrics, sensor data) |
| `thinglinks-uid` | Distributed unique ID generator (based on Baidu UIDGenerator) |
| `thinglinks-echo-starter` | Associated data auto-injection via AOP (foreign key resolution) |
| `thinglinks-easyexcel-starter` | Excel import/export with validation and error sheet generation |

### Messaging & Communication

| Module | Description |
|--------|-------------|
| `thinglinks-kafka-starter` | Apache Kafka producer/consumer integration |
| `thinglinks-rabbitmq-starter` | RabbitMQ message broker integration |
| `thinglinks-rocketmq-starter` | Apache RocketMQ distributed messaging |
| `thinglinks-dinger-starter` | Multi-channel notification (DingTalk, WeChat, FeiShu/Lark) |

### Cloud & Integration

| Module | Description |
|--------|-------------|
| `thinglinks-cloud-starter` | Spring Cloud OpenFeign configuration, interceptors, load balancing |
| `thinglinks-elasticsearch-starter` | Elasticsearch full-text search integration |
| `thinglinks-protocol-starter` | IoT protocol message parsing, signature verification, topic extraction |
| `thinglinks-sop-support` | Service Oriented Protocol (SOP) framework integration |
| `thinglinks-mcp-server-starter` | Model Context Protocol (MCP) server support |

### Security & Validation

| Module | Description |
|--------|-------------|
| `thinglinks-validator-starter` | Form validation (Hibernate Validator, constraint metadata extraction) |
| `thinglinks-xss-starter` | XSS attack prevention (request/response filtering, HTML sanitization) |
| `thinglinks-captcha-starter` | Image CAPTCHA generation and validation |

### Rules & Extensions

| Module | Description |
|--------|-------------|
| `thinglinks-condition-starter` | Lightweight rules engine for dynamic condition evaluation |
| `thinglinks-groovy-engine-starter` | Groovy script hot-reload engine (protocol adapters, data transformation) |
| `thinglinks-plugins-starter` | Plugin architecture for runtime module loading |
| `thinglinks-statemachine-starter` | Spring State Machine integration for workflow management |

### Development Tools

| Module | Description |
|--------|-------------|
| `thinglinks-cache-starter` | Unified cache abstraction (Redis / Caffeine, switchable via config) |
| `thinglinks-log-starter` | Operation audit logging via AOP |
| `thinglinks-swagger2-starter` | Knife4j API documentation generation |
| `thinglinks-scan-starter` | Automatic API discovery and inventory |
| `thinglinks-dynamic-tp-starter` | Dynamic thread pool configuration and management |
| `thinglinks-chatgpt-starter` | OpenAI API client (GPT, DALL-E, TTS, embeddings) |

### Third-party Adaptations (JDK 25)

| Module | Description |
|--------|-------------|
| `thinglinks-xxl-job-core` | XXL-Job distributed task scheduler core |

## Quick Start

```bash
# Build all modules (8 threads)
mvn clean install -T8 -DskipTests

# Build single module
mvn clean install -pl thinglinks-core -am -DskipTests
```

## 🤖 Agent Skills (AI-assisted development)

An official **Agent Skill** documents this framework for AI agents (Claude Code · Codex · Cursor) — answers grounded in real code, loaded on demand. It's part of the **[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** collection (one skill per repo).

```bash
# global (-g); drop -g to install into the current project only
npx skills add mqttsnet/thinglinks-skills@thinglinks-util -g
```

Auto-triggers when you work on the protocol codec (SM4/AES/sign), the Groovy engine, or core utils (SnowflakeId, LampJackson `Long→String`, MqttTopicMatcher). Browse all skills — `thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin` — at **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)**.

## License

Project-owned modules use the [Apache License 2.0](LICENSE). The bundled XXL-JOB core uses [GPLv3](thinglinks-xxl-job-core/LICENSE). See [NOTICE](NOTICE) for upstream attribution and the [component license index](../licenses/README.md) for redistribution terms.

---

<div align="center">

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com). All rights reserved.

</div>
