# Phase 03. "할 일" 화면

**Execution profile**: standard

## 목표

`/todo` 에 위쪽 "챙기는 할 일" 절과 아래쪽 최근 7일 "완료한 일" 절을 그린다. 완료한 일 줄은 눌러 펼치고 접는다.

**범위 외**: "대화에서 보기" 를 받은 대화 화면의 이동(phase 04). 서버 응답(PR1a 에서 끝남).

## 컨텍스트

- 응답 계약은 설계 "완료한 일 응답(PR1)" 과 `backend/.../finishedwork/application/dto/*`. 웹 경로 `/api/finished-work` 는 아직 없다(rule-55 의 서버 라우트 모양은 `app/api/follow-ups/route.ts` 를 따른다).
- 줄과 단추는 `components/chat/follow-up-card.tsx`(`FollowUpCard`), 더하기 창은 `follow-up-dialog.tsx`(`FollowUpDialog`, `followUp={null}` 이면 더하기).
- 화면 머리는 `components/ui/page-frame.tsx` 의 `PageFrame` 과 `lib/page-head.ts` 의 `PAGE_HEADS`. 읽는 중과 실패는 `components/ui/page-state.tsx`.
- 맡긴 일 줄 제목은 대화 카드 머리 글 "<에이전트>에게 맡긴 일" 과 같은 함수로 만든다(`lib/delegation.ts` 의 `labelIdentity`).
- 실패 까닭은 `lib/execution-status.ts` 의 `executionStatusLabel({ status: "FAILED", errorCode }, false)` 이 "실패" 를 주면 "끝내지 못했어요" 로 바꾼다.
- 결과 모름 안내는 `UNKNOWN_ACTION_NOTICE` 와 `content-draft-save-card.tsx` 의 결과 모름 글을 그대로 쓴다.

**요구사항**: REQ2, REQ3, REQ4, REQ5

**근거 문서**: `docs/features/chat/todo-screen/spec.md` 의 REQ2-REQ5, DECISION10, DECISION20, `docs/features/chat/todo-screen/design.md` 의 "할 일 화면(PR1)", "펼친 내용(PR1)", "대화에서 보기(PR1)"

## 의도 메모

- 날짜 묶음, 날짜 머리("오늘", "어제", "12월 2일(화)"), 비서가 한 일 다섯 줄 접기, 안의 줄 다섯 줄 접기는 순수 함수(`lib/finished-work.ts`)로 두어 node 테스트로 본다. "오늘", "어제" 는 응답의 `today` 와 비교하고 기기 시계를 쓰지 않는다.
- 종류 글, 상태 글, 펼친 결과 글(결과 첫 문장, 끝내지 못했어요, 그만뒀어요, 기한과 끝냈어요, 제목과 대상과 했어요, 결과 모름 안내 두 가지)도 순수 함수로 두어 node 테스트로 본다.
- "할 일" 화면이 할 일 목록을 실제로 읽었을 때 그 열린 수를 점에 알린다(`useReportOpenFollowUps`). 읽지 못했으면 알리지 않는다.
- 두 절은 따로 읽고 따로 실패한다. 할 일이 바뀌면(`ATTENTION_CHANGED_EVENT`) 두 절을 다시 읽어 끝낸 줄이 오늘 묶음으로 옮겨진다.
- REQ5 는 서버가 요청자 것만 주고 남의 할 일 쓰기를 404 로 막는다(PR1a 와 지금 API). 화면은 받은 것만 그린다.

## 작업 항목

### 1. `web/src/lib/finished-work.ts`(새)

응답 타입, `readFinishedWork()`, `groupFinished(view)`, `dayHeading(day, today)`, `FOLD_LIMIT = 5`, `foldAgentRows`, 상태와 종류 글, `chatHref(place)`(`/chat/{id}?at=..&card=..` 또는 `atMessage=..`).

### 2. `web/src/app/api/finished-work/route.ts`(새), `web/src/app/todo/page.tsx`(새)

`/use-cases` 처럼 `loading.tsx` 없이 page 만 둔다. 목록은 브라우저가 읽고 절마다 뼈대를 보인다.

### 3. `web/src/components/todo/todo-screen.tsx`, `follow-up-section.tsx`, `finished-section.tsx`, `finished-row.tsx`, `use-reload.ts`(새)

`use-reload.ts` 는 두 절이 함께 쓰는 읽기 hook 이다. 처음과 `ATTENTION_CHANGED_EVENT` 에 다시 읽고, 실패하면 그 절에만 "다시 읽기" 를 보인다.

- 챙기는 할 일: `OPEN` 만 기한 이른 순, 기한 없는 것은 뒤. 없으면 "챙기는 할 일이 없어요". 절 머리 "할 일 더하기".
- 완료한 일: 날짜 머리 묶음, 줄마다 제목, 종류 글, 상태 글. 누르면 펼쳐 결과 한두 줄, 안의 줄과 "N건 더 보기", `chat` 이 있으면 "대화에서 보기" 링크. 모두 비면 "최근 7일 동안 끝난 일이 없어요".
- 승인 묶음의 대상 이름이 null 이면 "N번째".

### 4. `lib/page-head.ts` 에 `todo` 머리 글

### 5. 테스트

`web/test/node/finished-work.test.ts`: 날짜 머리, 날짜 묶음 순서, 비서가 한 일 다섯 줄 접기와 다른 종류는 접지 않음, 갈 곳 주소, 네 종류와 네 상태의 글, 종류와 상태마다 펼친 결과 글.

## 검증

```bash
cd web && node --test test/node/finished-work.test.ts
cd web && pnpm typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/finished-work.ts` | 신규 |
| `web/src/lib/page-head.ts` | 수정 |
| `web/src/app/api/finished-work/route.ts` | 신규 |
| `web/src/app/todo/page.tsx` | 신규 |
| `web/src/components/todo/todo-screen.tsx` | 신규 |
| `web/src/components/todo/follow-up-section.tsx` | 신규 |
| `web/src/components/todo/finished-section.tsx` | 신규 |
| `web/src/components/todo/finished-row.tsx` | 신규 |
| `web/src/components/todo/use-reload.ts` | 신규 |
| `web/src/lib/delegation.ts` | 수정 (맡긴 일 머리 글 함수) |
| `web/src/components/chat/task-card.tsx` | 수정 (머리 글 함수 사용) |
| `web/test/node/finished-work.test.ts` | 신규 |
