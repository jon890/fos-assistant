# Phase 04. 맡긴 일의 수를 위 막대 이름 아래 한 줄로만 보인다

**Execution profile**: standard

## 목표

맡긴 일의 진행 중과 확인 필요를 함께 세어 위 막대(휴대폰)와 대화 머리 줄(넓은 화면)의 이름 아래 한 줄로 보이고, 입력창 위 「맡긴 일 N건」 과 위쪽 확인 안내를 지운다. 휴대폰의 기본 대화는 대화 머리 줄을 숨긴다.

**범위 외**: `elsewhere` 응답과 옆 패널 「다른 대화에서 기다리는 것」 절(PR1a2). PR1a2 가 머지되면 phase 6 에서 `elsewhere` 수를 확인 필요에 더한다.

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄」, spec DECISION8, DECISION25, DECISION45

- 맡긴 일 카드와 수는 `components/chat/use-conversation-tasks.ts`, 입력창 위 줄(`summary`)과 위쪽 안내(`notice`)는 `components/chat/use-conversation-todo.tsx` 가 낸다. 카드로 가기는 `task-stop-actions.ts` 의 `goTo` 다.
- 대화 머리 줄은 `components/chat/conversation-header.tsx` 다.

## 의도 메모

- 한 줄 부품(`task-progress-line.tsx`)은 같은 부품을 두 자리에 둔다. 휴대폰 위 막대에는 shell 의 문맥으로 넘긴다(대화 화면이 `useShellTitle` 처럼 값을 올린다).
- 「확인할 일 N건」 이 1건이고 기본 대화 안의 카드면 그 자리로, 아니면 옆 패널 「맡긴 일」 탭이다.

## 작업 항목

### 1. `components/chat/task-progress.ts`(신규): 셈과 글, 누를 때 갈 곳을 정하는 순수 함수

### 2. `components/chat/task-progress-line.tsx`(신규), `conversation-header.tsx`, `mobile-top-bar.tsx`, `app-shell.tsx` 의 문맥

### 3. `use-conversation-todo.tsx` 의 `summary`, `notice` 를 지우고 쓰는 곳을 정리한다. 「에이전트 브라우저」 단추(`agentButton`)는 남긴다

### 4. 테스트

- `web/test/node/task-progress.test.ts`: 진행 중 1건과 2건, 확인 필요 우선, 둘 다 없음.
- 브라우저: `task-card.spec.ts`, `mobile-composer.spec.ts` 의 줄 자리와 누르면 가는 곳.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
cd web && node --test test/node/task-progress.test.ts
cd web && pnpm test:browser test/browser/task-card.spec.ts test/browser/mobile-composer.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/task-progress.ts` | 신규 |
| `web/src/components/chat/task-progress-line.tsx` | 신규 |
| `web/src/components/chat/conversation-header.tsx` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/test/node/task-progress.test.ts` | 신규 |
| `web/test/browser/task-card.spec.ts` | 수정 |
