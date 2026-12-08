# Phase 03. 로그인 알림 도구와 옛 비밀번호 칸 신호 지우기

**Execution profile**: standard

## 목표

비서가 부르는 MCP 도구 `browser_login_needed` 를 더하고, 읽기, 사진, 조작 결과에 숨어 있던 비밀번호 칸 신호와 계정 로그인 호스트 목록을 지운다. 사이트 연결 도구의 로그인 화면 판정도 모델 판단으로 바꾼다.

**범위 외**: 바로 로그인 차례와 제공자 흐름(PR9b). 카드 화면(웹)은 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ25

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서의 로그인 알림", 설계 DECISION43, 스펙 DECISION69, DECISION76

- 비슷한 도구: `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpServiceConnectTool.java`(정의 `definition()`, 결과 `answer`). 목록은 `mcp/application/McpToolCatalog.java` 가, 호출 분기는 `mcp/presentation/McpController.java` 와 `mcp/presentation/McpBrowserTabCalls.java` 가 갖는다.
- 옛 신호: `mcp/browser/application/BrowserLoginSignal.java`, `mcp/browser/application/dto/LoginSignal.java`, `McpBrowserActPlan.login`, `McpBrowserTabTools.readPage` 의 신호 줄, `LoginPages.asks`, `LoginPages.asksLogin`, `LoginPages.accountLogin`, `LoginSites.ACCOUNT_LOGIN`, `LoginSites.accountLogin`, `LoginPage.asksLogin`.
- `LoginPages.asks` 를 쓰는 곳은 `BrowserLoginWork.workPage` 와 `ServiceConnects.open`(`asksLogin`) 이다.
- `LoginForm.step` 은 지우지 않는다. 카드 흐름(`BrowserLoginDriver`, `LoginFill`, `LoginCards`)이 판단 전 기본 카드를 만드는 데 쓴다. 설계의 "LoginForm.step 을 지운다" 줄은 phase 04 가 고친다.
- 도구 이름을 더하면 `test/repo/tool-label-coverage.test.ts` 가 웹의 이름표(`web/packages/shared/src/lib/tool-label.ts`, `tool-kind.ts`)를 요구한다. 작은 연결이라 이 PR 에 넣는다.
- 모델 지시문을 바꾸므로 PR 에 `검사:전체` 라벨을 붙인다(설계 "PR8, PR9 나눔과 다른 문서" 표).

## 의도 메모

- 인자 이름은 다른 브라우저 도구와 같게 `tab_id` 다. 설계의 `{tab}` 표기는 phase 04 가 고친다.
- 먼저 살펴보기 트리에서도 받는다(`McpBrowserTabCalls.NAMES` 에 넣는다). 옛 신호가 그 트리의 읽기에서도 카드를 냈으므로 동작을 줄이지 않는다.
- 판단이 실패하거나 상한이면 카드를 낸다. 비서가 이미 로그인이 필요하다고 봤고, 카드는 자기 판단을 다시 해 실패하면 큰 "화면에서 직접 할게요" 단추를 보인다(스펙 DECISION76). 값을 넣는 일은 카드 흐름의 경계가 막는다.
- 결과에 화면 글을 넣지 않는다. 비서는 이미 그 탭을 읽었다.

## 검토 반영

- 카드를 띄웠을 때의 status 는 설계대로 `login_required` 다. 화면 글은 넣지 않되, 화면에서 본 근거를 한 문장 덧붙여 알리라는 안내는 남긴다(2026-12-05 사용자 지시).
- 생성자에서 `loginSignal` 을 빼면 `McpBrowserActGrantTest`, `PageReadSurrogateTest`, `McpBrowserPageReadTest` 를 고친다.

## 작업 항목

### 1. 알림 도구

`backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java` (`@Service`, `NAME = "browser_login_needed"`)

- 인자 `{tab_id}` 하나(문자열, 1자부터 64자). 다른 키나 모양이 틀리면 인자 오류.
- 순서:
  1. 대화 없는 실행이면 `no_conversation` 실패.
  2. 스위치(`BrowserAgentControl.status`)가 꺼졌으면 `access.refusal`. 차례(`access.turn`)를 청한다. 브라우저를 켜지 않는다.
  3. 탭이 `BrowserTabControl.list(userId, caller.browserTabScope())` 에 없으면 `unknown_tab` 실패(꺼졌으면 `browser_stopped`).
  4. `requests.existing(...)` 가 `REQUESTED` 면 "이미 띄운 로그인 카드가 열려 있다" 성공, `CLOSED` 면 실패.
  5. `LoginPages.screen(...)`: `https` 가 아니면 `not_https` 실패(사용자에게 알림). `NOT_LOGIN` 이면 성공 `{"status":"not_login"}` 과 "로그인 화면이 아니라 카드를 띄우지 않았다. 화면을 다시 읽고 이어 간다". `UNREADABLE` 이면 `unavailable`.
  6. 그 밖은 `requests.requestLogin(...)`. 빈 결과면 한 번 더 부른다(옛 신호의 겹친 호출 처리와 같다). 결과별 글: `RELOGGED` 는 "저장한 로그인으로 다시 로그인했다. 같은 탭을 다시 읽고 이어 간다", `REFRESHED` 는 "탭을 새로 고쳤다. 다시 읽어 로그인됐는지 본다", `REQUESTED` 는 옛 `BrowserLoginSignal.WAIT` 와 같은 뜻의 기다림 글, `CLOSED`, `NO_CONVERSATION`, 실패는 사용자에게 "내 브라우저" 에서 로그인해 달라고 알리는 실패.
  7. 도구 줄의 사이트는 `BrowserToolSites.record` 로 남긴다.
- `BROWSER_HUMAN_HELD` 는 사람 쥠 실패.
- `definition()`: 설명에 "읽은 화면에 로그인이 필요하면 간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 말고 이 도구로 그 tab_id 를 알린다. 로그인 화면이 아니면 not_login 이고 카드를 띄우지 않는다" 를 넣는다.

### 2. 도구 등록

- `McpToolCatalog`: 정의 목록에 더한다.
- `McpBrowserTabCalls`: 인자 확인과 `NAMES` 에 더한다.
- `McpController`: 분기에 더한다. 파일이 줄 상한(500줄)에 닿아 있어 새 줄을 늘리지 않고 `TURN_WAIT` 항목이 있는 줄에 이어 붙이거나, 브라우저 분기 묶음을 `McpBrowserTabCalls` 쪽 메서드로 옮겨 줄을 줄인다.
- `runtime/domain/WithheldToolContent.java` 의 `BROWSER_TOOLS` 에 더한다.
- `web/packages/shared/src/lib/tool-label.ts`, `tool-kind.ts` 에 이름표("로그인이 필요하다고 알렸어요")와 종류를 더한다. `web/test/unit/tool-label.test.ts` 에 사례 하나.
- `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` 의 도구 이름 목록에 더한다.

### 3. 공통 실행 지침

`backend/core/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` 의 `RELOGIN` 절에 한 문장을 더한다. 문장은 `「내 브라우저」 에서 읽은 화면이 로그인을 요구하면 간편 로그인 단추를 누르거나 비밀번호 칸에 쓰지 말고 browser_login_needed 로 그 탭을 알린다.` 이다. 지시문 크기나 절 검사가 있으면 함께 맞춘다. `InstructionSections` 의 RELOGIN 회귀 묶음 목록에 `in-chat-login` 을 더한다.

### 4. 옛 신호 지우기

- `BrowserLoginSignal`, `LoginSignal`, 그 테스트(`BrowserLoginSignalTest`)를 지운다.
- `McpBrowserTabTools.readPage` 에서 신호 줄을 지운다. 읽기, 사진은 로그인 화면도 그대로 결과를 돌려준다. `McpBrowserActPlan.login` 을 지운다. 생성자에서 `loginSignal` 을 뺀다.
- `McpBrowserReloginReadTest` 는 신호의 다시 읽기를 보던 테스트라 지운다. 같은 뜻(다시 로그인 뒤 다시 읽기)은 알림 도구의 `RELOGGED` 사례가 맡는다.
- `LoginPages.asks`, `asksLogin`, `accountLogin` 과 `LoginSites.ACCOUNT_LOGIN`, `accountLogin` 을 지운다. `LoginPage` 에서 `asksLogin` 칸을 지운다.
- `BrowserLoginWork.workPage` 에서 `!LoginPages.asks(form)` 를 뺀다. 남은 조건(비밀번호와 인증번호 칸 없음, 새 비밀번호 표시 없음)이 로그인 화면을 이미 제외한다. 계정 로그인 호스트의 아이디 단계만 일터로 볼 수 있는데, 그 화면을 새로 고쳐도 입력을 잃지 않는다.
- `ServiceConnects.open`: `pages.settle` 로 주소를 기다린 뒤 `pages.screen(user.id(), origin.id(), origin.treeRootId(), tab)` 이 `LOGIN` 일 때만 로그인 카드, 아니면 `NOT_LOGIN_PAGE` 다. 판단 실패도 `NOT_LOGIN_PAGE` 다(비서가 읽고 로그인 화면이면 알림 도구를 부른다).
- 테스트: `LoginPagesTest` 의 `asks` 사례, `McpBrowserTabToolsTest.loginSignalOnlyForLoginSteps`, `loginPageRaisesLoginCard` 를 알림 도구 기준으로 고친다. 읽기는 로그인 화면이어도 `ok` 이고, 알림 도구가 카드와 알림 하나를 내며, 같은 탭으로 다시 알려도 줄이 하나다. 판단이 아니라고 하면 `not_login` 이고 줄과 알림이 없다. `ServiceConnectsTest` 와 `BrowserLoginRequesterTest` 는 `LoginPage` 모양과 판단 대역을 맞춘다.

### 5. 알림 도구 테스트

`backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededToolTest.java`: 목록 밖 탭 거절, `https` 아님 거절, 열린 카드 가리키기(판단 안 부름), 로그인 아님은 줄 없음, 로그인이면 `requestLogin`, 판단 실패도 `requestLogin`, `RELOGGED` 와 `REFRESHED` 글, 대화 없는 실행 거절.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*McpBrowserLoginNeededToolTest' --tests '*LoginPagesTest' --tests '*ServiceConnectsTest' --tests '*BrowserLoginRequesterTest' --tests '*McpBrowserPageReadTest' --tests '*SharedInstructionsComposeTest' --tests '*McpBrowserActGrantTest' --tests '*PageReadSurrogateTest'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*McpBrowserTabToolsTest' --tests '*McpMemoryToolTest'
node --test test/repo/tool-label-coverage.test.ts
cd web && node --test test/unit/tool-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/InstructionSections.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserLoginSignal.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/dto/LoginSignal.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 (신호 지우기) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 (login 지우기) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java` | 수정 (asks 지우기) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginPage.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 수정 (목록 지우기) |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginWork.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ServiceConnects.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededToolTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserLoginSignalTest.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserReloginReadTest.java` | 삭제 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginPagesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/ServiceConnectsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `web/packages/shared/src/lib/tool-label.ts` | 수정 |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
| `web/test/unit/tool-kind.test.ts` | 수정 (종류 사례, 필요하면) |
