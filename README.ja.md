<div align="center">

<a href="https://mqttsnet.com"><img src="./docs/images/logo.png" alt="thinglinks" width="200"></a>

# thinglinks IoT プラットフォーム

**マルチテナント SaaS クラウド IoT プラットフォーム — 高性能 · 高スループット · 高拡張性**

[English](README.md) | [简体中文](README.zh-CN.md) | 日本語 | [한국어](README.ko.md)

[![JDK](https://img.shields.io/badge/JDK-25-orange?style=flat-square&logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-green?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025-green?style=flat-square&logo=spring)](https://spring.io/projects/spring-cloud)
[![Vue](https://img.shields.io/badge/Vue-3.x-brightgreen?style=flat-square&logo=vuedotjs)](https://vuejs.org/)
[![TDengine](https://img.shields.io/badge/TDengine-3.0+-blue?style=flat-square)](https://tdengine.com/)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square)](LICENSE)
[![GitHub Stars](https://img.shields.io/github/stars/mqttsnet/thinglinks?style=flat-square)](https://github.com/mqttsnet/thinglinks/stargazers)
[![GitHub Forks](https://img.shields.io/github/forks/mqttsnet/thinglinks?style=flat-square)](https://github.com/mqttsnet/thinglinks/network/members)

<br>

[![Website](https://img.shields.io/badge/Website-mqttsnet.com-blue?style=for-the-badge)](https://mqttsnet.com)
[![GitHub](https://img.shields.io/badge/GitHub-mqttsnet/thinglinks-181717?style=for-the-badge&logo=github)](https://github.com/mqttsnet/thinglinks)
[![Docs](https://img.shields.io/badge/Docs-Documentation-green?style=for-the-badge)](https://mqttsnet.com)

</div>

---

## プラットフォーム概要

thinglinks は、Spring Cloud マイクロサービスアーキテクチャに基づいて構築されたエンタープライズ向け**マルチテナント SaaS クラウド IoT プラットフォーム**です。**高性能・高スループット・高拡張性**のデバイス接続能力を提供し、単一ノードで**百万レベルの同時接続**をサポートします。プラグインベースの拡張開発とマルチプロトコル対応が可能です。

## システムアーキテクチャ

<details>
<summary><b>アーキテクチャ図</b>（クリックして展開）</summary>
<br>
<a href="docs/images/architecture.png"><img src="docs/images/architecture.png" alt="thinglinks Architecture" width="100%"></a>
</details>

## 主な機能

| 機能 | 説明 |
|------|------|
| **マルチテナント SaaS** | テナントごとのデータソース選択と組織単位のデータアクセス |
| **百万レベル接続** | 単一ノードで百万レベルのデバイス同時接続をサポート |
| **マルチプロトコル** | MQTT、WebSocket、TCP、UDP、CoAP、HTTP、Modbus 等に対応 |
| **デバイス管理** | 統一製品モデル、デバイスライフサイクル管理、デバイスシャドウ、ファームウェア OTA |
| **ルールエンジン** | チェーンルール、イベントオーケストレーション、シーン連携（プロパティ/アクション/タイマートリガー） |
| **アラームセンター** | マルチチャネルアラーム通知、アラーム記録・追跡 |
| **SCADA & 可視化** | アセットマップ、デバイス地理位置可視化、SCADA ダッシュボード、大画面表示 |
| **時系列データベース** | TDengine — デバイスごとに1テーブル、デバイスタイプごとに1スーパーテーブル |
| **プラグインシステム** | プラグインベース開発、カスタムプロトコル・機能拡張対応 |
| **メッセージバス** | メッセージガバナンス：フォーマット、ルーティング、フィルタリング、キューイング、セキュリティ |
| **プロトコル SDK** | Java-SDK、C-SDK、Python-SDK によるプロトコル拡張 |
| **IoT カード管理** | SIM カードチャネル管理、カードライフサイクル管理 |
| **ビデオストリーミング** | メディアサーバー統合、ビデオストリームプロキシ |
| **AI と MCP** | テナントごとの MCP アクセスとクライアント認証情報の管理 |
| **AI データプラットフォーム** | ビッグデータプラットフォーム、AI 分析、BI 分析、ビデオセンター（計画中） |
| **エコシステム** | Huawei IoT、Alibaba IoT、Apache BifroMQ 統合 |

## 技術スタック

![Java 25](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025-6DB33F?style=flat-square&logo=spring&logoColor=white)
![Netty](https://img.shields.io/badge/Netty-4.x-0E83CD?style=flat-square)
![Vue 3](https://img.shields.io/badge/Vue.js-3.x-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)
![TDengine](https://img.shields.io/badge/TDengine-3.0+-0080FF?style=flat-square)
![Nacos](https://img.shields.io/badge/Nacos-3.x-1890FF?style=flat-square)
![Sentinel](https://img.shields.io/badge/Sentinel-1.x-00BFFF?style=flat-square)
![Seata](https://img.shields.io/badge/Seata-2.x-00CED1?style=flat-square)
![Redis](https://img.shields.io/badge/Redis-7.x-DC382D?style=flat-square&logo=redis&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat-square&logo=mysql&logoColor=white)
![Kafka](https://img.shields.io/badge/Kafka-Supported-231F20?style=flat-square&logo=apachekafka&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Supported-2496ED?style=flat-square&logo=docker&logoColor=white)

## クイックスタート

### 必要条件

| コンポーネント | バージョン |
|---------------|-----------|
| JDK | 25 |
| Node.js | 22.23.5+ (Web) |
| MySQL | 8.0+ |
| Redis | 7.x |
| TDengine | 3.x |
| Nacos | 3.x |

### バックエンド

```bash
# 1. リポジトリをクローン
git clone https://github.com/mqttsnet/thinglinks.git

# 2. SQL スクリプトをインポート（thinglinks-cloud/docs/db/mysql/ を参照）

# 3. Nacos、MySQL、Redis、TDengine の接続情報を設定

# 4. ビルド
cd thinglinks
# 共通ライブラリを先にビルドします。
mvn -f thinglinks-util/pom.xml clean install -DskipTests
cd thinglinks-cloud
mvn clean install -DskipTests

# 5. サービスを起動（gateway、oauth、link など）
```

### フロントエンド

```bash
# 管理コンソール
pnpm --dir thinglinks-web install --frozen-lockfile
pnpm --dir thinglinks-web run dev

# 可視化ダッシュボード
pnpm --dir thinglinks-web-visualize install --frozen-lockfile
pnpm --dir thinglinks-web-visualize run dev
```

### Docker

```bash
# 環境テンプレートをコピーし、接続先と認証情報を設定します。
cp -n thinglinks-cloud/docker/.env.example thinglinks-cloud/docker/.env

docker compose --env-file thinglinks-cloud/docker/.env -f thinglinks-cloud/docker/docker-compose.yml up -d
```

> 詳細なデプロイガイドは [mqttsnet.com](https://mqttsnet.com) をご覧ください。

## プロジェクト構成

```
thinglinks/
├── thinglinks-util/                 # 共通ライブラリと Maven 親 POM
├── thinglinks-cloud/                # Backend Microservices
│   ├── thinglinks-gateway/          # API Gateway
│   ├── thinglinks-oauth/            # Authentication & Authorization
│   ├── thinglinks-link/             # IoT Device Connectivity Core
│   ├── thinglinks-broker/           # MQTT Broker Integration (BifroMQ)
│   ├── thinglinks-rule/             # Rule Engine
│   ├── thinglinks-mqs/              # Message Queue Service
│   ├── thinglinks-card/             # IoT Card Management
│   ├── thinglinks-mobile/           # Mobile API
│   ├── thinglinks-support/          # Monitor & Admin Services
│   ├── thinglinks-sop-admin/        # DevOps Management
│   ├── thinglinks-generator/        # Code Generator
│   ├── thinglinks-openapi/          # Open API Service
│   ├── thinglinks-public/           # Public Service
│   ├── thinglinks-base/             # Base Platform Service
│   ├── thinglinks-sdk/              # SDK
│   └── docker/                      # Cloud Docker Compose Deployment
├── thinglinks-web/                  # Admin Console (Vue 3 + Vben)
├── thinglinks-web-visualize/        # Visualization Dashboard (Vue 3 + ECharts)
├── thinglinks-job/                  # Scheduled Task Service (XXL-JOB)
├── bifromq-plugin/                  # Apache BifroMQ Plugin
├── docs/                            # Documentation & Screenshots
└── scripts/                         # Build & Utility Scripts
```

## ドキュメント

クイックスタートガイド、開発ガイド、API リファレンス、デプロイ手順を含む完全なドキュメントは、公式ウェブサイトをご覧ください：

[開発・運用ガイド（中国語）](docs/README.md)

[![Docs](https://img.shields.io/badge/Documentation-mqttsnet.com-blue?style=for-the-badge)](https://mqttsnet.com)

## 🤖 Agent Skills(AI 支援開発)

公式 **Agent Skills** は、本プロジェクトの実コードに基づく知見を AI エージェント(Claude Code · Codex · Cursor)がオンデマンドで読み込めるスキルとして提供します。サブプロジェクトごとに 1 スキル、**[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** コレクションより:

```bash
# global (-g); drop -g to install into the current project only
npx skills add mqttsnet/thinglinks-skills@thinglinks-cloud -g    # backend microservices
npx skills add mqttsnet/thinglinks-skills@thinglinks-web -g      # admin console (Vue3)
npx skills add mqttsnet/thinglinks-skills@bifromq-plugin -g      # BifroMQ broker plugins
```

ルールスクリプト、プロトコルエンベロープ、上り/下りリンク、モノモデル、ACL、コンソール画面、BifroMQ 認証/イベントプラグインの作業時に自動トリガーされます。全スキル(`thinglinks-util` 含む)は **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)** へ。

## スクリーンショット

<details>
<summary><b>基盤プラットフォーム</b>（4 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/login.png"><img src="docs/images/pc/login.png" width="270" alt="Login"></a>
  <a href="docs/images/pc/basic/myApplication.png"><img src="docs/images/pc/basic/myApplication.png" width="270" alt="My Application"></a>
  <a href="docs/images/pc/basic/openAccessKey.png"><img src="docs/images/pc/basic/openAccessKey.png" width="270" alt="Access Key"></a>
</p>
<p>
  <a href="docs/images/pc/basic/openApi.png"><img src="docs/images/pc/basic/openApi.png" width="270" alt="Open API"></a>
</p>
</details>

<details>
<summary><b>DevOps システム</b>（7 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/devOperation/tenant.png"><img src="docs/images/pc/devOperation/tenant.png" width="270" alt="Tenant Management"></a>
  <a href="docs/images/pc/devOperation/project.png"><img src="docs/images/pc/devOperation/project.png" width="270" alt="Project Management"></a>
  <a href="docs/images/pc/devOperation/application.png"><img src="docs/images/pc/devOperation/application.png" width="270" alt="Application Management"></a>
</p>
<p>
  <a href="docs/images/pc/devOperation/resource.png"><img src="docs/images/pc/devOperation/resource.png" width="270" alt="Resource Management"></a>
  <a href="docs/images/pc/devOperation/generator.png"><img src="docs/images/pc/devOperation/generator.png" width="270" alt="Code Generator"></a>
  <a href="docs/images/pc/devOperation/opsInterface.png"><img src="docs/images/pc/devOperation/opsInterface.png" width="270" alt="Ops Interface"></a>
</p>
<p>
  <a href="docs/images/pc/devOperation/sopIsvInfo.png"><img src="docs/images/pc/devOperation/sopIsvInfo.png" width="270" alt="ISV Info"></a>
</p>
</details>

<details>
<summary><b>IoT システム</b>（15 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/iotSystem/product.png"><img src="docs/images/pc/iotSystem/product.png" width="270" alt="Product Management"></a>
  <a href="docs/images/pc/iotSystem/productDetails.png"><img src="docs/images/pc/iotSystem/productDetails.png" width="270" alt="Product Details"></a>
  <a href="docs/images/pc/iotSystem/productService.png"><img src="docs/images/pc/iotSystem/productService.png" width="270" alt="Product Service"></a>
</p>
<p>
  <a href="docs/images/pc/iotSystem/device.png"><img src="docs/images/pc/iotSystem/device.png" width="270" alt="Device Management"></a>
  <a href="docs/images/pc/iotSystem/deviceDebug.png"><img src="docs/images/pc/iotSystem/deviceDebug.png" width="270" alt="Device Debug"></a>
  <a href="docs/images/pc/iotSystem/deviceShadow.png"><img src="docs/images/pc/iotSystem/deviceShadow.png" width="270" alt="Device Shadow"></a>
</p>
<p>
  <a href="docs/images/pc/iotSystem/deviceShadow_1.png"><img src="docs/images/pc/iotSystem/deviceShadow_1.png" width="270" alt="Device Shadow Detail"></a>
  <a href="docs/images/pc/iotSystem/assetStats.png"><img src="docs/images/pc/iotSystem/assetStats.png" width="270" alt="Asset Statistics"></a>
  <a href="docs/images/pc/iotSystem/assetmap.png"><img src="docs/images/pc/iotSystem/assetmap.png" width="270" alt="Asset Map"></a>
</p>
<p>
  <a href="docs/images/pc/iotSystem/pluginInfo.png"><img src="docs/images/pc/iotSystem/pluginInfo.png" width="270" alt="Plugin Info"></a>
  <a href="docs/images/pc/iotSystem/pluginInstance.png"><img src="docs/images/pc/iotSystem/pluginInstance.png" width="270" alt="Plugin Instance"></a>
  <a href="docs/images/pc/iotSystem/engineChained.png"><img src="docs/images/pc/iotSystem/engineChained.png" width="270" alt="Chained Rule Engine"></a>
</p>
<p>
  <a href="docs/images/pc/iotSystem/engineLinkage.png"><img src="docs/images/pc/iotSystem/engineLinkage.png" width="270" alt="Device Linkage"></a>
  <a href="docs/images/pc/iotSystem/ruleGroovyScript.png"><img src="docs/images/pc/iotSystem/ruleGroovyScript.png" width="270" alt="Groovy Script Rule"></a>
  <a href="docs/images/pc/iotSystem/scada.png"><img src="docs/images/pc/iotSystem/scada.png" width="270" alt="SCADA"></a>
</p>
</details>

<details>
<summary><b>IoT カードシステム</b>（2 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/iotCard/cardChannelInfo.png"><img src="docs/images/pc/iotCard/cardChannelInfo.png" width="270" alt="Card Channel Info"></a>
  <a href="docs/images/pc/iotCard/cardSimInfo.png"><img src="docs/images/pc/iotCard/cardSimInfo.png" width="270" alt="SIM Card Info"></a>
</p>
</details>

<details>
<summary><b>可視化ダッシュボード</b>（1 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/view/visualization.png"><img src="docs/images/pc/view/visualization.png" width="540" alt="Visualization Dashboard"></a>
</p>
</details>

<details>
<summary><b>ビデオストリーミングシステム</b>（2 枚）</summary>
<br>
<p>
  <a href="docs/images/pc/videoSystem/videoMediaServer.png"><img src="docs/images/pc/videoSystem/videoMediaServer.png" width="270" alt="Media Server"></a>
  <a href="docs/images/pc/videoSystem/videoStreamProxy.png"><img src="docs/images/pc/videoSystem/videoStreamProxy.png" width="270" alt="Stream Proxy"></a>
</p>
</details>

<details>
<summary><b>モバイル H5</b>（5 枚）</summary>
<br>
<p>
  <a href="docs/images/h5/login.jpg"><img src="docs/images/h5/login.jpg" width="160" alt="Login"></a>
  <a href="docs/images/h5/index.jpg"><img src="docs/images/h5/index.jpg" width="160" alt="Home"></a>
  <a href="docs/images/h5/dashboard.jpg"><img src="docs/images/h5/dashboard.jpg" width="160" alt="Dashboard"></a>
  <a href="docs/images/h5/myHome.jpg"><img src="docs/images/h5/myHome.jpg" width="160" alt="My Home"></a>
  <a href="docs/images/h5/scene.jpg"><img src="docs/images/h5/scene.jpg" width="160" alt="Scene"></a>
</p>
</details>

## 利用とライセンス

thinglinks オープンソース版は [Apache License 2.0](LICENSE) で提供されます。個人・法人は無償で商用利用でき、デバイス数やノード数の制限はなく、ライセンスキーも不要です。プライベート環境での運用、二次開発、自社ブランドでの提供、有償の運用保守、SaaS、プロジェクト納品のいずれも可能です。

Apache License 2.0 に基づいて配布する場合は、次の点を守ってください。

- LICENSE と NOTICE を同梱すること。
- ソースコード中の著作権表示、作者表示、帰属表示を保持すること。
- 変更したファイルに変更した旨を記載すること。

Apache License 2.0 は商標の使用を許諾しません。製品画面には自社の名称とロゴを使用でき、「thinglinks をベースに開発」と事実に即して記載できます。公式名義での公開や、公式認定・提携の表示には事前の許可が必要です。詳しくは[ブランド利用](TRADEMARKS.md)をご覧ください。Job コンポーネントと Util 内の XXL-JOB コアは GPL v3 です。詳しくは[コンポーネント別ライセンスとソース配布](licenses/README.md)をご覧ください。

商用版の機能、1 対 1 の技術サポート、脆弱性の優先修正が必要な場合は、公式サイト [mqttsnet.com](https://mqttsnet.com) で thinglinks 商用版をご確認ください。

[Apache License 2.0](LICENSE) · [コンポーネント別ライセンスとソース配布](licenses/README.md) · [ブランド利用](TRADEMARKS.md)

## ロードマップ

計画中の機能と今後のリリースについては、[GitHub Milestones](https://github.com/mqttsnet/thinglinks/milestones) をご覧ください。

## Star 推移

<a href="https://star-history.com/#mqttsnet/thinglinks&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=mqttsnet/thinglinks&type=Date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=mqttsnet/thinglinks&type=Date" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=mqttsnet/thinglinks&type=Date" />
  </picture>
</a>

## コントリビューター

このプロジェクトに貢献してくださった皆様に感謝します！

<a href="https://github.com/mqttsnet/thinglinks/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=mqttsnet/thinglinks&max=100&columns=12" alt="Contributors" />
</a>

貢献に参加しませんか？[コントリビューターガイド](CONTRIBUTING.md)をご覧ください。

## お問い合わせ

- ビジネス協力：[mqttsnet@163.com](mailto:mqttsnet@163.com)
- 問題報告：[GitHub Issues](https://github.com/mqttsnet/thinglinks/issues)
- プルリクエスト：[GitHub PRs](https://github.com/mqttsnet/thinglinks/pulls)

> **注意：** 本プロジェクトは複数のコードホスティングプラットフォームにミラーリングされています。バグ報告、機能リクエスト、技術的な議論の**唯一の公式チャネル**は [GitHub Issues](https://github.com/mqttsnet/thinglinks/issues) です。他のプラットフォーム（Gitee、Gitea など）で提出された Issue は対応いたしません。

<table>
  <tr>
    <td align="center">
      <img src="docs/images/wechat-mp.png" width="200" alt="WeChat: MqttsNet"><br>
      <sub>WeChat: MqttsNet</sub>
    </td>
  </tr>
</table>

## 謝辞

- [Apache BifroMQ](https://github.com/apache/bifromq) — 高性能 MQTT Broker

## 法的表示

[Apache License 2.0](LICENSE) · [NOTICE](NOTICE) · [コンポーネント別ライセンスとソース配布](licenses/README.md) · [ビルドとアップグレード](changelogs/v1.5.0.md)

---

<div align="center">

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com). All rights reserved.

[JetBrains による無料 IDE ライセンスの提供に感謝します](https://www.jetbrains.com)

</div>
