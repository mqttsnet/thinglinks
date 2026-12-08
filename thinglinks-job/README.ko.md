<div align="center">

# thinglinks-job

**thinglinks IoT — 분산 태스크 스케줄링**

[English](README.md) | [简体中文](README.zh-CN.md) | [日本語](README.ja.md) | 한국어

</div>

---

`thinglinks-job`은 [thinglinks](https://mqttsnet.com) IoT 플랫폼의 분산 태스크 스케줄링 서비스입니다. 제품 정보와 버전은 [`.thinglinks-product.env`](.thinglinks-product.env)에서 통합 관리합니다.

데이터베이스 초기화 스크립트는 [`docs/db/mysql/baseline/thinglinks_job.sql`](docs/db/mysql/baseline/thinglinks_job.sql)에 있습니다. 증분 마이그레이션 주의 사항은 [데이터베이스 스크립트 안내서](docs/db/mysql/README.md)를 참고하십시오.

업그레이드 전에 [스케줄러 인증 및 배포 설정(중국어)](doc/升级注意事项.md)을 확인하세요.

## 라이선스

[GPL v3](LICENSE). 저작권 표시는 [NOTICE](NOTICE)를 참조하세요.

Copyright &copy; 2019-present [MqttsNet](https://mqttsnet.com)
