# Phase 03. 연결이 만든 작업을 바인딩의 전문 에이전트에게 선언한 스킬로 맡기고 실행 시각 두 줄을 붙인다

**Execution profile**: standard

## 목표

`connector_id` 가 있는 작업이 발화하면 그 연결이 `READY` 로 붙은 전문 에이전트에게 선언한 스킬로 맡기고, 결과가 기본 대화에 비서 답 하나로 남는다. 입력 끝에 「이번 실행 시각」 과 「직전 실행 시각」 을 붙인다. 직전 실행 시각은 같은 연결 설정에서 성공한 발화만 쓴다(fos-accountbook 요청 R40).

**범위 외**: 작업 만들기(phase 2), 리뷰 내용(fos-accountbook).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/spending-review/design.md` 의 「발화」, spec DECISION13, DECISION14

- 지금 발화는 `TaskRunStarter.start` 가 `prepare`(줄 잠금 트랜잭션)로 판정하고, 지시가 `/에이전트 · 스킬` 이면 `turns.openLockOnly` 와 `SkillDelegations.runScheduled`, 아니면 `turns.open` 과 `ChatService.runScheduledTurn` 으로 돈다. 결과는 `finishSafely` 가 적는다.
- `SkillDelegations.runScheduled` 는 이름으로 에이전트를 찾고 `SkillDelegationQuestions.askScheduled` 로 지시 글을 질문으로 저장한 뒤 `command.command().hermesInput()` 을 Hermes 에 보낸다.
- 기본 비서의 스킬 커맨드는 `ChatTurnRunner` 가 `routed.command().hermesInput()` 으로 바꾼다. 예약 turn 의 의도는 `TurnIntent.Scheduled(notice, tier)` 다.
- 바인딩과 연결의 설정 바꾼 시각은 phase 2 의 `ConnectorTaskQueries` 에 읽기 메서드(그 연결이 `READY` 로 붙은 에이전트 번호, `settings_changed_at`)를 더해 읽는다.
- `TaskRunStarter` 는 499줄, `ChatService` 는 490줄이다(파일 상한 500줄). `TaskRunStarter` 는 먼저 동작을 바꾸지 않고 결과 적기와 알림 줄 도우미(`finishSafely`, `finishFailed`, `latestSystemId`, `noticeSaved`)를 새 클래스 `TaskRunFinisher` 로 옮기는 이동 커밋을 둔 뒤 분기를 더한다. `ChatService` 는 꼬리를 받는 새 오버로드 대신 기존 `runScheduledTurn` 의 인자를 넓혀 줄을 늘리지 않는다.

## 의도 메모

- 카탈로그 읽기와 맡을 곳 찾기는 줄 잠금 트랜잭션 밖에서 한다(설계). 주인 사용자는 `prepare` 가 만들므로, `prepare` 가 끝난 뒤(`Prepared` 에 `connector_id` 와 선언 key 를 더한다) 트랜잭션 밖에서 경로를 정한다. `FAILED` 와 `UNAVAILABLE` 이면 그 줄은 아직 `QUEUED` 다. 줄을 잠그는 새 트랜잭션에서 `QUEUED` 인지 다시 보고 `skip(AGENT_UNAVAILABLE)` 이나 실패로 닫고(대화를 지우고) 알린다. `finishSafely` 는 `RUNNING` 줄만 닫으므로 쓰지 않는다.
- 연결이 만든 작업은 지시를 맡길 글로만 쓴다. 사람이 지시를 `/` 로 시작하게 고쳐도 스킬 커맨드로 다시 읽지 않는다(설계 「발화」).
- 시각 두 줄은 Hermes 입력에만 넣고 기본 대화에 저장하는 질문 글에는 넣지 않는다. 맡기기는 `runScheduledOn` 에 질문 글과 Hermes 입력을 따로 넘기고, 기본 비서 경로는 `TurnIntent.Scheduled` 에 Hermes 입력 꼬리 칸을 더한다.
- R40 의 「설정 세대」 는 `connector_connection.settings_changed_at`(phase 2) 뒤에 시작한 `SUCCEEDED` 발화만 직전으로 본다. 값을 새로 등록하면 그 시각이 바뀌므로 A→B→A 도 세대가 나뉜다. 칸이 비면 경계가 없다.

## 작업 항목

### 1. 맡을 곳 정하기 `task/application/ConnectorTaskRoutes.java` 신규

`resolve(Task, CurrentUser owner)` 가 아래 셋 가운데 하나를 낸다. 카탈로그를 읽지 못하면 `FAILED`, 선언이나 플러그인이 빠졌으면 `PLAIN`(보통 작업), 전문 에이전트가 있으면 `DELEGATE(agent, skill)`, 기본 비서에만 `READY` 로 붙었으면 `PRIMARY_SKILL(skill)`, 어디에도 없으면 `UNAVAILABLE`. `PRIMARY_SKILL` 은 그 스킬이 기본 비서에 켜져 있을 때만이고(`SkillCommandCatalog.enabledNames`), 아니면 `UNAVAILABLE` 이다. 전문 에이전트는 `SkillDelegations` 의 맡기기 대상(지금 private 인 `delegable` 을 public 으로 연다. 기본 비서를 뺀 쓸 수 있는 에이전트) 가운데 그 연결이 `READY` 로 붙은 것이고, 여럿이면 번호가 가장 작은 것이다.

### 2. 실행 시각 두 줄

같은 클래스나 작은 도우미가 `이번 실행 시각: <ISO 8601>` 과 `직전 실행 시각: <ISO 8601>`(없으면 `없음`)을 작업 시간대로 만든다. 직전은 `TaskRunRepository` 의 새 조회(그 작업의 `SUCCEEDED` 발화 가운데 `started_at` 이 경계 뒤이고 이번 발화가 아닌 가장 늦은 것)다.

### 3. `TaskRunStarter` 와 `SkillDelegations`

- `start` 가 연결이 만든 작업이면 경로를 정해 `FAILED` 와 `UNAVAILABLE` 은 그 사유로 닫고 알린다(`FAILED`, `AGENT_UNAVAILABLE`). `DELEGATE` 는 `openLockOnly`, 나머지는 `open` 이다. `markRunning` 의 시각이 이번 실행 시각이다.
- `runTurn` 이 `DELEGATE` 면 `SkillDelegations.runScheduledOn(owner, conversationId, notice, agent, skill, question, hermesInput, tier)` 를 부른다. 이름으로 찾는 지금 `runScheduled` 와 질문 저장, 실행, 결과 전달을 같이 쓴다. 스킬이 켜져 있지 않으면 `SKILL_COMMAND_UNKNOWN` 으로 발화가 실패로 닫힌다.
- `PRIMARY_SKILL` 은 `/<skill> <지시>` 를 질문으로 하고 시각 두 줄을 Hermes 입력 꼬리로 넘긴다. `PLAIN` 은 지금 보통 발화 그대로다.
- `TurnIntent.Scheduled` 에 꼬리 칸을 더하고 `ChatTurnRunner` 가 `asked` 뒤에 붙인다. 기존 2인자·1인자 생성자와 `ChatService.runScheduledTurn` 의 지금 시그니처는 남기고 꼬리를 받는 것을 더해, 기존 테스트(`ChatServiceTest`, `RoomConversationTest`, `SteerServiceTest` 등)를 고치지 않는다.

### 4. 테스트

- `backend/src/test/java/com/bifos/assistant/task/ConnectorTaskFiringTest.java` 신규(가짜 Hermes, 가짜 카탈로그): 전문 에이전트에 붙은 연결의 작업이 발화하면 그 에이전트의 실행이 선언한 스킬 입력으로 돌고 기본 대화에 질문 하나와 비서 답 하나가 남는다. 저장된 질문에는 시각 줄이 없고 Hermes 입력에는 두 줄이 있다. 첫 발화는 「직전 실행 시각: 없음」, 두 번째는 첫 발화의 시작 시각이다. 앞선 발화가 실패나 건너뜀이면 그 시각을 쓰지 않는다. 연결 값을 다른 값으로 다시 등록한 뒤 첫 발화는 「없음」 이고, 그 뒤 성공한 발화가 있으면 다음 발화가 그 시각을 받는다. A→B→A 로 바꿔도 「없음」 이고, 같은 값으로 다시 등록하면 끊지 않는다. 기본 비서에만 붙은 연결은 `/<skill>` 커맨드로 돌고, 그 스킬이 기본 비서에 꺼져 있으면 `SKIPPED`(`AGENT_UNAVAILABLE`)다. 전문 에이전트에 선언한 스킬이 꺼져 있으면 `FAILED` 다. 아무 데도 붙지 않았으면 `SKIPPED`(`AGENT_UNAVAILABLE`), 카탈로그를 읽지 못하면 `FAILED`, 선언이 빠졌으면 보통 발화다.
- `TaskScheduleTest` 에 `0 20 L * *` 의 다음 시각이 말일 20:00(Asia/Seoul, 2월 윤년 포함)인 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorTaskFiringTest' --tests '*TaskRunStarterTest' --tests '*TaskScheduleTest' --tests '*ChatServiceTest' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/application/ConnectorTaskRoutes.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 (연결 작업 경로) |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRunRepository.java` | 수정 (직전 성공 발화 조회) |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SkillDelegations.java` | 수정 (에이전트와 스킬을 직접 받는 맡기기) |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/dto/TurnIntent.java` | 수정 (Hermes 입력 꼬리) |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 (꼬리 붙이기) |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 (꼬리 넘기기) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorTaskQueries.java` | 수정 (READY 바인딩과 설정 바꾼 시각 읽기) |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunFinisher.java` | 신규 (결과 적기 옮김) |
| `backend/src/test/java/com/bifos/assistant/task/ConnectorTaskFiringTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/task/TaskScheduleTest.java` | 수정 (말일 사례) |
