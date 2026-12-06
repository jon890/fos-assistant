# Phase 01. Control Plane: 판단 단계 넓히기, 2단계 인증 요청, 번호로 고르는 간편 로그인

**Execution profile**: standard

## 목표

판단이 보안 질문(`question`)과 그림 글자(`captcha`)를 고르고, 카드가 그 칸과 질문 글, 잘라 낸 그림을 받으며, 사람이 넣은 답과 글자를 한 번 쓰는 값으로 넣고 제출한다.
2단계 인증 요청 단추가 하나면 서버가 한 번 누르고, 둘 이상이면 카드의 `codeRequests` 로 보인다. 카드 응답의 간편 로그인은 `providers: [{id, name, label}]` 이고 `method` 입구 본문은 `{id}` 다.

**범위 외**: 끝 확인, 다시 로그인과 기억한 방식의 판단, 저장값을 넣은 흐름의 판단, 한 카드와 닫힌 넘기기(index 의 deferred). 웹은 phase-02.

## 컨텍스트

**요구사항**: REQ29(카드 길), REQ34, REQ35

**근거 문서**: `docs/features/browser/in-chat-login/spec.md`, `docs/features/browser/in-chat-login/design.md` 의 "PR8 판단 호출", "PR8 단계와 카드", "PR8 값 넣기와 제출의 경계", "PR8 2단계 인증 요청", "PR8b 카드가 받는 단계 넓히기", DECISION39, DECISION51, DECISION52

- 판단 결과: `browser/login/domain/LoginJudgment.java`, 단계 `domain/type/JudgeStage.java`, 확인 `application/LoginJudgmentReader.java`, 지시문 `resources/browser/login-judge.txt`
- 카드: `application/LoginJudging.java`(판단을 카드 단계로), `application/dto/LoginCardState.java`, `domain/type/LoginStep.java`
- 넣기: `application/LoginFill.java`(경계와 제출), 값 `application/dto/LoginValues.java`(칸 이름 목록 `FIELDS`)
- 승인 단추 번호와 누르기: `application/LoginEntry.java` 의 `approval`, `actions`, `Pick`, `application/LoginApprovals.java`
- 간편 로그인 누르기: `application/ProviderLogins.java` 의 `method(..., label)`, 컨트롤러 `connector/handoff/presentation/ConnectorHandoffController.java` 의 `loginMethod`, 본문 `connector/handoff/application/dto/LoginMethodRequest.java`
- 화면 요약: `resources/browser/login-screen.js`, `application/LoginScreenScript.java`. 요소 번호 `n` 은 `ELEMENTS` 에 맞는 요소 전체의 문서 차례다

## 의도 메모

- 간편 로그인 번호는 승인 단추와 같은 방식(기록의 임의 값, 탭, `timeOrigin`, 요소 번호, 글의 해시)으로 만들고, 서버 안의 누르기는 지금처럼 글로 찾는다. 바깥 계약만 번호로 바꿔 누르는 길(`ProviderSteps.press`)을 건드리지 않는다.
- `method`(기억한 방식)는 `{id, name, label}` 이다. 설계의 `{site, label}` 은 `login_method.site` 가 생기는 PR8b2 에서 맞춘다. `providers` 의 `name` 은 카드 문구와 서비스 표시(설계 DECISION50)에 필요해 둔다.
- 그림은 판단 입력에 넣지 않는다. 요약에는 그림 요소의 이름(대체 글, 파일 이름)만 있다. 카드 `GET` 이 그 요소를 `Page.captureScreenshot` 의 `clip` 으로 잘라 응답의 `captcha.image`(data URL)에만 넣는다. 진행 기록과 로그에 두지 않는다.
- 그림 요소를 요약에 넣으면 페이지의 장식 그림이 요소 200개를 채울 수 있다. 폭 60px, 높이 20px 이상이고 화면 넓이의 절반보다 작은 `img`, `canvas` 만 20개까지 넣는다.
- 답(`answer`)과 그림 글자(`captcha`)는 `code` 처럼 진행 기록의 저장 후보에 넣지 않는다. 지금 `BrowserLogins.submitLocked` 는 `username`, `password` 만 기록에 옮기므로 그대로 두고 테스트로 지킨다.

## 작업 항목

### 1. 판단 결과와 확인

- `JudgeStage` 에 `QUESTION`, `CAPTCHA` 를 더한다.
- `LoginJudgment` 에 `Integer question`(질문 글 덩어리), `Integer answer`(답 칸), `Captcha captcha`(`image`, `field`, `refresh` 번호) 를 더한다.
- `LoginJudgmentReader` 가 `question` 은 글 번호, `answer` 와 `captcha.field` 는 글자 칸(`Use.CODE` 와 같은 종류), `captcha.image` 는 `img`/`canvas` 요소, `captcha.refresh` 는 누를 수 있는 요소인지 본다. 어긋나면 판단 실패다.
- `login-judge.txt` 에 두 단계와 칸, 새 기기 확인(받은 번호는 `code`, 다른 기기 승인은 `approval`), 퍼즐과 다른 출처 확인 상자는 `human` 을 적는다. 사이트 이름을 쓰지 않는다.

### 2. 화면 요약의 그림 요소와 잘라 내기

- `login-screen.js` 의 요소 선택에 `img, canvas` 를 더하고 위 크기 조건에 맞는 것만 넣는다. 새 명령 `box` 는 같은 문서의 같은 요소일 때 화면 안으로 옮긴 뒤 문서 기준 좌표와 크기, 화면 크기를 돌려준다.
- `LoginElements` 에 `capture(userId, tab, origin, element)` 를 더한다. 화면 넓이의 절반 이상이면 빈 값이다. PNG data URL 을 돌려준다.

### 3. 카드 상태

- `LoginStep` 에 `QUESTION`, `CAPTCHA` 를 더한다.
- `LoginCardState` 의 `options` 를 `providers`(`Choice{id, name, label}`)로, `method` 를 `Choice` 로 바꾸고 `codeRequests`(`[{id, label}]`), `question`(글), `captcha`(`{image, refresh}`) 를 더한다.
- `LoginJudging.state` 가 `QUESTION` 은 칸 `answer` 와 질문 글, `CAPTCHA` 는 칸 `captcha` 와 잘라 낸 그림을, `CREDENTIALS` 에 `captcha` 가 있으면 칸에 `captcha` 를 더한다. 그림을 자르지 못하면 `UNKNOWN` 과 큰 화면 단추다.
- `CODE` 에서 `codeRequests` 가 둘 이상이면 그 단추를 `codeRequests` 로 보이고 `LoginEntry.actions` 에 넣어 `action` 입구로 누르게 한다. 서버가 하나를 누른 문서면 그 단추를 "다시 보내기" 로 남긴다. "다른 그림" 단추도 `captcha.refresh` 번호로 `actions` 에 넣는다.

### 4. 2단계 인증 요청을 서버가 누르기

- `LoginJudging`(또는 새 작은 도우미)이 카드를 만들 때 아래가 모두 맞으면 그 단추를 `LoginElements.press` 로 한 번 누르고, 누른 문서(`timeOrigin`)를 기록에 둔 뒤 바뀐 화면을 판단한다: 판단이 `code`, `codeRequests` 가 하나, 그 흐름에서 우리가 제출함(`progress.submitted()`), 제출한 화면과 같은 등록 도메인, 그 문서에 보이는 글자 칸이 하나 이상, 그 문서에서 아직 누르지 않음.

### 5. 한 번 쓰는 값 넣기

- `LoginValues.FIELDS` 에 `answer`, `captcha` 를 더한다.
- `LoginFill.picks` 가 `QUESTION` 은 `answer`, `CAPTCHA` 는 `captcha`, `CREDENTIALS` 의 `captcha` 는 아이디, 비밀번호 뒤에 `captcha` 를 고른다. `allowed` 는 `answer` 와 그림 글자만의 `captcha` 를 인증번호와 같은 경계(그 흐름에서 제출한 뒤, 보이는 비밀번호 칸 없음, 글자 칸)로, 아이디와 함께인 `captcha` 는 글자 칸이면 받는다.

### 6. 번호로 고르는 간편 로그인

- `LoginEntry` 에 간편 로그인 번호와 글의 표(`providerIds`)를 두고, `LoginJudging.options` 대신 번호를 붙인 `providers` 를 만든다. 기억한 방식은 글로 만든 번호다.
- 컨트롤러의 `loginMethod` 는 `{id}` 본문을 받고(`LoginActionRequest` 처럼 번호 모양 확인), `ProviderLogins.method` 는 번호로 글을 찾아 지금처럼 누른다. 모르는 번호면 새 선택지를 돌려준다.

### 7. 개발 테스트

- `LoginJudgmentReaderTest`: `question`, `captcha` 정상과 종류가 틀린 번호의 판단 실패.
- `LoginJudgingTest`: `QUESTION`, `CAPTCHA` 카드, 그림을 자르지 못한 `UNKNOWN`, `codeRequests` 둘 이상의 카드, 요청 단추 하나를 제출 뒤 한 번만 누름, 제출 전과 글자 칸 없는 화면에서는 누르지 않음.
- `LoginFillTest`: `answer`, `captcha` 넣기와 비밀번호 칸이 있는 문서에서 거절, 아이디와 함께 넣는 `captcha`.
- `BrowserLoginsTest` 또는 `LoginFillTest`: 답과 그림 글자가 기록의 저장 후보에 남지 않음.
- `LoginValuesTest`: 새 칸 이름을 받는다.
- `ConnectorHandoffLoginControllerTest`, `ProviderLoginsTest`: `{id}` 본문과 모르는 번호.
- `LoginScreenScriptTest`와 `web/test/browser/login-screen-script.spec.ts`: 그림 요소와 `box` 명령.

## 검증

```bash
cd backend && ./gradlew test --tests '*LoginJudgmentReaderTest' --tests '*LoginJudgingTest' --tests '*LoginFillTest' --tests '*LoginValuesTest' --tests '*ProviderLoginsTest' --tests '*ConnectorHandoffLoginControllerTest' --tests '*LoginScreenScriptTest' --tests '*BrowserLoginsTest' --tests '*LoginApprovalsTest' --tests '*LoginJudgeNoSiteRulesTest'
cd backend && ./gradlew checkstyleMain checkstyleTest archTest
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginJudgment.java` | 수정 (질문, 답 칸, 그림 글자) |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/JudgeStage.java` | 수정 (`QUESTION`, `CAPTCHA`) |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/type/LoginStep.java` | 수정 (`QUESTION`, `CAPTCHA`) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginJudgmentReader.java` | 수정 (새 칸 확인) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginJudging.java` | 수정 (새 단계 카드, 요청 단추) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java` | 수정 (답과 그림 글자 넣기) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginEntry.java` | 수정 (번호 표, 누른 요청 문서) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginElements.java` | 수정 (그림 잘라 내기) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 (`box` 명령) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/ProviderLogins.java` | 수정 (번호로 고르기) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 수정 (응답 모양) |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginValues.java` | 수정 (새 칸 이름) |
| `backend/src/main/resources/browser/login-judge.txt` | 수정 (새 단계 지시) |
| `backend/src/main/resources/browser/login-screen.js` | 수정 (그림 요소, `box`) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 (`{id}` 본문) |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/LoginMethodRequest.java` | 수정 (`{id}`) |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgingTest.java` | 수정 (새 단계와 요청 단추) |
| `web/test/browser/login-screen-script.spec.ts` | 수정 (그림 요소) |
