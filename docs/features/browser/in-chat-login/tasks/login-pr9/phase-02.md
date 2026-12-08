# Phase 02. 로그인 화면에서 비서 도구 거절

**Execution profile**: standard

## 목표

비서의 화면 조작(`browser_page_act` 의 누르기, 글자 넣기, 고르기와 `browser_page_click`)을 로그인 화면에서 거절하고, OAuth 승인 주소를 열거나 그리로 옮겨 가는 링크를 거절한다. 판단이 실패하면 조작하지 않는다.

**범위 외**: 알림 도구와 옛 신호 지우기(phase 03). 지킬 탭(로그인 탭, 계정 로그인 탭, 끝 확인 탭)은 지금도 탭 목록에 없어 `unknown_tab` 으로 막히므로 손대지 않는다.

## 컨텍스트

**요구사항**: REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서 도구 거절", 설계 DECISION44, 스펙 DECISION65 의 2026-12-04 개정

- 조작 도구는 `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` 의 `act` 와 `click` 이다. `act` 는 `readPage` 로 읽은 뒤 `McpBrowserActPlan.refusal` 을 보고 `purchase.act` 나 `McpBrowserActPlan.execute` 로 간다. `click` 은 `acts.click(userId, tabId, ref, owned)` 를 부르고, `owned` 가 참인 주소(탭 주소와 링크 목적지)는 누르지 않고 `OWNED_SITE` 로 끝난다.
- 열기는 같은 파일의 `open` 이다.
- `mcp/application` 은 클래스 30개로 상한이다. 새 클래스는 `mcp/browser/application`(지금 8개)에 둔다.
- phase 01 의 `LoginPages.screen` 과 `BrowserLoginRequests.waiting`, `OAuthRequests.authorize` 를 쓴다.
- 루트 실행은 `caller.originExecution().treeRootId()` 다.

## 의도 메모

- 거절은 도구 결과의 실패(`McpToolService.jsonFailure`)로 낸다. 그 도구 호출의 실행 사건에 지금처럼 남는다. 따로 기록하지 않는다.
- 구매 탭 허락(`purchase.act`)도 거절 뒤에 둔다. 조작이 승인 카드 없이 도는 마지막 경계라 길을 나누지 않는다.
- `browser_page_click` 의 링크 목적지는 `acts.click` 안에서만 보인다. `owned` 술어를 감싸 OAuth 주소면 표시를 남기고 참을 돌려, 결과가 `OWNED_SITE` 이고 표시가 있으면 OAuth 거절로 바꾼다. `BrowserPageActs` 는 고치지 않는다.
- `browser_page_act` 의 링크 누르기는 읽은 화면의 요소 `href`(`PageRead.HREF`)로 미리 본다.

## 검토 반영

- `service_connect(url)` 도 탭을 연다. `McpServiceConnectTool.connect` 에서 공개 웹 주소 확인 뒤 OAuth 승인 주소면 열지 않는다. 테스트를 더한다.
- 링크로 OAuth 주소에 가는 거절은 도구 수준 통합 사례로 본다. 판단이 로그인 화면 아님인 화면에서 승인 주소로 가는 `free_click` 링크를 `browser_page_click` 과 `browser_page_act` 로 누르면 둘 다 거절되고 `Page.navigate` 가 가지 않는다.
- `FakeCdpTargets` 는 화면 요약 식(`"op":"digest"`)을 `commands` 에 쌓지 않는다. 쌓으면 기존 `commands).isEmpty()` 사례가 깨진다.
- 바꿀 수 있는 판단 대역은 `IntegrationTestIsolation` 에서 테스트마다 되돌린다.
- 거절이 실행 사건에 남는 것은 도구 결과를 적는 기존 경로(fos-ctx 의 도구 결과 기록, `hermes/tests/test_fos_ctx_run_trace.py`)이고 이 PR 이 바꾸지 않는다.

## 작업 항목

### 1. 거절 판정

`backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java` (`@Service`)

- 의존: `LoginPages`, `BrowserLoginRequests`.
- `Optional<Map<String, Object>> refusal(McpCaller caller, String tabId)`: 조작 전에 부른다.
  1. `requests.waiting(userId, tabId)` 면 로그인 화면 거절.
  2. `pages.screen(userId, origin.id(), origin.treeRootId(), tabId)` 의 판정이 `LOGIN` 이면 로그인 화면 거절, `NOT_LOGIN` 이면 빈 값, 나머지(`FAILED`, `LIMIT`, `UNREADABLE`)는 확인 못 함 거절.
  3. `BROWSER_HUMAN_HELD` 는 던진다. 부르는 쪽이 지금 사람 쥠 글로 바꾼다.
- 거절 글은 상수로 둔다.
  - 로그인 화면: status `login_screen`, "로그인 화면이라 누르거나 글자를 넣지 않았다. 간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 않는다. browser_login_needed 로 이 탭을 알린다."
  - 확인 못 함: status `login_check_failed`, "이 화면이 로그인 화면인지 확인하지 못해 하지 않았다. 잠시 뒤 다시 하고, 로그인 화면이면 browser_login_needed 로 알린다."
  - OAuth: status `login_screen` 과 같은 글. 승인 주소를 직접 열지 말라는 한 문장을 덧붙인다.
- `Optional<Map<String, Object>> oauth(String url)`: `OAuthRequests.authorize(url)` 면 OAuth 거절.
- 다음 할 일 안내는 `ToolFailureText.alternative(status, "browser_login_needed 로 그 탭을 알린다")` 다.

### 2. 도구에 붙인다

`McpBrowserTabTools`

- `act`: `readPage` 와 `McpBrowserActPlan.refusal` 뒤, 구매 허락 앞에서 `guard.refusal(caller, tabId)` 를 본다. 누르기 단계의 요소에 `href` 가 있고 `OAuthRequests.authorize` 면 거절한다(`McpBrowserActPlan` 에 정적 메서드로 둔다).
- `click`: `ready` 뒤, `acts.click` 앞에서 `guard.refusal` 을 본다. `owned` 술어를 OAuth 표시로 감싼다.
- `open`: 공개 웹 주소 확인 뒤 `guard.oauth(url)` 를 본다.
- `ApiException(BROWSER_HUMAN_HELD)` 는 지금 `humanHeld("하지 않았다")` 처럼 바꾼다.
- `McpBrowserTabTools` 는 476줄이라 상한(500줄)에 가깝다. 거절 글과 판단은 `LoginScreenGuard` 에, 링크 단계 판정은 `McpBrowserActPlan` 에 두고 이 파일에는 부르는 줄만 더한다.
- 생성자 인자가 하나 늘어난다. 이 phase 에서는 `loginSignal` 을 아직 지우지 않는다(phase 03).

### 3. 테스트

- `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuardTest.java`: 열린 넘기기의 멈춘 탭은 판단 없이 거절, 판단 `LOGIN` 거절, `NOT_LOGIN` 통과, `FAILED`, `LIMIT`, `UNREADABLE` 은 확인 못 함 거절, OAuth 주소 거절과 보통 주소 통과.
- core 의 도구 단위 테스트(`McpBrowserPageReadTest`, `McpBrowserActGrantTest`, `PageReadSurrogateTest`, `McpBrowserReloginReadTest`)는 생성자 인자를 맞추고, 거절이 통과하는 대역을 준다. act 거절 사례 하나(로그인 화면이면 `acts.act` 를 부르지 않음)를 더한다.
- app 통합 테스트(`backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java`, `MovedOnLoginFlowTest`, `McpMemoryToolTest`, `BrowserGuideApiTest`, `McpBrowserPurposeStepsTest` 가운데 조작을 부르는 것)는 판단이 Hermes 판단 실행을 지나 실패하므로 조작이 거절된다. 대역을 둔다.
  - `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/FakeCdpTargets.java` 에 화면 요약 식(`"op":"digest"` 가 든 식)의 답 칸을 더한다. 없으면 기본 요약(최상위, 빈 글과 요소, 읽은 주소)을 돌려준다.
  - 판단 답은 `IntegrationTestDoubles` 에 바꿀 수 있는 `LoginJudgeRuns` 대역을 두는 방법을 먼저 본다. 기본은 진짜 구현에 넘겨 지금 테스트가 그대로 돌고, 조작 테스트만 "로그인 화면 아님" 답을 넣는다. 다른 카드 흐름 테스트가 영향을 받으면 이 방법 대신 그 테스트 클래스 안에서만 `LoginPages.screen` 을 대역으로 바꾸는 방법을 쓰고 까닭을 커밋 메시지에 적는다.
  - `McpBrowserTabToolsTest` 에 통합 사례를 더한다. 판단이 로그인 화면이라 하면 `browser_page_click` 과 `browser_page_act` 가 `login_screen` 으로 거절되고 CDP 명령이 가지 않는다. `browser_tab_open` 에 `response_type` 과 `client_id` 가 든 주소를 주면 탭을 열지 않는다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*LoginScreenGuardTest' --tests '*McpBrowserPageReadTest' --tests '*McpBrowserActGrantTest' --tests '*PageReadSurrogateTest' --tests '*McpBrowserReloginReadTest'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*McpBrowserTabToolsTest' --tests '*MovedOnLoginFlowTest' --tests '*McpMemoryToolTest' --tests '*BrowserGuideApiTest' --tests '*McpBrowserPurposeStepsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 (거절 붙이기) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 (OAuth 링크 단계) |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuardTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActGrantTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/PageReadSurrogateTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserReloginReadTest.java` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/FakeCdpTargets.java` | 수정 (화면 요약 답) |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/IntegrationTestDoubles.java` | 수정 (판단 실행 대역) |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/IntegrationTestIsolation.java` | 수정 (대역 되돌리기) |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/SwitchableLoginJudgeRuns.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpServiceConnectToolTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpServiceConnectTool.java` | 수정 (OAuth 주소) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserPurposeStepsTest.java` | 수정 (판단 대역, 깨지면) |
| `backend/app/src/test/java/com/bifos/assistant/orchestration/MovedOnLoginFlowTest.java` | 수정 (판단 대역, 깨지면) |
