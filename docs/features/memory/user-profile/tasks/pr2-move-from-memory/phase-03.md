# Phase 03. 비서가 가림이 있는 기억을 고치면 칸 구절을 다시 붙인다

**Execution profile**: deep

## 목표

비서는 칸 조각이 빠진 글만 본다. 비서가 그 글로 기억을 고쳐도 사용자가 확인하기 전의 칸 구절이 사라지지 않게 한다.

**범위 외**: 사용자가 기억 화면에서 고치는 경로(가림이 낡아 phase 04 의 다시 나누기가 본다), 확인 흐름(phase 05).

## 컨텍스트

**요구사항**: REQ7, REQ13

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "가린 글로 읽기(PR2)" 아래 "비서가 가림이 있는 기억을 고치면 서버가 칸 구절을 다시 붙인다" 단락과 "받아들인 한계", 설계 DECISION15.

고치는 경로(지금 코드):

- `memory_remember` 의 `memory_id` 고침: `mcp.application.McpMemoryRemember`
- `knowledge_write` 의 같은 key 고침: `mcp.application.McpKnowledgeTools`, `memory.application.KnowledgeDocuments`
- `memory_forget` 의 남길 본문(일부 지우기): `memory.application.MemoryForgetting`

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

- 규칙: 새 본문 뒤에 줄을 바꿔 가린 칸 구절을 원래 차례대로 붙여 저장한다. 같은 트랜잭션에서 가림을 다시 적는다. 새 본문이 나머지 조각, 붙인 구절이 칸 조각이다. 제목과 요약은 비서가 낸 값이 가림의 제목과 요약이 된다. `revision` 은 고친 뒤의 값이다. 모델을 다시 부르지 않는다.
- 저장되는 기억 본문(원문)은 "새 본문 + 칸 구절" 이고, 기억의 제목과 요약 칸은 지금 값을 유지한다. 원문 제목과 요약에 칸 내용이 있을 수 있기 때문이다. 이 판단이 코드와 맞지 않으면 구현자는 기억의 제목과 요약에 비서가 낸 값을 그대로 쓰고 가림에 같은 값을 둔다. 어느 쪽인지 커밋 메시지에 적는다.
- 다시 붙였으면 도구 결과에 한 줄: "칸 구절은 프로필로 옮기는 중이라 그대로 두었다. 바꾸거나 지우려면 user_profile_update 를 쓴다".
- 길이: 다시 붙인 뒤 길이를 그 도구의 본문 상한(`memory_remember` 2,000자, `knowledge_write` 12,000자)으로 보고, 넘으면 고치지 않고 "본문을 N자 안으로 줄여 다시 부른다"(N 은 상한에서 붙일 구절 길이를 뺀 값).
- 거절: 낡은 가림이면 "이 기억은 다시 나누는 중이라 잠시 뒤 고칠 수 있다", `unsplit` 이면 "이 기억은 프로필 칸과 섞여 있어 고칠 수 없다. 사용자에게 기억 화면에서 이 기억을 고쳐 달라고 알린다". 통째로 지우는 `memory_forget` 은 받는다. 미리 채운 값은 그대로 남는다.
- 이 로직은 `memory.profilehold.application.MemoryProfileHolds` 옆 새 클래스(예: `MemoryHeldRevisions`)에 둔다. 세 경로는 그 클래스를 부르기만 한다.

## critic 반영

- 설계 "실패와 일관성" 의 "기억 쪽 쓰기는 가림을 건드리지 않는다" 는 사용자 화면 쓰기만 가리킨다. 비서 고침은 설계 DECISION15 대로 가림을 다시 적는다. 위 동시 쓰기 규칙대로 잠근 뒤 가림을 읽는다.
- 경합 테스트: 확인(칸 조각 지우기)이 먼저 커밋된 뒤 비서 고침이 들어오면 지운 구절이 다시 붙지 않는다. 같은 트랜잭션 순서로 재현한다.

## 작업 항목

### 1. 다시 붙이기 클래스와 세 경로 연결

### 2. 테스트 `backend/app/src/test/java/com/bifos/assistant/mcp/McpHeldMemoryEditTest.java`

- `memory_remember` 로 가림이 있는 기억을 고치면 DB 본문 끝에 칸 구절이 있고, 가림이 새 revision 으로 다시 적히며, 실행용 읽기에는 비서가 쓴 새 본문만 보인다. 결과 글에 안내 줄이 있다
- `knowledge_write` 같은 key 고침과 `memory_forget` 일부 지우기도 같다
- 붙인 뒤 길이가 상한을 넘으면 고치지 않고 N 을 알린다
- 낡은 가림과 `unsplit` 은 거절하고 본문이 그대로다
- 통째로 지우는 `memory_forget` 은 받는다

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.mcp.McpHeldMemoryEditTest' --tests 'com.bifos.assistant.mcp.*' --tests 'com.bifos.assistant.memory.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/application/MemoryHeldRevisions.java` | 신규 (잠근 뒤 가림을 읽어 구절을 다시 붙이고 가림을 다시 적는다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/profilehold/domain/MemoryHeldEditRefused.java` | 신규 (낡은 가림, `unsplit`, 길이 넘침의 거절) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCaptureService.java` | 수정 (`memory_remember` 의 번호 고침이 다시 붙이기를 부른다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 (`knowledge_write` 의 고침이 다시 붙이기를 부른다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java` | 수정 (일부 지우기가 다시 붙이기를 부른다) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/MemoryRememberOutcome.java` | 수정 (다시 붙인 결과 값) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 (다시 붙인 결과 값) |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/MemoryForgetOutcome.java` | 수정 (다시 붙인 결과 값) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 (안내 줄과 거절 글) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryForgetTool.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpHeldMemoryEditTest.java` | 신규 |
| `docs/features/memory/user-profile/tasks/pr2-move-from-memory/index.json` | 수정 (current_phase) |
