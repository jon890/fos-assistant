# Phase 02. 요약 구역에 모든 개인 맥락 주제 문서를 넣는다

**Execution profile**: standard

## 목표

요약이 없는 기억과 지식 문서도 매 실행의 요약 구역에 주제로 들어가게 하고, `knowledge_write` 가 요약을 받게 한다.

**범위 외**: 하루 정리의 요약 채우기(PR2b).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: 설계의 "주제 문서 한 꼴(PR2)" 의 요약 구역 절, `docs/features/memory/memory/README.md` 의 "요약 구역"

- 조립은 `ContextAssembler.appendFacts` 와 `factCandidate`, 줄 모양은 `MemoryItems.summaryLine` 이다
- `Memory.requireSummary` 는 지금 `USER` 의 `MEMORY` 만 요약을 받는다. 개인 맥락 지식 문서도 받게 넓힌다

## 작업 항목

### 1. 조립

- 후보: 색인에 오를 항목 가운데 `USER` 이고 풀리는 개인 맥락 주제 문서(기억, `knowledge` 문서). 요약이 비어도 후보다
- 줄: 요약이 있으면 `- [번호] 주제: 요약`, 없으면 `- [번호] 주제`
- 선택 규칙 이름을 `topic-recent-v1` 로 바꾼다. 머리 글의 "진행 중인 일은 요약에 없으니" 줄을 지식 문서가 들어오는 지금에 맞게 고친다

### 2. `knowledge_write` 의 `summary`

200자까지. 새 문서는 준 값(없으면 빈 글), 고치기에서 주지 않으면 지금 요약을 둔다. 비밀값 검사에 요약도 넣는다. 보관과 되살리기는 요약을 비우지 않는다(phase 3 의 공용 서비스가 맡고 이 phase 는 쓰기만).

### 3. 테스트

`ContextAssemblerTest` 계열(기존 조립 테스트 파일)에 요약 없는 지식 문서와 기억이 주제로 들고 예산을 넘으면 최근 것부터 든다는 사례. `KnowledgeDocumentsTest` 에 요약 저장과 고치기에서 요약 유지.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.context.*' --tests 'com.bifos.assistant.memory.KnowledgeDocumentsTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/MemoryItems.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/dto/ContextSelection.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 수정 |
