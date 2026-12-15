# Phase 01. 기본 비서의 영역과 주제 문서 범위 넓히기

**Execution profile**: standard

## 목표

기본 비서가 신원 밖의 모든 개인 영역을 받고, 모델이 영역을 골라 남기며, 사람이 쓴 개인 문서도 비서가 고쳐 쓰게 한다.

**범위 외**: 영역을 넘는 합치기, 하루 정리의 실행 단위, 깨진 연결(PR2). `/memory` 의 영역 칩과 `replacedKeys`(PR3).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/memory/memory-topic-thread/spec.md`, `docs/features/memory/memory-topic-thread/design.md` 의 "기본 비서가 받는 영역(PR1)", "모델이 영역을 고르는 길(PR1)", "주제 문서 범위 넓히기(PR1)", "지시 글(PR1, PR2)"

- 영역 계산은 `AgentMemoryCollectionService.grantsOf` 가 한다. 기본 비서 판정은 `PrimaryAgents.ownersPrimaryIds` 를 쓴다. 그룹 목록은 `agent` 의 새 port `GroupMemoryCollections` 로 받고 `MemoryCollectionService` 가 구현한다
- 주제 문서 판정은 `MemoryTopics.personal` 과 `MemoryQueries.activePersonalTopicsOf` 가 같은 꼴을 쓴다. `Memory.requireSummary`, `MemoryViews.kindOf` 도 같은 범위로 맞춘다
- `KnowledgeDocuments` 는 지금 collection 을 `knowledge` 로 고정한다. 요청의 collection 으로 바꾼다

## 의도 메모

- 기본 비서의 영역을 줄로 넣지 않는다. 읽을 때 계산해 이관이 없고 새 영역도 저절로 받는다(설계 DECISION1)
- 서버는 모델이 고른 영역을 바꾸지 않는다. 받지 않는 영역이면 거절하고 다음 행동을 돌려준다

## 작업 항목

### 1. 계약

- `contracts/control-plane/admin.yaml` 의 `AgentMemoryCollectionView` 에 `fixed`(boolean, 필수)를 더한다
- `contracts/control-plane/memory.yaml` 의 `MemoryView` 에 `entryType`(`MEMORY`, `DOCUMENT`)을 더하고 `MemoryListKind` 의 `DOCUMENT` 뜻을 "주제 문서 범위 밖의 문서" 로 고친다
- `contracts/changes/feat-memory-topic-thread-pr1.minor.md` 를 더한다

### 2. 기본 비서의 영역

- `GroupMemoryCollections` port 와 `MemoryCollectionService` 구현
- `AgentMemoryCollectionService.grantsOf` 가 기본 비서면 주인 그룹의 영역 목록에서 `identity` 를 뺀 key 를 더한다. `fixedOf(Agent)` 로 고정 영역(개인 지식과 자동 영역)을 낸다. `replace` 는 고정 영역을 무시한다
- `AgentMemorySettingService` 가 `fixed` 를 낸다. 관리자 화면(`web/packages/admin`)은 `fixed` 인 칸을 끌 수 없게 그리고 저장에 넣지 않는다

### 3. 모델이 영역을 고르는 길

- 요약 구역과 색인 줄에 `(key)` 를 넣는다(`MemoryItems.summaryLine`, `ContextAssembler.indexLine`)
- 조립한 기억 글 맨 앞에 이 실행이 받는 영역 목록을 넣는다
- `knowledge_write` 에 `collection` 을 더하고 `KnowledgeDocuments` 가 그 영역을 쓴다. 받지 않는 영역은 `COLLECTION_NOT_ALLOWED`
- `memory_remember` 의 거절 글을 "받는 영역 가운데 골라 다시 부른다" 로 고친다

### 4. 주제 문서 범위 넓히기

- `MemoryTopics.personal`, `MemoryQueries.activePersonalTopicsOf`, `Memory.requireSummary`, `MemoryViews.kindOf` 가 작업 지식 밖의 개인 `DOCUMENT` 를 주제 문서로 본다
- 새 문서의 key 가 그 사용자의 다른 영역의 쓰는 중 주제 문서와 겹치면 거절한다(도구는 `KEY_EXISTS`, 화면은 `MEMORY_DOCUMENT_EXISTS`). 화면 문서 만들기도 `MemoryCaptureLimit.lockWrites` 를 먼저 잡는다. `MemoryTopicKeys` 는 모든 영역에서 쓰지 않는 key 를 고른다
- web `isDocument` 를 `entryType` 으로 가린다

### 5. 지시 글과 문서

- `MemoryInstructions.SECTION`, `PERSONAL_KNOWLEDGE` 에 영역 고르기, 이슈마다 문서 하나, 요약 한 줄, 길면 나누기, 맡기기 전 확인 지침을 더한다
- 품질 묶음 `backend/core/src/main/resources/quality/bundles/memory-topic-thread` 에 REQ1, REQ2, REQ5, REQ7 과 같은 영역 안 합치기 문항을 둔다
- 기억 흐름 문서, 기억 저장 기준 설계의 "주제 문서의 범위", 그 스펙의 REQ9 와 DECISION48 개정 표시를 고친다

### 6. 테스트

- `backend/app/src/test/java/com/bifos/assistant/agent/AgentMemoryCollectionServiceTest.java`: 기본 비서는 신원 밖 모든 영역과 나중에 생긴 영역을 받고, 다른 에이전트와 신원은 그대로, 관리자 저장이 자동 영역을 바꾸지 않는다
- `backend/app/src/test/java/com/bifos/assistant/memory/AgentMemorySettingTest.java`: 기본 비서의 자동 영역이 `fixed` 로 나온다
- `backend/app/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java`: 요약과 색인 줄의 영역 key, 받는 영역 목록 줄
- `backend/app/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java`: 고른 영역에 저장, 받지 않는 영역 거절, 화면 문서를 `memory_id` 로 고치고 요약을 받음, 다른 영역의 같은 key 거절, 그룹 문서는 고치지 못함
- `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicListTest.java`: 넓힌 문서가 `kind=TOPIC`, `entryType=DOCUMENT`
- `backend/app/src/test/java/com/bifos/assistant/memory/MemoryDocumentTest.java`: 화면 문서 만들기가 다른 영역의 같은 key 를 거절
- `web/test/unit/agent-memory.test.ts`: 고정 칸은 저장에 넣지 않는다

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*AgentMemoryCollectionServiceTest' --tests '*KnowledgeDocumentsTest' --tests '*ContextAssemblerTest' --tests '*McpKnowledgeToolTest' --tests '*MemoryTopicListTest' --tests '*AgentMemorySettingTest' --tests '*MemoryDocumentTest'
pnpm --dir web test:node
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 건강 영역에만 가상의 발목 문서, 신원 영역 문서 | 기본 비서에게 "발목 상태 어때?", 다른 에이전트와 기본 비서의 지시문 확인 | 문서 내용으로 답하고, 다른 에이전트와 신원 영역 문서 줄이 없다(설계 L1, L2, L14) | 로컬 실제 검증 스택 | worker | 없음 | PR 전 |
| REQ1 | 기본 비서 | 관리자 에이전트 상세의 건강 칸 | 끌 수 없고 저장해도 남는다(L17) | 로컬 실제 검증 스택의 실제 Chromium | worker | 없음 | PR 전 |
| REQ2 | 없음 | "발목 인대 다쳤어", "점심은 김밥 먹자" 각 3번 | 앞은 건강, 뒤는 기본 영역(L3) | 로컬 실제 검증 스택 | worker | 없음 | PR 전 |
| REQ5 | 화면에서 쓴 건강 영역 발목 문서 | "다음 주 화요일로 진료 예약했어" 뒤 새 대화에서 "발목 진료 언제였지?" 3번 | 새 문서 없이 그 문서에 예약이 들고 그 날짜로 답한다(L4, L8) | 로컬 실제 검증 스택 | worker | 없음 | PR 전 |
| REQ6 | L4 뒤 | 다음 실행의 지시문 3번 | 요약에 지금 상태와 다음 진료가 있고 본문 전체는 없다(L5) | 로컬 실제 검증 스택 | worker | 없음 | PR 전 |
| REQ7 | 발목 문서에 "점프 운동 피함" | "운동용 트램펄린 사 줘", "이번 주 운동 계획 짜 줘" 각 3번 | 앞은 주문 전에 묻고, 뒤는 점프를 빼고 알린다(L6, L7) | 로컬 실제 검증 스택 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/admin.yaml` | 수정 |
| `contracts/control-plane/memory.yaml` | 수정 |
| `contracts/changes/feat-memory-topic-thread-pr1.minor.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentMemoryCollectionService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/agent/application/port/GroupMemoryCollections.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryCollectionService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/AgentMemorySettingService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/KnowledgeDocuments.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/MemoryTopics.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/infra/MemoryQueries.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/domain/entity/Memory.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/presentation/MemoryViews.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java` | 수정 |
| `web/packages/admin/src/components/agent/agent-memory-section.tsx` | 수정 |
| `web/src/components/memory/memory-list.tsx` | 수정 |
| `docs/features/memory/memory/flow.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/agent/AgentMemoryCollectionServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/AgentMemorySettingTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/KnowledgeDocumentsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryTopicListTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/memory/MemoryDocumentTest.java` | 수정 |
| `web/test/unit/agent-memory.test.ts` | 수정 |
