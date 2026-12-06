# Control Plane API 계약

상태: 일부 구현

covers: `docs/features/platform/api-contracts/spec.md`

Control Plane API 를 저장소 최상위 `contracts/` 의 OpenAPI 스펙으로 두고, 백엔드와 웹이 그 스펙에서 타입을 만들어 쓰는 기능이다.

요구와 결정은 스펙 [`api-contracts/spec.md`](spec.md), 구조는 설계 [`api-contracts/design.md`](design.md), 장기 결정은 [ADR-20261204 / api-contracts](../../../adr/ADR-20261204-api-contracts.md) 가 갖는다.

## 지금 동작

- 계약 1.0.0 이 `contracts/control-plane/` 에 있고, 경로와 메서드, 오류 code 목록을 백엔드 테스트(`ContractPathsTest`, `ErrorCodeContractTest`)가 코드와 대조한다.
- CI 의 `quality` 잡이 Redocly lint 를 경고까지 실패로 돌리고, `unit` 잡이 변경 조각을 검사한다(`scripts/contracts/changes.ts check`).
- main 에 `contracts/changes/` 조각이 들어오면 `contract-version` workflow 가 버전 PR 을 열거나 고친다. App 토큰이 없으면 workflow 가 실패하고 조각은 main 에 남는다.
- 서버는 API 문서와 Swagger UI 를 내지 않는다.
- 아직 없는 것: 응답 검사, 웹 타입 생성, Java record 생성. 응답 모양이 빈 곳(`{}`)은 영역 PR 이 채운다.
