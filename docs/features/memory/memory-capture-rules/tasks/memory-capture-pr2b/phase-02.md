# Phase 02. 하루 정리 계기와 그 트리의 도구 막기

**Execution profile**: standard

## 목표

살펴보기 계기 `MEMORY_ORGANIZE` 와 `proactive_check.target_collection` 을 두고, 그 트리에서 기억 도구 밖의 모든 도구를 막는다.

**범위 외**: 기억 도구의 읽는 범위와 쓰기 규칙(phase 03), 실행기(phase 04), fos-ctx 변경(phase 05).

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "하루 정리 실행"(계기 묶음, 도구 허용 목록), `docs/adr/ADR-20261204-memory-job-runs.md`

- 처음 채우기(`KNOWLEDGE_SEED`)만 따로 다루는 자리: `ProactiveCheckGuard`(`isKnowledgeSeedTree`, `eventRunningOn`, `delegateAllowed`), `ProactiveCheckService`(`status`, `startedCheck`, `finish`), `ProactiveScheduleService`, `ProactiveCheckRun`(`knowledgeSeed()`), `EventToolGuard`
- Control Plane MCP 판정은 `McpController.call`, 플러그인 판정은 `ConnectorPolicyService.decide`, Hermes 도구 판정은 `EventToolGuard.decide` 다

## 의도 메모

- 직전 이미지로 되돌리기: 옛 코드가 `MEMORY_ORGANIZE` 줄을 enum 으로 읽다 실패하므로, 되돌리기 전에 그 계기의 줄을 지운다(설계의 "실패와 일관성"). PR 본문에 적는다
- 계기 묶음은 `CheckTrigger.MEMORY_JOBS = Set.of(KNOWLEDGE_SEED, MEMORY_ORGANIZE)` 와 `memoryJob()` 로 둔다. `TriggerNot(KNOWLEDGE_SEED)` 조회는 `TriggerNotIn(MEMORY_JOBS)` 로 바꾼다
- 바깥에 닿는 안전 목록 도구(`web_search`, `web_extract`, `vision_analyze`)의 질의는 지금 판정 분기보다 앞에서 따로 답한다. 하루 정리 트리이거나, 실행을 풀지 못했는데 그 profile 에서 하루 정리가 돌면 막고 나머지는 허용한다. 그래서 사건 살펴보기와 아침 브리핑의 웹 검색은 지금처럼 된다
- 마이그레이션 번호는 `orch queue reserve` 로 받는다

## 작업 항목

### 1. 계기와 컬럼

- `CheckTrigger` 에 `MEMORY_ORGANIZE` 와 `MEMORY_JOBS`, `memoryJob()` 을 더한다
- `ProactiveCheck` 에 `targetCollection`(VARCHAR(64) NULL) 과 `startedOrganize(...)` 팩토리 또는 설정 메서드를 더한다
- DDL 마이그레이션 `V<예약 번호>__proactive_check_target_collection.sql`(`ALTER TABLE proactive_check ADD COLUMN target_collection VARCHAR(64) NULL COMMENT '...'`)
- `ProactiveCheckService.startMemoryOrganize(user, primaryCode, collection, beforeRun)` 를 더하고 읽기 경계(`writesAllowed` 거짓)로 연다. 처음 채우기만 보던 자리를 `memoryJob()` 로 바꾼다(실패 알림 줄 없음, 마지막 살펴보기 조회에서 뺌)
- `ProactiveCheckRun` 의 `knowledgeSeed()` 로 답, 보고를 막는 자리를 `memoryJob()` 로 넓히고, 하루 정리의 지시와 입력은 phase 04 가 채운다(이 phase 는 자리만 둔다)

### 2. `ProactiveCheckGuard`

- `memoryJobTree(execution)` 와 `organizeCollectionOf(execution)`(Optional 의 collection)를 더하고 `isKnowledgeSeedTree` 를 `memoryJobTree` 로 바꾼다
- `eventRunningOn` 에 `MEMORY_ORGANIZE` 를 더하고 `organizeRunningOn(profile)` 을 더한다
- `delegateAllowed` 는 기억 작업 계기도 맡기지 않는다

### 3. 도구 막기

- `McpController.call`: 하루 정리 트리면 다른 판정보다 먼저 `ORGANIZE_TOOLS`(`memory_search`, `memory_read`, `memory_remember`, `knowledge_write`, `knowledge_archive`)만 통과시키고 나머지는 `McpToolService.notAllowedInOrganize()` 로 거절한다
- `ConnectorPolicyService.decide`: origin 을 푼 뒤 기억 작업 트리면 기록 없이 막는다
- `EventToolGuard`: 기억 작업 트리의 막음과 문구를 `MEMORY_JOB_MESSAGE` 로 넓힌다. `decide` 맨 앞에서 `OUTWARD_SAFE_TOOLS` 질의를 따로 답한다

### 4. 이 phase 를 검증하는 `backend/app/src/test/java/com/bifos/assistant/proactive/MemoryOrganizeGuardTest.java`

- 하루 정리 트리에서 `agent_delegate`, `follow_up_propose` 거절, 기억 도구 다섯은 판정을 통과
- 플러그인 도구 판정이 막힘
- `EventToolGuard` 가 하루 정리 트리의 `terminal`, `web_search` 를 막고, 아침 브리핑 트리와 사건 트리의 `web_search` 는 허용, 풀지 못한 session 의 `web_search` 는 그 profile 에서 하루 정리가 돌 때만 막음

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*MemoryOrganizeGuardTest' --tests '*KnowledgeSeedRunnerTest' --tests '*ToolGuardEndpointTest' --tests '*ToolGuardControllerTest' --tests '*ConnectorPolicyEndpointTest'
cd backend && orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/domain/type/CheckTrigger.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/domain/ProactiveCheck.java` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261207000000__proactive_check_target_collection.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckGuard.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/task/application/ProactiveScheduleService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/application/EventToolGuard.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/proactive/MemoryOrganizeGuardTest.java` | 신규 |
