# Phase 01. 간편 로그인 단추 읽기와 카드 선택지

**Execution profile**: standard

## 목표

로그인 화면의 "<이름>(으)로 로그인" 같은 단추를 서비스 이름 목록 없이 글 모양으로 찾아, 카드 `GET` 이 `options` 로 돌려주고 웹 카드가 선택지로 보인다.

**범위 외**: 고른 뒤 단추 누르기와 따라가기(phase 02), 방식 기억(PR7b).

## 컨텍스트

**요구사항**: REQ20

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR7 간편 로그인 단추 알아보기", 설계 DECISION26

- 승인 읽기 식 `backend/src/main/resources/browser/login-screen.js` 에 `providers` 명령과 누르기용 `provider` 명령을 더한다. 해석은 `LoginScreenScript` 가, 읽기는 `BrowserLoginScreen` 이 한다(PR6 의 `approval`, `press` 와 같은 모양).
- 카드 상태는 `BrowserLogins.view` 의 `fresh` 와 진행 기록 길에서 만든다. 웹 응답 검사는 `web/src/lib/handoff-login.ts` 의 `safeLoginCardState`.

## 의도 메모

- OAuth 주소로 알아보는 길은 버렸다(설계 DECISION26).
- 단추 글은 카드 응답에만 둔다. 로그에는 찾은 개수만 남긴다.
- 서비스 이름(카카오, 네이버, Google 등)을 식과 해석 코드에 두지 않는다. 테스트가 지킨다.

## 작업 항목

### 1. `login-screen.js` 의 `providers`, `provider` 명령

최상위 문서의 보이는 `button, a, [role=button], input[type=button|submit|image]` 마다 글(aria-label, 보이는 글, title, 안 그림 alt 차례, 40자)을 정하고 설계 표의 모양이면 `{n, label, name}` 을 최대 5개, 이름이 겹치지 않게 돌려준다. 일반 낱말로 시작하는 이름과 비밀번호 칸 양식의 제출 단추는 뺀다. `provider` 는 같은 글의 단추를 화면 안으로 옮기고 가운데 좌표의 맨 위 요소일 때 좌표를 준다.

### 2. `ProviderButton`(domain), `LoginScreenScript.providers`, `BrowserLoginScreen.providers`

답의 길이와 개수를 다시 자르고, 이름 규칙을 서버에서도 한 번 더 본다.

### 3. `LoginCardState` 에 `options`, `provider` 를 더하고 `BrowserLogins.view` 가 설계의 세 조건(단계, 단추, 자기 아이디 저장값 없음)과 막는 사이트 제외를 지날 때만 `options` 를 넣는다

### 4. 웹 `handoff-login.ts` 의 응답 검사와 `login-card.tsx` 의 선택지

선택지가 있으면 칸 위에 "<사이트 이름> 아이디로"(칸이 있을 때), "<이름>로" 단추를 보인다. 사이트를 고르면 칸을, 간편 로그인을 고르면 phase 02 의 `method` 를 부른다.

### 5. 테스트

`web/test/browser/login-screen-script.spec.ts`(한국어와 영어 모양, alt, aria-label, 일반 낱말과 제출 단추 제외, 지어낸 이름도 찾음), `LoginScreenScriptTest`(해석의 자르기), `BrowserLoginsTest`(조건마다 options 유무), 식과 해석 코드에 서비스 이름이 없음을 보는 테스트.

## 검증

```bash
cd backend && ./gradlew test --tests '*LoginScreenScriptTest' --tests '*BrowserLoginsTest' --tests '*ProviderNamesTest'
cd web && pnpm exec playwright test test/browser/login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/ProviderButton.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginScreen.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 |
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 수정 |
