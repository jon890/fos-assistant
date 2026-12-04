# Phase 03. 먼저 살펴보기와 처음 채우기는 기억을 쓰지 않는다

**Execution profile**: standard

## 목표

먼저 살펴보기 트리는 기억 쓰기 도구를 받지 않고, 제안만 남기던 처음 채우기 실행을 멈춘다.

**범위 외**: 하루 정리 실행의 도구 허용 목록(PR2), `knowledge_seed` 테이블 지우기(뒤 PR, 테이블 지우기 순서).

## 컨텍스트

**요구사항**: REQ2(먼저 살펴보기 결과 뒤 새 기억이 생기지 않는다)

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "저장 판정을 출처 표시로 바꾼다" 의 "먼저 살펴보기 트리" 와 "처음 채우기", 스펙 DECISION39, DECISION49

- `mcp/presentation/McpController.java` 의 `CHECK_TREE_TOOLS` 에 든 도구는 살펴보기 판정을 건너뛴다. 빠진 도구는 `writeAllowedInCheck` 로 가고, 기억 도구는 늘 거짓이다
- 처음 채우기 실행기 `proactive/seed/application/KnowledgeSeedRunner.java` 는 `assistant.knowledge-seed.run-cron` 으로 예약된다

## 의도 메모

- MCP 도구 목록은 실행과 상관없이 고정이라 목록에서 빼지 않는다
- 처음 채우기 실행기와 테이블은 지우지 않고 예약만 끈다(Spring cron `-`). 직전 이미지로 되돌릴 수 있게 테이블 지우기 순서 ADR 을 따른다

## 작업 항목

### 1. `McpController`

- `CHECK_TREE_TOOLS` 에서 `knowledge_write`, `knowledge_archive`, `memory_forget` 을 뺀다. 주석을 고친다
- 살펴보기 트리에서 기억 쓰기 도구(`memory_remember`, `knowledge_write`, `knowledge_archive`, `memory_forget`)가 거절되면 문구를 "먼저 살펴보기는 기억을 쓰지 않는다" 로 낸다(`McpToolService` 에 거절 하나를 더한다)

### 2. 처음 채우기 멈춤

- `backend/src/main/resources/application.yml` 의 `assistant.knowledge-seed.run-cron` 을 `"-"` 로 둔다
- `McpKnowledgeTools.SEED_CAPTURE_MAX` 와 `KnowledgeWriteRequest.captureLimit` 을 지운다. 처음 채우기 트리는 살펴보기 트리라 쓰기가 막힌다

### 3. 테스트

- `WakeWriteBoundaryContractTest`: 살펴보기 트리에서 네 도구가 "먼저 살펴보기는 기억을 쓰지 않는다" 로 거절되고 `memory_read`, `memory_search` 는 그대로 된다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*WakeWriteBoundaryContract*' --tests '*KnowledgeSeed*' --tests '*McpKnowledge*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/application/dto/KnowledgeWriteRequest.java` | 수정 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/WakeWriteBoundaryContractTest.java` | 수정 |
