# Phase 01. 응답 시간 칸과 기록 서비스

**Execution profile**: standard

## 목표

`agent_execution` 에 응답 시간 칸을 더하고, 칸마다 비어 있을 때만 쓰는 저장소 쿼리와 기록 서비스, 준비 시간 측정기를 만든다. 뒤 phase 가 대화 경로에서 이 서비스만 부른다.

**범위 외**: 대화 경로에서 부르는 것(phase 2), 종류와 순번(phase 3), 조회 API(phase 4).

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "PR1에서 대화 실행을 기록한다", "준비 시간", `backend/docs/data-schema.md` 의 "agent_execution"

- 새 하위 기능 `com.bifos.assistant.usage.responsetime`(`application`, `domain`, `infra`)에 둔다. `usage/execution/application` 은 클래스가 30개다. 새 하위 기능은 `SubFeatureOrder.ORDER` 에서 `execution` 위에 두고 ADR package-layout 의 하위 기능 표에 더한다.
- `AgentExecution` 은 파일 길이 기준 목록(`scripts/checks/file-length-baseline.json`, 658줄)에 닿아 고치지 않는다. 같은 표의 두 번째 엔티티 `ResponseTimeRecord` 가 `id` 와 새 칸만 매핑한다(`usage/execution/domain/LoginJudgeMark` 가 본보기, `@Immutable`). 쓰기는 native UPDATE 로만 한다. H2 테스트 스키마는 엔티티로 만들어지므로 새 칸이 이 엔티티로 생긴다.
- 마이그레이션 번호는 예약한 `V20261206142757` 이다.

## 의도 메모

- 측정 표식은 `response_scope` 와 `response_time_version`(1)이다. 범위는 측정을 열 때 실행의 사용자가 평가 전용(`app_user.evaluation`)이면 `EVAL`, 아니면 `CHAT` 이다. 배포 뒤 실행만 세는 것(DECISION28)은 이 칸이 있는 줄만 읽어 지킨다.
- 첫 표시, 첫 글자, 답 저장 시각은 실행 하나에 한 번만 적는다(`... is null` 조건). 첫 글자는 되돌릴 수 있어 phase 2 가 메모리에 들고 있다가 turn 이 끝날 때 적는다.
- 맡긴 결과 키는 실행 줄에 두지 않는다(phase 3 이 결과 쪽 줄에서 다시 계산한다). 설계의 `response_time_delivery_json` 칸은 만들지 않는다.
- 준비 내역은 JSON 한 칸(`wait`, `save`, `context`, `memory`, `tier`, `other`, `total`, 밀리초)이다. 구간을 요청부터 제출 사이로 잘라 겹치지 않게 하고 `other = total - 나머지 합` 이다. `total` 은 바꾸지 않는다.

## 작업 항목

### 1. 마이그레이션 `V20261206142757__agent_execution_response_time.sql`

칸: `response_scope VARCHAR(8)`, `response_time_version INT`, `response_started_at`, `response_first_display_at`, `response_first_answer_at`, `response_answered_at`, `response_done_at`(모두 `DATETIME(6)`), `response_outcome VARCHAR(16)`, `response_kind VARCHAR(16)`, `response_prep_json VARCHAR(512)`, `response_seq_all INT`, `response_seq_tier INT`, `response_time_all_model_calls_json VARCHAR(512)`, `response_time_tier_model_calls_json VARCHAR(512)`. 한국어 COMMENT.
색인: 유일 `(user_id, response_kind, response_seq_all)`, 유일 `(user_id, response_kind, model_tier, response_seq_tier)`, 미확정 다시 보기용 `(response_scope, response_seq_all, response_answered_at)`.

### 2. `usage/responsetime/domain/ResponseTimeRecord`

### 3. `usage/responsetime/infra/ResponseTimeRepository`

native 조건부 UPDATE: `open(id, startedAt, evaluationOnly)`, `markFirstDisplay`, `markFirstAnswer`, `markAnswered`, `recordPrep`.

### 4. `usage/responsetime/application/ResponseTimeRecorder`, `usage/responsetime/domain/PrepTimer`, `PrepBreakdown`, `PrepPart`

`PrepTimer` 는 turn 스레드에 묶인 구간 측정이다. 같은 스레드에서 부르는 기억 검색(`MemorySearchSection`)이 구간을 남길 수 있게 `ThreadLocal` 을 쓰고, 여는 쪽이 finally 에서 닫는다. 기록 실패는 경고 로그만 남기고 turn 을 막지 않는다.

### 5. 테스트

- `ResponseTimeRecorderTest`(app, 통합): 칸이 한 번만 적히고 두 번째 값이 덮지 않는다. 평가 전용 사용자는 `EVAL`, 그 밖은 `CHAT` 이다. `evaluationOnly` 면 일반 사용자는 열리지 않는다.
- `PrepBreakdownTest`(core, 단위): 칸 합이 total 과 같다. 겹친 구간과 제출 뒤로 넘는 구간은 잘린다. 기억 검색 구간이 문맥 조립에서 빠진다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*PrepBreakdownTest' :app:test --tests '*ResponseTimeRecorderTest' :app:archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142757__agent_execution_response_time.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/ResponseTimeRecord.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/PrepBreakdown.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/PrepPart.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/domain/PrepTimer.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeRepository.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeRecorder.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java` | 수정 (responsetime) |
| `backend/docs/adr/ADR-20261015-package-layout.md` | 수정 (하위 기능 표) |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeRecorderTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/usage/responsetime/domain/PrepBreakdownTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정 (agent_execution 응답 시간 칸) |
| `docs/features/admin/response-time-trends/tasks/pr1-server/index.json` | 수정 (current_phase) |
