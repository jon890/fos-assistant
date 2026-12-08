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
- 기억, 브라우저, 플랫폼, 에이전트, 먼저 살펴보기 API 는 MockMvc 로 받은 응답을 계약과 대조한다. 필수 필드가 빠지거나 타입과 null 허용이 다르면 실패하고, 계약에 없는 필드는 경고로 남긴다. 브라우저 화면의 SSE 는 이벤트 이름으로, 알림 SSE 는 본문의 `type` 으로 스키마를 고른다.
- 웹은 개발 서버, 빌드, 타입 검사, Node 테스트 전에 계약 타입을 공용 웹 패키지에 만든다. 앱으로 가져오는 기존 경로에서도 같은 타입을 쓴다.
- 기억, 브라우저, 플랫폼, 에이전트, 먼저 살펴보기 API 를 중계하는 웹 라우트와 JSON 및 SSE 를 읽는 코드가 생성 타입을 쓴다.
- 관리자 모델 화면의 카탈로그 조회와 갱신, 모델 숨김, 그룹 모델 단계 조회는 MockMvc 로 응답을 대조하고 웹에서 생성 타입을 쓴다.
- 나머지 영역의 응답 검사와 웹 타입 연결, Java record 생성은 이후 PR 에서 진행한다.
