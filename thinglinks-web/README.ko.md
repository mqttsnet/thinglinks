<div align="center">

<a href="https://mqttsnet.com"><img src="./docs/images/logo.png" alt="thinglinks" width="160"></a>

# thinglinks-web

**thinglinks IoT — 관리 콘솔**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | 한국어

</div>

---

## 소개

`thinglinks-web`은 [thinglinks](https://mqttsnet.com) 멀티테넌트 SaaS 클라우드 IoT 플랫폼의 관리 콘솔입니다.

제품 이름과 컴포넌트 버전 메타데이터는 루트의 [`.thinglinks-product.env`](.thinglinks-product.env)에 있습니다.

## 🤖 Agent Skills(AI 지원 개발)

이 저장소에는 공식 **Agent Skill** 이 제공되어, AI 에이전트(Claude Code · Codex · Cursor)가 실제 코드를 기반으로 필요한 만큼만 로드하여 이해할 수 있습니다. **[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** 컬렉션의 일부입니다(저장소 1개 = skill 1개).

실행하거나 빌드하기 전에 이 컴포넌트의 `.env.local`에서 `VITE_GLOB_CLIENT_SECRET`을 Cloud 클라이언트 `thinglinks_web`의 등록 값으로 설정하세요. Cloud를 새로 설치할 때는 SQL 세션 변수 `@thinglinks_web_client_secret`로 지정할 수 있습니다. 기존 설치에서는 현재 등록 값을 사용하세요. 이 값은 브라우저에 배포됩니다.

```bash
# 전역(-g); -g 를 빼면 현재 프로젝트에만 설치
npx skills add mqttsnet/thinglinks-skills@thinglinks-web -g
```

IoT 페이지, API 호출, 공유 컴포넌트 / 룰 스크립트 디버그 패널 또는 파일 배치와 **Flexy** 디자인 규약 작업 시 자동으로 트리거됩니다. 모든 skill(`thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin`)은 **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)** 참조.

## 라이선스

프로젝트 자체 코드는 [Apache License 2.0](LICENSE)을 따릅니다. 포함된 타사 소프트웨어에는 각 라이선스가 적용됩니다. [배포 고지](public/licenses/NOTICE.txt)를 확인하세요.

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
