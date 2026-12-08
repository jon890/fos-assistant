# Phase 04. 화면 조작 도구가 노리는 요소를 조작 앞 판단 입력에 꼭 넣는다

**Execution profile**: deep

## 목표

조작 앞 판단의 화면 요약(`login-screen.js`)이 보이는 요소 200개를 고를 때, 그 조작이 누르거나 글자를 넣으려는 요소와 그 요소를 감싸거나 그 안에 든 요소를 먼저 넣는다. 링크가 수백 개인 화면에서 `position: absolute` 레이어 팝업 안의 링크 모양 간편 로그인 단추가 판단 입력에서 빠져 로그인 화면이 아니라고 판단되는 것을 막는다(PR9a 독립 verify 의 보강).

**범위 외**: 알림 도구와 사이트 연결 도구의 판단(대상 요소가 없다). 판단 입력 16KB 맞추기 규칙(`LoginJudge.judgeScreen`).

## 컨텍스트

**요구사항**: REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서 도구 거절" 의 화면 요약 200개 규칙과 남는 위험

- 조작 도구의 요소 번호(`ref`, `e<N>`)는 `page-read.js` 가 선택자(`selector`)에 맞고 보이는 요소를 문서 차례로 센 N 번째다. 상한에서 멈추기 전까지는 이 대응이 정확하다.
- 거절 자리: `McpBrowserTabTools.act` 와 `click` 이 `LoginScreenGuard.refusal(caller, tabId)` 를 부르고, 그것이 `LoginPages.screen` 에서 `LoginElements.digest` 와 `LoginScreenScript.DIGEST` 로 요약을 만든다.

## 의도 메모

- 이 보강은 PR9a 의 조작 앞 판단을 고치는 일이지만, 지시서가 이 PR 에 함께 하라고 정했다. 바뀌는 파일이 화면 요약 식과 거절 자리뿐이라 PR 본문의 "결정" 에 나누지 않은 까닭을 적는다.
- 이름표로 맞추지 않는다. `page-read.js` 와 `login-screen.js` 의 이름표 계산이 달라 놓친다. 같은 선택자와 같은 보이는 조건으로 N 번째 요소를 찾는 것이 정확하다.
- 선택자 글은 두 식에 그대로 두고(자리 표시로 바꾸면 두 식을 직접 채우는 브라우저 spec 이 함께 바뀐다), 두 글과 보이는 조건이 같은지 Java 테스트가 본다. 한쪽만 바뀌면 그 테스트가 실패한다.
- 대상은 `login-screen.js` 의 보이는 조건(꺼진 요소, `aria-hidden` 안)과 상관없이 찾는다. 찾은 뒤 요약에 넣는 것은 `ELEMENTS` 에 맞고 보이는(`shown`) 요소다. 대상이 `summary` 나 편집기처럼 `ELEMENTS` 밖이면 그 요소를 감싸거나 그 안에 든 `ELEMENTS` 요소를 넣는다.
- **같은 화면의 판단을 다시 쓰게 한다.** 먼저 대상 없이 200개를 고르고, 대상이 그 안에 이미 있으면 그대로 쓴다. 없을 때만 순위가 가장 낮은 요소를 대상으로 바꾼다. 그래서 대상이 기본 200개 안에 든 조작은 요약 지문이 같아 기억한 판단을 쓰고(`LoginPages` 의 지문 열쇠), 판단 횟수는 대상이 기본 200개 밖이었던 조작에서만 는다. 찾은 대상은 판단 입력에 요소 하나가 더 들 뿐이고, 조작은 지금처럼 `page-read.js` 가 종류와 이름이 같은지 다시 본다.

## 작업 항목

### 1. 두 식의 선택자가 같은지 보는 테스트

`login-screen.js` 에 `page-read.js` 의 `selector` 글과 같은 상수(`REF_SELECTOR`)와 같은 보이는 조건, 편집기 안 조각 건너뛰기를 둔다. `LoginScreenScriptTest` 가 두 파일에서 그 글을 읽어 같은지 본다.

### 2. `login-screen.js` 의 대상 요소

digest 명령이 `refs`(`e<N>` 목록)를 받으면 위 규칙으로 대상 요소를 찾는다. 보이는 요소가 200개를 넘는 화면에서 의도 메모의 순서(기본 선택, 빠진 대상만 바꿔 넣기)로 고른다. 200개 이하 화면은 지금과 같다.

### 3. 대상 요소를 거절까지 넘기기

- `LoginScreenScript.digest(List<String> refs)` 와 `LoginElements.digest(userId, tab, refs)` 를 더한다. 지금 인자 없는 길은 빈 목록이다.
- `LoginPages.screen` 에 대상 목록을 받는 갈래를 더한다. 같은 화면의 기억 열쇠는 지금처럼 요약 지문이다.
- `LoginScreenGuard.refusal(caller, tabId, refs)` 를 더하고, `McpBrowserTabTools.act` 는 단계들의 `ref`, `click` 은 그 `ref` 를 넘긴다. `McpBrowserTabTools.java` 는 지금 500줄(파일 길이 상한)이라 호출 인자만 바꾸고, 단계에서 `ref` 목록을 뽑는 도우미는 `McpBrowserActPlan` 에 둔다.

### 4. 이 phase 를 검증하는 테스트

- `web/test/browser/login-screen-script.spec.ts`(실제 Chromium, phase 05 의 검증에서 돌린다): 링크 300개와 대화 상자 표시 없는 `position: absolute` 레이어 팝업 안의 링크 모양 "카카오로 로그인" 이 있는 화면에서, 대상 없이 만든 요약에는 그 링크가 없고 그 링크의 `ref` 를 준 요약에는 있다. 기본 200개 안의 링크를 대상으로 준 요약은 대상 없는 요약과 같다.
- `LoginScreenScriptTest`: digest 명령에 `refs` 가 들어간다. 두 식의 선택자 글이 같다.
- `LoginPagesTest`: 같은 요약 지문이면 대상이 달라도 판단을 한 번만 부른다.
- `LoginScreenGuardTest`, `McpBrowserActPlanTest`: 거절 확인이 대상 번호를 판단에 넘기고, 조작 단계에서 그 번호를 뽑는다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.application.LoginScreenScriptTest' --tests 'com.bifos.assistant.browser.login.application.LoginPagesTest' --tests 'com.bifos.assistant.mcp.*'
cd backend && ./gradlew :app:test --tests 'com.bifos.assistant.mcp.McpBrowserTabToolsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginElements.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginPagesTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuardTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActPlanTest.java` | 수정 |
