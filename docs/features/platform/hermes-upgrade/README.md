# Hermes 버전 올리기

상태: 구현됨

운영 Hermes 를 새 버전으로 올릴 때 Control Plane 과 Hermes 에 설치하는 plugin 이 함께 맞춰야 하는 계약을 다룬다.

covers: `hermes/tests/hermes_contract.py`, `scripts/checks/check-hermes-contract.ts`, `backend/core/src/main/java/com/bifos/assistant/hermes/infra/HermesSessionRuns.java`, `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/LostRunRelease.java`

지금 연동 기준 버전은 `hermes/tests/hermes_contract.py` 의 `HERMES_VERSION` 과 `HERMES_COMMIT` 이 갖는다.
버전마다 달라지는 Hermes 의 동작은 [`hermes/docs/contract/upgrade.md`](../../../../hermes/docs/contract/upgrade.md#hermes-를-올릴-때) 의 "Hermes 를 올릴 때" 가 갖는다.
지금 버전에서 실행을 조회하고 잃은 실행을 해제하는 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

v0.23.2 로 올리는 변경의 요구와 결정은 스펙 [`hermes-upgrade/spec.md`](spec.md), 구조는 설계 [`hermes-upgrade/design.md`](design.md)가 갖는다.
연동 기준은 v1.0.8 이다. v0.23.2 전환 때 답 왕복과 배포 검사를 통과했고 이전 버전 전용 조회와 승인 검사 예외를 제거했다. v1.0.8 의 연동 계약과 SSE 표본은 공식 소스로 대조했다.

## 올리는 순서

1. `node scripts/checks/check-hermes-contract.ts <tag>` 로 새 버전의 소스를 계약 테스트에 넣어 실패 목록을 얻는다.
2. 실패마다 Control Plane, plugin, 계약 문서 가운데 무엇을 고칠지 정하고, 버전을 올리는 PR 에서 함께 고친다. 앞 버전을 위한 길은 남기지 않고 Hermes, plugin, Control Plane 을 짝을 맞춰 배포한다([rule-66](../../../code-rules/rule-66.md)).
3. 이미지 빌드, 복제 데이터 리허설, 운영 적용과 되돌리기는 `fos-home-infra` 가 갖는다.
4. 적용한 뒤 실제 실행을 왕복시켜 보고, 기준 버전과 계약 문서를 새 버전으로 고친다.
