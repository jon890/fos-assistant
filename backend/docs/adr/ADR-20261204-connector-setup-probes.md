## ADR-20261204 / connector-setup-probes: 연결 확인과 입력 선택지에는 승인 없는 읽기 도구만 쓴다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-043](archive/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md)

### 결정

입력 선택지와 연결 확인에 플러그인 도구를 쓰려면 그 도구를 선언하고 승인 없이 읽을 수 있는 정책을 갖춰야 한다. Control Plane 은 선언과 정책을 검사한 뒤 대시보드에 호출을 맡긴다. 연결에 따라 원격 서버의 도구 목록으로 연결을 확인하는 경로도 있다. 확인 오류는 공통 계약으로 다루며, 승인한 실행의 오류를 전달하는 규칙은 [ADR-092](../../../docs/adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)가 정한다.

### 이유와 결과

모델에게 확인을 맡기면 호출 여부와 입력이 달라질 수 있고 비용도 든다. 연결 화면에서 선언된 도구를 직접 부르면 확인이 재현 가능하다. 선택지를 불러오거나 입력을 검증할 때 서비스의 데이터를 바꾸지 않도록 호출할 도구를 제한한다.

[도구 정책 검사](../../core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorToolPolicies.java)와 [연결 확인](../../core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorVerifier.java)이 현재 코드다.
