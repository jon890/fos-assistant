# Phase 04. 연결 응답에 선언한 작업의 상태를 보이고 화면이 상한 안내와 「매달 말일」 을 보인다

**Execution profile**: standard

## 목표

연결을 읽는 응답에 `scheduledTasks: [{key, title, state}]` 를 더하고, 웹 연결 화면이 `LIMIT_REACHED` 면 한 줄 안내를 보이며, 작업 화면이 `M H L * *` 를 「매달 말일」 로 읽고 고를 수 있다.

**범위 외**: 작업 만들기(phase 2), 발화(phase 3).

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/spending-review/design.md` 의 「연결이 만든 작업의 수명」 끝 단락과 「화면」, spec DECISION12

- 응답은 `ConnectionDtos.ConnectionView` 다. `ConnectorConnectionController` 의 `read`, `register`, `check`, `disconnect` 가 만든다.
- `connector` 가 `task` 를 읽을 수 없으므로 port `connector/connection/application/port/ScheduledTaskStates.java` 를 두고 phase 2 의 `ConnectorScheduledTasks` 가 구현한다. 저장하지 않고 읽을 때 계산한다.
- 웹: 연결 응답 타입은 `web/src/lib/connection.ts`, 연결 화면은 `web/src/components/connector/connector-connection-panel.tsx`, 시각 고르기는 `web/src/lib/task.ts` 의 `ScheduleChoice`, `choiceOf`, `scheduleRequestOf`, `describeSchedule` 와 `web/src/components/task/task-form.tsx` 의 날 고르기다. 단위 테스트는 `web/test/unit/task-schedule.test.ts` 다.

## 의도 메모

- 상태 값은 그 줄의 `state`(`ACTIVE`, `PAUSED`, `ARCHIVED`)이고, 줄이 없고 작업 수가 상한이면 `LIMIT_REACHED` 다. 줄도 없고 상한도 아니면 넣지 않는다(곧 만들어진다).
- 화면 문구는 설계가 정한 「예약 작업이 가득 차 「<title>」 을 켜지 못했어요」 다. 문구 계산은 순수 함수로 두어 단위 테스트한다.

## 작업 항목

### 1. backend 응답

- port `ScheduledTaskStates`: `List<ScheduledTaskState> of(CurrentUser user, String connectorId)`. 결과 dto 는 `connector/connection/application/dto/ScheduledTaskState.java`(`key`, `title`, `state`).
- `ConnectorScheduledTasks` 가 구현한다. 선언은 `ConnectorManifests.find`, 줄은 `TaskRepository`, 상한은 `TaskProperties.maxPerUser` 로 본다. 카탈로그를 읽지 못하면 빈 목록이다.
- `ConnectionView` 에 `scheduledTasks` 칸, 컨트롤러가 응답마다 채운다.

### 2. 웹

- `web/src/lib/connection.ts`: 응답 타입에 `scheduledTasks` 칸만.
- `web/src/components/connector/scheduled-task-notice.tsx` 신규: 안내 줄을 그리는 작은 컴포넌트. `connector-connection-panel.tsx` 는 425줄(줄 수 기준 429줄)이라 그 컴포넌트를 부르는 한두 줄만 더한다. `connection.ts` 도 382줄(상한 400줄)이라 안내 문구 함수는 `web/src/lib/connection-scheduled-tasks.ts` 신규에 둔다.
- `web/src/lib/task.ts`: `monthly` 의 `day` 를 `number | "last"` 로 넓히고 `L` 을 읽고 쓴다. 「매달 말일 HH:MM」.
- `task-form.tsx`: 날 고르기에 「말일」.

### 3. 테스트

- `backend/src/test/java/com/bifos/assistant/task/ConnectorScheduledTasksTest.java` 에 응답 사례(줄이 있으면 그 상태, 상한이면 `LIMIT_REACHED`)를 더하고, `ConnectorConnectionControllerTest` 에 응답에 칸이 있는 사례를 더한다.
- `web/test/unit/task-schedule.test.ts`: `0 20 L * *` 가 말일 고르기로 읽히고 같은 cron 으로 되돌아가며 「매달 말일 20:00」 이다.
- `web/test/unit/connection-scheduled-tasks.test.ts` 신규: `LIMIT_REACHED` 만 안내 줄이 된다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorScheduledTasksTest' --tests '*ConnectorConnectionControllerTest' --tests '*ArchitectureRules*'
cd web && node --test test/unit/task-schedule.test.ts test/unit/connection-scheduled-tasks.test.ts
cd web && pnpm exec tsc --noEmit
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/port/ScheduledTaskStates.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ScheduledTaskState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java` | 수정 (상태 읽기) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectionDtos.java` | 수정 (응답 칸) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectorConnectionController.java` | 수정 (칸 채우기) |
| `backend/src/test/java/com/bifos/assistant/task/ConnectorScheduledTasksTest.java` | 수정 (응답 사례) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 (응답 칸) |
| `web/src/lib/connection.ts` | 수정 (응답 타입) |
| `web/src/lib/connection-scheduled-tasks.ts` | 신규 |
| `web/src/components/connector/scheduled-task-notice.tsx` | 신규 |
| `web/src/components/connector/connector-connection-panel.tsx` | 수정 (안내 줄) |
| `web/src/lib/task.ts` | 수정 (말일) |
| `web/src/components/task/task-form.tsx` | 수정 (말일 고르기) |
| `web/test/unit/task-schedule.test.ts` | 수정 (말일 사례) |
| `web/test/unit/connection-scheduled-tasks.test.ts` | 신규 |
