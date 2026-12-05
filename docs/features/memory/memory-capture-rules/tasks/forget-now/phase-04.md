# Phase 04. 답 아래 "지웠어요" 줄

**Execution profile**: standard

## 목표

대화의 답 아래에 지우기 기록을 "지웠어요" 줄로 보이고, 되돌릴 수 있는 동안만 [되돌리기] 단추를 보인다.

**범위 외**: `/memory` 의 출처 표시(PR1c).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "바로 지우기와 되돌리기", `web/AGENTS.md`

- 기록 줄은 `web/src/components/chat/memory-capture-list.tsx` 의 `RememberedLine` 과 `ProposalCard` 가 그린다. 머리 글은 `web/src/lib/memory-capture-headline.ts` 의 `captureHeadline` 이다.
- 기록 타입은 `web/src/lib/memory-capture-api.ts` 의 `MemoryCapture` 이고 phase 02 가 API 에 `undoable` 과 `kind` 의 `FORGOTTEN`, `FORGOTTEN_PART`, `status` 의 `FORGOTTEN` 을 더했다.
- 브라우저 테스트는 `web/test/browser/memory-capture.spec.ts` 다. 로컬에서 데스크톱과 모바일 두 폭으로 돈다.

## 의도 메모

- 지운 줄은 본문을 보이지 않는다. 제목은 API 가 줄 때만(대기 중) 보인다. 고치기 단추는 없다.
- 되돌리기가 409 면 "다음 메시지를 보낸 뒤라 되돌릴 수 없어요" 를 보인다.

## 작업 항목

### 1. `web/src/lib/memory-capture-api.ts`

`kind` 에 `FORGOTTEN`, `FORGOTTEN_PART`, `status` 에 `FORGOTTEN`, 선택 칸 `undoable?: boolean` 을 더한다. `forgetCapture(capture)` 도우미로 지우기 기록인지 본다.

### 2. `web/src/lib/memory-capture-headline.ts`

지우기 기록의 머리 글: 전체는 "지웠어요", 일부는 "기억 일부를 지웠어요".

### 3. `web/src/components/chat/memory-capture-list.tsx`

`ForgottenLine` 을 더해 지우기 기록은 이 줄로 그린다. 제목이 있으면 `머리 글: 제목`, 없으면 머리 글만 보인다. `undoable` 이 참일 때만 되돌리기 단추(`data-testid="memory-capture-undo"`)를 보인다. 되돌리기 성공 뒤 목록을 다시 읽는다. `shownCaptures` 는 지우기 기록을 숨기지 않는다.

### 4. 이 phase 를 검증하는 테스트

- `web/test/unit/memory-capture-headline.test.ts`: 지우기 기록 두 종류의 머리 글
- `web/test/browser/memory-capture.spec.ts`: 가짜 API 응답으로 `FORGOTTEN` 기록이 "지웠어요" 줄과 되돌리기를 보이고 본문이 없다, `undoable=false` 면 되돌리기가 없다, 되돌리기를 누르면 undo 요청을 보내고 목록을 다시 읽는다

## 검증

```bash
cd web && node --test test/unit/memory-capture-headline.test.ts
pnpm --dir web test:browser memory-capture.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/memory-capture-api.ts` | 수정 |
| `web/src/lib/memory-capture-headline.ts` | 수정 |
| `web/src/components/chat/memory-capture-list.tsx` | 수정 |
| `web/test/unit/memory-capture-headline.test.ts` | 수정 |
| `web/test/browser/memory-capture.spec.ts` | 수정 |
