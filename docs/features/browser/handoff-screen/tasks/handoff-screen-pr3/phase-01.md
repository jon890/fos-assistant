# Phase 01. 비서 글을 받아 잘라 봉인한다

**Execution profile**: standard

## 목표

`browser_login_needed` 가 선택 인자 `message` 를 받고, 서버가 잘라 봉인해 로그인 넘기기 줄의 새 칸 `handoff_guide` 에 둔다.

**범위 외**: 넘기기 응답과 화면 사건(phase 2), 품질 묶음(phase 3), 웹(4번).

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/handoff-screen/spec.md`, `docs/features/browser/handoff-screen/design.md` 의 "서버의 비서 글(3번)" 1~3, DECISION3, DECISION18

- 인자 검사: `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` 의 `loginNeeded`
- 도구 틀과 설명: `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java` 의 `definition`
- 포트: `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserLoginRequests.java` 의 `requestLogin`
- 경로마다의 글: `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` 의 `request`, `touch`, `write`
- 봉인: `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionBodies.java` 의 `noteHandoff` 와 같은 꼴
- 칸: `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ActionHandoff.java` 의 `note`, `noteKeyId` 와 같은 꼴

## 의도 메모

- `handoff_note` 를 쓰지 않는다(DECISION3). 맡긴 일 결과 판정이 그 칸을 "주문서에 닿지 못함" 으로 읽는다.
- 자르기는 `mcp` 가 아니라 `connector.action.domain` 의 정적 함수가 한다. `mcp` 는 원문을 포트로 넘긴다.
- 열린 카드를 다시 쓰는 `touch` 는 조건부 갱신이라 글도 같은 트랜잭션의 조건부 갱신(`guideHandoff`)으로 덮는다(rule-68).

## 작업 항목

### 1. 마이그레이션 `V20261206142810__connector_action_handoff_guide.sql`

`connector_action` 에 `handoff_guide VARCHAR(2048) NULL`, `handoff_guide_key_id BIGINT NULL` 을 더한다. 칸 설명을 한국어로 단다.

### 2. `ActionHandoff` 에 `guide`, `guideKeyId` 와 `guide(stored, keyId)`

### 3. `HandoffGuides.clean(String)`(`connector.action.domain`, 새)

줄바꿈, Cc, Cf 를 빈칸 하나로 바꾸고 앞뒤를 지운 뒤 40 코드 포인트를 넘으면 39자와 "…". 비면 빈 값.

### 4. `ConnectorActionBodies.guideHandoff`, `sealHandoffGuide`, `handoffGuide`

### 5. 저장소 `guideHandoff(id, stored, keyId)` 와 `eraseBodiesOf` 가 두 칸을 함께 지운다

### 6. `BrowserLoginRequests.requestLogin(user, origin, tab, guide)` 와 구현의 경로별 글

새 줄은 글을 두고, `dedupe_key` 의 기존 줄은 그대로, `openCard` 와 `touch` 는 새 글로 덮거나(없으면 지움), 다시 로그인으로 끝나면 버린다. 사이트 연결 탭에서 적는 줄도 글을 둔다. `ServiceConnects` 의 `requestConnect` 는 글이 없다.

### 7. MCP 인자와 설명

`McpBrowserTabCalls.loginNeeded` 는 `message` 하나만, 문자열만 받는다. `definition` 에 `message` 속성과 설명.

### 8. 테스트

`HandoffGuidesTest`(40자, 41자, 줄바꿈, 서식 문자, 빈 글), `BrowserLoginRequesterTest`(새 줄, 같은 실행과 탭, 다른 실행이 다시 쓰는 카드의 덮기와 지우기), `ConnectorActionBodies` 봉인과 풀기, 본문 지우기, `McpBrowserTabToolsTest`(인자 있음, 없음, 다른 인자, 문자열 아님).

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*HandoffGuidesTest' --tests '*BrowserLoginRequesterTest' --tests '*ConnectorActionBodies*'
cd backend && ./gradlew :app:test --tests '*McpBrowserTabToolsTest' --tests '*ConnectorActionRepository*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142810__connector_action_handoff_guide.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ActionHandoff.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/HandoffGuides.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionBodies.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserLoginRequests.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java` | 수정 |
| `backend/docs/data-schema.md` | 수정(새 칸) |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/domain/HandoffGuidesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/connector/action/application/BrowserLoginRequesterTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededToolTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuardTest.java` | 수정(시그니처) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
