# Phase 01. 평가 사용자의 즉시 브리핑 발화와 가상 소식 입력

**Execution profile**: standard

## 목표

평가 전용 사용자의 아침 브리핑을 예정 시각을 기다리지 않고 한 번 발화하는 진입점을 task 모듈에 둔다. 발화는 기존 `TaskRunStarter` 의 시작과 회복을 탄다. 평가 실행이 준비한 가상 소식은 `BriefingTargets` 가 읽는 브리핑 연결 입력으로 들어간다.

**범위 외**: 시나리오 정의와 실행기(phase 02).

## 컨텍스트

**요구사항**: REQ3. **근거 문서**: `docs/features/admin/scenario-checks/design.md` 의 "외부 서비스와 브리핑".

## 작업 항목

### 1. `task/application/port/EvaluationBriefingNews.java`

사용자 번호로 가상 소식 줄을 돌려주는 포트. 준비한 것이 없으면 빈 목록.

### 2. `BriefingTargets`

포트가 준 줄을 기본 비서에 붙은 플러그인 줄 하나(`평가 소식`)로 더하고 연결이 있는 것으로 본다.

### 3. `TaskRunStarter`

`startQueued` 와 새 `advanceOne` 이 한 잠금(`synchronized`) 아래 돈다. `advanceOne` 은 줄 하나에 기존 `recoverCheck` 와 `start` 를 부른다. 파일 길이 상한 안에 두려고 입장권과 시작을 한 도우미로 묶는다.

### 4. `BriefingSchedules`

`task/application` 바로 아래 클래스가 상한(30개)이라 새 클래스 대신 브리핑 일정 클래스에 둔다. `fireEvaluationNow(평가 사용자)` 가 평가 사용자인지 확인하고, 예정 시각이 빈 켜진 `BRIEFING` 작업을 찾거나 만들고, 지금 시각의 `QUEUED` 발화 줄을 만든 뒤 `advanceOne` 을 부른다. `pollEvaluation(발화 줄)` 은 끝나지 않은 줄에 `advanceOne` 을 불러 상태(`dto/EvaluationBriefingRun`)를 돌려준다. `pauseEvaluation(평가 사용자)` 는 작업을 끈다.

### 5. `quality/application/ScenarioBriefingNews` (신규)

포트 구현. 평가 사용자 번호마다 준비한 줄을 메모리에 둔다. 통합 테스트가 쓰도록 phase 01 에 둔다.

### 6. 테스트

`app` 의 `proactive/EvaluationBriefingTest`(신규)가 인수 조건 넷을 실제 DB 와 가짜 Hermes 로 본다. 평가 사용자가 아니면 거절하는지도 본다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*EvaluationBriefingTest' --tests '*BriefingRunTest' --tests '*BriefingThenScheduledTest' --tests '*BriefingSchedulesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/task/application/port/EvaluationBriefingNews.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/dto/EvaluationBriefingRun.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingSchedules.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/BriefingTargets.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/ScenarioBriefingNews.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/EvaluationBriefingTest.java` | 신규 |
| `docs/features/admin/scenario-checks/design.md` | 수정 |
| `docs/features/admin/scenario-checks/tasks/scenario-pr3/index.json` | 수정 |
| `docs/features/admin/scenario-checks/tasks/scenario-pr3/phase-01.md` | 신규 |
| `docs/features/admin/scenario-checks/tasks/scenario-pr3/phase-02.md` | 신규 |
| `docs/features/admin/scenario-checks/tasks/scenario-pr3/verification-plan.md` | 신규 |
