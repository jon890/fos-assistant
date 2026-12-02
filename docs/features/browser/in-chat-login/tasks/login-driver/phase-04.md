# Phase 04. 진행 기록, 카드 API, 저장 연결

**Execution profile**: standard

## 목표

넘기기마다 하나인 진행 기록(`BrowserLogins`)과 카드 API(`GET`, `POST .../handoffs/{h}/login`)를 만들고, 로그인이 끝나면 `SavedLogins.save` 로 묻지 않고 저장한다.

**범위 외**: 원격 화면 제출 감지와 `reenter`(뒤 PR), 다시 로그인(PR3).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ7

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 「PR1 카드 API」, 「PR2 저장」, 설계 DECISION6, DECISION7, 스펙 Q6

- 주인 확인과 닫기는 `connector/handoff/application/HandoffButtons.java` 의 모양을 따른다. 대화는 `ConversationAccess.requireOwnId`, 넘기기는 `ConnectorHandoffRepository.findByPublicId` 로 찾고 주인, 대화, 열림, `need == LOGIN`, 탭이 있는지 본다.
- 저장은 `browser/login/application/SavedLogins.save(userId, site, loginHost, LoginCredentials)` 이고 결과 `SaveOutcome.notice()` 가 카드의 `notice` 다.

## 의도 메모

- 진행 기록은 JVM 메모리이고 넘기기 공개 번호가 열쇠다. 값은 `DONE`(저장 뒤), 카드 닫힘, 만든 지 10분 중 먼저 오는 때 지운다. `toString` 은 값을 내지 않는다.
- 같은 넘기기에 요청이 겹치면 뒤의 것은 `BROWSER_LOGIN_BUSY`(409)다.
- 새 비밀번호 표시를 본 흐름이거나 아이디를 모르면 저장하지 않는다(`save_skipped`).
- 본문은 바이트로 읽어 칸만 꺼내고, 형식 오류의 응답과 예외에 본문 조각을 넣지 않는다.

## 작업 항목

### 1. `browser/login/application/BrowserLogins.java`

`view(userId, key, stuckTab)`, `submit(userId, key, stuckTab, values)`, `end(key)`, 10분 점검. 결과 `LoginCardState{site, siteName, step, fields, notice}`.

### 2. `connector/handoff/application/HandoffLogins.java`, 컨트롤러

주인 확인 뒤 `BrowserLogins` 를 부른다. `ConnectorHandoffController` 에 `GET`, `POST /api/v1/chat/conversations/{c}/handoffs/{h}/login`. `HandoffButtons.close` 가 카드를 닫으면 `BrowserLogins.end` 를 부른다.

### 3. 본문 읽기 `browser/login/application/dto/LoginValues.java`

UTF-8 JSON 바이트에서 `username`, `password`, `code` 를 바이트로 꺼낸다. 칸 하나 512바이트 상한, 모르는 칸은 거절.

### 4. 테스트

- `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java`: `DONE` 에서 저장하고 값을 지움, 스위치 꺼짐과 새 비밀번호 흐름은 저장하지 않음, 겹친 요청은 `BROWSER_LOGIN_BUSY`, 10분 뒤 지움, 닫힘에서 칸 비우고 탭 닫음.
- `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffLoginControllerTest.java`: 남의 대화와 닫힌 넘기기는 없는 대화와 같은 응답, 응답 모양, 합성 비밀번호가 응답, 예외 메시지, 로그에 없다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.browser.login.*' --tests 'com.bifos.assistant.connector.handoff.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginCardState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffLoginControllerTest.java` | 신규 |
