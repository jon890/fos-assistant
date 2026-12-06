# Phase 04. 출처별 한꺼번에 지우기와 되돌리기

**Execution profile**: standard

## 목표

`/memory` 에서 바깥 글이나 사람이 묻지 않은 실행에서 온 주제 문서를 한꺼번에 지우고 24시간 안에 되돌리게 한다.

**범위 외**: 화면 단추(PR2c).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "출처 표시" 의 출처별 한꺼번에 지우기, "바로 지우기와 되돌리기" 의 같은 글 찾기 행과 확정

- 지우기 대기는 `MemoryForgetting` 의 `toForgotten`, `restore` 를 그대로 쓴다. 기록(`memory_capture`)이 없는 대기는 시간 정리가 `updated_at` 으로 24시간 뒤 확정한다(이미 그렇다)

## 작업 항목

### 1. `MemoryForgetting.forgetByProvenance`, `undoByProvenance`

- 요청자의 주제 문서(보관, 개인 작업 지식 포함) 가운데 그 종류의 표시가 있는 줄을 대기로 바꾸고 `proposal_dedup_key` 를 비운다. 번호 목록과 수를 낸다
- 되돌리기는 받은 번호 가운데 요청자의 대기이고 지우기 기록이 없는 줄만 `ACCEPTED` 로 돌리고 중복 키를 다시 낸다(다른 줄과 겹치면 비운 채 둔다)
- 대화 메시지로 확정하지 않는다
- 되돌리기의 지운 시각은 그 줄의 마지막 `FORGOTTEN` 버전의 `changed_at` 이다. 줄마다 쓰기 잠금으로 읽는다(rule-68). 출처 표시는 JSON 이라 SQL 이 아니라 Java 에서 고른다

### 2. 같은 key 의 지식 문서와 개인 작업 지식

`KnowledgeDocuments.create` 와 `TaskKnowledge.write` 가 같은 key 의 대기 줄을 만나면, 지우기 기록이 있는 대기만 먼저 확정하고, 출처별 지우기의 대기면 "지운 문서와 key 가 같다, 다른 key 를 쓴다" 로 거절한다.

### 3. API 와 계약

`POST /api/v1/memories/forget-by-provenance` `{kind}` → `{ids, count}`, `POST /api/v1/memories/forget-by-provenance/undo` `{ids}` → `{ids, count}`.

### 4. 테스트

`MemoryProvenanceForgetTest`(신규, app): 표시 있는 줄만 대기(`EXTERNAL`, `UNATTENDED` 각각, 보관 문서와 개인 작업 지식 포함), 되돌리면 다음 조립에 다시 듦, 개인 작업 지식의 같은 key 쓰기 거절, 목록과 조립에서 빠짐, 대화 메시지 뒤에도 되돌리기 성공, 대화에서 지운 줄은 이 API 로 되돌리지 못함, 같은 글 다시 기억하기가 대기와 부딪히지 않음, 같은 key 의 지식 문서 거절, 24시간 뒤 확정.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.memory.MemoryProvenanceForgetTest' --tests 'com.bifos.assistant.memory.MemoryForgettingTest' --tests 'com.bifos.assistant.shared.contract.*' :core:test --tests 'com.bifos.assistant.shared.contract.*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/memory.yaml` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryForgetting.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeResult.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/taskknowledge/application/TaskKnowledge.java` | 수정 |
| `contracts/changes/memory-capture-pr2a.minor.md` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryCaptureRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryDtos.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryProvenanceForgetTest.java` | 신규 |
