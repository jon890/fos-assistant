## ADR-20261204 / connector-generic-connection: Control Plane 은 플러그인 연결을 공통 흐름으로 처리한다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-043](archive/ADR-043-커넥터는-plugin-의-connector-json-으로-선언하고-control-plane-은-범용-흐름만-갖는다.md)

### 결정

플러그인별 입력, 확인 도구, 정책은 [플러그인 형식 ADR](../../../hermes/docs/adr/ADR-20261026-plugin-standard-format.md)에 따라 선언한다. Control Plane 은 대시보드 카탈로그가 준 선언을 읽어 사용자별 연결을 등록하고 확인하고 해제한다. 서비스별 API와 도구의 의미는 플러그인 쪽에서 다룬다. 원격 연결의 중계에는 운영 카탈로그가 준 주소와 헤더 틀을 쓴다. OAuth 제공자 호출과 연결 비밀값의 보관은 각각 [플러그인 OAuth ADR](../../../docs/adr/ADR-20261120-connector-oauth.md), [연결 비밀값 ADR](../../../docs/adr/ADR-20261202-connector-secrets.md)이 정한다.

### 이유와 결과

서비스별 접속과 입력 검증을 Control Plane 에 넣으면 플러그인을 추가할 때마다 Control Plane 도 배포해야 한다. 카탈로그로 연결 흐름을 구동하면 공통 계약 안에서 플러그인을 추가할 수 있다. 서비스 고유 입력이나 오류 처리가 필요하면 먼저 선언과 플러그인 도구에서 지원할 수 있는지 본다.

[연결 서비스](../../core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java)와 [카탈로그 항목](../../core/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorManifest.java)이 현재 코드다.
