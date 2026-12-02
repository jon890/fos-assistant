# Phase 01. 로그인 화면 판정 식과 사이트 계산

**Execution profile**: standard

## 목표

탭의 로그인 칸 모양을 화면 글과 값 없이 읽는 고정 식(`login-form.js`)과, 그 결과로 단계를 정하는 서버 판정, 로그인 호스트의 등록 도메인 계산을 만든다.
운전기(phase 3)와 카드 API(phase 4)가 이 판정 하나만 쓴다.

**범위 외**: 칸에 값을 넣고 제출하는 것(phase 3), 에이전트 도구의 로그인 신호(뒤 PR).

## 컨텍스트

**요구사항**: REQ2, REQ8

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 「PR1 로그인 화면 판정」, 「PR1 사이트와 이름」, 설계 DECISION2, DECISION3, DECISION15, DECISION21

- 식은 `backend/src/main/resources/browser/page-read.js` 처럼 격리된 실행 공간에서 `Runtime.evaluate` 로 돈다. 식을 읽어 자리 표시를 바꾸는 방식은 `browser/application/PageReadScript.java` 를 따른다.
- 단계 표의 원본은 설계의 「PR1 로그인 화면 판정」 표다. `WRONG`, `SETTLED` 는 직전에 우리가 제출했을 때만 나온다.
- 등록 도메인은 Guava `InternetDomainName.topPrivateDomain` 으로 계산한다. Guava 는 지금 Checkstyle 과 OpenRewrite 에만 걸려 있어 `implementation(libs.guava)` 를 더한다(설계 DECISION15).

## 의도 메모

- 식은 칸의 값, 화면 글, 칸 이름(label)을 돌려주지 않는다. 칸 종류는 식 안에서 정하고 종류만 돌려준다. 인증번호 이름 규칙(인증번호, 인증 코드, verification code)도 식 안에서 본다.
- 칸 번호는 보이는 `input` 의 문서 차례 번호다. 넣기와 비우기 명령은 같은 차례를 다시 세고 종류가 같을 때만 다룬다.
- `UNKNOWN` 으로 보내는 조건(비밀번호 칸 둘, 새 비밀번호 표시, 그 밖의 보이는 글자 칸, 다른 출처 끼워진 화면 안의 로그인 칸)은 식이 낸 수와 표시로 서버가 정한다.

## 작업 항목

### 1. `backend/src/main/resources/browser/login-form.js`

명령 없이 돌면 `{url, top, timeOrigin, fields:[{n, kind, empty, invalid}], newPassword, extraText, crossFrameLogin}` 을 돌려준다. `kind` 는 `username`, `password`, `code`, `text` 다.
명령 `{op: "focus", n, kind}` 는 그 칸에 초점을 주고 `{ok}`, `{op: "submit", n}` 은 그 칸의 양식 제출 단추 가운데 좌표를 `{ok, x, y}` 로(없으면 `{ok, enter: true}`), `{op: "clear", n:[...]}` 는 그 칸들의 값을 비운다.

### 2. `browser/login/domain/LoginForm.java`, `browser/login/domain/type/LoginStep.java`

식의 답을 읽은 값과 단계 판정 `LoginForm.step(LoginProgressView)`. 판정에 쓰는 진행 정보(로그인 호스트, 제출 여부, 제출 전 `timeOrigin`, 넣은 칸)는 인자로 받는다.

### 3. `browser/login/application/LoginFormScript.java`

식을 읽어 명령 식을 만들고 답을 `LoginForm` 으로 읽는다. 모양이 다르면 `IllegalStateException`(메시지에 페이지 글 없음).

### 4. `browser/login/domain/LoginSites.java`

`site(host)`: 등록 도메인. 공개 접미사 아래가 아니거나 IP 면 빈 값.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/browser/login/domain/LoginFormTest.java`: 단계 표의 행마다(아이디만, 인증번호, 카드 번호 칸이 `CODE` 가 아님, 같은 호스트 `SETTLED`, 틀림의 두 근거와 칸만 빈 경우, 보안문자, 비밀번호 둘, 새 비밀번호).
- `backend/src/test/java/com/bifos/assistant/browser/login/domain/LoginSitesTest.java`: `nid.naver.com` → `naver.com`, `www.linkedin.com` → `linkedin.com`, 사설 접미사(`github.io` 아래), IP 와 `localhost` 는 빈 값.
- `web/test/browser/login-form-script.spec.ts`: 실제 Chromium 의 합성 화면에서 식의 칸 종류, 값이 돌아오지 않음, `focus`·`clear` 명령.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.browser.login.domain.*'
cd web && pnpm exec playwright test test/browser/login-form-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/login-form.js` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginForm.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/LoginStep.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginFormScript.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java` | 수정 |
| `backend/build.gradle.kts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/domain/LoginFormTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/domain/LoginSitesTest.java` | 신규 |
| `web/test/browser/login-form-script.spec.ts` | 신규 |
