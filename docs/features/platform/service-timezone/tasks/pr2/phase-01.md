# Phase 01. 예약 작업의 시간대 컬럼과 이행 장치를 지운다

**Execution profile**: standard

## 목표

`task.time_zone` 을 새 마이그레이션으로 지우고, 그 컬럼에 기대던 PR1 의 이행 장치를 함께 지운다.
PR1 배포 뒤 모든 작업이 서비스 시간대로 정리돼 이 컬럼은 더 이상 판정에 쓰이지 않는다.

**범위 외**: 클래스마다 둔 `Asia/Seoul` 상수, 응답의 호환용 `timezone` 칸, 요청의 옛 시간대 검사(`TaskSchedule.requireServiceZone`)는 PR3 과 그 뒤의 몫이다.

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/platform/service-timezone/spec.md`, `docs/features/platform/service-timezone/design.md` 의 "저장", "옛 작업 정리(PR1)", "실패와 일관성"

- 엔티티: `backend/src/main/java/com/bifos/assistant/task/domain/Task.java` 의 `timeZone` 필드, `reschedule(..., ZoneId zone, ...)`, `alignZone`.
- 정리기: `TaskRunRecovery.realign`, `realignOne`. 끊긴 발화 닫기(`closeInterrupted`)와 `finished` 표시는 남긴다.
- 발화기: `TaskFiring.fireOne` 의 `task.timeZone()` 검사, `TaskRepository.findDueIds` 의 `t.timeZone = :zone` 조건과 `zone` 인자, `findIdsOutsideZone`.
- `alignZone` 호출부: `TaskService.resume`, `ConnectorScheduledTasks`(다시 연결해 켤 때). `moveNext` 로 바꾸거나(이미 `resumeForConnector` 가 옮긴 곳은) 지운다.
- 마이그레이션 버전은 `orch queue reserve --module backend --name drop_task_time_zone` 로 예약한다. 규칙은 `backend/docs/data-schema.md` 의 "마이그레이션 작성 규칙" 이다. `time_zone` 에는 색인과 CHECK 제약이 없다.
- `db/comments/V20261016075220.tsv` 의 `task_trigger time_zone` 줄은 이미 적용된 리소스라 고치지 않는다. 지운 표의 줄이라 건너뛴다.

## 의도 메모

- `reschedule` 의 `ZoneId` 인자를 남겨 두지 않고 지운다. 쓰지 않는 인자는 다음 사람에게 작업마다 시간대가 있다고 읽힌다.
- 배포 순서와 되돌리기 비용은 설계 "실패와 일관성" 이 받아들였다. 코디네이터가 머지 전에 운영에서 서비스 시간대가 아닌 작업이 0 건인지 확인한다.

## 작업 항목

### 1. 마이그레이션

`V<예약 버전>__drop_task_time_zone.sql` 에 `ALTER TABLE task DROP COLUMN time_zone;` 한 줄. DDL 만 둔다.

### 2. 엔티티와 호출부

- `Task` 에서 `timeZone` 필드와 `alignZone` 을 지우고 `reschedule(TriggerType, String, Instant, Instant)` 로 바꾼다.
- `TaskService`, `ProactiveScheduleService`, `BriefingSchedules`, `ConnectorScheduledTasks` 의 호출을 맞춘다. 계산에 쓰는 `ZoneId` 는 그대로 `ServiceTimeProperties.zone()` 에서 읽는다.
- `TaskRunRecovery` 에서 정리기와 `ServiceTimeProperties` 주입을 지우고 클래스 Javadoc 을 맞춘다.
- `TaskFiring` 과 `TaskRepository.findDueIds` 에서 시간대 조건을 지운다. `findIdsOutsideZone` 을 지운다.

### 3. PR1 검증의 P3

- `BriefingSchedules` 에서 지운 `ZONE` 상수의 Javadoc("브리핑 시각의 시간대다")을 지운다.
- `web/src/components/task/task-form.tsx` 의 한 번 실행 시각 칸은 시각 칸의 값에 초가 있을 때만 `step={1}` 을 준다. 칸의 첫 값은 `choiceOf` 가 저장된 초가 0 이 아닐 때만 초를 붙여 만든다. 판정은 `web/src/lib/task.ts` 에 `hasSeconds(time)` 로 두고 `web/test/unit/task-schedule.test.ts` 가 확인한다.

### 4. 테스트

- `TaskRunRecoveryTest` 의 정리기 테스트 둘(`realignsLegacyTasksBeforeFiring`, `recoveryFailureOnlyBlocksLegacyCron`)을 지운다.
- `TaskFiringTest.firesHealthyTriggerWhenAnotherFails` 는 `time_zone` 대신 `cron_expr` 를 잘못된 식으로 바꿔 실패를 만든다.
- `task.timeZone()` 단언(`TaskServiceTest`, `TaskAgentRequestsTest`, `ConnectorScheduledTasksTest`, `BriefingSchedulesTest`)을 지우고, `reschedule` 호출의 시간대 인자를 지운다.
- `TaskControllerTest` 의 런던 ONCE 준비는 시간대 인자 없이 같은 순간으로 만든다. 요청의 옛 시간대 거절 검사는 그대로 남는다.
- `backend/src/test/resources/purge/fixture.sql` 의 `task` INSERT 에서 `time_zone` 을 뺀다.
- `MysqlMigrationTest` 에 `task.time_zone` 이 없음을 `information_schema.columns` 로 확인하는 테스트를 더한다(`removesRetiredAgentFlowColumn` 본보기).

### 5. 문서

- `backend/docs/data-schema.md` 의 `task` 절에서 `time_zone` 설명을 지운다.
- 기능 README `docs/features/platform/service-timezone/README.md` 의 PR2 부분을 지금 동작으로 바꾼다.
- `docs/features/proactive/schedule/README.md` 의 "기동할 때" 에서 옛 일정 정리 문장을 지운다.
- `backend/docs/data-schema.md` 는 BRIEFING 줄 설명과 일정 칸 설명 두 곳의 `time_zone` 을 지운다.
- 다른 기능의 설계 문서(`spending-review/design.md`, `single-chat-ui/design.md`)의 `time_zone` 값은 그때의 설계 기록이라 고치지 않는다.

## 검증

```bash
cd backend && ./gradlew compileJava compileTestJava
cd backend && ./gradlew test --tests 'com.bifos.assistant.task.*' --tests 'com.bifos.assistant.mcp.McpMemoryRememberToolTest' --tests 'com.bifos.assistant.connector.approval.application.*' --tests 'com.bifos.assistant.shared.*' --tests 'com.bifos.assistant.*Purge*'
cd web && node --test test/unit/task-schedule.test.ts
node scripts/dev/check-local.ts --fast
grep -rn "task\.timeZone()\|alignZone\|findIdsOutsideZone\|time_zone" backend/src/main/java/com/bifos/assistant/task
```

각 줄은 저장소 root 에서 따로 돌린다. 마지막 grep 은 아무것도 내지 않아야 한다. 요청의 옛 시간대 검사(`TaskService` 의 `input.timeZone()`)와 응답의 호환용 칸(`TaskDtos`)은 PR3 이후의 몫이라 남는다.
`MysqlMigrationTest` 와 `purge/fixture.sql` 을 읽는 `PurgeCoverageMysqlTest` 는 `mysql` 태그라 PR CI 의 `backend-mysql` 결과로 판정한다(로컬에서 돌리지 않는다).
회귀는 `TaskControllerTest.rejectsLegacyZone`(옛 시간대 요청 거절), `TaskFiringTest.handlesMissedRunsByPolicy`, `TaskFiringTest.firesHealthyTriggerWhenAnotherFails`(시간대 조건 없는 발화 후보)가 본다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ8 | 전체 마이그레이션을 적용한 MySQL 8.4 | `MysqlMigrationTest` 의 새 테스트와 Hibernate `validate` 기동 | `task` 에 `time_zone` 컬럼이 없고 기동이 성공한다 | CI 의 backend-mysql job | worker | 없음 | PR 전 |
| REQ8 | 이미 적용된 마이그레이션 파일 | `node --test test/repo/migration-immutable.test.ts` | 체크섬이 그대로다 | 로컬 저장소 | worker | 없음 | PR 전 |
| REQ8 | PR1 이 배포된 운영 | 머지 전에 확인하는 머지 조건: 서비스 시간대가 아닌 작업 수를 센다(설계 "PR2 전 확인") | 0 건 | 운영 저장소 절차 | 코디네이터 | 배포(PR1) | PR 뒤 |
| REQ8 | 운영 배포 방식 | 머지 전에 확인하는 머지 조건: 운영이 컨테이너 하나를 바꿔 띄워 옛 프로세스가 남지 않는지 본다(설계 "컬럼 삭제") | 옛 PR1 프로세스가 새 스키마에서 돌지 않는다 | 운영 저장소 절차 | 코디네이터 | 배포(PR1) | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V<예약 버전>__drop_task_time_zone.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/domain/Task.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskRunRecovery.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskFiring.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/infra/TaskRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/TaskService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ProactiveScheduleService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/ConnectorScheduledTasks.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/MysqlMigrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskRunRecoveryTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskFiringTest.java` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialLimitChangesTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialOrderOpeningTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/shared/JpaAuditingEntityFixtures.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/BriefingSchedulesTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/ConnectorScheduledTasksTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/ConnectorTaskFiringTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/ConversationTaskLabelTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskAgentRequestsTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskContentEncryptionTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskControllerTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskPlaintextBackfillTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskPrimaryAgentTest.java` | 수정 (시간대 인자 제거) |
| `backend/src/test/java/com/bifos/assistant/task/TaskRunStarterTest.java` | 수정 (시간대 인자 제거) |
| `web/src/components/task/task-form.tsx` | 수정 |
| `web/src/lib/task.ts` | 수정 |
| `web/test/unit/task-schedule.test.ts` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/platform/service-timezone/README.md` | 수정 |
| `docs/features/proactive/schedule/README.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/TaskServiceTest.java` | 수정 |
