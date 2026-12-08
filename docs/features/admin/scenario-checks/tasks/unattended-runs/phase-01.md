# Phase 01. 판정에 쓸 읽기를 각 모듈에 더한다

**Execution profile**: standard

## 목표

품질 모듈이 표를 직접 읽지 않고 셸 알림, 쓰기 0건, 준비 조건을 판정할 수 있게 각 모듈의 읽기 서비스에 메서드를 더한다.

**범위 외**: 평가 진입점(phase 02), 시나리오 실행기(phase 03).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/admin/scenario-checks/design.md` 의 "사람 없는 실행의 셸 알림과 조용한 시간 (PR6)", "아침 브리핑의 쓰기 0건 (PR6)"

## 의도 메모

- 알림 읽기는 미룬 줄도 돌려준다. 일반 목록은 `deliver_after` 가 찬 줄을 숨긴다.
- 승인 줄은 `status` 가 있는 줄만 센다. 거절(`READ_ONLY_RUN`) 수는 관측에만 쓴다.

## 작업 항목

### 1. 알림 모듈

`NotificationService.ofExecution(userId, rootExecutionId)` 과 `deleteOfExecutions(userId, rootExecutionIds)` 를 더한다.

### 2. 승인 줄과 작업 기록

`ConnectorActionRoots.approvalRows(ids)`, `readOnlyDenials(ids)` 와 `WorkLogReads.writesOf(ids)` 를 더한다.

### 3. 연결과 실행 트리

`ConnectorBindingLookup.bindsWriteTool(agentId)` 와 `ExecutionToolOutcomes.treeRunning(rootId)` 를 더한다.

### 4. 테스트

각 모듈의 기존 통합 테스트에 정상 하나와 빠지는 경우 하나를 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.notification.NotificationServiceTest' --tests 'com.bifos.assistant.worklog.WorkLogReadsTest' --tests 'com.bifos.assistant.usage.ExecutionToolOutcomesTest' --tests 'com.bifos.assistant.connector.ConnectorBindingLookupTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/notification/application/NotificationService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/notification/application/dto/ExecutionNotice.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/notification/infra/NotificationRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionRoots.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/worklog/application/WorkLogReads.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/worklog/infra/WorkLogRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorBindingLookup.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionToolOutcomes.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/notification/NotificationServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/worklog/WorkLogReadsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ExecutionToolOutcomesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/ConnectorBindingLookupTest.java` | 수정 |
