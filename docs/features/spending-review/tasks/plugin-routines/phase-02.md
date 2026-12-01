# Phase 02. 연결이 준비되면 선언한 작업을 만들고, 끊으면 멈추고, 다시 연결하면 켠다

**Execution profile**: standard

## 목표

`task` 에 선언을 가리키는 컬럼 셋을 더하고, 연결의 준비와 해제를 `connector` 의 port 로 알려 `task` 가 그 사용자의 예약 작업을 만들고 멈추고 다시 켠다. 기동 직후와 매일 한 번 빠진 작업을 만든다.

**범위 외**: 발화(phase 3), 연결 응답의 `scheduledTasks`(phase 4).

## 컨텍스트

**요구사항**: REQ1, REQ6

**근거 문서**: `docs/features/spending-review/design.md` 의 「`task` 의 새 컬럼」, 「연결이 만든 작업의 수명」, spec DECISION11, DECISION12

- 마이그레이션 번호는 예약했다: `backend/src/main/resources/db/migration/V20261201034138__connector_scheduled_tasks.sql`. DDL 만 담는다(`backend/docs/data-schema.md` 의 「마이그레이션 작성 규칙」).
- `connector` 가 `task` 보다 아래층이다. `user` 의 `FirstSignInListener` 를 `task` 의 `BriefingSchedules` 가 구현한 것과 같은 꼴로 `connector.connection.application.port.ConnectionLifecycleListener` 를 두고 `task` 가 구현한다.
- 연결이 `READY` 가 되는 세 길은 `ConnectorConnectionController.withAutoSpecialist`(값 등록, 「연결 다시 확인」)와 `ConnectorOAuthController.complete`(단추 연결의 돌아오기)다. 둘 다 `SpecialistAgentCreator.createIfUnbound` 다음에 부른다. 해제는 `ConnectorConnectionController.disconnect` 가 서비스의 커밋 뒤에 부른다.
- 만들기 값은 설계의 「만들 때의 값」 표다. 기본 비서는 `PrimaryAgents.of`, 다음 시각은 `TaskSchedule.nextAfter(TaskSchedule.parseCron(cron), zone, now)`, 상한은 `TaskService.create` 처럼 `users.findByIdForUpdate` 잠금 안에서 `countByOwnerUserIdAndKindAndStateNot(..., TURN, ARCHIVED)` 와 `TaskProperties.maxPerUser` 로 센다. 새 줄은 `tasks.save` 만 부른다. `TaskWritesImpl.save` 가 번호를 받은 뒤 제목과 지시를 암호화한다. `seal` 을 따로 부르지 않는다.
- 브리핑 줄을 만드는 `BriefingSchedules` 의 기동 시 돌기와 평가 사용자·허용 목록·기본 비서 제외가 본보기다.

## 의도 메모

- 사람이 멈춘 것과 연결이 멈춘 것을 `connector_paused_at` 으로 나눈다. 사람이 `pause`, `resume`, `archive` 를 부르면 비운다. 그래야 다시 연결이 사람의 선택을 되돌리지 않는다(설계 DECISION2).
- 유일 색인 `(owner_user_id, connector_id, connector_task_key)` 가 지운 작업(`ARCHIVED`)도 다시 만들지 않게 지킨다. 두 길이 겹쳐 색인에 걸리면 진 쪽은 이미 있는 줄로 읽는다.
- `Task.java` 는 450줄이다(상한 500줄). 세 칸과 연결 멈춤 메서드는 `@Embeddable` 값 객체 `task/domain/ConnectorOrigin.java` 로 빼고 `Task` 에는 그 칸과 위임 메서드만 둔다.
- 연결 준비 알림은 평가 전용 사용자도 받는다. 평가 사용자가 연결하면 묶음 문항(phase 5)이 그 작업을 쓴다. 매일 돌기만 평가 사용자를 뺀다(설계).
- 같은 PR 의 R40(fos-accountbook 요청)을 위해 `connector_connection.settings_changed_at` 도 같은 마이그레이션에 더한다. 값을 새로 등록할 때(`ConnectorConnection.connected`) 칸 값이나 비밀 앞부분이 저장된 것과 다를 때만 그 시각을 적는다. 같은 값으로 다시 등록하거나 단추 연결을 다시 해 토큰만 바뀐 것은 설정이 바뀐 것이 아니다. 「연결 다시 확인」 과 상태 전이는 바꾸지 않는다. 기존 줄은 비어 있고 비면 경계가 없는 것으로 본다(phase 3).

## 작업 항목

### 1. 마이그레이션

`task` 에 `connector_id VARCHAR(64) NULL`, `connector_task_key VARCHAR(40) NULL`, `connector_paused_at DATETIME(6) NULL`, 유일 색인 `uk_task_owner_connector_key`. `connector_connection` 에 `settings_changed_at DATETIME(6) NULL`.

### 2. `Task` 와 `ConnectorConnection`

- `Task`: 세 칸, `static Task fromConnector(owner, agentId, connectorId, key, title, instruction)`(`TURN`, `ACTIVE`, `SINGLE` 아님 `NEW_PER_RUN`, `notify ALWAYS`), `pauseForConnector(now)`(ACTIVE 만), `resumeForConnector(next)`(`connector_paused_at` 이 있는 PAUSED 만, 칸을 비우고 다음 시각을 옮긴다). 사람의 `pause`, `resume`, `archive` 는 `connector_paused_at` 을 비운다.
- `ConnectorConnection`: `settingsChangedAt` 칸과 `connected()` 에서 적기.

### 3. port 와 알림

- `connector/connection/application/port/ConnectionLifecycleListener.java`: `ready(CurrentUser, String connectorId)`, `disconnected(CurrentUser, String connectorId)`.
- `connector/connection/application/ConnectionLifecycleEvents.java`: 구현 목록을 받아 차례로 부르고 실패는 경고 로그만 남긴다. 연결 응답을 막지 않는다.
- 두 컨트롤러가 위 세 길과 해제에서 부른다. `ready` 는 응답 연결 상태가 `READY` 일 때만, `disconnected` 는 해제 응답 상태가 `DISCONNECTED` 일 때만 부른다. 연결이 `PENDING` 이 되면 작업은 그대로 둔다(설계 「실패와 일관성」).

### 4. `task/application/ConnectorScheduledTasks.java` 신규

`ConnectionLifecycleListener` 를 구현한다. `ready` 는 트랜잭션 밖에서 `ConnectorManifests.find` 로 선언을 읽고, 선언마다 사용자 행 잠금 트랜잭션에서 줄을 찾아 없으면 만들고(상한이면 건너뜀, cron 이 틀리면 로그만) 연결이 멈춘 줄이면 다시 켠다. `disconnected` 는 그 플러그인의 `ACTIVE` 줄을 `pauseForConnector` 로 둔다. `sweep()` 은 `READY` 연결마다 빠진 줄만 만들고(다시 켜지 않음), `DISCONNECTED` 연결의 켜진 줄을 멈춘다. `@EventListener(ApplicationReadyEvent)` 와 `@Scheduled(cron = "${assistant.task.connector-task-sweep-cron}", zone = "Asia/Seoul")` 로 돈다. 설정이 `-` 면 기동 시 돌기도 하지 않는다.

`TaskRepository` 에 필요한 조회(`findByOwnerUserIdAndConnectorIdAndConnectorTaskKey`, 그 사용자와 플러그인의 줄 잠금 읽기)를 더한다. 연결은 `task` 가 `connector` 의 저장소를 직접 읽지 않게 `connector/connection/application/ConnectorTaskQueries.java`(신규)로 읽는다. 상태별 연결의 사용자와 플러그인 목록(`ConnectorConnectionRepository.findByStatus` 를 쓴다)을 여기 둔다. `ConnectorConnectionService` 는 496줄이라 고치지 않는다.

### 5. 설정

`TaskProperties` 에 `connectorTaskSweepCron`(기본 `0 0 4 * * *`), `application.yml` 과 `application-test.yml`(`-`) 에 키.

### 6. 테스트 `backend/src/test/java/com/bifos/assistant/task/ConnectorScheduledTasksTest.java` 신규

가짜 카탈로그로 선언 하나를 둔 통합 테스트(H2). 연결 `ready` 뒤 `TURN` 줄 하나가 선언 값(`0 20 L * *`, Asia/Seoul, `SKIP`, `ALWAYS`)과 다음 시각(말일 20:00)으로 생긴다. 두 번 불러도 하나다. `disconnected` 뒤 `PAUSED` 와 `connector_paused_at`, 다시 `ready` 뒤 `ACTIVE` 와 지금 뒤의 다음 시각이다. 사람이 멈춘 줄과 지운 줄은 `ready` 뒤에도 그대로다. 상한(작업 10개)이면 만들지 않는다. `sweep` 이 빠진 줄을 만들고 해제된 연결의 켜진 줄을 멈추며 사람이 멈춘 줄을 켜지 않는다. 같은 연결로 `ready` 두 개를 동시에 불러도 줄이 하나이고, 작업 9개인 사용자에게 선언 둘이 함께 와도 10개를 넘지 않는 동시 실행 사례를 둔다. `ConnectorConnection` 이 같은 값의 다시 등록에서는 `settings_changed_at` 을 바꾸지 않고 다른 값에서는 바꾸는 단위 사례를 둔다. `TaskServiceTest` 에 사람의 멈춤이 `connector_paused_at` 을 비우는 사례를 더한다. 컨트롤러가 등록 뒤 `ready` 를, 해제 뒤 `disconnected` 를 부르는지는 `ConnectorAutoSpecialistTest` 에, 단추 연결 돌아오기 뒤 `ready` 는 `ConnectorOAuthCompleteAutoSpecialistTest` 에 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorScheduledTasksTest' --tests '*TaskServiceTest' --tests '*ConnectorAutoSpecialistTest' --tests '*ConnectorOAuthCompleteAutoSpecialistTest' --tests '*ConnectorConnectionTest' --tests '*ArchitectureRules*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201034138__connector_scheduled_tasks.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/domain/Task.java` | 수정 (연결 출처 칸과 위임 메서드) |
| `backend/src/main/java/com/bifos/assistant/task/domain/ConnectorOrigin.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectorConnection.java` | 수정 (설정 바꾼 시각) |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/port/ConnectionLifecycleListener.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectionLifecycleEvents.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorTaskQueries.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectorConnectionController.java` | 수정 (준비와 해제 알림) |
| `backend/src/main/java/com/bifos/assistant/connector/oauth/presentation/ConnectorOAuthController.java` | 수정 (준비 알림) |
| `backend/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRepository.java` | 수정 (선언 줄 조회) |
| `backend/src/main/java/com/bifos/assistant/task/config/TaskProperties.java` | 수정 (매일 돌기 시각) |
| `backend/src/main/resources/application.yml` | 수정 (매일 돌기 시각) |
| `backend/src/test/resources/application-test.yml` | 수정 (매일 돌기 끔) |
| `backend/src/test/java/com/bifos/assistant/task/ConnectorScheduledTasksTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/task/TaskServiceTest.java` | 수정 (사람 멈춤 사례) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorAutoSpecialistTest.java` | 수정 (등록 뒤 준비, 해제 뒤 해제 알림) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorOAuthCompleteAutoSpecialistTest.java` | 수정 (돌아오기 뒤 준비 알림) |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionTest.java` | 수정 (설정 바꾼 시각) |
