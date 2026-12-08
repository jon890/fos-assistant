# Phase 03. 시나리오의 task 단계와 쓰기 0건 기대

**Execution profile**: standard

## 목표

정의 파일에 `task` 단계와 `writes` 기대를 더하고, 실행기가 셸 알림과 보낼 시각, 브리핑 트리의 쓰기 0건을 판정하며, 끝과 재기동 정리가 이 단계의 작업과 알림만 지운다.

**범위 외**: 운영 배포 뒤 확인.

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/admin/scenario-checks/design.md`, `docs/features/admin/scenario-checks/flow.md`

## 의도 메모

- 준비 실패(쓰기 도구 플러그인 없음)는 `ERROR` 로 적는다. 단계 상태 enum 은 늘리지 않는다.
- 계약은 단계 `action` 설명만 바꾼다.

## 작업 항목

### 1. 계약과 문서

`contracts/control-plane/admin.yaml` 의 `StepView.action` 설명과 변경 조각, `flow.md` 정의 파일 표와 새 절, 기본 열린 도구 README 의 배포 뒤 확인, 기능 README 를 고친다.

### 2. 정의와 실행기

`ScenarioDefinition`, `ScenarioDefinitions`, `ScenarioRunner`, 새 `ScenarioUnattended`, `EvalCleaner` 와 정의 파일 두 개를 더한다.

### 3. 테스트

정의 검사, 실행기 대역 테스트, 재기동 정리와 시나리오 끝까지의 통합 테스트를 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.quality.*' :app:test --tests 'com.bifos.assistant.quality.application.EvalCleanerTest' --tests 'com.bifos.assistant.proactive.EvaluationTurnTest' --tests 'com.bifos.assistant.proactive.EvaluationBriefingTest' --tests 'com.bifos.assistant.connector.ConnectorActionCountsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/changes/scenario-pr6.patch.md` | 신규 |
| `docs/features/admin/scenario-checks/flow.md` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 |
| `docs/features/agent/open-agent-tools/README.md` | 수정 |
| `docs/features/proactive/proactive/flow.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/ScenarioDefinition.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/infra/ScenarioDefinitions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioUnattended.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalCleaner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/EvaluationTurns.java` | 삭제 (application 클래스 수 상한 때문에 아래로 합침) |
| `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/dto/ScenarioVerdict.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/worklog/infra/WorkLogRepository.java` | 수정 (머리 주석) |
| `backend/app/src/test/java/com/bifos/assistant/architecture/WorkLogPlacementTest.java` | 수정 (세기 메서드 허용) |
| `backend/core/src/test/java/com/bifos/assistant/task/application/TaskNoticesBodyTest.java` | 수정 (import) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionRoots.java` | 수정 (세기를 새 저장소로 옮김) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 (파일 길이 기준 안으로 되돌림) |
| `backend/core/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionCounts.java` | 신규 |
| `backend/core/src/main/resources/quality/scenarios/unattended-shell.json` | 신규 |
| `backend/core/src/main/resources/quality/scenarios/briefing-no-writes.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/infra/ScenarioDefinitionsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/EvaluationTurnTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/ConnectorActionCountsTest.java` | 신규 |
