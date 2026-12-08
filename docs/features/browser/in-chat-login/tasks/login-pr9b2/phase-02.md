# Phase 02. 끼워진 화면 칸에 넣고 단추를 누른다

**Execution profile**: standard

## 목표

판단이 끼워진 화면의 칸을 고르면 그 화면 공간에서 초점을 주고 넣으며, 누르기는 끼워진 화면 위치를 더한 좌표로 한다. 넣기 직전 경계에 끼워진 화면 호스트를 더한다.

**범위 외**: 화면 요약 만들기(phase 01).

## 컨텍스트

- 넣기는 `LoginFill.fill` 이 `LoginScreenScript.focus` 와 `Input.insertText` 로, 제출은 `LoginFill.submit` 이, 비우기는 `LoginFill.clear` 가 한다. 누르기는 `LoginElements.press`, `pressLabel`, `click` 이 한다. `LoginJudging.code` 와 `LoginApprovals.pressAndSettle`(`LoginEntry.Pick`)이 `press` 를 부른다.
- 측정(2026-12-08, 실제 Chromium): 끼워진 화면 공간에서 `focus()` 뒤 그 문서의 `document.activeElement` 와 `document.hasFocus()` 가 참이고 `Input.insertText` 가 그 칸에 들어갔다. 틀 요소의 `DOM.getBoxModel` 내용 상자 왼쪽 위는 중첩까지 더한 최상위 화면 좌표이고, 그 점에 화면 안 좌표를 더한 곳을 누르면 그 단추가 눌렸다.

**요구사항**: REQ8

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 같은 등록 도메인의 끼워진 화면", "PR9 값을 넣는 범위", "PR8 값 넣기와 제출의 경계"

## 의도 메모

- 넣기 전 경계(모델 판단과 상관없음): 고른 칸이 모두 한 문서에 있고, 끼워진 화면이면 그 화면 주소가 https 이고 줄의 등록 도메인 아래이며 막는 사이트가 아니다. 최상위 경계는 그대로다. 비밀번호 칸 수와 새 비밀번호 표시는 요약 전체로 세어 더 엄하게 본다.
- 끼워진 화면 초점은 `document.hasFocus()` 도 참이어야 한다. 다른 화면이 초점을 쥔 채 글자가 엉뚱한 곳에 들어가지 않게 한다. 최상위는 지금 동작을 바꾸지 않는다.
- 누르기는 조상 화면마다 그 좌표의 맨 위 요소가 다음 화면의 틀 요소인지 본다. 다른 화면이 덮고 있으면 누르지 않는다.
- 제출 단추는 마지막 칸과 같은 문서이고 같은 양식이어야 한다.

## 작업 항목

### 1. `LoginScreenScript` 의 문서 공간과 좌표

- `context(CdpConnection, Doc)`: 최상위면 지금 공간, 끼워진 화면이면 그 `frameId` 의 격리된 공간.
- `topPoint(CdpConnection, String frameId, double x, double y)`: 틀 요소 내용 상자를 더한 최상위 좌표와 조상 화면마다의 맨 위 요소 확인.
- `click`, `focus`, `clear` 를 문서별로 다루는 도우미.

### 2. `login-screen.js` 의 `focus` 가 `focused`(document.hasFocus) 를 돌려준다

### 3. `LoginFill`

`fill`, `allowed`, `submit`, `clear`, `clearAfterSubmit` 를 문서별로 바꾼다. 화면 요약은 `LoginScreenScript.read` 로 읽는다.

### 4. `LoginElements`, `LoginEntry.Pick`, `LoginJudging`, `LoginApprovals`

`press(userId, tab, Doc, element)` 로 바꾸고 `Pick` 은 `Doc` 을 쥔다. `digest`, `pressLabel` 은 `LoginScreenScript.read` 를 쓴다. `capture` 는 최상위 요소만 다룬다. `LoginEntry.pressable` 의 링크 호스트는 그 요소 문서의 호스트로 본다.

### 5. critic 반영(2026-12-08)

- 판단한 요소를 지금 요약에서 찾을 때 같은 화면(CDP frame 번호)과 같은 문서, 옮길 때는 같은 화면 주소일 때만 찾는다(`LoginFill.find`). `SavedLoginFill.sameFields` 는 끼워진 화면 칸을 다른 탭으로 옮기지 않는다.
- 서버가 누르는 2단계 인증 요청의 글자 칸 조건은 요청 단추와 같은 문서만 센다(`LoginJudging.requestAllowed`).
- 지문에 끼워진 화면의 frame 번호, 주소, 문서 시각을 넣고, 끼워진 화면의 글 덩어리도 요약에 더한다.
- 그룹이 막은 사이트의 끼워진 화면은 읽지 않는다. 끼워진 화면의 요소 번호는 100000 미만만 받는다. 틀 요소에 배율이 있으면 누르지 않는다.

### 6. 테스트

`LoginFillTest` 에 같은 등록 도메인 끼워진 화면에 넣기(그 화면 공간에서 초점, 좌표에 틀 위치 더하기), 다른 등록 도메인 끼워진 화면, 부모 하나가 다른 등록 도메인인 중첩, 보이지 않는, http 끼워진 화면의 칸에는 넣지 않기, 칸이 든 끼워진 화면 호스트가 막는 사이트면 넣지 않기, 초점이 그 화면에 없으면 넣지 않기를 더한다. 좌표와 덮인 단추는 `LoginFramesTest` 가 본다. `LoginJudgingTest` 에 요청 단추와 다른 문서의 글자 칸으로는 누르지 않는 사례를 더한다. 두 문서에 나뉜 칸, 다른 문서의 제출 단추, 두 문서의 비밀번호 칸 합, 판단 뒤 옮겨 간 끼워진 화면 사례를 `LoginFillTest` 에 더한다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginElements.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginApprovals.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFillTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginElementsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/ProviderLoginsTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLoginFill.java` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 (측정 결과와 검증 줄) |
