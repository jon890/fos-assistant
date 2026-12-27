# Control Plane API 계약

상태: 구현됨

covers: `docs/features/platform/api-contracts/spec.md`

Control Plane API 를 저장소 최상위 `contracts/` 의 OpenAPI 스펙으로 두고, 백엔드와 웹이 그 스펙에서 타입을 만들어 쓰는 기능이다.

1단계(계약 원본, 응답 검사, 웹 타입)와 2단계(응답 record 생성)가 들어왔다.
3단계(컨트롤러 인터페이스)는 선택이고 아직 정하지 않았다.
예전 문서 경로를 운영에서 확인하는 일은 배포 뒤에 남는다.

계약을 고친 뒤 검사와 타입 생성, 버전 올리기까지의 흐름과 지금 대조하는 영역은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`api-contracts/spec.md`](spec.md), 구조는 설계 [`api-contracts/design.md`](design.md), 장기 결정은 [ADR-20261204 / api-contracts](../../../adr/ADR-20261204-api-contracts.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 계약: `contracts/control-plane/<영역>/<도메인>.yaml`, 쓰는 법은 [`contracts/README.md`](../../../../contracts/README.md)
- 변경 조각 검사: `scripts/contracts/changes.ts`
- 백엔드 대조 테스트: `ContractPathsTest`, `ErrorCodeContractTest`
