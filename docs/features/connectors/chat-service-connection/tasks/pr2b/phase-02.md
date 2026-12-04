# Phase 02. 브라우저 도구가 맡는 사이트를 거절한다

**Execution profile**: standard

## 목표

`McpBrowserTabTools` 가 열기 주소와 다루는 탭의 지금 주소를 `ConnectorSiteOwners` 로 판정한다.
맡는 플러그인이 있으면 열거나 읽지 않고 `plugin_site` 와 플러그인 번호를 주며, 연결이 없거나 쓸 수 없으면 연결 칸 카드를 `then` 참으로 직접 적는다.

## 검증

`McpBrowserTabToolsTest` 에 맡는 사이트 거절 사례를 더한다.
