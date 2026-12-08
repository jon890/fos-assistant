# Phase 05. 품질 평가 문항의 세 시간과 평가끼리 비교

**Execution profile**: standard

## 목표

평가 문항을 흐르는 경로로 보내고, 문항마다 첫 차례의 첫 표시, 첫 글자, 완료 시간을 평가 결과에 남기며, 같은 묶음의 평가끼리 세 지표 중앙값을 비교하는 관리자 API 를 더한다. 끝으로 기능 문서를 맞춘다.

**범위 외**: 비교 화면(PR3).

## 컨텍스트

**요구사항**: REQ11, REQ13

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "품질 평가", `docs/features/admin/agent-quality/design.md` 의 "저장 quality_run 의 eval"

- `TurnDriver.send` 는 답장 유무와 관계없이 `ChatService.stream` 을 쓴다. 측정은 phase 2 가 연다. 평가 전용 사용자라 범위는 `EVAL` 이고 순번을 받지 않는다. 예약 문항(`sendScheduled`)도 평가 전용 사용자라 phase 2 가 연다. 시작은 예약 turn 을 요청한 때이고, 시작 알림 줄은 서버가 정한 줄이라 첫 표시가 아니다.
- `TurnDriver` 가 문항 첫 요청의 실행 번호를 `ChatEvent.started` 에서 받아 `TurnOutcome` 과 함께 돌려준다. 실행 전에 거절된 요청은 번호가 없다.
- `EvalRunner` 는 대화를 지우기 전, 문항 결과를 저장하는 줄에서 그 실행의 세 값을 읽어 `ItemResult.timing`(`firstDisplayMs`, `firstAnswerMs`, `completedMs`, 모두 null 허용)에 넣는다. 통과해 대화를 지운 문항도 값이 남는다. 완료는 성공했고 결과가 모두 전해졌을 때만 있다. `EVAL` 은 순번이 없으므로 완료는 `ResponseTimeLedger` 가 계산하는 같은 규칙(`DeliveredResults`)으로 그 자리에서 정한다. 실패와 시간 초과도 관측한 값만 남긴다.
- 비교 API: `GET /api/v1/admin/quality/bundles/{bundleId}/response-times`. 그 묶음의 평가를 최근부터 한 줄씩, 평가 시각, 단계 또는 고정 모델, 세 지표 중앙값, 측정된 문항 수. 측정 기록이 하나도 없는 평가는 빼고 돌려준다. 관리자만.

## 의도 메모

- 문항 결과는 기존 `quality_run.result_json` 의 문항 줄에 칸을 더한다. 새 테이블을 만들지 않는다.
- `EvalRunner` 는 499줄이라 문항 결과를 저장하는 기존 줄에서 `EvalResponseTimes` 로 시간을 붙이는 식으로만 고친다.
- 묶음 파일 문항은 바꾸지 않는다(이 PR 은 대화 동작을 바꾸지 않는다).

## 작업 항목

### 1. `TurnDriver`(흐르는 경로와 첫 요청의 실행 번호)

### 2. `EvalResult.ItemResult` 에 `ItemTiming timing` 을 더하고 `EvalRunner` 가 채운다

### 3. 비교 조회: core `quality/application/EvalResponseTimes`, admin `QualityAdminController` 경로, 계약 `admin.yaml`

### 4. 문서

`docs/features/admin/agent-quality/design.md`(흐르는 경로, 문항 시간), `docs/features/admin/response-time-trends/README.md`(상태와 구현 범위), `docs/features/admin/model-usage/flow.md` 는 PR3 몫이라 건드리지 않는다. `node scripts/docs/move-features.ts` 로 영역 목록을 맞춘다.

### 5. 테스트

- `TurnDriverTest`: 답장이 없어도 흐르는 경로로 보낸다.
- `EvalResponseTimesTest`(core, 단위)와 `ResponseTimeBundlesTest` 의 평가 문항 사례: 통과해 대화를 지운 문항도 시간이 남는다. 모델을 고정한 평가는 그 모델이 나온다. 예약 문항은 시작 알림 줄을 뺀 세 시간이 남는다. 처음과 뒤 차례 응답을 다르게 보내면 첫 차례 값만 남는다. 판정 전 실패와 시간 초과는 관측한 값만 남는다. 측정 기록이 없는 이전 평가는 비교에서 빠진다. 같은 묶음의 평가만 나온다.
- `QualityAdminControllerTest` 에 비교 경로의 `MEMBER` 거절과 관리자 응답을 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*TurnDriverTest' --tests '*EvalResponseTimesTest' --tests '*EvalRunnerTest' :app:test --tests '*ResponseTimeBundlesTest' --tests '*QualityAdminControllerTest' --tests '*ContractPathsTest' :app:archTest
```

```bash
node scripts/docs/move-features.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/quality/application/TurnDriver.java` | 수정 (흐르는 경로, 첫 실행 번호) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalRunner.java` | 수정 (문항 결과에 시간) |
| `backend/core/src/main/java/com/bifos/assistant/quality/domain/EvalResult.java` | 수정 (ItemTiming) |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/EvalResponseTimes.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/quality/application/dto/EvalResponseTimeRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeBundles.java` | 수정 (실행 하나의 세 지표) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/RunTiming.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeBundleQueries.java` | 수정 (실행 하나 읽기) |
| `backend/admin/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/changes/response-time-pr1.minor.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalResponseTimesTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/TurnDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalRunnerTest.java` | 수정 (생성자 인자) |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeBundlesTest.java` | 수정 (평가 문항 시간) |
| `backend/app/src/test/java/com/bifos/assistant/admin/quality/QualityAdminControllerTest.java` | 수정 (비교 경로 권한) |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `docs/features/admin/response-time-trends/README.md` | 수정 |
