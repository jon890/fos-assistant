# hermes ADR 목록

Hermes 에 설치하는 plugin 과 profile 틀(`hermes/`), 그리고 여러 플러그인에 걸친 플러그인 규칙이 지키는 결정이다.
플러그인 하나에만 속한 결정은 그 플러그인의 `docs/adr/` 에 있다. 커리어는 [`connectors/career/docs/adr/INDEX.md`](../../../connectors/career/docs/adr/INDEX.md) 다.
여러 모듈에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-088](ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md) | 대시보드 plugin 은 Hermes 의 인증 함수를 바꿔 끼우고, 기대는 Hermes 내부를 계약 테스트로 확인한다 | Accepted |
| [ADR-20261008 / execute-code-unattended](ADR-20261008-execute-code-unattended.md) | Docker 실행 공간 안의 코드와 셸은 Hermes 승인을 기다리지 않는다 | Accepted. 실행 공간 밖의 위험한 동작은 `fos-ctx` 가 막는다 |
