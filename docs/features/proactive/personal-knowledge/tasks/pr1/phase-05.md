# Phase 05. 대화 카드, 도구 이름, 기능 묶음과 문서

**Execution profile**: standard

## 목표

답 아래 기억 카드가 지식 문서 기록을 맞는 문구로 보이고, 작업 과정 줄이 두 도구를 사람 말로 보인다. 기능 묶음과 기능 README, 기억 README 를 지금 동작에 맞춘다.

**범위 외**: `/memory` 화면(나 PR).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/proactive/personal-knowledge/design.md` 의 "모델이 지식 문서를 쓰는 길" 기록 표, `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

- 카드는 `web/src/components/chat/memory-capture-list.tsx`, 응답은 `ChatDtos.MemoryCaptureView` 다.

## 의도 메모

- 가만 배포돼도 깨지지 않게 한다. 문서 기록 카드에는 "고치기" 와 "고쳐서 받아들이기" 를 두지 않는다(기억 수정 경로는 문서를 받지 않는다). 받아들이기, 거절, 되돌리기는 phase 03 이 문서도 받게 했다.

## 작업 항목

### 1. 응답 칸 `document`, `documentKey`, `archive`

### 2. 카드 문구

| 기록 | 문구 |
| --- | --- |
| 문서 `CREATED` | 지식에 남겼어요 |
| 문서 `UPDATED` | 지식을 고쳤어요 |
| `ARCHIVED` | 지식을 보관했어요 |
| 문서 제안 | 받아들이면 지식에 남겨요. 대신할 문서가 있으면 받아들이면 이 문서를 대신해요, 보관 제안이면 받아들이면 보관해요 |

### 3. `tool-label.ts`, `tool-kind.ts` 에 두 도구

### 4. 기능 묶음 `backend/src/main/resources/quality/bundles/personal-knowledge.json`

"지식을 말하면 바로 남는다", "다른 대화에서 지식을 안다" 문항.

### 5. 문서

기능 README(상태 `일부 구현`), 기억 README 의 "에이전트가 기억을 남기는 길", "기억의 대체", "관리자가 에이전트의 collection 을 바꿀 때". `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.

### 6. 테스트

카드 문구를 `web/src/lib/memory-capture-headline.ts` 의 순수 함수 `captureHeadline(capture)` 로 두고(node 테스트가 경로 별칭 없이 읽도록 따로 둔다) `web/test/unit/memory-capture-headline.test.ts` 가 문서 기록 문구와 고치기를 숨기는 판정(`documentCapture`)을 본다. `web/test/unit/tool-label.test.ts`, `web/test/unit/tool-kind.test.ts` 에 두 도구를 더한다.

## 검증

```bash
cd web && node --test test/unit/memory-capture-headline.test.ts test/unit/tool-label.test.ts test/unit/tool-kind.test.ts
cd backend && ./gradlew test --tests '*EvalBundlesTest' --tests '*MemoryCaptureControllerTest'
node scripts/docs/move-features.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ChatDtos.java` | 수정 |
| `web/src/lib/memory-capture-api.ts` | 수정 |
| `web/src/components/chat/memory-capture-list.tsx` | 수정 |
| `web/src/lib/memory-capture-headline.ts` | 신규 |
| `web/test/unit/memory-capture-headline.test.ts` | 신규 |
| `web/test/unit/tool-label.test.ts` | 수정 |
| `web/test/unit/tool-kind.test.ts` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `backend/src/main/resources/quality/bundles/personal-knowledge.json` | 신규 |
| `docs/features/proactive/personal-knowledge/README.md` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `docs/features/proactive/README.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 (안쪽 도구 목록의 자리) |
| `docs/adr/ADR-20261203-personal-knowledge.md` | 수정 (구현 범위) |
| `docs/features/proactive/personal-knowledge/design.md` | 수정 (구현 범위를 README 로) |
