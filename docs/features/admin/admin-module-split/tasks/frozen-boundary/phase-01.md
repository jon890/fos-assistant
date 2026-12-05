# Phase 01. 사용량 집계 값을 dto 로 옮긴다

**Execution profile**: standard

## 목표

도메인 규칙이 없는 집계 record 넷을 관리자가 쓸 수 있는 `application.dto` 로 옮겨, 얼린 14줄 가운데 사용량 4줄을 없앤다.

**범위 외**: 에이전트 등록 서비스, 토큰과 사람 dto, 도구 등급 문자열, `.freeze()` 제거, 기준 파일 삭제. 그 일은 phase 02 가 한다.

## 컨텍스트

`CostByAgent`, `CostByDay`, `CostByModel`, `CostByFingerprint` 는 `usage.execution.domain` 의 record 이고 메서드가 없다. 금액이 비면 null 인 규칙은 주석에만 있다.

설계는 순수 값이면 `usage.application.dto` 로 옮기라고 한다. `usage` 는 하위 기능으로 나뉜 기능이라 루트에 `application` 패키지를 두면 `SPLIT_FEATURES_HAVE_NO_ROOT_ROLES` 가 실패한다. 그래서 패키지는 `com.bifos.assistant.usage.execution.application.dto` 로 둔다. 층 규칙은 infra 가 `application.dto` 를 의존해도 된다.

얼린 줄의 클래스 이름은 `com.bifos.assistant.usage.domain.CostBy*` 로 적혀 있다. `ClassNameViolationLineMatcher` 가 패키지를 지우고 단순 이름으로 비교하므로, record 를 dto 로 옮기면 그 4줄은 해결된 위반이 된다. 같은 커밋에서 그 4줄만 지운다. 기준 파일과 `stored.rules` 의 규칙 줄은 아직 둔다. 에이전트, 토큰, 사람, 도구 위반이 남아 있다.

JPQL `select new` 는 클래스 전체 이름을 문자열로 가진다. import 만 바꾸면 쿼리가 깨진다.

**요구사항**: REQ5

**근거 문서**: `docs/features/admin/admin-module-split/spec.md`, `docs/features/admin/admin-module-split/design.md`

## 의도 메모

- 집계 record 를 새 dto 로 감싸지 않는다. 필드와 생성자가 같고 도메인 메서드가 없다.
- `DailyCostRow` 는 domain 에 남긴다. `UsageSummaryService` 가 이 행으로 `CostByDay` 를 조립한다.
- 두 record 의 javadoc 가 서로를 가리키므로 넷을 같은 패키지로 함께 옮긴다.
- `AgentExecutionRepository` 는 JPQL 문자열과 import 만 바꾼다. 파일을 나누지 않는다.

## 작업 항목

### 1. record 넷의 패키지 이동

`git mv` 로 아래 파일을 `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/` 로 옮기고 package 선언만 `com.bifos.assistant.usage.execution.application.dto` 로 바꾼다.

- `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByAgent.java`
- `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByDay.java`
- `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByModel.java`
- `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByFingerprint.java`

### 2. 참조의 패키지 문자열

import 와 JPQL 전체 이름을 `com.bifos.assistant.usage.execution.application.dto` 로 바꾼다.

- `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` 의 import 와 327, 352, 392행 근처 `select new` 전체 이름
- `backend/src/main/java/com/bifos/assistant/usage/summary/application/UsageSummaryService.java` 의 import
- `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/UsageBreakdownAdminDtos.java` 의 import
- `backend/src/test/java/com/bifos/assistant/usage/subagent/application/SubagentUsageLedgerTest.java` 의 import

### 3. 해결된 얼린 줄 4개 삭제

`backend/config/archunit/store/e1be49e6-a286-4c59-8ec4-4ca4590de81e` 에서 `CostByAgent`, `CostByDay`, `CostByModel`, `CostByFingerprint` 줄만 지운다. 나머지 10줄은 남긴다.

## 검증

집계 조회가 여전히 같은 record 를 만들고, 사용량 4줄이 해결된 위반으로 남지 않는지 본다. 정상 경로는 모델별 합계 단언, 실패 경로는 이 phase 에 없다. 패키지 이동은 동작을 바꾸지 않는다.

```bash
HEAVY_SLOTS=2 orch slot heavy -- ./backend/gradlew -p backend test --tests com.bifos.assistant.usage.subagent.application.SubagentUsageLedgerTest --tests com.bifos.assistant.architecture.ArchitectureRulesTest.adminUsesOnlyFeatureApplication
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByAgent.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByDay.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByModel.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/CostByFingerprint.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/CostByAgent.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/CostByDay.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/CostByModel.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/dto/CostByFingerprint.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/AgentExecutionRepository.java` | 수정 (JPQL 과 import) |
| `backend/src/main/java/com/bifos/assistant/usage/summary/application/UsageSummaryService.java` | 수정 (import) |
| `backend/src/main/java/com/bifos/assistant/admin/usage/presentation/UsageBreakdownAdminDtos.java` | 수정 (import) |
| `backend/src/test/java/com/bifos/assistant/usage/subagent/application/SubagentUsageLedgerTest.java` | 수정 (import) |
| `backend/config/archunit/store/e1be49e6-a286-4c59-8ec4-4ca4590de81e` | 수정 (사용량 4줄 삭제) |
