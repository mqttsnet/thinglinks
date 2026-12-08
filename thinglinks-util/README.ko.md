<div align="center">

# thinglinks-util

**thinglinks IoT — 코어 유틸리티 라이브러리**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | 한국어

</div>

---

`thinglinks-util`은 [thinglinks](https://mqttsnet.com) IoT 플랫폼의 기반 코어 라이브러리입니다. 35개 모듈. 모듈 상세는 [English README](README.md)를 참조하세요.

제품 메타데이터는 루트의 [`.thinglinks-product.env`](.thinglinks-product.env)에서 확인할 수 있습니다.
일반적인 유지 관리 명령은 [제품 설정 빠른 가이드](docs/产品配置快捷操作.md)를 참조하세요.

## 🤖 Agent Skills(AI 지원 개발)

이 저장소에는 공식 **Agent Skill** 이 제공되어, AI 에이전트(Claude Code · Codex · Cursor)가 실제 코드를 기반으로 필요한 만큼만 로드하여 이해할 수 있습니다. **[thinglinks Skills](https://github.com/mqttsnet/thinglinks-skills)** 컬렉션의 일부입니다(저장소 1개 = skill 1개).

```bash
# 전역(-g); -g 를 빼면 현재 프로젝트에만 설치
npx skills add mqttsnet/thinglinks-skills@thinglinks-util -g
```

프로토콜 코덱(SM4/AES/서명), Groovy 엔진, 코어 유틸(SnowflakeId, LampJackson Long→String, MqttTopicMatcher) 작업 시 자동으로 트리거됩니다. 모든 skill(`thinglinks-cloud` · `thinglinks-util` · `thinglinks-web` · `bifromq-plugin`)은 **[mqttsnet/thinglinks-skills](https://github.com/mqttsnet/thinglinks-skills)** 참조.

## 라이선스

자체 모듈에는 [Apache License 2.0](LICENSE)이, 함께 제공하는 XXL-JOB 코어에는 [GPLv3](thinglinks-xxl-job-core/LICENSE)이 적용됩니다. 저작권 표시는 [NOTICE](NOTICE), 배포 조건은 [구성 요소별 라이선스 안내](../licenses/README.md)를 확인하세요.

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
