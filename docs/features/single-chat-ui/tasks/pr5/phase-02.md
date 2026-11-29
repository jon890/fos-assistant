# Phase 02. 브리핑 발화가 기본 대화에서 살펴보기 계기 BRIEFING 으로 돈다

**Execution profile**: standard

## 목표

`BRIEFING` 발화가 기본 대화에서 기본 비서의 살펴보기 turn 하나를 열고, 답을 보통 답 하나로 남기며, 조용한 시간 밖이면 `MORNING_BRIEFING` 푸시 한 줄을 보낸다. 고를 것이 없거나 연결이 없으면 아무것도 남기지 않는다.

**범위 외**: 맡기기와 도구 판정, 기억 판정(phase 3), 화면(phase 4).

## 컨텍스트

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「아침 브리핑」 의 「발화」, 「결과」, `docs/adr/ADR-20261130-morning-briefing.md`

- 발화한 줄은 `task/application/TaskRunStarter.start` 가 연다. `CHECK` 는 `startCheck` 로 가서 `ProactiveCheckService.startScheduled` 를 부르고, 저장한 살펴보기 줄을 `markCheckRunning` 으로 발화 줄에 잇는다. 끝난 결과는 `recoverChecks` 가 다음 tick 에 회복한다. 바쁘면(`USER_BUSY`, `CONVERSATION_BUSY`) `QUEUED` 로 남아 `start-timeout` 뒤 `BUSY` 로 건너뛴다.
- 살펴보기 한 번은 `ProactiveCheckService.open` → `ProactiveCheckRun`(`CheckTurn` 구현) → `ChatService.runProactiveCheck` → `ChatTurnRunner.runTurn` → `ChatTurnLifecycle.finishCheck` 다. 답 조각은 흘리지 않는다. `CheckAnswer(text, notice, omit)` 가 남길 모양을 정한다.
- `ChatTurnRunner.runTurn` 은 살펴보기 turn 에 맡길 곳 구역(`DelegationTargetsInstructions`)을 넣지 않고, 대화방의 날 바뀜(`roomLead`)도 사람이 보낸 turn 과 다시 생성에만 건다.
- 상한은 `ProactiveCheckLimits`(시간, 도구 호출)가 지킨다. 브리핑은 이 상한을 받지 않는다(설계 DECISION14).
- 조용한 시간은 `task/application/ProactiveQuietHours.quiet(zone, now)` 이고 `proactive` 의 port `CheckNotificationPolicy` 를 `task` 가 구현한다. 알림은 `NotificationService.notify` 가 저장하고 커밋 뒤 웹 푸시로 간다.
- 연결 판정은 `task` 가 한다. `connector` 가 `proactive` 보다 위층이라 `proactive` 가 바인딩을 읽지 못한다. 맡길 수 있는 전문 에이전트는 요청자가 시작할 수 있는 에이전트 가운데 기본 비서가 아니고 `READY` 바인딩·`READY` 연결이 있고 그 profile 에 fos-ctx 판정 plugin(`tool_guard`)이 있는 것이다. 바인딩은 `ConnectorBindingRepository.findUsableByAgentIds`, 판정 plugin 은 대시보드 `/api/connectors?profile=` 응답의 `tool_guard` 다(`HttpHermesConnectorClient.readConnector`).
- 자동 turn 의 날 바뀜은 PR1a 와 이 PR 가운데 먼저 머지되는 쪽이 만든다. PR1a 가 먼저 들어오면 main 을 합치고 같은 것을 두 번 만들지 않는다.

## 의도 메모

- 기본 비서의 점검 대화에서 돌리고 옮기는 안은 ADR 이 기각했다(브리핑 뒤 이어 묻기를 비서가 모른다).
- 예약 작업 `TURN` 으로 돌리는 안도 기각했다(읽기 경계가 없고 `[SILENT]` 가 잠깐 보인다).
- 첫 브리핑 안내 줄은 앞선 `BRIEFING` 살펴보기 가운데 답을 남긴(`outcome = FINDINGS`) 것이 없을 때만 남긴다.

## 작업 항목

### 1. 계기와 진입점

- `CheckTrigger.BRIEFING`. `unattended()` 와 `silentWhenEmpty()` 는 참. `limited()`(새)는 `BRIEFING` 만 거짓.
- `ProactiveCheckService.startBriefing(CurrentUser, Agent primary, List<String> delegateCodes, Consumer<ProactiveCheck>)`: 기본 대화(`RoomConversations.findOrCreate`)에서 백그라운드 잠금으로 연다. 읽지 않은 보고로 건너뛰지 않는다. `writes_allowed = true` 로 적는다.

### 2. `ProactiveCheckRun` 의 브리핑 모양

- 지시는 `ProactiveCheckInstructions.BRIEFING_RULES`(새). 결과 블록과 `DIRECT_RULE` 을 넣지 않는다. 연결한 서비스는 맡길 수 있는 에이전트에 읽기만 맡기고 `agent_status` 의 기다리기로 결과를 받으라고, 고를 것이 없으면 `[SILENT]` 만 답하라고, 쓰기는 승인으로 준비만 하라고 쓴다.
- 입력은 시작 문장, Asia/Seoul 의 지금 시각, 맡길 수 있는 에이전트 code 목록이다.
- `CheckTurn` 에 `delegates()`(기본 거짓)와 `rollsRoom()`(기본 거짓)을 더하고 브리핑은 참을 돌려준다. `ChatTurnRunner` 는 `delegates()` 가 참이면 맡길 곳 구역을 넣고, `rollsRoom()` 이 참이면 `roomContext.rollIfNewDay` 와 `carriedLead` 를 붙인다.
- 상한: `ProactiveCheckLimits` 가 `limited()` 가 거짓이면 시간 상한 스레드를 띄우지 않고 도구 호출을 세기만 한다.
- 결과: `ProactiveCheckResults.answer` 가 `BRIEFING` 이면 결과 블록을 읽지 않는다. 앞뒤 공백을 뗀 답이 `[SILENT]` 와 정확히 같거나 비면 `omit`, 아니면 `ASSISTANT` 답이다. outcome 은 각각 `NOTHING_NEW`, `FINDINGS`. 제안과 보고는 없다.

### 3. 끝난 뒤

- `ProactiveCheckService.finish` 의 돌아온 길에서 브리핑이 답을 남겼으면, 처음이면 안내 알림 줄을 남기고, `CheckNotificationPolicy.briefingPushAllowed(userId, now)` 가 참이면 `MORNING_BRIEFING`(제목 「아침 브리핑」, 본문 「오늘 아침 브리핑이 도착했어요」, 갈 곳은 기본 대화)을 만든다.
- `NotificationKind.MORNING_BRIEFING`.
- `CheckNotificationPolicy` 에 `briefingPushAllowed` 를 더하고 `ProactiveQuietHours` 가 구현한다. `allows` 는 `BRIEFING` 도 조용한 시간에 막는다(브리핑 트리가 만든 승인 알림).

### 4. 발화 줄이 브리핑을 연다

- `TaskRunStarter.start` 가 `BRIEFING` 을 `startBriefing` 으로 보낸다. `prepare` 의 `agentUsable` 을 `BRIEFING` 에서는 기본 비서로 본다.
- `TaskRunStarter.java` 는 469줄이라 파일 길이 상한(500줄)에 가깝다. 브리핑을 여는 일(대상 고르기, `startBriefing` 호출, 발화 줄 잇기)은 `BriefingTargets` 에 두고 `TaskRunStarter` 에는 분기와 공용 `skipCheck`·`markCheckRunning` 호출만 둔다.
- `task/application/BriefingTargets`(새): 기본 비서 profile 의 `tool_guard` 가 없으면 `BLOCKED`, 맡길 수 있는 전문 에이전트가 없으면 `NO_CONNECTIONS` 로 발화를 건너뛴다(Hermes 를 부르지 않는다). 대시보드를 읽지 못하면 `BLOCKED` 다.
- `HermesConnectorClient.readToolGuard(profile)`(새 default 메서드)는 어느 플러그인과도 맞지 않는 이름으로 `readConnector` 를 불러 profile 단위의 `tool_guard` 를 읽는다. `HttpHermesConnectorClient`(494줄)는 설치되지 않은 플러그인의 상태를 낼 때 읽은 `tool_guard` 를 버리지 않게 그 한 줄만 고친다.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java`(새, 가짜 Hermes): 답이 기본 대화에 `ASSISTANT` 하나로 남고 `MORNING_BRIEFING` 이 생김, 22시~07시면 알림 없음, `[SILENT]` 면 메시지와 알림 없음, 연결 없음이면 Hermes 를 부르지 않고 `NO_CONNECTIONS`, 첫 브리핑 뒤에만 안내 줄, 열지 않은 앞 브리핑이 있어도 돎, 기본 대화가 바쁘면 `QUEUED` 로 남음, 날을 넘긴 브리핑의 입력에 요약 단락이 붙음, 도구 호출이 살펴보기 상한을 넘어도 멈추지 않음.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.proactive.BriefingRunTest' --tests 'com.bifos.assistant.task.TaskRunStarterTest' --tests 'com.bifos.assistant.proactive.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/type/CheckTrigger.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckLimits.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/BriefingFinish.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/port/CheckNotificationPolicy.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/port/CheckTurn.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ProactiveQuietHours.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/hermes/application/port/HermesConnectorClient.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/infra/HttpHermesConnectorClient.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` | 신규 |
