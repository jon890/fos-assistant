# Phase 05. `/memory` 의 출처 표시

**Execution profile**: standard

## 목표

바깥 글을 읽은 대화나 사람의 질문 없는 실행에서 저장하거나 고친 기억과 지식 문서의 `/memory` 줄에 표시와 그 대화로 가는 링크를 보인다.

**범위 외**: 출처를 골라 한꺼번에 지우기(PR2), 한 목록 화면(PR2).

## 컨텍스트

**요구사항**: REQ5(표시와 링크, 사람이 고치면 사라짐)

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "출처 표시" 의 목록 응답과 화면 줄

- 기억 목록: `memory/presentation/MemoryController.readable`, `MemoryDtos.MemoryView`. 지식 문서 목록: `MemoryDocumentController`, `MemoryDtos.DocumentSummaryView`
- 화면: `web/src/components/memory/memory-meta.tsx`(기억 줄), `web/src/components/memory/document-item.tsx`(문서 줄), 타입은 `web/src/components/memory/memory-list.tsx` 의 `Memory`, `web/src/lib/memory-document.ts`
- 대화 화면 주소는 `/chat/<공개 식별자>`

## 의도 메모

- 대화 링크는 `memory` 의 port `ConversationRefs` 로 푼다. `chat` 이 구현하고 요청자가 읽을 수 있는 대화만 공개 식별자로 바꾼다. 읽을 수 없거나 지운 대화면 링크 없이 표시만 낸다
- 표시는 실행에 넣지 않는다

## 작업 항목

### 1. port `memory/application/port/ConversationRefs.java` 와 구현

`Map<Long, UUID> publicIdsOf(CurrentUser user, Collection<Long> conversationIds)`. `chat` 쪽 구현은 요청자의 대화만 낸다.

### 2. 응답

`MemoryView`, `DocumentSummaryView` 에 `provenance: [{kind, conversationId(공개 식별자, 없으면 null), at}]` 를 더한다. 목록을 낼 때 한 번에 푼다. 한 항목 응답은 빈 목록이다.

### 3. 화면

- 새 `web/src/components/memory/provenance-marks.tsx`: 종류마다 "메일이나 웹을 읽은 대화에서 기억함", "사람이 묻지 않은 실행에서 기억함", "기억 정리에서 바뀜" 표시. 대화가 있으면 가장 최근 대화로 가는 링크
- `memory-meta.tsx` 와 `document-item.tsx` 가 그린다

### 4. 테스트

- 컨트롤러 테스트: 표시가 있는 기억과 문서가 목록에 종류와 대화 식별자를 내고, 남의 대화면 식별자가 null 이다
- `web/test/browser/memory.spec.ts`: 표시가 있는 기억 줄에 표시와 링크가 보인다. 데스크톱과 모바일

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*MemoryControllerTest' --tests '*MemoryDocumentControllerTest'
pnpm --dir web typecheck
pnpm --dir web lint
HEAVY_SLOTS=2 orch slot heavy -- pnpm --dir web test:browser memory.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/memory/application/port/ConversationRefs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/MemoryConversationRefs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/presentation/MemoryDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/presentation/MemoryController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/memory/presentation/MemoryDocumentController.java` | 수정 |
| `web/src/components/memory/provenance-marks.tsx` | 신규 |
| `web/src/components/memory/memory-meta.tsx` | 수정 |
| `web/src/components/memory/document-item.tsx` | 수정 |
| `web/src/components/memory/memory-list.tsx` | 수정 |
| `web/src/lib/memory-document.ts` | 수정 |
| `web/test/browser/memory.spec.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/MemoryControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/memory/presentation/MemoryDocumentControllerTest.java` | 수정 |
