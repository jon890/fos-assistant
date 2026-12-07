# Phase 01. 설정 합치기와 대기 줄 판단 칸, 말풍선 상태 값

**Execution profile**: standard

## 목표

**기능 설정을 하나로 합치고 사용자마다 켜는 길을 둔다**

이전 steer 설정(`assistant.chat.steer.enabled`)을 지우고 `assistant.chat.mid-turn.*` 하나로 판단, 넣기, 맡긴 일 구역을 함께 켜고 끈다(스펙 DECISION22). 테스트가 사용자마다 켤 수 있어야 켠 테스트와 끈 테스트가 서버 하나를 나눠 쓴다(설계 DECISION17).

**범위 외**: 판단 자체(phase 02, 05), 맡긴 일 구역(phase 05).

**대기 줄의 판단 칸과 말풍선 상태 값을 저장한다**

판단 상태를 대기 줄 JSON 의 글마다 두고(버전 3 포함), 이번에 보낼 글 묶음과 말풍선 한 줄(`steer_state` 새 값, `sent_parts` 의 `line`)을 저장 모델에 더한다. 판단 서비스(phase 03)가 쓸 저장 바탕이다.

**범위 외**: 판단을 부르는 일(phase 02, 05), API 응답에 보이기(phase 04).

## 컨텍스트

- Hermes v0.23.5(`hermes_contract.py` 의 `HERMES_COMMIT`) 소스의 `_handle_steer_run`, `terminal_run_status`, `SessionAuthority.steer_agent` 를 구현 전에 다시 읽었다. 받는 때, 거절 코드, 응답 모양, `pending_steer` 가 설계 계약 표와 같다. 새로 보인 차이는 agent 가 붙기 전에 받은 글을 붙을 때 넣는 것(그래도 200)뿐이다. 이 결과를 `hermes/docs/contract/runs-api.md` 의 steer 절에 이 phase 에서 적는다.

**기능 설정을 하나로 합치고 사용자마다 켜는 길을 둔다**

**요구사항**: REQ10

**근거 문서**: `docs/features/chat/mid-turn-message/spec.md`, `docs/features/chat/mid-turn-message/design.md` 의 "설정", "검증 전략"

- 지금 `SteerProperties(enabled)` 를 `SteerService.eligible` 이 읽는다(`backend/core/src/main/java/com/bifos/assistant/chat/nextturn/`).
- steer 요청 제한 시간 `assistant.chat.steer.timeout` 은 Hermes 클라이언트가 따로 읽으므로 그대로 둔다.
- 테스트 지원 경로는 `ASSISTANT_TESTSUPPORT_ENABLED` 일 때만 열리고 컨트롤러는 `backend/core/src/testFixtures/` 에 둔다(설계 "검증 전략").

**대기 줄의 판단 칸과 말풍선 상태 값을 저장한다**

**요구사항**: REQ4, REQ6, REQ8

**근거 문서**: `docs/features/chat/mid-turn-message/design.md` 의 "대기 글의 판단 상태", "말풍선의 한 줄"

- 대기 줄: `chat/conversation/domain/PendingMessages.java`, `PendingMessage.java`, `chat/conversation/application/PendingMessageStore.java`(버전 1, 2).
- 질문 저장: `chat/turn/application/ChatTurnRouting.saveQuestion`, `ChatService.runPendingMessages` 가 지금 `ids()`, `merged()`, `carriedMessageIds()`, `questionText()`, `questionParts()` 로 줄 전체를 쓴다.
- 말풍선 상태: `chat/conversation/domain/type/SteerState.java`. 다시 생성과 `runStopReply` 가 쓰는 마지막 사용자 행 판정은 `ChatTurnRouting.answerableMessages` 와 `RoomLines.interjected`.
- `ChatTurnStopper.stopTurnChildren` 은 자식 줄의 `agentId` 로 `agents.findById` 를 부른다. 에이전트 없는 판단 줄(phase 02)이 생기므로 null 을 건너뛴다.

## 작업 항목

### 기능 설정을 하나로 합치고 사용자마다 켜는 길을 둔다

#### 1. `chat/turn/config/MidTurnProperties`

`@ConfigurationProperties("assistant.chat.mid-turn")` 레코드 `enabled`(기본 false), `judgeProfile`(기본 `fos-mid-turn-judge`), `judgeTier`(기본 `INSTANT`), `judgeTimeout`(기본 10s). `SteerProperties` 는 지운다. `application.yml` 에 `enabled: ${ASSISTANT_CHAT_MID_TURN_ENABLED:false}` 를 둔다. steer `enabled` 키와 환경 변수를 지운다(테스트 설정, E2E 와 브라우저 기동 값 포함).

#### 2. "이 사용자에게 켜졌나" 판정 `MidTurnSwitch`(chat/turn)

`turn` 이 맡긴 일 구역(phase 05)에서, `nextturn` 이 판단과 넣기에서 함께 쓰므로 하위 기능 순서(`turn` < `nextturn`)에서 앞인 `chat/turn` 에 둔다.

`enabledFor(Long userId)` 는 설정이 켜졌거나 포트 `MidTurnTestUsers` 빈 가운데 하나가 그 사용자를 담으면 참이다. 운영에는 구현 빈이 없어 늘 거짓이다. 백엔드 통합 테스트는 테스트 지원 경로를 켜지 않으므로 `IntegrationTestDoubles` 가 `MidTurnTestUsersList` 빈을 두고, 브라우저와 E2E 서버는 테스트 지원 컨트롤러가 구현한다. 둘이 함께 떠도 판정은 모든 빈을 본다. testFixtures 에 목록 구현과 `POST/DELETE /api/v1/test-support/mid-turn/users/{userId}` 컨트롤러를 두고 `assistant.test-support.enabled` 로 막는다(기존 test-support 컨트롤러 패턴을 따른다).

#### 3. `SteerService.eligible` 이 `MidTurnSwitch` 를 쓴다

이전 steer 설정을 쓰던 곳을 모두 바꾼다.

#### 4. 테스트

`MidTurnSwitchTest`: 설정 꺼짐+목록 없음은 거짓, 설정 켬은 참, 목록에 든 사용자만 참. 기존 steer 테스트가 설정 대신 사용자 켜기를 쓰게 고친다.

### 대기 줄의 판단 칸과 말풍선 상태 값을 저장한다

#### 1. `PendingMessage` 판단 칸

`judgment`(enum `PendingJudgment`: `JUDGING`, `LATER`, `CARRY`, `STOPPING`, `STOPPING_THEN_SEND`, `SEND_FIRST`), `judgedExecutionId`, `judgedSince` 를 더하고 `withJudgment(...)` 를 둔다.

#### 2. `PendingMessages`

`nextBatch()`(멈추지 않음이면 줄 전체, 멈췄고 `SEND_FIRST` 가 있으면 그 글들, 아니면 없음), `sendable()` 은 묶음이 비지 않았는지. `blockedBySteering()` 을 `steering` 이나 `JUDGING`, `STOPPING`, `STOPPING_THEN_SEND` 가 있으면 참으로 넓힌다. 묶음 위의 `ids()`, `merged()`, `carriedMessageIds()`, `questionText()`, `questionParts()` 를 `Batch` 값으로 옮긴다. 조각에 `line` 을 단다(`CARRY` 는 `CARRIED_OVER`, `SEND_FIRST` 는 `STOPPED`).

#### 3. `PendingMessageStore` 버전 3

판단 칸만 있으면 버전 1 이나 2 에 칸을 더해 쓴다. `STOPPING`, `STOPPING_THEN_SEND`, `SEND_FIRST` 가 하나라도 있으면 버전 3 이다. 읽기는 1, 2, 3 을 받는다.

#### 4. `SteerState` 와 `SentParts.Part.line`

`RESENT`, `STOPPED`, `ALREADY_DONE` 를 더한다. `SentParts.Part` 에 선택 칸 `line` 을 버전 그대로 더한다. `SteerLedger.carryForward` 를 `UNCONFIRMED`, `NOT_DELIVERED` 는 `RESENT`, `DELIVERED` 는 `CARRIED_OVER`, 나머지는 그대로 두게 고친다.

#### 5. 묶음으로 질문을 만든다

`ChatService.runPendingMessages` 와 `TurnIntent.Fresh` 가 `nextBatch()` 로 만든 값을 쓰고, `saveQuestion` 은 그 묶음의 번호만 줄에서 뺀다.

#### 6. 마지막 사용자 행 판정

`RoomLines.notAnswerable(message)`(알림 줄, 옮긴 줄, `STOPPED`, `ALREADY_DONE` 행)를 두고 `answerableMessages` 와 그 판정을 쓰던 곳을 모두 바꾼다(`grep -rn "interjected(" backend/core/src/main`).

#### 7. 자식 중지의 null 에이전트

`ChatTurnStopper.stopTurnChildren` 이 `agentId` 가 null 인 줄을 건너뛴다.

#### 8. 테스트

`PendingMessagesTest`(`nextBatch` 세 경우, 막는 판단), `PendingMessageStoreTest`(버전 3 읽고 쓰기, 판단 칸만이면 버전 1과 2 유지), `SentPartsTest`(`line` 읽고 쓰기, 앞 형식 읽기), `SteerSettleTest`(`carryForward` 규칙), 다시 생성과 마무리 답 통합 테스트(마지막 행이 `STOPPED` 면 건너뜀). `SteerLedgerTest`, `ChatTurnRoutingTest`, `RoomLinesTest`, `ChatTurnStopperTest` 는 없으므로 기존 통합 테스트에 사례를 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*MidTurnSwitch*' --tests '*PendingMessages*' --tests '*SentParts*' :app:test --tests '*Steer*' --tests '*PendingMessage*' --tests '*Regenerat*' --tests '*StopReply*'
```

```bash
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/config/MidTurnProperties.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/config/SteerProperties.java` | 삭제 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/MidTurnSwitch.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/SteerService.java` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/MidTurnTestUsersController.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/MidTurnSwitchTest.java` | 신규 |
| `backend/core/src/main/resources/application.yml` | 수정 |

| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessage.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/PendingMessages.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/type/PendingJudgment.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/PendingMessageStore.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/type/SteerState.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomLines.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRouting.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnStopper.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/NextTurnDispatcher.java` | 수정 |
| `hermes/docs/contract/runs-api.md` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/MidTurnTestUsersList.java` | 신규 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/IntegrationTestDoubles.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/nextturn/application/SteerLedger.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/TurnIntent.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/SteerSettleTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/SteerServiceTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/PendingMessagesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/PendingMessageStoreTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/SentPartsTest.java` | 수정 |
