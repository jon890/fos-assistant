# Phase 02. 같은 실행 안에서 이어 가기와 막은 꺼내기 알림

**Execution profile**: standard

## 목표

플러그인 넘기기는 fos-ctx 가 25초까지 응답을 기다리고, Control Plane 이 20초 안에 다시 로그인하면 `{"relogged": true}` 로 결과를 `[다시 로그인]` 글로 바꾼다. 에이전트 도구는 줄을 적기 전에 다시 로그인하고 성공하면 탭을 새로 고쳐 다시 읽는다.

**범위 외**: 승인한 주문서 채우기(index 의 deferred), 웹 문구(phase 03).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ15

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR3 같은 실행 안에서 이어 가기", "PR3 꺼내기 전 확인"

- `ConnectorHandoffs.record` 가 넘기기 줄과 알림, 변경 사건을 한 트랜잭션에서 낸다. 로그인 넘기기는 알림과 사건을 미루고 트랜잭션 밖에서 다시 로그인한다.
- 에이전트 도구는 `connector/action/application/BrowserLoginRequester.java` 와 `mcp/browser/application/BrowserLoginSignal.java`, `mcp/application/McpBrowserTabTools.java` 의 `readPage` 다.
- fos-ctx 는 `hermes/plugins/fos-ctx/handoff.py` 의 `report_handoff` 와 `hooks.py` 의 `transform_tool_result` 다.

## 의도 메모

- 상한을 넘거나 옛 fos-ctx 면 뒤에서 이어 돌리고, 끝나 `DONE` 이면 넘기기를 `DONE` 으로 닫고 정해 둔 글을 대기 메시지로 넣는다. 읽기 전용 대화면 지금 `HandoffLoginContinuation` 으로 이어 간다.
- 닫은 까닭 `RELOGGED` 는 VARCHAR(20) 칸에 들어가 마이그레이션이 필요 없다. `TaskActionRow.closedByCall` 에는 넣지 않는다. 같은 실행이 이어 가므로 다른 turn 을 묶을 필요가 없고, 맡긴 일 카드의 끝 상태는 실행 상태로 정해진다.
- 목록 API 에서 빼는 것은 동기로 기다리는 20초 동안뿐이다. 상한을 넘기면 미룬 사건을 내 카드가 뜨고, 카드 상태 API(`HandoffLogins.view`)는 그 넘기기의 다시 로그인이 도는 동안 `notice: "relogging"` 을 돌려준다.
- 성공하면 대화에 알림 줄 "저장한 로그인으로 ○○에 다시 로그인했어요" 를 남긴다(스펙 DECISION14). 두 경로 모두다.
- 막은 꺼내기 알림의 원인 번호는 사용자와 사이트로 만든 이름 기반 UUID 라 같은 사이트의 읽지 않은 알림이 있으면 더하지 않는다. `site_blocked` 는 알리지 않는다.
- 대화 밖 실행(예약 작업)의 넘기기는 지금처럼 다시 로그인하지 않는다. 카드와 대기 메시지를 보낼 곳이 없다.
- fos-ctx 가 먼저 끊어 응답을 쓰지 못한 것은 Control Plane 이 알아채지 못한다. 상한 차이(5초)로 막고, 설계의 그 줄을 알려진 한계로 고친다.
- Control Plane 이 다시 뜨면 미룬 알림이 사라진다. `LeftLoginTabSweep` 의 기동 점검이 1분 넘게 알림 없이 열린 `LOGIN` 넘기기에 알림을 낸다. 운영 코드가 상한을 넘으면 이 점검을 deferred 로 옮긴다.

## 작업 항목

### 1. `HandoffOutcome.RELOGGED`

### 2. `ConnectorHandoffs.record` 와 새 `HandoffRelogins`

`record` 가 로그인 넘기기의 알림과 사건을 미룬 결과를 돌려주고, `HandoffRelogins.run(action, wait)` 가 꺼내기 전 확인(줄이 열림, 주인, 탭)을 하고 `attempt` 를 부른 뒤 결과 표대로 닫거나 미룬 알림을 낸다. `open` 은 다시 로그인 중인 넘기기를 뺀다. 막은 꺼내기는 `SAVED_LOGIN_BLOCKED` 를 같은 사이트의 읽지 않은 알림이 없을 때만 낸다.

### 3. `BrowserLoginRequester` 와 `BrowserLoginSignal`

줄을 적기 전에 `attempt` 를 부르고 `DONE` 이면 `relogged` 를 돌려준다. `mcp` 는 탭을 새로 고친 뒤 다시 읽는다.

### 4. fos-ctx `report_handoff` 와 `hooks.py`

`need` 가 `login` 이면 `relogin: true` 와 25초 상한으로 보내고, 응답이 `{"relogged": true}` 면 `hooks.py` 가 결과를 정해 둔 글로 바꾼다. 격리 profile 에서도 바꾼다. 바꾼 글은 `<external-data>` 로 감싸지 않는다. Control Plane 은 본문의 `relogin` 칸을 서명 밖에서 읽는다(컨트롤러).

### 5. 공통 실행 지침의 `[다시 로그인]` 절

### 6. 테스트

`HandoffReloginsTest`(신규), `ConnectorHandoffEndpointTest`, `McpBrowserTabToolsTest`, `hermes/tests/test_fos_ctx.py`.

## 검증

```bash
cd backend && ./gradlew test --tests '*HandoffRelogin*' --tests '*ConnectorHandoff*' --tests '*McpBrowserTabTools*' --tests '*ContextAssembler*'
cd hermes && python3 -m pytest tests/test_fos_ctx.py -q
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserLoginRequester.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/port/BrowserLoginRequests.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserLoginSignal.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationTargetType.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` | 수정 |
| `hermes/plugins/fos-ctx/handoff.py` | 수정 |
| `hermes/plugins/fos-ctx/hooks.py` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/LeftLoginTabSweep.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `hermes/tests/test_fos_ctx.py` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffReloginsTest.java` | 신규 |
