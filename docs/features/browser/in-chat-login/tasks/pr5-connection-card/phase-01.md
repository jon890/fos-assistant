# Phase 01. Control Plane 이 탭 없는 connection 넘기기를 받고 연결 카드 API 를 낸다

**Execution profile**: standard

## 목표

fos-ctx 가 알리는 `need: "connection"`(탭 없음)을 넘기기 줄로 적고, 웹의 연결 카드가 읽을 `GET /api/v1/chat/conversations/{c}/handoffs/{h}/connection` 을 만든다.

**범위 외**: fos-ctx 와 플러그인(phase 2), 웹(phase 3), 기능 README(phase 4). 저장은 새 API 를 만들지 않고 지금 연결 등록 API 와 단추 연결을 웹이 그대로 부른다.

## 컨텍스트

**요구사항**: REQ17

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 REQ17, DECISION45, DECISION46, `docs/features/browser/in-chat-login/design.md` 의 "PR5 연결 칸을 대화에서 받기", `docs/adr/ADR-20261111-connector-handoff.md`

- 넘기기 어휘는 `backend/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffNeed.java` 다. `fromPlugin` 이 참인 값만 플러그인 알림으로 받는다.
- 알림의 서명과 모양 검사는 `connector/handoff/application/dto/ConnectorHandoffRequest.java` 다. 지금은 탭 없는 넘기기를 `HUMAN_BROWSER` 만 받는다.
- 줄 기록과 알림은 `ConnectorHandoffs.record` 다. `LOGIN` 만 알림을 미루고 나머지는 바로 `announce` 한다. connection 도 바로 알린다.
- 카드 닫기는 `HandoffButtons.close` 가 이미 일반으로 한다. `DONE` 이면 연결이 `DISCONNECTED` 일 때 이어 가지 못한다고 답한다. 탭이 없으면 탭 검사를 건너뛴다. 이 PR 에서 바꾸지 않는다.
- 같은 플러그인의 다음 호출이 넘기기 없이 성공하면 `ConnectorHandoffs.onPluginCallEnded` 가 앞선 카드를 닫는다. connection 도 같다.
- 카드 API 의 주인 확인은 `HandoffLogins.open` 의 모양(주인, 대화, 열린 넘기기, 단계)을 따른다. 아니면 `CONVERSATION_NOT_FOUND` 다.
- 단추 연결을 지금 쓸 수 있는지는 포트 `connector/connection/application/port/ConnectionOAuth.ready(manifest)` 가 답한다. 카탈로그 선언은 `ConnectorCatalogCache.find`, 사용자의 연결 상태는 `ConnectorConnectionRepository.findByUserIdAndConnectorId` 다.
- 칸 선언은 `hermes/application/dto/ConnectorField.java` 와 `hermes/infra/ConnectorCatalogDecoder.field` 가 읽는다. 대시보드는 `fields` 의 칸 객체를 그대로 넘기므로 새 칸 `guide` 를 대시보드에서 고치지 않아도 Control Plane 에 닿는다.

## 의도 메모

- 저장 API 를 새로 만들지 않는다. 설계가 "지금 연결 등록 API 의 같은 검사와 같은 저장 경로" 를 정했고, 같은 길을 두 번 만들면 비밀값이 다니는 곳이 늘어난다.
- `guide` 는 `{url, text}` 다. `url` 이 `https://` 가 아니거나 `text` 가 비었거나 200자를 넘으면 그 칸의 `guide` 만 버리고(null) 카탈로그는 그대로 둔다. 틀린 선언 하나로 플러그인이 카탈로그에서 빠지지 않게 한다.
- 카드 응답에 연결 값(비밀 앞부분 포함)을 넣지 않는다. 상태와 선언만 낸다.
- 공통 실행 지침에 "연결 값을 대화에 쓰지 말고 카드에 넣어 달라" 는 짧은 절을 더한다(설계의 PR5 절). 이미 있는 `ApprovalCardInstructions` 에 절 하나를 더하고 새 파일을 만들지 않는다.

## 작업 항목

### 1. `HandoffNeed` 에 `CONNECTION("connection", "서비스 연결이 필요해요", true)` 을 더한다

javadoc 에 탭 없는 넘기기이고 플러그인 연결 칸이 비었거나 서비스가 거절했을 때라고 적는다.

### 2. `ConnectorHandoffRequest.verify` 가 탭 없는 넘기기를 `HUMAN_BROWSER` 와 `CONNECTION` 에서 받는다

`CONNECTION` 은 탭이 있어도 거절한다(탭을 남기는 단계가 아니다). 거절 문구는 로그 전용이다.

### 3. `ConnectorField` 에 `ConnectorFieldGuide guide`(null 가능)를 더하고 디코더가 읽는다

새 record `hermes/application/dto/ConnectorFieldGuide.java`(`url`, `text`). `ConnectorCatalogDecoder.field` 가 위 규칙으로 읽는다. 지금 8개 인자 생성자는 `guide` 를 null 로 두는 보조 생성자로 남겨 다른 호출부를 고치지 않는다.

### 4. 연결 카드 서비스와 응답

- `connector/handoff/application/HandoffConnections.java`: `view(CurrentUser, Long conversationId, UUID handoffId)` 가 주인의 대화에 열린 `CONNECTION` 넘기기를 찾고, 카탈로그 선언과 연결 상태로 `ConnectionCardView` 를 만든다. 카탈로그에 없으면 필드 없이 `available=false` 를 낸다.
- `connector/handoff/application/dto/ConnectionCardView.java`: `{connectorId, connectorTitle, status, saved, available, oauth: {provider, ready, fields} | null, fields: [{key, label, description, secret, required, pattern, options, guideUrl, guideText}]}`. `status` 는 `ConnectionStatus` 이름이다. `saved` 는 연결이 `READY` 이고 확인 시각(`checkedAt`)이 넘기기 시각보다 뒤일 때 참이다. 연결 칸이 선택인 플러그인(커리어의 `github_token`)은 카드가 뜰 때 이미 `READY` 라 상태만으로는 저장했는지 알 수 없다. 웹은 `saved` 로만 카드를 닫는다.
- `ConnectorHandoffs.onPluginCallEnded` 는 `CONNECTION` 넘기기를 같은 `hermes_tool` 의 성공으로만 닫는다. 연결 칸을 쓰지 않는 다른 도구(`check_connection`, 원티드 도구)는 연결 없이도 성공해, 그 성공으로 닫으면 저장 없이 카드가 사라진다.
- `ConnectorHandoffController` 에 `GET /api/v1/chat/conversations/{conversationId}/handoffs/{handoffId}/connection` 을 더한다.

### 5. `context/application/ApprovalCardInstructions.SECTION` 에 "# 연결 카드" 절

플러그인 결과가 연결이 필요하다고 하면 대화의 연결 카드에서 연결해 달라고 안내하고, token 같은 연결 값을 대화에 쓰라고 하지 않으며, 사용자가 대화에 붙여 넣으면 그 값을 쓰지 않고 카드나 "외부 서비스 연결" 에 넣어 달라고 안내한다.

### 6. 테스트

- `ConnectorHandoffRequestTest`: 탭 없는 `connection` 을 받고, 탭 있는 `connection` 은 거절한다.
- `ConnectorHandoffEndpointTest`: 탭 없는 `connection` 알림이 줄을 적고 알림 한 건을 내며 목록 API 에 `need: CONNECTION`, `tab: null` 로 보인다. 연결 카드 API 가 주인에게만 선언과 상태를 돌려주고 남에게는 404 다. 연결이 있는 상태에서 "다 했어요" 가 `CONTINUE` 다.
- `HttpHermesConnectorClientTest`: `guide` 가 맞으면 읽고, `http://` 주소나 빈 글이면 그 칸의 `guide` 만 null 이다.
- `ToolFailureInstructionsTest` 또는 지침 글 테스트: 새 절이 공통 지시문에 들어간다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorHandoffRequestTest' --tests '*ConnectorHandoffEndpointTest' --tests '*HttpHermesConnectorClientTest' --tests '*ToolFailureInstructionsTest' --tests '*ArchitectureRules*'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffNeed.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/ConnectorHandoffRequest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorField.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/dto/ConnectorFieldGuide.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/ConnectorCatalogDecoder.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffConnections.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ConnectorHandoffs.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/ConnectionCardView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffRequestTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/hermes/HttpHermesConnectorClientTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ToolFailureInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffLoginControllerTest.java` | 수정 (생성자 인자) |
| `backend/docs/data-schema.md` | 수정 (`handoff_need` 값) |
