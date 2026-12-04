# Phase 01. 하위 작업 테이블과 저장

**Execution profile**: standard

## 목표

하위 작업 한 줄을 저장하는 `delegated_subtask` 테이블과 `agent_execution.subtask_id`, `result_delivery.work_id` 두 컬럼을 만들고, 일 하나를 저장하는 서비스를 둔다. 뒤 phase 의 차례 정하기가 이 줄을 읽는다.

**범위 외**: 차례 정하기와 실행(phase 03), 사용자 한도(phase 02), 일을 만드는 MCP 도구(PR1-3).

## 컨텍스트

**요구사항**: REQ3(줄을 서는 저장 단위)

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "하위 작업 줄", "하위 작업의 상태", `backend/docs/data-schema.md` 의 "마이그레이션 작성 규칙", "지울 때"

- 엔티티 모양은 `backend/src/main/java/com/bifos/assistant/orchestration/domain/HermesSessionBinding.java` 를 따른다(`CreatedAtEntity`, fluent getter, 바뀌는 칸은 조건부 update 로만 바꾼다).
- 이름과 지시는 사용자 데이터 key 로 암호화한다. `OwnedTextCipher`/`TextCipher` 와 `ExecutionOutputs` 의 AAD 방식을 따른다. AAD 는 `delegated_subtask:<id>:<칸>:user:<user_id>` 라 줄을 저장한 뒤 번호로 암호화한다.
- 대화 정리는 `chat.purge` 의 port(`ConversationNativeResultPurge` 와 같은 모양)를 `orchestration` 이 구현한다.

## 의도 메모

- `work_id` 는 그 일의 첫 줄 `id` 다. 같은 트랜잭션에서 첫 줄을 저장한 뒤 모든 줄에 적는다.
- `depends_on` 은 같은 일 안의 하위 작업 번호 JSON 배열이다. 이번 PR 의 저장 서비스는 요청 안 앞 순번만 가리키게 받아 순환이 생기지 않는다. 키 이름과 순환 검사는 도구를 켜는 PR1-3 이 한다.

## 작업 항목

### 1. 마이그레이션

`orch queue reserve --module backend --kind sql --name delegated_subtask` 로 받은 경로에 DDL 만 둔다. 새 테이블은 `ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci`, 테이블과 칸마다 한국어 COMMENT, 색인 `(user_id, status, resumed_at, queued_at)`, `(conversation_id, work_id)`, `uk (work_id, seq)`, `uk (create_key)`. `agent_execution.subtask_id`, `result_delivery.work_id` 컬럼과 색인.

### 2. 도메인과 저장소

- `orchestration/domain/DelegatedSubtask.java`, `orchestration/domain/type/SubtaskStatus.java`(WAITING, RUNNING, PAUSED, BROWSER_WAIT, SUCCEEDED, FAILED, SKIPPED, STOPPED, `terminal()`)
- `orchestration/infra/DelegatedSubtaskRepository.java`: 조건부 update(`where id = ? and status = ?`)와 일의 마무리(`work_finished_at is null`)
- `usage/execution/domain/AgentExecution.java`: `subtask_id` 컬럼(`updatable = false`)
- `orchestration/application/SubtaskWorks.java`: 일 하나 저장과 이름, 지시 풀기

### 3. 정리 경로

- `chat/purge/application/port/ConversationSubtaskPurge.java` 와 `ConversationPurgeWriter` 호출, `orchestration` 구현(그 대화의 줄을 지운다)
- `backend/src/test/resources/purge/tables.tsv`, `fixture.sql` 에 한 줄

### 4. 테스트

`backend/src/test/java/com/bifos/assistant/orchestration/SubtaskWorksTest.java`: 셋을 저장하면 같은 `work_id`, 순번, `depends_on` 이 남고 같은 `create_key` 로 다시 저장하면 같은 일을 돌려준다. 이름과 지시를 풀어 읽는다. 뒤 순번을 가리키는 `after` 는 거절한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*SubtaskWorksTest' --tests '*PurgeClassificationTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V*__delegated_subtask.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/type/SubtaskStatus.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskWorks.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/port/ConversationSubtaskPurge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/purge/application/ConversationPurgeWriter.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/domain/AgentExecution.java` | 수정 |
| `backend/src/test/resources/purge/tables.tsv` | 수정 |
| `backend/src/test/resources/purge/fixture.sql` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskWorksTest.java` | 신규 |
| `backend/docs/data-schema.md` | 수정(새 테이블과 두 칸) |
