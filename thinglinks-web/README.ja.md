<div align="center">

<a href="https://mqttsnet.com"><img src="./docs/images/logo.png" alt="thinglinks" width="160"></a>

# thinglinks-web

**thinglinks IoT — 管理コンソール**

[English](README.md) | [简体中文](README.zh-CN.md) | 日本語 | [한국어](README.ko.md)

</div>

---

## 概要

`thinglinks-web` は [thinglinks](https://mqttsnet.com) マルチテナント SaaS クラウド IoT プラットフォームの管理コンソールです。

製品名とコンポーネントバージョンのメタデータは、ルートの [`.thinglinks-product.env`](.thinglinks-product.env) にあります。

## 🤖 Agent Skills(AI 支援開発)

本リポジトリには公式 **Agent Skill** が用意されており、AI エージェント(Claude Code · Codex · Cursor)が実コードに基づき必要な分だけ読み込んで理解できます。**[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** コレクションの一部です(1 リポジトリ = 1 skill)。

起動またはビルドの前に、このコンポーネントの `.env.local` で `VITE_GLOB_CLIENT_SECRET` に Cloud のクライアント `thinglinks_web` の登録値を設定してください。Cloud の新規インストールでは SQL セッション変数 `@thinglinks_web_client_secret` で指定できます。既存環境では現在の登録値を使用します。この値はブラウザーに配布されます。

```bash
# グローバル(-g);-g を外すと現在のプロジェクトのみ
npx skills add mqttsnet/thinglinks-skills@thinglinks-web -g
```

IoT ページ、API 呼び出し、共有コンポーネント / ルールスクリプトデバッグパネル、またはファイル配置と **Flexy** デザイン規約を扱う際に自動的にトリガーされます。すべての skill(`thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin`)は **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)** を参照。

## ライセンス

本プロジェクトの独自コードは [Apache License 2.0](LICENSE) の下で提供されます。同梱の第三者ソフトウェアについては[配布時の通知](public/licenses/NOTICE.txt)をご覧ください。

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
