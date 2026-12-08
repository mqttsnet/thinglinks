<div align="center">

<a href="https://mqttsnet.com"><img src="./docs/images/logo.png" alt="thinglinks" width="160"></a>

# thinglinks-web

**thinglinks IoT Platform — Admin Console**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | [한국어](README.ko.md)

[![Vue 3](https://img.shields.io/badge/Vue-3.5-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)](https://vuejs.org/) [![TypeScript](https://img.shields.io/badge/TypeScript-4.9-3178C6?style=flat-square&logo=typescript&logoColor=white)](https://www.typescriptlang.org/) [![Vite](https://img.shields.io/badge/Vite-4.5-646CFF?style=flat-square&logo=vite&logoColor=white)](https://vitejs.dev/)

</div>

---

## About

`thinglinks-web` is the admin console frontend for the [thinglinks](https://mqttsnet.com) multi-tenant SaaS cloud IoT platform. Built with Vue 3 + TypeScript + Vite.

Product name and component version metadata are available in [`.thinglinks-product.env`](.thinglinks-product.env).

## Quick Start

Use the Node.js version in `.nvmrc` and pnpm 10.32.1.

Before starting the application or building it for deployment, set `VITE_GLOB_CLIENT_SECRET` in this component’s `.env.local` to the Cloud registration value for client `thinglinks_web`. A new Cloud installation accepts this value through the SQL session variable `@thinglinks_web_client_secret`. Existing installations use their current registration. This value is included in browser assets.

```bash
pnpm install --frozen-lockfile
pnpm dev            # Dev server (http://localhost:3100)
pnpm build          # Production build
pnpm build:test     # Test environment build
```

## 🤖 Agent Skills (AI-assisted development)

An official **Agent Skill** documents this console for AI agents (Claude Code · Codex · Cursor) — answers grounded in real code, loaded on demand. It's part of the **[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** collection (one skill per repo).

```bash
# global (-g); drop -g to install into the current project only
npx skills add mqttsnet/thinglinks-skills@thinglinks-web -g
```

Auto-triggers when you build IoT pages, define API calls, use shared components / the rule-script debug panel, or follow the file-placement & **Flexy** design conventions. Browse all skills — `thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin` — at **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)**.

## Contact

- Business: [mqttsnet@163.com](mailto:mqttsnet@163.com)
- Issues: [GitHub Issues](https://github.com/mqttsnet/thinglinks/issues)

> **Note:** Issues should only be submitted via [GitHub Issues](https://github.com/mqttsnet/thinglinks/issues).

## License

Original project code is licensed under the [Apache License 2.0](LICENSE). Bundled third-party works retain their respective licenses. See the [distribution notices](public/licenses/NOTICE.txt).

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
