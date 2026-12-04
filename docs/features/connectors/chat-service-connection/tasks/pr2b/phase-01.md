# Phase 01. service_connect 가 플러그인 번호와 맡는 사이트를 연결 칸 카드로 보낸다

**Execution profile**: standard

## 목표

`service_connect` 가 `url` 이나 `connector_id` 하나를 받는다. 번호로 고른 플러그인이나 주소를 맡는 플러그인은 `need: connection` 연결 칸 카드로 보낸다.
이미 연결돼 있으면(`READY`) 카드 없이 "이미 연결돼 있어요" 알림 줄과 결과로 끝낸다.

## 작업 항목

- `ServiceConnectArgs` 에 플러그인 번호 칸을 더한다. 줄의 인자 JSON 은 번호가 있을 때만 그 키를 낸다.
- `ConnectorSiteOwners` 에 번호로 찾는 길을 더한다. 카탈로그에 없으면 빈 값이다.
- `ServiceConnectRequests.connectPlugin` 을 `ServiceConnects` 가 구현한다. 같은 대화에 같은 플러그인의 열린 카드가 있으면 새 줄 없이 다시 펼치고 `then` 은 참으로만 바뀐다.
- 연결 카드 API(`HandoffConnections`)와 이름(`HandoffSiteNames`)이 이 줄의 인자에서 플러그인 번호를 읽는다.
- 연결만 부탁한 카드가 `done` 으로 닫히고 연결이 `READY` 면 알림 줄 "연결됐어요. 이제 ○○ 일을 맡겨 주세요." 를 남긴다.
- 도구 설명과 `ServiceConceptsInstructions` 가 번호로 부르는 길을 안내한다.

## 검증

`McpServiceConnectToolTest`, `ServiceConnectsTest`, `HandoffButtonsConnectTest`, `HandoffConnections` 테스트.
