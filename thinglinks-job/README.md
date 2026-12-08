<div align="center">

<a href="https://mqttsnet.com"><img src="https://avatars.githubusercontent.com/u/94173946?s=200&v=4" alt="thinglinks" width="160"></a>

# thinglinks-job

**thinglinks IoT Platform — Distributed Task Scheduling**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | [한국어](README.ko.md)

[![JDK](https://img.shields.io/badge/JDK-25-orange?style=flat-square&logo=openjdk)](https://openjdk.org/)

</div>

---

## About

`thinglinks-job` is the distributed task scheduling service for the [thinglinks](https://mqttsnet.com) IoT platform. It is based on XXL-Job and includes adaptations for IoT workloads.

Product identity, component version, dependency versions and release metadata are maintained in [`.thinglinks-product.env`](.thinglinks-product.env).

## Build Order

Build v1.5.0 with JDK 25. Run these commands from the `thinglinks` repository:

```bash
MONOREPO_ROOT="$(git rev-parse --show-toplevel)"
mvn --batch-mode -f "$MONOREPO_ROOT/thinglinks-util/pom.xml" -DskipTests install
mvn --batch-mode -f "$MONOREPO_ROOT/thinglinks-job/pom.xml" -DskipTests package
```

The database initialization script is located at [`docs/db/mysql/baseline/thinglinks_job.sql`](docs/db/mysql/baseline/thinglinks_job.sql). Incremental migration notes are documented in the [database script guide](docs/db/mysql/README.md).

Before upgrading, review the [scheduler credentials and deployment settings (Chinese)](doc/升级注意事项.md).

## Product Configuration

See [Product Configuration Quick Operations](docs/产品配置快捷操作.md).

## License

This project is based on [XXL-Job](https://github.com/xuxueli/xxl-job) and retains the original [GPL v3 License](LICENSE). Attribution is recorded in [NOTICE](NOTICE).

---

<div align="center">

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com). All rights reserved.

</div>
