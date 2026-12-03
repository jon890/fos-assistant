# Phase 01. 설치 단위 실행 슬롯

**Execution profile**: standard

## 목표

묶음 평가가 그룹마다 따로 잡던 시작 잠금을 설치 전체에서 하나만 도는 실행 슬롯으로 바꾼다. 다음 PR 의 시나리오 실행이 같은 슬롯을 쓴다.

**범위 외**: 시나리오 정의와 실행(PR1b), 정리 실패 알림과 예약 건너뜀(PR5), 평가 브라우저 세션 끊기(PR4).

## 컨텍스트

**요구사항**: REQ5, REQ8

**근거 문서**: `docs/features/admin/scenario-checks/spec.md`, `docs/features/admin/scenario-checks/design.md` 의 "실패와 일관성", `backend/docs/adr/ADR-20261203-quality-run-slot.md`

- 지금 시작은 `EvalRuns.open` 이 평가 사용자 행을 `findByIdForUpdate` 로 잠그고 그 그룹의 `RUNNING` `EVAL` 줄을 찾는다. 그룹이 다르면 둘이 함께 돈다.
- 비우기는 `EvalRunner` 가 문항마다 하고, 끝에 `EvalRuns.finish(cleaned)` 가 "비우기 끝남" 을 적는다. 못 비운 끝난 줄은 `EvalCleaner.recleanFinished` 가 재기동, 다음 시작, 하루 정리에서 다시 비운다.
- 배포 뒤 확인(`DeployCheckRuns`)은 슬롯에 참여하지 않는다.

## 의도 메모

- 슬롯 값은 점유한 줄에만 넣고 나머지는 NULL 이다. MySQL 과 H2 의 유일 제약은 NULL 을 여럿 허용한다. 기존 줄은 모두 NULL 이라 마이그레이션이 충돌하지 않는다.
- 공통 시작 잠금은 JVM 잠금이고 트랜잭션 커밋까지 쥔다(Control Plane 한 대 전제, ADR). 유일 제약이 마지막 방어선이다.
- 슬롯은 줄이 끝나도 비우기가 끝날 때까지 쥔다. 비우기 끝남과 반납을 같은 트랜잭션에 적는다.
- 정리 기한(`slot-cleanup-timeout`)이 지난 끝난 줄은 시작 요청과 하루 정리가 격리한다. 격리는 결과 JSON 에 격리 시각을 적고 슬롯을 반납하는 것이다. 남은 것은 대화 번호로 묶여 있어 `recleanFinished` 가 계속 다시 비우고, 다음 실행의 비우기와 관측은 자기 대화만 본다.
- 다른 그룹이 쥔 슬롯이나 비우기 중인 슬롯에는 409 `QUALITY_RUN_BUSY` 를 돌려준다. 다른 그룹의 줄을 응답에 넣지 않는다(스펙 REQ8). 같은 그룹의 도는 평가는 지금처럼 200 과 그 줄이다.
- 정리 실패 알림은 설계가 종료 트랜잭션 한 곳(PR5)에 둔다. 이 PR 은 경고 로그만 남긴다.
- 슬롯을 쥔 끝난 줄이 있으면 새 평가가 시작되지 않아 실행기 안의 다시 비우기가 돌지 않는다. 그래서 `EvalService.start` 가 잠금 밖에서 `recleanFinished` 를 먼저 부른다(critic 지적).
- 동시 시작은 실행기가 끼면 승자의 줄이 먼저 끝날 수 있어 결과가 타이밍에 기댄다(rule-60). 경합은 `EvalRuns.open` 을 latch 로 동시에 부르는 서비스 단계 테스트가, 다른 그룹 거절은 슬롯 줄을 미리 둔 API 테스트가 본다.
- 실행기가 RUNNING 인 채 죽으면 재기동 전까지 슬롯이 남는다. 실행 마감은 PR1b 의 시나리오 실행기와 함께 다룬다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201234824__quality_run_slot.sql`

`quality_run.run_slot VARCHAR(16) NULL` 과 `uk_quality_run_run_slot` 유일 제약. DDL 만 둔다.

### 2. `QualityRun` 과 `EvalResult`

- `QualityRun`: `runSlot` 칸, `occupySlot()`, `releaseSlot()`, `holdsSlot()`.
- `EvalResult`: `isolatedAt` 칸과 `markIsolated(Instant)`. 관리자 응답(`EvalView`)에는 넣지 않는다.
- `QualityRunRepository.findByRunSlot(String)`.

### 3. `QualityRunSlot`(새 컴포넌트)과 `EvalRuns`

- `QualityRunSlot`: 공통 시작 잠금 아래 `TransactionTemplate` 로 실행하는 `underStartLock`, 기한이 지난 끝난 슬롯 줄을 격리하는 `isolateExpired`.
- `EvalRuns.open`: 슬롯 줄을 읽어 같은 그룹의 도는 `EVAL` 이면 그 줄, 기한 지난 끝난 줄이면 격리 뒤 새 줄, 그 밖에는 `QUALITY_RUN_BUSY`. 새 줄은 슬롯을 점유한다. 평가 사용자 행 잠금은 쓰지 않는다.
- `EvalRuns.finish`, `markCleaned`: 비우기 끝남과 함께 슬롯을 반납한다.
- `EvalCleaner.sweep`: 하루 정리에서 `isolateExpired` 를 부른다.

### 4. 오류 코드와 화면 문구

`ErrorCode.QUALITY_RUN_BUSY(409)`, `web/src/components/error-message.ts` 의 관리자 문구.

### 5. 설정

`QualityProperties.slotCleanupTimeout`(기본 30m), `application.yml` 주석.

### 6. 문서

- `docs/features/admin/agent-quality/design.md` 의 시작 잠금 설명과 "평가 실행 API" 의 409.
- `backend/docs/data-schema.md` 의 `quality_run` 에 `run_slot`.
- `docs/features/admin/scenario-checks/README.md` 의 상태와 지금 동작.

### 7. 테스트

- `EvalApiTest`: 두 그룹의 동시 시작에서 하나만 202, 다른 하나는 409. 같은 그룹 도는 평가는 200. 기한 안의 비우기 중 슬롯은 409, 기한이 지난 슬롯은 격리 뒤 202 이고 이전 줄은 다시 비울 대상에 남는다.
- `DeployCheckApiTest`: 슬롯을 쥔 평가가 있어도 배포 뒤 확인은 202.
- `EvalCleanerTest`: 재기동 처리 뒤 다시 비우기가 끝나면 슬롯을 반납하고, 비우기가 실패하면 슬롯을 쥔다. 격리한 이전 줄을 다시 비워도 다음 실행 문항의 작업을 지우지 않는다.
- `QualityRunTest`, 유일 제약: 슬롯 줄 둘을 저장하면 거절된다.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ5 | 두 그룹의 평가 사용자 | latch 로 두 그룹의 `EvalRuns.open` 을 동시에 부른다 | 새 줄 하나와 `QUALITY_RUN_BUSY` 하나, 슬롯 줄 하나 | 격리된 DB 통합 테스트(`EvalCleanerTest`) | worker | 없음 | PR 전 |
| REQ5 | 그룹 1 의 도는 평가가 슬롯을 쥠 | 그룹 2 관리자가 평가 시작 API 를 부른다 | 409 `QUALITY_RUN_BUSY`, 응답에 그룹 1 줄 없음 | 격리된 API, DB 통합 테스트(`EvalApiTest`) | worker | 없음 | PR 전 |
| REQ8 | 유일 제약 마이그레이션 | PR CI 의 `backend-mysql` job 이 실제 MySQL 에 마이그레이션을 적용한다 | 통과 | PR CI | worker | push | PR 뒤 |
| REQ5 | 슬롯을 쥔 평가 줄 | 배포 뒤 확인 시작 API 를 부른다 | 202 와 새 확인 줄 | 격리된 API, DB 통합 테스트(`DeployCheckApiTest`) | worker | 없음 | PR 전 |
| REQ8 | 슬롯을 쥔 도는 평가와 그 문항이 만든 예약 작업 | 재기동 처리와 다시 비우기를 부른다 | 줄은 끊김 실패, 작업은 보관, 슬롯 반납 | 격리된 DB 통합 테스트(`EvalCleanerTest`) | worker | 없음 | PR 전 |
| REQ8 | 정리 기한이 지난 비우기 미완료 줄 | 새 평가를 시작하고 이전 줄을 다시 비운다 | 이전 줄 격리 시각 기록, 새 줄이 슬롯 점유, 다시 비우기가 새 문항 작업을 건드리지 않음 | 격리된 API, DB 통합 테스트 | worker | 없음 | PR 전 |

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.admin.quality.*' --tests 'com.bifos.assistant.quality.*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234824__quality_run_slot.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/QualityRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/domain/EvalResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/infra/QualityRunRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/QualityRunSlot.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalRuns.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/application/EvalCleaner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/quality/config/QualityProperties.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `web/src/components/error-message.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/EvalApiTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/quality/DeployCheckApiTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/application/EvalCleanerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/quality/domain/QualityRunTest.java` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/admin/scenario-checks/README.md` | 수정 |
