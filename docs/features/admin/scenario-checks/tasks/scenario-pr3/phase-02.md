# Phase 02. 시나리오의 brief 단계와 아침 브리핑 정의

**Execution profile**: standard

## 목표

시나리오 정의에 `brief` 단계를 더한다. 실행기는 가상 소식을 준비하고 phase 01 의 진입점으로 발화한 뒤, 기본 대화에 사용자 메시지 없이 새 답이 생겼는지와 그 뜻을 판정한다. 브리핑 실행의 모델 호출은 평가 세션이 아니라 집계를 미완료로 둔다.

**범위 외**: 즉시 발화 진입점과 가상 소식 포트(phase 01), 웹 화면.

## 컨텍스트

**요구사항**: REQ3. **근거 문서**: `docs/features/admin/scenario-checks/design.md` 의 "외부 서비스와 브리핑", `docs/features/admin/scenario-checks/flow.md` 의 "정의 파일". 계약 `StepView.action` 의 값 설명을 먼저 고친다.

## 작업 항목

### 1. `contracts/control-plane/admin.yaml`

`StepView.action` 에 `send`, `press`, `brief` 설명.

### 2. `ScenarioDefinition`

`Step.brief`(`news` 줄 목록), `action()` 이 `brief` 를 돌려준다. `ScenarioDefinitions.validate` 가 셋 가운데 하나만, 소식 줄이 비지 않음, brief 단계는 카드 기대 없음을 본다.

### 3. `ScenarioRunner`

새 대화는 말 보내기 단계가 있을 때만 연다. brief 단계는 기본 대화를 단계 대화로 적고, 사용자 메시지 수와 루트 수를 먼저 잰 뒤 발화, 끝날 때까지 `poll`, 실행 상태와 사용자 메시지, 뜻을 판정한다. 끝나면 소식을 비우고 작업을 끄며 기본 대화를 비우기 대상으로 넘기되 지우지 않는다.

### 4. `EvalRuns.finishScenario`

브리핑을 돌린 실행은 모델 호출 집계를 미완료로 닫는다.

### 5. `quality/scenarios/morning-briefing.json` (신규)

자동 실행 대상이 아닌(`stable: false`) 아침 브리핑 정의를 둔다.

### 6. 문서

시나리오 흐름 문서의 정의 파일 표와 실행 흐름, README 상태와 covers, 아침 브리핑 흐름 문서에 평가 사용자의 즉시 발화.

### 7. 테스트

`app` 의 `proactive/EvaluationBriefingTest` 에 관리자가 `morning-briefing` 을 시작해 끝까지 통과하는 사례를 더한다. 뜻 판정은 앞 커밋에서 `ScenarioMeaningJudge` 로 옮겨 실행기가 파일 길이 상한 안에 든다. `ScenarioRunnerTest` 에 brief 단계 통과, 사용자 메시지 생김, 건너뛴 발화, 시간 초과. `ScenarioDefinitionsTest` 에 brief 검증.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*ScenarioRunnerTest' --tests '*ScenarioDefinitionsTest' --tests '*QualityRunTest'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*ScenarioApiTest' --tests '*EvalCleanerTest' --tests '*EvaluationBriefingTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/ScenarioDefinition.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/infra/ScenarioDefinitions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioRunner.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/core/src/main/resources/quality/scenarios/morning-briefing.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/ScenarioRunnerTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/infra/ScenarioDefinitionsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/EvaluationBriefingTest.java` | 수정 |
| `docs/features/admin/scenario-checks/flow.md` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 |
| `docs/features/proactive/proactive/flow.md` | 수정 |
| `docs/features/admin/scenario-checks/tasks/scenario-pr3/phase-02.md` | 수정 |
