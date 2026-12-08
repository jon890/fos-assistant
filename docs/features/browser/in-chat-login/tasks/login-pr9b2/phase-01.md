# Phase 01. 같은 등록 도메인의 끼워진 화면을 화면 요약에 더한다

**Execution profile**: standard

## 목표

로그인 판단이 Apple 처럼 같은 회사의 다른 호스트 끼워진 화면 안에 그린 로그인 칸을 볼 수 있게, 화면 요약에 그 화면의 요소를 프레임 표시와 함께 더한다.

**범위 외**: 값 넣기와 누르기(phase 02), 동의와 계정 고르기(PR9b3).

## 컨텍스트

- 화면 요약은 `backend/core/src/main/resources/browser/login-screen.js` 의 `digest` 명령이 최상위 문서의 격리된 실행 공간에서 만들고, `LoginScreenScript.digest(JsonNode)` 가 읽어 `LoginScreenDigest` 로 옮긴다.
- 요약을 읽는 곳은 `LoginElements.digest`, `LoginElements.pressLabel`, `LoginFill.fill`, `LoginFill.clearAfterSubmit` 이다. 모두 `BrowserLoginDriver.isolatedContext` 로 최상위 공간만 만든다.
- 모델 입력은 `LoginJudge.screen` 이 요약의 칸을 그대로 JSON 으로 만든다. `Element` 레코드의 칸이 모두 모델에 간다.
- 실제 Chromium(Playwright 1.63, 헤드리스 셸과 새 헤드리스) 측정(2026-12-08): 같은 사이트 끼워진 화면은 탭 연결의 `Page.getFrameTree` 에 있고, 새 헤드리스(사이트 격리)에서 다른 사이트 끼워진 화면과 그 아래는 트리에 없다. `display:none` 틀 요소는 `DOM.getBoxModel` 이 실패하고, `visibility:hidden` 은 상자가 있어 계산된 스타일로 봐야 한다. `DOM.getFrameOwner` 로 받은 틀 요소를 부모 화면 공간에 `DOM.resolveNode` 로 옮겨 `Runtime.callFunctionOn` 으로 볼 수 있다.

**요구사항**: REQ8

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR9 같은 등록 도메인의 끼워진 화면", "PR9 값을 넣는 범위", "PR8 화면 요약"

## 의도 메모

- 끼워진 화면은 프레임 트리(페이지가 꾸미지 못하는 CDP 값)의 주소로 고르고, 화면 식이 돌려준 주소의 호스트가 트리와 같을 때만 쓴다.
- 요소 번호는 화면마다 `1_000_000 * 화면 번호` 를 더해 요약 안에서 겹치지 않게 한다. 판단 답은 번호만 고르므로 번호가 요약 전체에서 하나여야 한다.
- 끼워진 화면의 그림은 담지 않는다. 그림 자르기(`capture`)가 최상위 좌표만 다루기 때문이다. 글 덩어리도 설계대로 담지 않는다.
- 끼워진 화면 하나를 읽다 실패하면 그 화면과 그 아래만 빼고 요약은 이어 만든다.

## 작업 항목

### 1. `LoginScreenDigest` 에 프레임 표시와 끼워진 화면 목록

- `Element` 끝에 `int frame` 을 더한다(0 은 최상위). 옛 11칸 생성자는 `frame` 0 으로 남긴다. 모델 JSON 에서 0 은 빼도록 `@JsonInclude(NON_DEFAULT)` 를 단다. `localN()` 은 그 문서 안의 번호다.
- 새 `Inner(int index, String frameId, String url, double timeOrigin)` 와 요약 칸 `inner`. 옛 6칸 생성자는 빈 목록으로 남긴다. `masked`, `firstTexts`, `LoginJudge.fitElements` 가 `inner` 를 넘긴다.
- `Doc(String frameId, double timeOrigin)` 과 `docOf(Element)`, `hostOf(Element)`, `inner(int)`. 서명에는 끼워진 화면 요소일 때만 그 화면 호스트를 더한다.

### 2. `LoginScreenScript` 에 끼워진 화면 읽기

application 바로 아래 클래스가 이미 상한(30개)이라 새 클래스를 두지 않고, 화면 요약 식을 다루는 `LoginScreenScript` 에 문서별 실행을 더한다.


- `read(CdpConnection, String topExpression)`: 프레임 트리를 받아 최상위 요약을 만들고, 자식 화면을 깊이 우선으로 본다. https 이고 등록 도메인이 최상위와 같으며 틀 요소가 부모 화면에서 보이는(상자, `visibility`, `display`, `aria-hidden`) 화면만 그 화면 공간에서 요약을 읽어 요소를 더한다. 조건이 맞지 않는 화면은 그 아래도 보지 않는다. 화면은 5개, 화면마다 요소는 60개까지(글자 칸, 단추, 링크 차례).
- `LoginScreenScript` 에 끼워진 화면용 해석(`top` 이 거짓이어야 함)을 더한다.

### 3. 모델 입력

- `LoginJudge.screen` 에 `innerFrames`(`{frame, host}`)를 끼워진 화면이 있을 때만 넣는다. `login-judge.txt` 에 `frame` 과 `innerFrames` 의 뜻을 한 줄 더한다.

### 4. 테스트 `LoginFramesTest`(신규, `LoginScreenScript.read` 를 본다)

가짜 CDP 로 같은 등록 도메인 끼워진 화면은 더하고, 다른 등록 도메인, 부모 하나가 다른 등록 도메인인 중첩, 보이지 않는, http 끼워진 화면은 그 화면 공간을 만들지도 않는 것을 본다. `LoginJudgeTest` 에 `frame` 0 이 모델 입력에 없고 끼워진 화면 요소에는 있는 것을 더한다.

## 검증

```bash
cd backend && ./gradlew :core:test --tests 'com.bifos.assistant.browser.login.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java` | 수정 |
| `backend/core/src/main/resources/browser/login-judge.txt` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginFramesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgeTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginApprovalsTest.java` | 수정 (요소 생성자 바뀜이 있으면) |
