<div align="center">

<a href="https://mqttsnet.com"><img src="https://avatars.githubusercontent.com/u/94173946?s=200&v=4" alt="thinglinks" width="160"></a>

# thinglinks-util

**thinglinks 物联网平台 — 底层核心依赖库**

[English](README.md) | 简体中文 | [日本語](README.ja.md) | [한국어](README.ko.md)

[![JDK](https://img.shields.io/badge/JDK-25-orange?style=flat-square&logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-green?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
</div>

---

## 简介

`thinglinks-util` 是 [thinglinks](https://mqttsnet.com) 物联网平台的底层核心依赖库，提供 35 个可复用模块，涵盖数据库、消息队列、安全、缓存、协议解析等能力。

产品元数据见根目录 [`.thinglinks-product.env`](.thinglinks-product.env)。
常用维护命令见 [产品配置快捷操作](docs/产品配置快捷操作.md)。

模块详细说明请参见 [English README](README.md)。

## 快速开始

```bash
# 构建所有模块（8线程）
mvn clean install -T8 -DskipTests
```

## 🤖 Agent Skills(AI 辅助开发)

本仓库配套官方 **Agent Skill**,让 AI Agent(Claude Code · Codex · Cursor)基于真实代码、按需加载地理解本框架。隶属 **[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** 合集(一仓一 skill)。

```bash
# 全局(-g);去掉 -g 仅装当前项目
npx skills add mqttsnet/thinglinks-skills@thinglinks-util -g
```

涉及协议编解码(SM4/AES/签名)、Groovy 引擎、core 工具(SnowflakeId、LampJackson Long→String、MqttTopicMatcher)时自动触发。全部 skill(`thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin`)见 **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)**。

## 开源协议

自有模块采用 [Apache License 2.0](LICENSE)，内含的 XXL-JOB 核心采用 [GPLv3](thinglinks-xxl-job-core/LICENSE)。第三方归属见 [NOTICE](NOTICE)，分发要求见[组件许可与源码交付说明](../licenses/README.md)。

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
