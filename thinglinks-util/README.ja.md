<div align="center">

# thinglinks-util

**thinglinks IoT — コアユーティリティライブラリ**

[English](README.md) | [简体中文](README.zh-CN.md) | 日本語 | [한국어](README.ko.md)

</div>

---

`thinglinks-util` は [thinglinks](https://mqttsnet.com) IoT プラットフォームの基盤コアライブラリです。35 モジュール。モジュール詳細は [English README](README.md) をご参照ください。

製品メタデータは、ルートの [`.thinglinks-product.env`](.thinglinks-product.env) で確認できます。
日常のメンテナンスコマンドは [製品設定クイックガイド](docs/产品配置快捷操作.md) を参照してください。

## 🤖 Agent Skills(AI 支援開発)

本リポジトリには公式 **Agent Skill** が用意されており、AI エージェント(Claude Code · Codex · Cursor)が実コードに基づき必要な分だけ読み込んで理解できます。**[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** コレクションの一部です(1 リポジトリ = 1 skill)。

```bash
# グローバル(-g);-g を外すと現在のプロジェクトのみ
npx skills add mqttsnet/thinglinks-skills@thinglinks-util -g
```

プロトコルコーデック(SM4/AES/署名)、Groovy エンジン、コアユーティリティ(SnowflakeId、LampJackson Long→String、MqttTopicMatcher)を扱う際に自動的にトリガーされます。すべての skill(`thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin`)は **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)** を参照。

## ライセンス

独自モジュールには [Apache License 2.0](LICENSE)、同梱の XXL-JOB コアには [GPLv3](thinglinks-xxl-job-core/LICENSE) が適用されます。第三者の著作権表示は [NOTICE](NOTICE)、配布条件は[コンポーネント別のライセンス一覧](../licenses/README.md)をご確認ください。

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
