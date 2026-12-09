# Phase 01. 실행 하나의 준비 내역과 왕복을 읽는 관리자 조회

**Execution profile**: standard

## 목표

관리자가 실행 하나의 준비 시간 칸과 session 별 모델 왕복을 읽는 두 경로를 계약과 서버에 만든다.
느린 실행 하나에서 어느 왕복이나 준비 단계가 늦었는지 보려는 것이다.

**범위 외**: 화면(phase 02). 일반 실행 트리 응답(`ExecutionTree`)과 사용량 목록 DTO 는 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/admin/response-time-trends/spec.md`, `docs/features/admin/response-time-trends/design.md` 의 "PR3과 PR4의 조회와 화면"

- 왕복 원자료는 `execution_event` 의 `MODEL_CALL`, `MODEL_TURN_END` 줄이다. `ModelRoundTrips.sessions(Long)` 이 session 별 중복 제거와 완전성 판정을 이미 한다(`core/.../usage/execution/application/ModelRoundTrips.java`).
- 준비 내역은 `agent_execution.response_prep_json` 이고 `ResponseTimeRecord`(읽기 전용 엔티티)로 읽는다. 칸 이름은 `PrepPart.key()` 와 `other`, `total` 이다.
- 접근 경계는 실행 트리와 같다. `ExecutionTreeService.ofOwner` 처럼 주인이 다른 실행과 없는 실행은 같은 `EXECUTION_NOT_FOUND`(404)다.
  - 사용량 상세: 주인은 요청한 관리자 자신(`/api/v1/usage/executions/{id}/tree` 가 현재 사용자 범위인 것과 같다).
  - 품질 상세: 주인은 관리자 그룹의 평가 전용 사용자(`DeployCheckService.tree` 와 같다).
- 관리자 전용은 컨트롤러가 `currentUser.requireAdmin()` 으로 막는다(MEMBER 는 403).

## 의도 메모

- 실행 트리 노드에 칸을 더하는 안은 기각한다. 트리는 MEMBER 도 읽는 공용 DTO 라 REQ13 을 어긴다.
- 빈 경우 셋을 화면이 구별하도록 서버가 `measured`(측정을 연 실행인가), session 의 `complete`, 왕복의 `cacheReadTokens` null 을 그대로 준다. 판정 문구는 화면이 정한다.
- admin 영역은 아직 계약 생성 record 를 쓰지 않으므로 응답은 core dto record 로 두고 `matchesContract("admin")` 으로 대조한다.

## 작업 항목

### 1. 계약 `contracts/control-plane/admin.yaml`

- `GET /api/v1/admin/usage/executions/{executionId}/response-time`, `GET /api/v1/admin/quality/executions/{executionId}/response-time` 두 경로, 응답 `ExecutionResponseTime`.
- 스키마 `ExecutionResponseTime{executionId, measured, preparation(nullable PrepTimes), sessions[]}`, `PrepTimes{waitMs, saveMs, contextMs, memoryMs, tierMs, otherMs, totalMs}`, `ModelSessionRoundTrips{sessionId, child, complete, expectedCalls(nullable), calls[]}`, `ModelRoundTripRow{turn, sequence, endedAt, durationMs?, inputTokens?, outputTokens?, cacheReadTokens?, receivedAt?}`.
- 변경 조각 `contracts/changes/response-time-pr4.minor.md`.

### 2. core `usage/responsetime/application/ExecutionResponseTimes.java` 와 dto

- `of(Long ownerUserId, Long executionId)`: `AgentExecutionRepository.findById` 로 주인 확인, `ResponseTimeRepository.findById` 로 준비 내역, `ModelRoundTrips.sessions` 로 왕복. turn 번호는 session 안에서 처음 본 turn 순서(1부터)다.
- `ResponseTimeRepository` 에 `Optional<ResponseTimeRecord> findById(Long id)`.

### 3. admin 컨트롤러

- `ResponseTimeAdminController` 에 사용량 경로(주인 = `admin.id()`).
- `QualityAdminController` 에 품질 경로(주인 = `EvaluationUserService.find(admin.groupId())`, 없으면 404).

### 4. 테스트

- `backend/app/src/test/java/com/bifos/assistant/usage/ExecutionResponseTimesTest.java`(통합): 준비 칸과 왕복, 남의 실행 404, 기록 전 실행, 불완전 session, 캐시 미보고, 자식 session 구분.
- `ResponseTimeAdminControllerTest`, `QualityAdminControllerTest`: MEMBER 403, 주인 범위, 계약 모양.
- `UsageControllerTest`: 일반 실행 트리 JSON 에 `preparation`, `sessions`, `measured` 가 없다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*ExecutionResponseTimesTest' --tests '*ResponseTimeAdminControllerTest' --tests '*QualityAdminControllerTest' --tests '*UsageControllerTest' --tests '*ContractPathsTest'
pnpm --dir web contracts:lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/changes/response-time-pr4.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ExecutionResponseTimes.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/ExecutionResponseTime.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeRepository.java` | 수정 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/usage/presentation/ResponseTimeAdminController.java` | 수정 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/quality/presentation/QualityAdminController.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ExecutionResponseTimesTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/admin/usage/ResponseTimeAdminControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/admin/quality/QualityAdminControllerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/usage/UsageControllerTest.java` | 수정 |
