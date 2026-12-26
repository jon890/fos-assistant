## ADR-20261204 / connector-generic-connection: Control Plane 은 서비스를 모르고, 플러그인 선언만 읽어 연결한다

**무엇을 입력받고 어떤 도구로 확인하는지는 플러그인이 선언한다. Control Plane 은 그 선언을 읽어 등록, 확인, 해제를 같은 흐름으로 처리한다.**

## 왜

서비스마다 입력 검증과 접속 코드를 Control Plane 에 두면 플러그인을 하나 더할 때마다 Control Plane 도 고치고 배포해야 한다.
선언을 읽게 하면 새 플러그인은 설치 묶음만 배포해도 연결 화면에 나온다.

연결 확인도 서버가 선언된 도구를 직접 부른다. 모델에게 맡기면 부를지와 무엇을 넣을지가 매번 달라지고 비용도 든다.

## 정한 것

- **선언의 출처**: 대시보드 plugin 이 읽어 만든 카탈로그다. Control Plane 은 받은 값을 다시 검사한다.
- **서비스의 뜻**: API 와 도구가 무엇을 하는지는 플러그인만 안다. Control Plane 코드에 서비스 이름을 두지 않는다.
- **확인과 선택지**: 연결을 확인하거나 입력 선택지를 불러올 때는 승인 없는 읽기 도구만 부른다. 연결하려다 서비스의 데이터를 바꾸지 않기 위해서다.
- **확인 도구가 없을 때**: 서버의 도구 목록을 받을 수 있는지로 확인한다.
- **특별한 요구**: 서비스 고유의 입력이나 오류가 필요하면 먼저 선언과 플러그인 도구로 풀 수 있는지 본다.

## 고르지 않은 방법

- **서비스별 코드를 Control Plane 에 둔다**: 플러그인이 늘 때마다 두 곳을 배포한다.
- **모델에게 연결 확인을 맡긴다**: 같은 연결도 확인할 때마다 다르게 불린다.

## 감수하는 점

- 선언으로 적을 수 없는 연결은 바로 붙이지 못한다. 선언의 형식과 그것을 검사하는 대시보드 plugin, Control Plane 을 먼저 고쳐야 한다.
- 확인 도구가 없는 플러그인은 서버에 붙는지만 본다. 도구를 부를 때만 값을 검사하는 서비스면 틀린 값도 연결된 것으로 보일 수 있다.
- OAuth 제공자의 로그인과 토큰 주소처럼 선언에 맡기면 비밀값이 새는 것은 대시보드 plugin 이 갖는다. 제공자를 더할 때는 코드를 고친다.

## 기록

- **날짜**: 2026-12-04
- **status**: `accepted`
- **정한 사람**: 원문에 없음
- **관련 코드**: [`ConnectorConnectionService`](../../../backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorConnectionService.java), [`ConnectorManifest`](../../../backend/core/src/main/java/com/bifos/assistant/hermes/domain/ConnectorManifest.java), [`ConnectorVerifier`](../../../backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorVerifier.java)
- **규칙과 검사**: [rule-65](../../../docs/code-rules/rule-65.md)
- **관련 결정**: [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md)
