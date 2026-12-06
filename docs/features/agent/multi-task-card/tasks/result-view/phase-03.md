# Phase 03. 여러 줄 카드의 줄 결과와 펼친 보고

**Execution profile**: standard

## 목표

하위 작업이 둘 이상인 큰 작업 카드가 줄마다 일 종류 아이콘과 결과 한 줄을 보이고, 줄을 펼치면 그 줄의 칸 목록, 단추, 작업 과정을 보인다. 머리는 일부 끝남과 지난 시간을 보이고, 보고가 있는 끝난 카드는 접지 않는다.

**범위 외**: 질문 카드 화면(맡긴 일 질문 PR3). 다시 돈 줄의 표지(카드 응답에 값이 없다).

## 컨텍스트

`web/src/components/chat/work-card.tsx`(`WorkCardView`)와 `web/src/components/chat/work-subtask-row.tsx`(`WorkSubtaskRow`, 361줄)가 그린다. 줄 파일이 400줄 상한에 가까우므로 줄의 펼침과 결과 읽기(`useSubtaskResult`, `SubtaskResultBody`)를 새 파일로 옮긴다. 옮기는 커밋과 동작을 바꾸는 커밋을 나눈다.

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 보고가 없는 줄은 지금처럼 상태 문구만 보이고, 끝난 줄을 펼치면 결과 글을 읽는다(DECISION45). 보고가 있는 줄은 펼치면 결과 글 대신 보고를 그린다.
- 끝남인 줄은 결과 한 줄이 상태 문구 자리를 쓰고, 그 밖의 줄은 상태 문구를 그대로 보인다(사람이 실패, 확인 필요를 놓치지 않게).
- 처음 펼친 상태: 확인 필요인 줄, 끝남이고 반영하지 않은 칸과 다음 할 일 단추가 있는 줄(REQ13, DECISION53). 사람이 접으면 그 상태가 바뀔 때까지 접힌 채다.
- 넘기기, 로그인, 승인 카드는 펼침과 상관없이 보고 아래에 둔다. 질문 카드의 자리도 같은 곳(보고 아래, 넘기기 앞)이다.
- 카드가 접히는 때: 끝났는데 보고가 있는 줄이 없거나 상태가 끝남이 아니다(DECISION45, DECISION46, DECISION53).

## 작업 항목

### 1. 이동 커밋

`useSubtaskResult` 와 `SubtaskResultBody` 를 `web/src/components/chat/work-subtask-result.tsx` 로 옮긴다. 동작은 바꾸지 않는다.

### 2. `work-subtask-row.tsx`

보고가 있으면 이름 앞에 일 종류 아이콘, 끝남이면 상태 문구 자리에 결과 한 줄. 보고가 있는 줄은 상태와 상관없이 펼칠 수 있고 펼치면 부제, 칸, 단추(끝남이고 넘기기와 승인이 없을 때), 작업 과정을 그린다. 처음 펼친 상태는 위 메모대로.

### 3. `work-card.tsx`

머리 상태는 `workStateText`, 지난 시간은 `workElapsedText`(확인 필요면 없음). 끝남이고 보고가 있는 줄이 하나라도 있으면 줄을 늘 보이고 "작업 목록 보기" 를 두지 않는다.

### 4. 브라우저 테스트 `web/test/browser/work-card.spec.ts`

가계부 카드 보고로 맨 위의 일 이름과 셈, 줄마다 아이콘과 결과 한 줄, 줄을 펼친 칸 목록, 확인 필요 줄이 펼쳐져 보고 아래 넘기기 카드, 끝난 카드가 접히지 않고 기다림 칸과 단추가 있는 줄이 펼쳐진 것, 일부 끝남 머리를 본다. 기존 사례가 그대로 통과한다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm test:browser work-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/work-subtask-result.tsx` | 신규 (옮김) |
| `web/src/components/chat/work-subtask-row.tsx` | 수정 |
| `web/src/components/chat/work-card.tsx` | 수정 |
| `web/test/browser/work-card.spec.ts` | 수정 |
