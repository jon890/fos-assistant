# Phase 03. service_connect 도구의 사이트 연결

**Execution profile**: standard

## 목표

새 MCP 도구 `service_connect(url, then)` 가 공개 웹 주소를 받아, 플러그인이 맡지 않는 사이트면 그 실행의 탭으로 열고, 로그인 화면이면 Control Plane 동작 `service_connect` 줄에 `LOGIN` 넘기기를 적어 기존 로그인 카드를 띄운다.

**범위 외**: `connector_id` 인자와 플러그인 연결 칸 카드(PR2 후반), 연결 끝 알림(phase 4), 지침과 묶음(phase 5).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ12

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 "PR2 연결 도구" 전반, "PR2 맡는 사이트" 의 판정, 설계 DECISION8, DECISION13

- 층 순서는 `hermes` < `browser` < `chat` < `mcp` < `connector` 다. `mcp` 는 포트를 두고 `connector` 가 구현한다. 본보기는 `mcp/application/port/BrowserLoginRequests.java` 와 그 구현 `connector/action/application/BrowserLoginRequester.java` 다.
- 도구 결과의 모양과 실패 글은 `mcp/application/McpBrowserTabTools.java` 의 `open` 을 따른다(`McpToolService.success`, `jsonFailure`, `ToolFailureText`). 스위치와 켜기는 `BrowserToolAccess`, 도구 줄의 사이트는 `BrowserToolSites.record`, 브라우저 카드의 탭은 `BrowserRunFrames.record` 다.
- 분기는 `mcp/presentation/McpController.java`(500줄 상한에 닿음)에 줄을 늘리지 않게 `McpBrowserTabCalls` 쪽 분기에 더한다. 도구 목록은 `McpToolCatalog` 이다.
- 로그인 화면 판정은 `browser/login/application/LoginPages.asksLogin` 이고, 막 연 탭은 아직 읽히지 않을 수 있어 `BrowserLoginDriver` 의 판정 대기(`await`)를 쓰는 새 공개 메서드가 필요하다.
- 동작 줄은 `ControlPlaneActions` 의 정책 표에 `SERVICE_CONNECT = "service_connect"`(READ, NONE, "서비스 연결")를 더하고, 인자 `{"site": ..., "then": ...}` 를 `ConnectorActionBodies.sealArgs` 로 암호화해 둔다(설계 DECISION2).
- 사이트 이름은 `LoginSites.site(host)` 와 `LoginSites.name(site)` 로 정한다. 모델 글로 정하지 않는다(스펙 DECISION30).

## 의도 메모

- 판정과 탭 열기, 줄 쓰기를 `connector` 의 `ServiceConnects` 한곳에 두고 사용자와 사이트 단위 잠금 아래에서 돈다. 탭 열기가 실패하면 잠금만 풀려 다시 부탁할 수 있다. 여러 Control Plane 이 같은 사용자를 동시에 처리하지 않으므로 JVM 잠금으로 둔다.
- 열린 줄 찾기: 그 사용자의 열린 `service_connect` 넘기기를 읽어 인자의 `site` 로 맞춘다(인자가 암호문이라 쿼리로 고르지 않는다). 있으면 새 탭을 열지 않고, `then` 이 참으로 바뀔 때만 행 잠금 아래에서 인자와 `args_sha256` 을 고친 뒤 `ConnectorActionChanged` 를 낸다. `then` 은 참에서 거짓으로 돌아가지 않는다.
- 중복 키는 `fos-control-plane:service_connect:<user>:<origin>:<site>` 의 SHA-256 이다. 같은 실행이 닫힌 뒤 다시 부르면 `closed` 다.
- 열린 뒤 옮겨 간 주소도 공개 웹 주소와 맡는 사이트 판정을 다시 지나야 한다. 지나지 못하면 그 탭을 닫고 까닭을 준다.
- 로그인 화면이 아니면 `not_login_page` 와 탭 번호를 준다. 같은 사용자, 실행, 탭을 연결 탭으로 메모리에 적고(상한 있는 LRU), 그 탭에서 브라우저 도구의 자동 로그인 신호가 나면 `BrowserLoginRequester` 가 `browser_login` 대신 그 `then` 을 이어받은 `service_connect` 줄을 적는다. 실행 번호가 같아야 쓰므로 실행이 끝난 뒤의 항목은 쓰이지 않고 LRU 가 밀어낸다.
- 저장한 로그인 재시도(`BrowserRelogin.attempt`)는 줄 쓰기 전에 그대로 돈다. 마치면 줄 없이 `relogged` 와 알림 줄 "저장한 로그인으로 ○○에 다시 로그인했어요." 다. `then` 이 거짓이면 phase 4 의 연결 알림 줄도 같은 자리에서 남긴다(phase 4 가 도우미를 만든다. 이 phase 는 `then` 을 결과에 넣어 둔다).
- 맡는 사이트 판정 포트 `ConnectorSiteOwners.owner(user, url)` 는 카탈로그(`ConnectorCatalogCache`)의 `ownedSites` 와 `LoginSites.belongs` 로 맡는 플러그인을 찾고, 그 사용자의 정책 사용 가능 여부(`ConnectorSummary.available` 를 만드는 기존 판정)와 연결 상태를 붙인다. 관리자가 끈 플러그인이면 `plugin_disabled` 와 알림 줄 "관리자가 이 서비스를 쓰지 않게 해 두었어요", 쓸 수 있으면 `plugin_site` 와 플러그인 번호, 연결 상태, 연결 화면 주소(`connector_list` 의 `link` 와 같은 값)다. 브라우저를 열지 않는다.
- 관리자 차단(`BrowserSiteBlocks.forUser`)은 기존 탭 열기와 같은 경계로 본다. 소유 판정 뒤 탭을 열기 전과 옮겨 간 주소에서 보고, 막혔으면 `blocked_site` 다(옮겨 간 뒤면 탭을 닫는다).
- 카탈로그를 읽지 못하면(`ConnectorCatalogCache` 의 예외) 맡는 사이트인지 알 수 없으므로 열지 않고 `unavailable` 이다. 장애 중에 맡는 사이트가 브라우저로 열리지 않게 닫는 쪽으로 틀린다.
- 같은 사이트의 열린 카드를 다시 쓸 때는 `then` 이 바뀌지 않아도 늘 `ConnectorActionChanged` 를 낸다. 웹이 그 사건으로 그 카드를 옮겨 펼치는지 `web/src/components/chat/use-conversation-handoffs.tsx` 에서 확인하고, 알림으로 들어온 카드만 펼친다면 변경 사건의 카드도 펼치게 고친다.
- 인자 해시를 바꾸는 메서드가 `ConnectorAction` 에 없으면 더한다(`args_sha256` 과 봉인한 인자를 함께 바꾼다).
- `LoginSites.site` 가 빈 값이면(IP, 공개 접미사 밖) 호스트를 사이트로 쓴다. `BrowserRelogin` 과 같다.
- 연결 탭 메모리는 그 탭으로 줄을 적거나 연결을 마치면 지운다. 연결 탭에서 뒤늦게 난 로그인 신호로 줄을 적을 때도 그때 탭의 호스트로 맡는 사이트와 관리자 차단을 다시 보고, 같은 사용자와 사이트 잠금과 같은 중복 키를 쓴다.
- 도구 인자에는 값이 없다. 결과와 로그에 아이디와 비밀번호가 없다(REQ12).

## 작업 항목

### 1. `mcp` 포트와 도구

- `mcp/application/port/ConnectorSiteOwners.java`: `Optional<SiteOwner> owner(CurrentUser user, String url)`.
- `mcp/application/dto/SiteOwner.java`: `connectorId`, `title`, `available`, `connected`(연결 상태 이름), `link`.
- `mcp/application/port/ServiceConnectRequests.java`: `Map<String, Object> connect(CurrentUser user, Long originExecutionId, String url, boolean then, boolean start)`. 상태 상수 `login_requested`, `not_login_page`, `relogged`, `closed`, `no_conversation`, `browser_stopped`, `plugin_site`, `plugin_disabled`, `invalid_url`, `blocked_site`, `unavailable`.
- `mcp/application/McpServiceConnectTool.java`: 인자 검사(`url` 필수, 2000자 이하, `then` 불리언 생략 시 거짓, 다른 키 없음), 주소 검사(`BrowserTabControl.requireWebAddress`), 소유 판정, 스위치(`BrowserAgentControl.status`, `BrowserToolAccess.refusal`), 포트 호출, `ApiException` 의 `BROWSER_CAPACITY`, `BROWSER_HUMAN_HELD` 처리, 탭을 열었으면 `BrowserToolSites.record` 와 `BrowserRunFrames.record`. 상태마다 모델이 할 다음 일을 글로 준다. 설명(`definition`)은 phase 5 의 지침과 맞춘다.
- `McpToolCatalog` 에 정의, `McpBrowserTabCalls`(와 그 분기)에 호출.

### 2. `browser`

- `BrowserLoginDriver.settle(Long userId, String tab)`: 막 연 탭이 판정이 이어질 때까지 기다려 `Optional<LoginForm>` 을 준다.
- `LoginPages.judge(Long userId, String tab)`: 기다린 판정으로 `{host, url, asks}` 를 주는 새 dto. 던지지 않는다.

### 3. `connector`

- `connector/action/application/ServiceConnects.java`(`ServiceConnectRequests` 구현): 위 의도 메모의 차례.
- `connector/action/application/CatalogSiteOwners.java`(`ConnectorSiteOwners` 구현).
- `BrowserLoginRequester`: 줄 쓰기를 도구 이름과 인자를 받는 공용 메서드로 나누고, 연결 탭이면 `service_connect` 줄을 적는다.
- `ControlPlaneActions`: `SERVICE_CONNECT` 정책, 화면 이름, 카드 숨김 칸(`site`, `then`).
- `ConnectorHandoffRepository`(또는 `ConnectorActionRepository`): 사용자와 도구 이름으로 열린 넘기기 줄을 고르는 쿼리, 행 잠금 읽기가 없으면 더한다.
- `connector/action/domain/ServiceConnectArgs.java`: 인자 JSON 읽기와 쓰기(`site`, `then`).
- 맡긴 일 카드(`DelegatedTaskCards`)가 `service_connect` 줄을 맡긴 일로 세는지 테스트로 확인하고, 세면 Control Plane 의 `service_connect` 줄을 빼게 고친다(스펙 REQ1 의 "맡긴 일 N건에 세지 않는다").

### 4. 테스트

- `backend/src/test/java/com/bifos/assistant/mcp/McpServiceConnectToolTest.java` 신규: 인자 오류, 내부 주소 거절, 맡는 사이트면 브라우저를 열지 않고 `plugin_site`(번호, 상태, 주소), 관리자가 끈 플러그인이면 `plugin_disabled` 와 알림 줄, 스위치 꺼짐, 탭을 열면 도구 줄 사이트와 카드 탭을 적음, 결과에 비밀값 없음.
- `backend/src/test/java/com/bifos/assistant/connector/action/application/ServiceConnectsTest.java` 신규: 로그인 화면이면 `service_connect` 줄과 `LOGIN` 넘기기, 인자 `site`, `then` 이 암호문으로 저장, 알림 한 건. 로그인 화면이 아니면 `not_login_page` 와 탭, 줄 없음. 옮겨 간 주소가 맡는 사이트면 탭을 닫고 `plugin_site`. 같은 사이트의 열린 카드가 있으면 새 탭 없이 같은 넘기기 번호, `then` 참으로만 갱신과 변경 사건. 같은 실행이 닫힌 뒤 다시 부르면 `closed`, 새 실행이면 새 줄. 탭 열기 실패 뒤 다시 부르면 다시 연다. 저장한 로그인 재시도를 마치면 줄 없이 `relogged`. 관리자가 막은 사이트(처음 주소와 옮겨 간 주소)는 `blocked_site`. 카탈로그를 읽지 못하면 탭을 열지 않고 `unavailable`. 로그를 잡아 합성 아이디와 비밀번호가 없는지 본다.
- `BrowserLoginRequesterTest`: 연결 탭의 자동 로그인 신호가 `then` 을 이어받은 `service_connect` 줄을 적음, 다른 실행이면 `browser_login`.
- `CatalogSiteOwnersTest` 신규: 적은 호스트와 그 아래 호스트만 맡음(`google.com` 은 `mail.google.com` 이 맡지 않음), 정책과 연결 상태.
- `McpToolCatalogTest`: 목록에 `service_connect`.

## 검증

```bash
cd backend && ./gradlew test --tests '*McpServiceConnectToolTest' --tests '*ServiceConnectsTest' --tests '*BrowserLoginRequesterTest' --tests '*CatalogSiteOwnersTest' --tests '*McpToolCatalogTest' --tests '*LoginPagesTest' --tests '*McpBrowserTabToolsTest'
cd backend && ./gradlew archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/ConnectorSiteOwners.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/ServiceConnectRequests.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/dto/SiteOwner.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpServiceConnectTool.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginPage.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ServiceConnects.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/CatalogSiteOwners.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ServiceConnectTabs.java` | 신규 (연결 탭 기억) |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 (열린 연결 줄, 넘긴 시각 갱신) |
| `web/src/lib/handoff.ts` | 수정 (다시 펼칠 카드 열쇠) |
| `web/test/unit/handoff.test.ts` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ControlPlaneActions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ServiceConnectArgs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 (인자 바꾸기) |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpServiceConnectToolTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/ServiceConnectsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/connection/application/CatalogSiteOwnersTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
