# Phase 03. 웹 답 카드의 changed, 기다림 줄의 HELD, 문서

**Execution profile**: standard

## 목표

답의 브라우저 카드가 `changed` 면 "화면이 다른 작업으로 바뀌었어요" 를 보이고, 기다리는 답과 하위 작업 줄이 `HELD` 면 안내 글과 붙잡은 대화 링크를 보인다. 설계와 README, 흐름 문서를 구현에 맞춘다.

**범위 외**: 끝난 답의 카드 되살리기(chat-service-connection 스펙 DECISION99 를 그대로 둔다).

## 컨텍스트

**요구사항**: REQ5, REQ6(붙잡힌 기다림의 글과 링크)

**근거 문서**: `docs/features/browser/browser-single-screen/design.md` 의 "답 안의 브라우저 카드", "PR2 화면과 API", `docs/features/connectors/chat-service-connection/design.md` 의 "PR5 브라우저 카드"

- 카드: `web/src/components/chat/browser-card.tsx`, `web/src/lib/browser-card-api.ts`.
- 기다림 줄: `web/src/lib/task-progress.ts`, `web/src/lib/work-card.ts`(`waitsForGiveBack`), `web/src/components/chat/work-subtask-row.tsx`, `work-steps-view.tsx`, `activity/activity-state.ts`(`giveBackKey`), `activity/activity-timeline.tsx`, `web/src/lib/chat-event.ts`.
- 대화 링크는 `/chat/<공개 번호>` 꼴이다. 실제 경로는 `web/src/app` 의 대화 라우트를 읽어 맞춘다.

## 의도 메모

- `HELD` 줄에는 "돌려주기" 단추를 두지 않는다(스펙 DECISION24). 대화 번호가 null 이면 글만 보인다.
- 글은 한 번만 보인다. 하위 작업 줄은 서버가 준 글을 그대로 쓰고 링크만 더한다. 도는 답의 `browser_turn_wait` 줄은 서버의 도구 글 대신 부품의 글을 보인다.
- 하위 작업이 하나뿐인 일 카드(`single-task-card.tsx`)는 글만 보이고 링크는 그리지 않는다. 그 카드는 한 줄 요약만 그리는 자리다.
- `changed` 카드는 그림을 받지 않고 누를 수 없다. 글은 그림 자리에 둔다. 그림 자리의 비율은 그대로 지켜 대화를 밀지 않는다(rule-69).

## 작업 항목

### 1. 답의 브라우저 카드

- `browser-card-api.ts`: `safeBrowserCard` 가 `{site, live, changed}` 를 읽는다. `changed` 는 `true` 일 때만 참이다.
- `browser-card.tsx`: `canOpen` 은 `!done && live && !changed` 다. `changed` 면 그림 자리에 `data-testid="browser-card-changed"` 로 "화면이 다른 작업으로 바뀌었어요" 를 보이고 그림을 받지 않으며 열린 화면을 닫는다.

### 2. 기다림 줄

- `task-progress.ts`: `browserWait` 를 `{reason: "HUMAN" | "OTHER" | "HELD"; ahead; conversationId: string | null}` 로 읽는다. 번호는 UUID 모양일 때만 받는다.
- 새 부품 `web/src/components/browser/held-wait-note.tsx`: "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요" 와 번호가 있을 때 "그 대화 보기" 링크(`data-testid="held-wait-link"`)를 그린다.
- `work-card.ts` 에 `heldWait(line)`, `activity-state.ts` 에 `heldWaitOf(items)`(마지막 줄이 `browser_held` 일 때 그 줄의 열쇠와 대화 번호)를 더하고, `work-subtask-row.tsx`, `work-steps-view.tsx`, `activity-timeline.tsx` 가 그 부품을 그린다.
- `chat-event.ts`, `activity-state.ts`: `detailConversationId` 를 받아 줄에 둔다.

### 3. 테스트

- `web/test/unit/work-card.test.ts`, `activity-state.test.ts`: `HELD` 줄은 돌려주기 대상이 아니고 대화 번호를 준다.
- `web/test/browser/browser-card.spec.ts`: 응답을 `{site, live, changed}` 로 바꾸고, `changed` 면 글이 보이고 눌러도 화면이 열리지 않음을 본다.
- `web/test/browser/work-card.spec.ts`: `HELD` 줄에 글과 링크가 있고 "돌려주기" 가 없음을 본다.

### 4. 문서

- 구현이 끝났으므로 이 계획 폴더 `docs/features/browser/browser-single-screen/tasks/web-single-screen/` 를 PR 을 열기 전에 지운다.

- `docs/features/browser/browser-single-screen/design.md`: "답 안의 브라우저 카드" 의 끝난 답 문장을 DECISION99 를 따르는 것으로 고치고, "PR2 화면과 API" 의 넘기기 응답 줄과 "원격 화면" 의 탭 칸 줄을 다음 브라우저 PR 로 옮긴다.
- 같은 기능의 `README.md`, `flow.md`, `docs/features/browser/user-browser/flow.md` 의 원격 화면, `docs/features/connectors/chat-service-connection/design.md` 의 "PR5 브라우저 카드" 와 `flow.md`, `docs/features/browser/browser-lock/design.md` 의 "PR2 화면과 API" 기다림 칸을 구현에 맞춘다.

## 검증

```bash
pnpm --dir web test:node
cd web && pnpm contracts && node --test test/unit/work-card.test.ts test/unit/activity-state.test.ts
pnpm --dir web exec tsc --noEmit
pnpm --dir web lint
orch slot heavy -- pnpm --dir web test:browser user-browser-screen.spec.ts handoff-card.spec.ts login-card.spec.ts browser-card.spec.ts work-card.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/browser-card-api.ts` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 |
| `web/src/lib/task-progress.ts` | 수정 |
| `web/src/lib/work-card.ts` | 수정 |
| `web/src/lib/chat-event.ts` | 수정 |
| `web/src/components/browser/held-wait-note.tsx` | 신규 |
| `web/src/components/chat/work-subtask-row.tsx` | 수정 |
| `web/src/components/chat/work-steps-view.tsx` | 수정 |
| `web/src/components/chat/activity/activity-state.ts` | 수정 |
| `web/src/components/chat/activity/activity-timeline.tsx` | 수정 |
| `web/test/unit/work-card.test.ts` | 수정 |
| `web/test/unit/activity-state.test.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/browser/work-card.spec.ts` | 수정 |
| `docs/features/**/*.md` | 수정 |
