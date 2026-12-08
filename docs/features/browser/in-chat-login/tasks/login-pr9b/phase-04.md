# Phase 04. 화면 조작 도구가 노리는 요소를 조작 앞 판단 입력에 꼭 넣는다

**Execution profile**: standard

## 목표

조작 앞 판단의 화면 요약(`login-screen.js`)이 보이는 요소 200개를 고를 때, 그 조작이 누르거나 글자를 넣으려는 요소와 그 요소를 감싸거나 그 안에 든 요소를 먼저 넣는다. 링크가 수백 개인 화면에서 `position: absolute` 레이어 팝업 안의 링크 모양 간편 로그인 단추가 판단 입력에서 빠져 로그인 화면이 아니라고 판단되는 것을 막는다(PR9a 독립 verify 의 보강).

**범위 외**: 알림 도구와 사이트 연결 도구의 판단(대상 요소가 없다). 판단 입력 16KB 맞추기 규칙(`LoginJudge.judgeScreen`).

## 컨텍스트

**요구사항**: REQ31

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 비서 도구 거절" 의 화면 요약 200개 규칙과 남는 위험

- 조작 도구의 요소 번호(`ref`, `e<N>`)는 `page-read.js` 가 선택자(`selector`)에 맞고 보이는 요소를 문서 차례로 센 N 번째다. 상한에서 멈추기 전까지는 이 대응이 정확하다.
- 거절 자리: `McpBrowserTabTools.act` 와 `click` 이 `LoginScreenGuard.refusal(caller, tabId)` 를 부르고, 그것이 `LoginPages.screen` 에서 `LoginElements.digest` 와 `LoginScreenScript.DIGEST` 로 요약을 만든다.

## 의도 메모

- 이름표로 맞추지 않는다. `page-read.js` 와 `login-screen.js` 의 이름표 계산이 달라 놓친다. 같은 선택자와 같은 보이는 조건으로 N 번째 요소를 찾는 것이 정확하다.
- 선택자 글이 두 식에 따로 있으면 한쪽만 바뀔 때 조용히 어긋난다. 선택자를 Java 상수 하나로 두고 두 식에 같은 자리 표시로 넣는다.
- 찾은 대상은 고르는 순위만 앞으로 당긴다. 화면이 그사이 바뀌어 다른 요소를 찾아도 판단 입력에 요소 하나가 더 들 뿐이고, 조작은 지금처럼 `page-read.js` 가 종류와 이름이 같은지 다시 본다.

## 작업 항목

### 1. 선택자 하나로 두기

`page-read.js` 의 `selector` 글을 자리 표시(`__REF_SELECTOR__`)로 바꾸고 그 값을 내는 Java 상수를 `page-read.js` 를 읽는 클래스(`PageReadScript`)에 둔다. `LoginScreenScript` 도 같은 상수로 `login-screen.js` 의 자리 표시를 채운다. 보이는 조건(`page-read.js` 의 `visible`, 편집기 안 조각 건너뛰기)도 `login-screen.js` 에 같은 식으로 둔다.

### 2. `login-screen.js` 의 대상 요소

digest 명령이 `refs`(`e<N>` 목록)를 받으면 위 규칙으로 대상 요소를 찾고, 200개를 넘는 화면에서 그 요소와 그 요소를 감싸거나 그 안에 든 `ELEMENTS` 요소를 가장 앞 순위로 고른다. 200개 이하 화면은 지금과 같다.

### 3. 대상 요소를 거절까지 넘기기

- `LoginScreenScript.digest(List<String> refs)` 와 `LoginElements.digest(userId, tab, refs)` 를 더한다. 지금 인자 없는 길은 빈 목록이다.
- `LoginPages.screen` 에 대상 목록을 받는 갈래를 더한다. 같은 화면의 기억 열쇠는 지금처럼 요약 지문이다(대상이 달라 요약이 달라지면 다른 화면으로 판단한다).
- `LoginScreenGuard.refusal(caller, tabId, refs)` 를 더하고, `McpBrowserTabTools.act` 는 단계들의 `ref`, `click` 은 그 `ref` 를 넘긴다. `McpBrowserTabTools.java` 는 지금 500줄(파일 길이 상한)이라 호출 인자만 바꾸고, 단계에서 `ref` 목록을 뽑는 도우미는 `McpBrowserActPlan` 에 둔다.

### 4. 이 phase 를 검증하는 테스트

- `web/test/browser/login-screen-script.spec.ts`(실제 Chromium): 링크 300개와 대화 상자 표시 없는 `position: absolute` 레이어 팝업 안의 링크 모양 "카카오로 로그인" 이 있는 화면에서, 대상 없이 만든 요약에는 그 링크가 없고 그 링크의 `ref` 를 준 요약에는 있다.
- `LoginScreenScriptTest`: digest 명령에 `refs` 가 들어간다. 두 식의 선택자 자리가 같은 상수로 채워진다.
- `LoginScreenGuardTest`, `McpBrowserTabToolsTest`: 조작 도구가 그 단계의 `ref` 를 거절 확인에 넘긴다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.application.LoginScreenScriptTest' --tests 'com.bifos.assistant.browser.login.application.LoginPagesTest' --tests 'com.bifos.assistant.mcp.browser.application.LoginScreenGuardTest'
cd backend && ./gradlew :app:test --tests 'com.bifos.assistant.mcp.McpBrowserTabToolsTest'
pnpm --dir web test:browser login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/core/src/main/resources/browser/page-read.js` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginElements.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuardTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
