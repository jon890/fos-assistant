# Phase 04. 묶음 조회 API 와 왕복 집계 마감

**Execution profile**: standard

## 목표

관리자 본인의 실행을 종류별 20건 묶음으로 읽는 API 를 계약부터 더하고, 묶음의 20번째 실행에 왕복 집계를 마감 뒤 한 번 저장하는 작업을 둔다.

**범위 외**: 화면(PR3), 실행 상세(PR4).

## 컨텍스트

**요구사항**: REQ1, REQ5, REQ6, REQ7, REQ10, REQ13

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "종류, 결과 전달과 묶음", "PR2에서 모델 왕복을 보낸다", "실패와 일관성", `contracts/README.md`

- 경로: `GET /api/v1/admin/usage/response-times?tier=<단계|생략>&kind=<종류|생략>&before=<묶음 번호|생략>`. 관리자만(`currentUser.requireAdmin()`), 요청한 관리자 자신의 실행만. `kind` 와 `before` 는 "더 보기" 용이다. 응답은 종류마다 `bundles`(최근부터 최대 10개), `nextBefore`, `awaitingResults`(결과 대기 수)와 고를 수 있는 단계 목록이다.
- 묶음 한 줄: 번호, 건수, 첫 건과 끝 건 날짜(서비스 시간대), 실패와 취소 수, 세 지표의 중앙값과 90번째(관측값만, 완료는 성공만), 준비 시간 중앙값(앞 turn 대기 제외), 앞 turn 대기가 있었던 수와 그 중앙값, 왕복 지표(실행당 왕복 수 중앙값, 왕복당 시간 중앙값, 캐시 읽기 비율, 왕복 기록 없음 수, 캐시 값 없음 수).
- 중앙값은 짝수면 가운데 둘의 평균, 90번째는 올림 순위다.
- 단계 목록은 admin 컨트롤러가 `ModelTierService` 에서 관리자에게 채운 단계를 읽어 넘긴다(`usage` 는 `chat.modelchoice` 를 부르지 못한다). 단계를 고르면 `response_seq_tier` 로 묶는다.
- 왕복 집계: 묶음의 마감은 마지막(20번째) 실행의 `response_done_at` + 5초다. `ResponseTimeRoundTripJob`(@Scheduled 몇 초 간격)이 마감을 지난 20번째 실행 가운데 왕복 칸이 빈 것을 찾아 묶음 구성원마다 `ModelRoundTrips.sessions(id, 마감)` 의 루트 session 만으로 계산해 JSON 으로 한 번 적는다(`... is null` 조건). PR2 의 수신(`ModelTraceWriter`)은 실행 줄을 잠그지 않으므로 마감 판정은 받은 시각(`received_at`)으로만 하고, 마감 뒤 커밋이 늦은 보고는 집계에서 빠질 수 있다고 설계에 적는다.
- 같은 작업이 결과를 기다리는 실행과 끝났는데 순번이 없는 측정 실행을 `ResponseTimeLedger.settle` 로 다시 본다. 대상은 `(response_scope, response_done_at)` 색인으로 좁히고 한 번에 수십 건까지만 본다.
- 조회는 저장된 집계를 먼저 읽고, 없으면 같은 계산을 마감 기준으로 한다.

## 의도 메모

- 지금 `/api/v1/admin/usage/latency` 는 화면 PR 이 탭으로 옮길 때까지 그대로 둔다.
- 관리자 조회 서비스는 `backend/admin` 의 `admin.usage` 에 두고 core 의 `usage.responsetime` 조회 서비스를 부른다(rule-84).

## 작업 항목

### 1. 계약

`contracts/control-plane/admin.yaml` 에 경로와 스키마, `openapi.yaml` 에 `$ref`, `contracts/changes/response-time-pr1.minor.md`.

### 2. core `usage/responsetime/application/ResponseTimeBundles` 와 `dto`

묶음 범위 읽기(색인으로 순번 범위만), 지표 계산(`domain/Percentiles`), 왕복 집계(`domain/RoundTripSummary`).

### 3. core `ResponseTimeRoundTripJob`

마감 작업과 미확정 정리. 설정 값은 코드 상수로 둔다(마감 5초).

### 4. admin `ResponseTimeAdminController`, `ResponseTimeAdminDtos`

### 5. 테스트

- `ResponseTimeBundlesTest`: 늦게 끝난 실행과 늦게 전해진 맡긴 결과 뒤에도 닫힌 묶음의 중앙값, 날짜, 건수가 같다. 준비 시간 중앙값과 앞 turn 대기 수와 그 중앙값, 짝수 중앙값과 90번째(올림 순위) 경계. 배포 전 실행(측정 표식 없음)은 들지 않는다. 대화를 지운 뒤에도 같은 묶음이다. 단계 필터와 더 보기를 함께 쓴다. 45건이면 묶음은 최근 5건, 20건, 20건이다. 새 실행이 끝나면 최근 묶음 건수만 는다. 실패한 실행은 건수와 실패 수에 들고 완료 중앙값에 안 든다. 단계를 고르면 그 단계 실행만으로 묶는다. 결과 대기 실행은 묶음 밖 수로만 보인다. 12묶음이면 처음 10, `before` 로 나머지 2.
- `RoundTripSummaryTest`: 왕복 기록 없는 실행은 왕복 칸에서만 빠진다. 캐시 값이 없으면 비율은 비고 없음 수가 찬다. 확인된 0 은 분모에 든다.
- `ResponseTimeRoundTripJobTest`: 마감 뒤 받은 보고는 집계에 들지 않고, 두 칸은 비어 있을 때만 적는다.
- `ResponseTimeAdminControllerTest`(admin, MockMvc): `MEMBER` 역할은 거절, 관리자 둘은 각자 자기 실행만 본다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*RoundTripSummaryTest' --tests '*PercentilesTest' :app:test --tests '*ResponseTimeBundlesTest' --tests '*ResponseTimeRoundTripJobTest' --tests '*ResponseTimeAdmin*' --tests '*ContractPathsTest' :app:archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/control-plane/openapi.yaml` | 수정 |
| `contracts/changes/response-time-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeBundles.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/ResponseTimeRoundTripJob.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/ResponseTimeBundle.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/ResponseTimeKindBundles.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/Percentiles.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/application/dto/RoundTripSummary.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/ResponseTimeBundleQueries.java` | 신규 (묶음 범위, 결과 대기, 마감 대상) |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/BundleMemberRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/KindCountRow.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/usage/responsetime/infra/BundleEndRow.java` | 신규 |
| `backend/core/src/main/resources/application.yml` | 수정 (마감 작업 주기) |
| `backend/core/src/testFixtures/resources/application-test.yml` | 수정 (검사에서 작업 끔) |
| `backend/admin/src/main/java/com/bifos/assistant/admin/usage/presentation/ResponseTimeAdminController.java` | 신규 |
| `backend/admin/src/main/java/com/bifos/assistant/admin/usage/presentation/ResponseTimeAdminDtos.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/usage/responsetime/application/dto/RoundTripSummaryTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/usage/responsetime/application/dto/PercentilesTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeRows.java` | 수정 (확정 줄과 왕복 줄) |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeBundlesTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/usage/ResponseTimeRoundTripJobTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/admin/usage/ResponseTimeAdminControllerTest.java` | 신규 |
| `docs/features/admin/response-time-trends/design.md` | 수정 (마감과 수신 커밋, 날짜, 조회 경로) |
| `docs/features/admin/response-time-trends/tasks/pr1-server/index.json` | 수정 (current_phase) |
