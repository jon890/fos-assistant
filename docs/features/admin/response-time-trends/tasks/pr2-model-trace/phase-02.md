# Phase 02. Control Plane 이 모델 왕복을 받아 실행 사건으로 남긴다

**Execution profile**: standard

## 목표

`POST /internal/hermes/model-trace` 가 서명을 확인하고 실행을 찾아 `execution_event` 에 왕복과 종료 표식을 한 번씩 저장한다.

**범위 외**: 완전성 판정(phase 3), 묶음 집계(PR1).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/response-time-trends/design.md`, `backend/docs/data-schema.md` 의 `execution_event`, `contracts/control-plane/internal.yaml`

도구 기록 수신(`RunTraceController`, `RunTraceBatch`, `RunTraceIntake`)과 같은 배치를 따른다. 실시간 사건은 메모리 번호로 `sequence` 를 매기므로 새 줄은 음수 번호를 실행 줄 잠금 안에서 매긴다.

## 작업 항목

### 1. 계약과 마이그레이션

`internal.yaml` 경로, `contracts/changes/` 조각, `V20261206142753__execution_event_model_trace.sql`, 스키마 문서.

### 2. 받기, 붙이기, 저장

`ModelTraceBatch`(서명), `ModelTraceController`, `RunTraceIntake.receiveModelTrace`(orchestration application 의 클래스 수 상한 때문에 도구 기록 수신에 합침. 루트는 시작 시각 후보 하나, 등록 자식은 origin 실행, 판단 실행 제외), `ModelTraceWriter`(잠금, 중복 제거), session 별 완전성을 판정하는 `ModelRoundTrips`. 인증 경로 목록 세 곳. 기존 사건 목록 조회는 새 종류를 뺀다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*ModelTraceEndpointTest' --tests '*RunTraceEndpointTest' --tests '*ContractPathsTest' --tests '*ExecutionTreeServiceTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/app/src/test/java/com/bifos/assistant/mcp/ModelTraceEndpointTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/dto/ModelTraceBatch.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/AgentTokenAuthenticationFilter.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/ModelTraceController.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/RunTraceIntake.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/orchestration/application/RunTraceIntakeTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/dto/ModelTraceRecord.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/shared/config/SecurityConfig.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelRoundTrips.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ModelTraceWriter.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/dto/ModelRoundTrip.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/dto/ModelSessionTrace.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/ExecutionEvent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/ModelTraceFacts.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/domain/type/ExecutionEventType.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionEventRepository.java` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261206142753__execution_event_model_trace.sql` | 신규 |
| `backend/docs/data-schema.md` | 수정 |
| `contracts/changes/response-time-pr2.minor.md` | 신규 |
| `contracts/control-plane/internal.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/index.json` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/phase-02.md` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/phase-03.md` | 수정 |
