<div align="center">

# thinglinks-job

**thinglinks IoT — 分散タスクスケジューリング**

[English](README.md) | [简体中文](README.zh-CN.md) | 日本語 | [한국어](README.ko.md)

</div>

---

`thinglinks-job` は [thinglinks](https://mqttsnet.com) IoT プラットフォームの分散タスクスケジューリングサービスです。製品情報とバージョンは [`.thinglinks-product.env`](.thinglinks-product.env) で一元管理します。

データベース初期化スクリプトは [`docs/db/mysql/baseline/thinglinks_job.sql`](docs/db/mysql/baseline/thinglinks_job.sql) にあります。増分移行の注意事項は [データベーススクリプトガイド](docs/db/mysql/README.md) を参照してください。

アップグレード前に[スケジューラーの認証・デプロイ設定（中国語）](doc/升级注意事项.md)をご確認ください。

## ライセンス

[GPL v3](LICENSE)。著作権表示は [NOTICE](NOTICE) に記載されています。

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
