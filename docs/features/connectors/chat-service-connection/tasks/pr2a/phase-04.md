# Phase 04. 연결 끝 알림과 이어 가기

**Execution profile**: standard

## 목표

`service_connect` 줄의 로그인 카드가 `done` 으로 닫힐 때 `then` 이 거짓이면 정해 둔 글을 보내지 않고 알림 줄 "연결됐어요. 이제 ○○ 일을 맡겨 주세요" 를 남기고, 참이면 지금처럼 이어 간다. 저장한 로그인 재로그인으로 끝난 때도 같다.

**범위 외**: 플러그인 연결 카드의 끝(PR2 후반).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 "PR2 연결 끝과 이어 가기", 스펙 DECISION31

- 단추 닫기는 `connector/handoff/application/HandoffButtons.close` 이고 답은 `HandoffCloseResult` 다. 웹은 `CONTINUE`, `STOPPED` 에서만 단추 글을 보낸다(`web/src/lib/handoff.ts`). 읽기 전용 대화는 `HandoffLoginContinuation.resume` 이 서버에서 이어 간다.
- 닫기 본체는 `ConnectorHandoffs.close` 이고, `LOGIN` 넘기기면 커밋 뒤 스케줄러로 `BrowserLogins.end` 를 부른다. 저장 안내 알림 줄은 그 안에서 남는다.
- 뒤에서 끝난 재로그인은 `HandoffRelogins.relogged` 가 닫고 대기 메시지나 서버 이어 가기를 연다.
- 인자 읽기는 phase 3 의 `ServiceConnectArgs` 다.

## 의도 메모

- 저장 안내가 먼저이고 연결 알림 줄이 그 아래다. 그래서 연결 알림 줄은 `ConnectorHandoffs.close` 가 스케줄한 같은 작업 안에서 `logins.end` 가 돌아온 뒤 남긴다.
- `HandoffCloseResult` 에 `CONNECTED`(이 요청이 닫았고 연결 알림 줄을 남겼다, 글을 보내지 않는다)를 더한다. 웹은 모르는 값이 와도 보내지 않지만 타입 목록에 더한다.
- `then` 이 거짓이면 읽기 전용 대화에서도 서버 이어 가기를 열지 않는다.
- `then` 을 읽지 못하면(복호화 실패) 참으로 본다. 틀려도 연결 알림 대신 이어 가기가 될 뿐 권한은 바뀌지 않는다(스펙 DECISION31).
- phase 3 의 `ServiceConnects` 가 줄 없이 재로그인을 마친 때(`then` 거짓)에도 같은 알림 줄을 남기도록 문구 도우미를 한곳(`ServiceConnectArgs.connectedNotice(site)`)에 둔다.

## 작업 항목

### 1. `ConnectorHandoffs.close`

`service_connect` 이고 `outcome == DONE` 이고 `then` 거짓이면, 스케줄한 작업에서 `logins.end(...)` 뒤에 `conversations.post(conversationId, connectedNotice)` 를 부른다. 알림 줄 실패는 경고만.

### 2. `HandoffButtons.close`

`DONE` 이고 `service_connect` 이고 `then` 거짓이면 서버 이어 가기 없이 닫고 `CONNECTED` 를 돌려준다.

### 3. `HandoffRelogins.relogged`

`service_connect` 이고 `then` 거짓이면 대기 메시지와 서버 이어 가기 없이 `DONE` 으로 닫고, 재로그인 알림 줄 뒤에 연결 알림 줄을 남긴다.

### 4. `ServiceConnects`

줄 없이 재로그인을 마치고 `then` 이 거짓이면 연결 알림 줄을 남긴다.

### 5. 웹

`web/src/lib/handoff.ts` 의 닫기 답 타입과 목록에 `CONNECTED`.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffsLoginEndTest.java`: `then` 거짓이면 `logins.end` 뒤에 연결 알림 줄, 참이면 없음, `browser_login` 줄은 그대로.
- `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java`: 닫기 API 가 `CONNECTED` 를 주고 읽기 전용 대화에서도 이어 가지 않음, `then` 참이면 `CONTINUE`.
- `HandoffReloginsTest`: `then` 거짓 재로그인은 대기 메시지 없이 두 알림 줄.
- `ServiceConnectsTest`: 줄 없는 재로그인에서 `then` 이 거짓이면 연결 알림 줄.
- `web/test/node/handoff-route.test.ts` 또는 같은 폴더의 닫기 답 테스트에 `CONNECTED` 면 글을 보내지 않는 사례.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorHandoffsLoginEndTest' --tests '*ConnectorHandoffEndpointTest' --tests '*HandoffReloginsTest' --tests '*ServiceConnectsTest' --tests '*HandoffLoginContinuationTest'
cd web && node --test test/node/handoff-route.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/HandoffCloseResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ServiceConnects.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ServiceConnectArgs.java` | 수정 |
| `web/src/lib/handoff.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffsLoginEndTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffReloginsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/ServiceConnectsTest.java` | 수정 |
| `web/test/node/handoff-route.test.ts` | 수정 |
