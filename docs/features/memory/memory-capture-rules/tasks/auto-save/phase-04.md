# Phase 04. 문서와 ADR

**Execution profile**: standard

## 목표

이 PR 이 바꾼 동작을 현재 원본 문서와 ADR 에 옮기고, 대체된 ADR 을 `archive/` 로 옮긴다.

**범위 외**: 지우기의 문서 변경(PR1b), 요약 구역과 한 목록(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ5, REQ6, REQ10(현재 원본 갱신)

**근거 문서**: 설계 "다른 기능의 규칙 변경" 표의 PR1 행, `docs/adr/INDEX.md` 의 규칙

## 의도 메모

- 기능 README 는 지금 동작만 적는다. PR1b 의 지우기는 "아직" 으로 둔다
- 대체된 ADR 을 가리키는 코드 주석은 이 PR 이 바꾼 파일만이 아니라 저장소 전체에서 바꾼다

## 작업 항목

### 1. ADR

- `docs/adr/ADR-20261204-memory-direct-save.md` 의 status 를 `superseded` 로 바꾸고 `docs/adr/archive/` 로 옮긴다. `docs/adr/INDEX.md` 의 줄을 옮긴다
- 그 ADR 을 지금 근거로 가리키는 문서와 코드 주석을 `ADR-20261204 / memory-auto-save` 로 바꾼다
- `ADR-20261204-memory-auto-save.md` 의 "아직 구현하지 않았다" 를 바로 저장, 출처 표시, 비밀값, 먼저 살펴보기 부분은 구현했다고 고친다(지우기는 PR1b)

### 2. 대체한 ADR 을 가리키던 코드 주석

`ADR-20261204 / memory-direct-save` 를 가리키던 Java 주석을 `memory-auto-save` 로 바꾸고, 제안으로 내린다고 적은 주석을 출처 표시로 고친다.

### 3. 현재 원본

- `docs/features/memory/memory/README.md`: "바로 저장 판정" 을 출처 표시로, "도구 계약(Memory)", "지식 문서", "대화에 보이는 것", "기억 화면"(출처 표시)
- `docs/features/memory/memory-capture-rules/README.md`: `상태:` 를 구현 중으로 바꾸고 구현한 범위를 적는다. 바꾸면 `node scripts/docs/move-features.ts`
- `docs/features/memory/memory/spec.md` 의 DECISION3, REQ11, REQ12, DECISION9~12 에 바뀐 줄
- `docs/features/proactive/personal-knowledge/README.md` 와 스펙의 처음 채우기, 짐작한 지식의 제안 줄
- `docs/features/agent/service-concepts/spec.md` 의 무인 실행 바로 저장 판정 줄(지우기 승인 카드는 PR1b)
- `docs/features/connectors/naver-blog-connector/design.md` 의 `propose_only`
- `backend/docs/data-schema.md` 의 `memory.provenance`
- 개정 줄에 "아직 구현하지 않았다" 가 있는 `docs/adr/ADR-082-...md`, `docs/adr/ADR-20261201-memory-propose-only.md`, `docs/adr/ADR-20261203-personal-knowledge.md`, `backend/docs/adr/ADR-012-...md` 에 이 PR 이 구현한 부분(바로 저장, 먼저 살펴보기의 쓰기 막기, `propose_only` 없애기)을 적고 지우기는 PR1b 로 남긴다
- `docs/features/agent/service-concepts/design.md` 의 먼저 살펴보기가 `memory_forget` 을 받는다는 줄
- 이 계획 폴더 `tasks/auto-save/` 는 독립 verify 를 마친 뒤 마지막 커밋에서 지운다

## 검증

```bash
node --test test/repo/doc-files.test.ts test/repo/doc-links.test.ts test/repo/doc-references.test.ts
node scripts/dev/check-local.ts --fast
```

**테스트 예외**: 문서만 바꾼다. 저장소 문서 검사와 로컬 검사로 확인한다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `README.ko.md` | 수정 |
| `README.md` | 수정 |
| `backend/docs/adr/ADR-012-memory-는-사람이-승인한-것만-남는다.md` | 수정 |
| `backend/docs/adr/ADR-20261007-decision-feedback.md` | 수정 |
| `backend/docs/adr/INDEX.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnLifecycle.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/TurnQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/MemoryCaptureController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/MemoryProvenance.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/entity/MemoryCapture.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/domain/type/MemoryCaptureKind.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionQuestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionEventRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/ExecutionQuestionRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/domain/MemoryProvenanceTest.java` | 수정 |
| `connectors/naver-blog/docs/adr/ADR-20261204-naver-blog-writing-style.md` | 수정 |
| `docs/adr/ADR-082-먼저-살펴보기의-쓰기-도구는-관리자가-에이전트마다-켜고-커넥터-쓰기는-승인-카드로-보낸다.md` | 수정 |
| `docs/adr/ADR-20261201-memory-propose-only.md` | 수정 |
| `docs/adr/ADR-20261203-personal-knowledge.md` | 수정 |
| `docs/adr/ADR-20261204-memory-auto-save.md` | 수정 |
| `docs/adr/ADR-20261204-task-knowledge.md` | 수정 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/adr/archive/ADR-20261007-memory-remember.md` | 수정 |
| `docs/adr/archive/ADR-20261008-memory-remember-guard.md` | 수정 |
| `docs/features/agent/agent-team/README.md` | 수정 |
| `docs/features/agent/agent-team/design.md` | 수정 |
| `docs/features/agent/service-concepts/design.md` | 수정 |
| `docs/features/agent/service-concepts/spec.md` | 수정 |
| `docs/features/chat/chat-reference/README.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `docs/features/connectors/naver-blog-connector/design.md` | 수정 |
| `docs/features/memory/README.md` | 수정 |
| `docs/features/memory/memory-capture-rules/README.md` | 수정 |
| `docs/features/memory/memory-capture-rules/design.md` | 수정 |
| `docs/features/memory/memory-capture-rules/spec.md` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/memory/memory/spec.md` | 수정 |
| `docs/features/memory/task-knowledge/design.md` | 수정 |
| `docs/features/platform/mcp/README.md` | 수정 |
| `docs/features/proactive/briefing-lines/design.md` | 수정 |
| `docs/features/proactive/personal-knowledge/README.md` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/adr/archive/ADR-20261204-memory-direct-save.md` | 신규 (옮김) |
| `docs/adr/ADR-20261204-memory-direct-save.md` | 삭제 (옮김) |
