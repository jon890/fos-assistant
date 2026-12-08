# Phase 02. 실행으로 가는 기억 읽기를 가린 글로 바꾼다

**Execution profile**: deep

## 목표

실행 입력을 만드는 모든 기억 읽기가 가림을 보고 칸 조각을 뺀 글을 낸다. 한 사실이 모델 입력에 한 곳에서만 오게 한다(REQ13).

**범위 외**: 비서의 고치기 경로(phase 03), 처음 나누기(phase 04), 기억 화면 응답(phase 06).

## 컨텍스트

**요구사항**: REQ13

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "가린 글로 읽기(PR2)" 표와 목록, "합치기(replaces)", "실패와 일관성".

| 가림 | 실행에 가는 것 |
| --- | --- |
| 없음 | 원문 |
| 유효 | 나머지 조각을 이은 본문, 가림의 제목과 요약. 나머지가 비면(`whole`) 기억 전체를 뺀다 |
| 낡음(revision 다름), 풀지 못함, `unsplit` | 기억 전체를 뺀다 |

바꾸는 자리(지금 코드):

- `memory.application.MemoryService.alwaysInjectedFor`, `indexedFor`(→ `context.application.ContextAssembler`, `proactive.check.application.WakeMemoryRead`)
- `memory.infra.MemorySearchCandidates.candidatesFor` 와 `memory.application.MemoryRelevanceSearch`(`memory_search`)
- `MemoryService.bodyFor`(`memory_read`, `mcp.application.McpToolService`)
- `memory.application.KnowledgeDocuments.appendixOf`(통째로 빠지는 기억은 "없음", 가린 기억은 가림의 제목)
- 비슷한 주제 검사의 후보(`memory.application.MemoryTopicSimilarity`, `mcp.application.McpSimilarTopics`)
- 하루 정리: `memory.application.MemoryOrganizing` 의 후보와 입력에서 가림이 있는 기억을 뺀다
- `memory.application.MemoryMerges.replaceable` 에 "가림이 있는 기억은 대신하지 못함" 을 더한다
- 질문 관련 구역(`MemorySearchSection` 이 있으면 그것)과 `memory_search` 는 가림이 있는 기억의 벡터를 빼고 키워드 점수만 쓴다(`MemoryRelevance.score` 에 넘기는 후보에서)

## 패키지와 파일 길이

- `memory/application` 바로 아래 클래스가 이미 30개(상한 30)다. 이 계획이 만드는 `memory` 쪽 새 클래스(가림 값, 코덱, 저장소, 실행용 읽기, 다시 붙이기)는 하위 패키지 `memory.profilehold`(`application`, `domain`, `infra`, `memory.maintenance` 와 같은 꼴)에 둔다. 아래 파일 경로의 `memory/profilehold/application/MemoryProfileHolds.java` 같은 자리는 `memory/profilehold/application/` 으로 바꿔 읽는다.
- 500줄 상한에 가까운 파일: `MemoryMerges`(499), `ProactiveCheckService`(498), `ProactiveCheckRun`(490), `MemoryForgetting`(486), `MemoryService`(482), `Memory`(482). 이 파일에는 새 클래스를 부르는 몇 줄만 더하고 로직은 새 클래스에 둔다. 줄이 모자라면 같은 파일의 기존 코드를 이동만 하는 커밋으로 먼저 나눈다.

## 테스트 자리

- H2 통합 테스트(`@BackendIntegrationTest`)는 `backend/app/src/test/java` 에 두고 `:app:test` 로 돌린다. `backend/core/src/test` 에는 스프링 없는 단위 테스트만 둔다. 아래 경로의 `backend/core/src/test` 통합 테스트는 `backend/app/src/test` 로 바꿔 읽는다.
- 테스트 DB 는 엔티티로 스키마를 만든다. `memory.profile_hold` 는 `core/src/testFixtures/resources/memory-profile-hold-column.sql` 이 더한다(phase 01).

## 가림 동시 쓰기 규칙

- 가림을 쓰는 모든 경로(비서 고침, 칸 조각 지우기, 처음 나누기와 다시 나누기 적기)는 기억 줄을 `MemoryRepository.findByIdForUpdate` 로 잠근 **뒤에** 가림을 다시 읽고 revision 을 다시 확인한다. 잠그기 전에 읽어 둔 가림으로 쓰지 않는다. 예: 비서 고침이 미리 읽은 가림으로 구절을 다시 붙이면 그 사이 확인으로 지운 호칭을 되살린다(REQ9 위반). 다시 나누기가 모델 입력 때 읽은 가림으로 덮으면 `resolved` 를 잃는다.
- 기억을 보관하거나 지울 때 가림도 지운다. 보관한 기억이 낡은 가림으로 남아 다시 나누기 대상이 되지 않게 한다.

## 의도 메모

- 바꾼 글은 영속성 문맥에 붙지 않는 읽기 전용 값이어야 한다. 관리되는 `Memory` 엔티티의 `plain` 을 바꾸지 않는다. 엔티티 저장이 가린 글로 원문을 덮으면 데이터 손실이다. 권장: `Memory` 에 detach 된 복사본을 만드는 정적 메서드(예: `Memory.maskedView(Memory source, String title, String content, String summary)`)를 두거나, 가린 읽기 결과를 담는 record 로 바꾸고 호출처를 고친다. 어느 쪽이든 `Memory.java` 가 500줄을 넘지 않게 한다.
- 실행용 읽기는 `memory.application.MemoryExecutionReads`(이름은 구현자 판단) 한 클래스로 모으고 `MemoryService` 의 해당 메서드는 그 클래스를 부른다. `MemoryService.java` 는 482줄이라 로직을 거기 넣지 않는다.
- 가림이 없는 사용자(대부분)는 쿼리 하나만 더 든다. 가림 조회는 번호 목록으로 한 번에 한다.

## critic 반영

- 실행용 읽기 클래스는 `memory.profilehold.application.MemoryExecutionReads` 다.
- 하루 정리 입력은 `ContextAssembler` 의 기억 구역(`ProactiveCheckRun.memoryCollection`)으로도 들어간다. 조립 경로가 실행용 읽기를 지나면 함께 막힌다. 테스트에서 하루 정리 실행의 조립 결과도 본다.
- 정비 작업(`memory.maintenance.application.MemoryMaintenanceJob`, `MemoryMaintenanceRules`)의 자동 보관과 중복 정리 후보에서 가림이 있는 기억을 뺀다. 실행에서 빠진 기억은 쓰이지 않은 것으로 세어져 자동 보관되기 때문이다. 하루 정리 제외와 같은 까닭이다.
- 추가 테스트 사례(REQ13): 프로필이 꺼진 사용자(가림 없음)는 원문, 처음 나누기 도중(일부 묶음만 가림)인 사용자, 기억에 "철수라고 불러" 가 가려진 채 프로필이 "지수" 인 상태에서 지시문에 "철수" 가 없고 "지수" 만 있음, 질문에 "철수" 를 넣은 질문 관련 구역에도 그 조각이 없음.

## 작업 항목

### 1. 실행용 읽기 클래스와 호출처

위 표와 바꾸는 자리를 모두 바꾼다.

### 2. 통합 테스트 `backend/core/src/test/java/com/bifos/assistant/memory/MemoryProfileHoldReadsTest.java`

준비: 한 사용자의 ALWAYS 기억 "지수라고 불러 줘. 매운 건 못 먹어"(가림: name 조각 "지수라고 불러 줘.", 나머지 "매운 건 못 먹어"), SEARCH 기억 "나를 지수라고 불러"(whole 가림), 가림이 낡은 기억 하나, unsplit 기억 하나.

- 조립된 지시문(`ContextAssembler` 경로)에 "지수" 가 없고 "매운" 은 있다
- `memory_search("지수")` 와 `memory_read` 결과에 칸 조각이 없고, whole, 낡은, unsplit 기억은 `MEMORY_NOT_FOUND` 이거나 결과에 없다
- 비슷한 주제 검사 후보와 하루 정리 입력에 그 기억이 없다
- `replaceable` 이 가림이 있는 기억을 거절한다
- 읽은 뒤 엔티티를 저장해도 DB 의 본문이 원문 그대로다
- 새 읽기 자리를 더하는 PR 은 이 테스트에 한 줄을 더한다는 주석을 테스트 클래스 머리에 둔다

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.memory.MemoryProfileHoldReadsTest' --tests 'com.bifos.assistant.memory.*' --tests 'com.bifos.assistant.context.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryExecutionReads.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryRelevanceSearch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemorySearchCandidates.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTopicSimilarity.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryOrganizing.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryMerges.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/maintenance/application/MemoryMaintenanceJob.java` | 수정 (규칙 대신 후보를 읽는 자리에서 가림이 있는 기억을 뺀다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 (읽기 전용 복사본) |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemorySearchCandidate.java` | 수정 (가린 복사본 표시) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/RelevanceCandidate.java` | 수정 (키워드 점수만 쓰는 후보) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryVectorCache.java` | 수정 (키워드만 쓰는 후보의 벡터를 읽지 않는다) |
| `backend/core/src/main/java/com/bifos/assistant/context/application/MemorySearchSection.java` | 수정 (질문 관련 구역의 가린 기억은 키워드 점수만) |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProfileHoldReadsTest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryProfileHolds.java` | 수정 (포맷만) |
| `backend/core/src/test/java/com/bifos/assistant/memory/application/MemoryServiceGuardTest.java` | 수정 (생성자 인자) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpProfileFieldSimilarityTest.java` | 수정 (생성자 인자) |
| `backend/app/src/test/java/com/bifos/assistant/RepositoryQueryMysqlTest.java` | 수정 (`candidatesFor` 인자) |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |

실제로 고친 호출처가 표와 다르면(예: `ContextAssembler`, `WakeMemoryRead`, `McpSimilarTopics`) 이 표에 더한다.
