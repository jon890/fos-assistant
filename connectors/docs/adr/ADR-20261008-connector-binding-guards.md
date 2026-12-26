## ADR-20261008 / connector-binding-guards: 플러그인은 에이전트 하나에만, 또는 실행 공간이 있는 곳에만 붙이라고 선언할 수 있다

**붙이는 조건이 까다로운 플러그인은 `single_binding` 과 `sandbox_required` 를 선언한다. 조건에 맞지 않으면 붙이는 순간 거절한다.**

## 왜

토스증권 Open API 는 유효한 토큰이 클라이언트마다 하나뿐이다. 새 토큰을 받으면 앞의 토큰이 바로 끊긴다.
한 연결을 두 에이전트에 붙이면 두 프로세스가 번갈아 토큰을 받아 서로의 호출을 깬다. 사용자에게는 까닭 모를 간헐 실패로 보인다.

또 그 API 의 key 에는 권한 범위가 없어 조회용으로 넣은 key 로 주문도 할 수 있다.
그런 플러그인은 셸이 실행 공간 안에서만 도는 profile 에 붙여야 한다. Gmail 처럼 이런 조건이 필요 없는 플러그인도 있어 플러그인이 스스로 고르게 했다.

## 정한 것

- **`single_binding`**: 그 연결을 에이전트 하나에만 붙인다. 바인딩의 원장을 가진 Control Plane 이 사용자 행을 잠그고 판정한다.
- **`sandbox_required`**: 실행 공간 정책에 등록된 profile 에만 붙인다. 정책 파일을 읽는 대시보드 plugin 이 판정한다.
- **다시 설치할 때**: 붙이기, 연결 확인, 반영 완료가 모두 같은 판정을 지난다. 정책에서 빠진 profile 의 바인딩은 준비 상태에서 내려가 도구가 막힌다.
- **기본값**: 둘 다 거짓이다. 선언하지 않으면 여러 에이전트에 자유롭게 붙는다.

## 고르지 않은 방법

- **문서에 권고만 적는다**: 붙이는 사람이 읽는다는 보장이 없다.
- **대시보드 plugin 이 `single_binding` 을 판정한다**: 모든 profile 을 읽어야 하고, 떼는 중인 바인딩과 겹치면 판정이 흔들린다.
- **Control Plane 이 실행 공간 등록을 판정한다**: 정책 파일은 운영이 소유하고 대시보드 plugin 만 읽는다.
- **모든 플러그인에 실행 공간을 요구한다**: 실행 공간이 없는 profile 에서 Gmail 까지 끊긴다.
- **셸이 켜진 profile 에만 조건을 건다**: 붙인 뒤에 셸을 켜는 경우를 놓친다.

## 감수하는 점

- `single_binding` 플러그인을 다른 에이전트로 옮기려면 먼저 떼야 한다. 연결을 끊을 필요는 없다.

## 기록

- **날짜**: 2026-10-08
- **status**: `accepted`
- **정한 사람**: 원문에 없음
- **관련 코드**: [`ConnectorBindingService`](../../../backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorBindingService.java), [`connector_install.py`](../../../hermes/plugins/dashboard-profile-api/connector_install.py)
- **형식과 흐름**: [플러그인 만들기](../../README.md) 의 「assistant.json」, [플러그인 연결](../../../docs/features/connectors/connector/flow.md)
