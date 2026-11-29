# Phase 01. 브리핑 일정 줄과 설정 API

**Execution profile**: standard

## 목표

사용자마다 `task` 줄 하나(`kind = BRIEFING`, 켜짐 07:00 Asia/Seoul)를 만들고 설정 API 로 시각을 바꾸거나 끄게 한다. 발화기는 이 줄을 하루 발화 상한에 세지 않는다.

**범위 외**: 발화한 줄이 살펴보기를 여는 일(phase 2), 읽기 경계(phase 3), 화면(phase 4).

## 컨텍스트

**요구사항**: REQ11

**근거 문서**: `docs/features/single-chat-ui/spec.md`(REQ11, DECISION13, DECISION33, DECISION39, DECISION40), `docs/features/single-chat-ui/design.md` 의 「아침 브리핑」 의 「설정과 일정」, `docs/adr/ADR-20261130-morning-briefing.md`

- 매일 깨우기가 본보기다. `task/application/ProactiveScheduleService.java` 가 `Task.check` 줄을 만들고 `TaskSchedule.nextAfter` 로 다음 시각을 정한다. 생성 열과 유일 색인은 `backend/src/main/java/db/migration/V77__ProactiveScheduleTask.java` 가 MySQL 과 H2 를 나눠 만든다.
- 하루 발화 상한은 `TaskFiring.reachedDailyLimit` 가 `TaskRunRepository.countByOwnerUserIdAndCreatedAtAfterAndStatusNot` 로 센다. 브리핑 발화는 이 수에도, 브리핑 자신의 판정에도 들지 않는다(DECISION39).
- 작업 목록과 상한(`TaskService`, `TaskAgentLookup`, `TaskDeleteRunner`)은 `TaskKind.TURN` 만 읽으므로 브리핑 줄이 저절로 빠진다.
- 첫 로그인은 `user/application/UserProvisioningService` 가 `FirstSignInListener` 하나를 부른다. 지금 구현은 `people/application/FirstAgentCreator` 뿐이다. 둘째 구현을 받으려면 목록으로 받는다.
- 기본 비서는 `agent/application/PrimaryAgents.of(CurrentUser)` 가 가린다. 평가 전용 사용자는 `AppUser.evaluation()`, 허용 목록 꺼짐은 `SignInRevocation.revoked(email)` 로 본다.
- 마이그레이션 번호는 예약했다: `backend/src/main/java/db/migration/V20261105074450__BriefingTask.java`.

## 의도 메모

- SQL 로 줄을 채우지 않는다. 다음 시각 계산과 기본 비서 찾기를 `BriefingSchedules` 한 곳에 둔다(설계 DECISION16).
- 첫 로그인 리스너는 사용자 저장과 같은 트랜잭션에서 불리므로 커밋 뒤 새 트랜잭션에서 만들고, 실패는 로그만 남긴다.
- 끈 사용자(`PAUSED`)는 기동 때 다시 켜지 않는다. `ensure` 는 줄이 없을 때만 만든다.

## 작업 항목

### 1. 종류와 엔티티

- `TaskKind` 에 `BRIEFING`. `Task.briefing(ownerUserId, agentId, title)` 팩터리(`notify = NEVER`, `conversation_mode = SINGLE`, 지시문 없음)와 `changeBriefingEnabled(boolean)`. `changeCheckEnabled` 와 같은 꼴이다.
- `TaskRunReason` 에 `NO_CONNECTIONS`, `BLOCKED` 를 더한다(phase 2 가 쓴다).

### 2. 마이그레이션과 칸 주석

- `V20261105074450__BriefingTask.java`: 생성 열 `briefing_owner_user_id`(`CASE WHEN kind = 'BRIEFING' THEN owner_user_id ELSE NULL END`, MySQL 은 `STORED`)와 유일 색인 `uk_task_briefing_owner`. V77 과 같은 방식이다.
- 새 칸의 한국어 설명은 같은 마이그레이션이 단다. MySQL 은 칸 정의의 `COMMENT`, H2 는 `COMMENT ON COLUMN` 이다(`backend/docs/data-schema.md` 의 「테이블과 컬럼에 한국어 COMMENT를 단다」). `MysqlMigrationTest` 가 누락을 본다.

### 3. `BriefingSchedules`(새, `task/application`)

- `ensure(Long userId)`: 사용자가 있고 평가 전용이 아니고 허용 목록에서 꺼지지 않았고 기본 비서가 있으면, `BRIEFING` 줄이 없을 때만 켜짐 07:00 줄을 만든다. 유일 색인 충돌은 이미 있는 줄로 본다.
- 기동 직후 한 번(`ApplicationReadyEvent`, 백그라운드) 모든 사용자에게 `ensure` 를 부른다. 한 사용자의 실패는 로그만 남긴다.
- `FirstSignInListener` 구현: 커밋 뒤 새 트랜잭션에서 `ensure`. `UserProvisioningService` 는 `List<FirstSignInListener>` 를 받아 차례로 부른다.

### 4. 설정 API

- `GET`·`PUT /api/v1/briefing`(`enabled`, `time` 은 `HH:mm`). 응답은 `enabled`, `time`, `timezone`, `nextFireAt`. 줄이 없으면 `GET` 이 `ensure` 를 거쳐 읽는다. `PUT` 은 줄을 쓰기 잠금으로 읽고 `reschedule` 로 다음 시각을 다시 계산한다. 기본 비서가 없으면 `AGENT_NOT_FOUND`.

### 5. 발화기

- `TaskFiring.reachedDailyLimit` 가 `BRIEFING` 줄을 판정하지 않고, 셈에서 `BRIEFING` 작업의 발화를 뺀다(새 JPQL 질의).
- `TaskNotices.announce` 는 `BRIEFING` 을 `CHECK` 처럼 알리지 않는다.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/task/BriefingSchedulesTest.java`(새): `ensure` 가 두 번 불려도 줄 하나, `PAUSED` 줄을 켜지 않음, 평가 사용자와 기본 비서 없는 사용자는 줄 없음, 첫 로그인 뒤 줄이 생김, 설정 API 의 시각 바꾸기가 `next_fire_at` 을 다시 계산함, 하루 발화 상한에 닿은 사용자도 브리핑 발화는 `QUEUED`.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.task.BriefingSchedulesTest' --tests 'com.bifos.assistant.task.*Firing*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/domain/type/TaskKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/domain/type/TaskRunReason.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/domain/Task.java` | 수정 |
| `backend/src/main/java/db/migration/V20261105074450__BriefingTask.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/presentation/BriefingController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRunRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskFiring.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskNotices.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/application/UserProvisioningService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingSchedulesTest.java` | 신규 |
