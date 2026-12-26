# hermes ADR 목록

Hermes 에 설치하는 plugin 과 profile 틀(`hermes/`), 그리고 여러 플러그인에 걸친 플러그인 규칙이 지키는 결정이다.
플러그인 하나에만 속한 결정은 그 플러그인의 `docs/adr/` 에 있다. 커리어는 [`connectors/career/docs/adr/INDEX.md`](../../../connectors/career/docs/adr/INDEX.md) 다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-088](ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) | 대시보드 plugin 은 감싸는 경로의 바꿔 끼우기를 두고, 기대는 Hermes 내부 지점을 계약 테스트로 확인한다 | Accepted. ADR-041 의 plugin 을 기능 모듈로 나누는 경계를 정한다 |
| [ADR-20261008 / execute-code-unattended](ADR-20261008-execute-code-unattended.md) | docker 실행 공간을 쓰는 profile 은 API 경로의 `execute_code` 를 승인 없이 컨테이너에서 돌린다 | Accepted. ADR-086 의 실행 공간 설정에 `approvals.unattended_mode` 를 더한다. local 로 되돌릴 때 지우는 경로는 [ADR-20261120 / no-local-shell](../../../docs/adr/ADR-20261120-no-local-shell.md) 로 없어졌다 |
| [ADR-20261118 / web-search-backend](ADR-20261118-web-search-backend.md) | 웹 검색 서비스는 값을 정하지 않고 Hermes 자동 선택을 유지하며 OpenAI 내장 검색은 쓰지 않는다 | Accepted |
| [ADR-20261121 / sandbox-default-policy](ADR-20261121-sandbox-default-policy.md) | 실행 공간 정책에 목록 밖 named profile 을 위한 기본 설정을 둔다 | Accepted. 운영이 켜면 목록 밖 named profile 도 공통 Docker 설정으로 격리한다 |
