# Phase 01. 화면 읽기의 공통 함수를 한 파일로 옮긴다

**Execution profile**: standard

## 목표

`page-read.ts` 와 `login-screen.ts` 가 따로 가진 보임 판정, 요소 고르기, 이름 붙이기를 `screen-parts.ts` 한 벌로 모은다. 같은 화면을 두 코드가 다르게 읽지 않게 하는 바탕이다.

**범위 외**: 결과에 새 칸을 더하는 일(phase 02). 로그인 양식의 잠금(`protectedGroups`)과 `LoginScreenGuard`.

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/browser/assistant-login/spec.md`, `docs/features/browser/assistant-login/design.md` 의 "화면 읽기"

- 두 읽기는 화면 안에서 돌도록 함수를 글자로 바꿔 보낸다. 바깥 모듈의 이름을 쓰지 못하므로 공통 함수도 글자로 이어 붙인다. 방식은 `browser-image/service/login-page.ts` 의 `readFunction` 을 따른다.
- `login-screen.ts` 의 `refTargets` 는 `page-read.ts` 의 요소 고르기를 복사한 것이고, 두 글이 같은지 `LoginScreenScriptTest` 가 대조한다. 한 벌이 되면 대조할 것이 없어 그 테스트를 지운다.

## 의도 메모

- 이름을 붙이는 순서는 두 읽기가 다르다. 로그인 요약은 감싼 `label` 을 모든 요소에 쓰고, 비서의 읽기는 입력 칸에만 쓴다. 로그인 판단의 입력을 바꾸지 않으려고 이름의 재료(이름표, 안 글, 이웃 글)만 공통으로 두고 순서는 각 읽기에 남긴다.
- 로그인 요약의 `visible` 은 닫힌 `details` 를 보지 않았다. 한 벌이 되면 닫힌 `details` 안의 요소가 빠진다. 누를 수 없는 요소라 판단이 고르면 실패하던 것이다.
- 로그인 요약은 꺼진 요소도 뺀다. 이 조건은 로그인 요약에 남긴다. 빠지면 간편인증 창의 꺼진 통신사 칸이 계획에 없는 칸으로 잡힌다.

## 작업 항목

### 1. `browser-image/service/screen-parts.ts` 신규

`screenParts()` 가 `visible`, `selector`, `deadAnchor`, `listed`(번호를 세는 차례의 요소), `labelText`, `caption`, `topAt`, `secretField` 재료를 돌려준다. 바깥 이름을 쓰지 않는다.

### 2. 두 읽기가 공통 함수를 쓴다

`page-read.ts` 와 `login-screen.ts` 는 `screenParts` 를 인자로 받는다. 로그인 요약을 부르는 곳(`login-page.ts`, `login-fill.ts`, `scripts/probe.ts`)은 둘을 이어 붙인 글(`loginScreenSource`)을 쓴다. `refTargets` 의 복사본을 지운다.

### 3. 이 phase 를 검증하는 테스트

기존 `login.test.ts` 의 "읽기와 로그인 요약이 … 같은 번호를 가리킨다" 두 건과 `reading.test.ts`, `covered.test.ts`, 웹의 식 테스트가 그대로 통과한다. `LoginScreenScriptTest` 는 지운다.

## 검증

모든 phase 에서 `TEST_CHROMIUM` 을 준다. `TEST_CHROMIUM` 은 이 컴퓨터의 Playwright Chromium 실행 파일이다. 없으면 실제 Chromium 테스트가 건너뛰어진다.

```bash
node --test browser-image/tests/login.test.ts browser-image/tests/reading.test.ts browser-image/tests/covered.test.ts browser-image/tests/expander.test.ts browser-image/tests/acts.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/service/screen-parts.ts` | 신규 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/login-screen.ts` | 수정 |
| `browser-image/service/login-page.ts` | 수정 |
| `browser-image/service/login-fill.ts` | 수정 |
| `browser-image/scripts/probe.ts` | 수정 |
| `browser-image/tests/login.test.ts` | 수정 |
| `web/test/browser/login-script-sources.ts` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 삭제 |
