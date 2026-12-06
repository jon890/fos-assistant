# Phase 02. 질문 카드 화면과 자리

**Execution profile**: standard

## 목표

일 카드의 하위 작업 줄과 하위 작업이 하나인 일 카드 안에 질문 카드를 그리고, 보내면 답 API 를 부른다. 답한 카드와 닫힌 카드는 누를 수 없게 그린다.

**범위 외**: 질문을 올리는 도구(PR4). 큰 작업 카드 PR2-3 의 "멈춘 줄의 보고 아래 카드" 자리는 그 PR 이 먼저 머지되면 그 자리에 맞춰 합친다.

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ6

**근거 문서**: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md` 의 "화면"

- 비서 카드 부품은 `web/src/components/chat/ask-card.tsx`(`AskCard`, `QuestionField`)와 `web/src/components/chat/ask-option.tsx` 다. `AskCard` 는 지금 고른 답을 글로 만들어 `onSubmit(text)` 로 낸다. 부르는 곳은 `web/src/components/chat/answer-body.tsx` 의 `AskSegment` 하나다.
- 큰 작업 카드의 줄은 `web/src/components/chat/work-subtask-row.tsx`, 하위 작업이 하나인 카드는 `web/src/components/chat/task-card.tsx` 의 `SingleTaskCardView` 다. 카드 동작 묶음 `TaskCardActions` 는 같은 파일에 있고 `web/src/components/chat/task-stop-actions.ts` 가 서버 호출 동작을 만들며 `web/src/components/chat/use-conversation-todo.tsx` 가 조립한다. 카드 다시 읽기는 `use-conversation-tasks.ts` 의 `applyCard(key, null)` 이다.
- 읽기 전용 대화는 `onStopSubtask` 처럼 선택 동작을 주지 않는 것으로 나타낸다.

## 의도 메모

- 서버 호출과 보내는 중 상태는 새 부품 `DelegatedAskCard` 가 갖고 `AskCard` 는 그리기와 고르기만 맡는다. `AskCard` 에 서버 호출을 넣으면 비서 카드와 맡은 실행 카드의 보내기 규칙이 한 부품에 섞인다.
- 보낸 뒤 서버 답이 오기 전에 늦게 온 카드 다시 읽기가 열린 질문을 돌려줘도 카드가 다시 열리지 않게, 보낸 답을 부품 상태로 두고 서버가 열림이라고 할 때만 그 값을 쓴다(rule-68). 서버가 답함이나 닫힘이면 서버 값을 따른다.
- 카드를 다시 읽어도 질문 카드는 `askId` 열쇠로 같은 부품이 남아 고른 값과 직접 입력 칸을 잃지 않는다(rule-69).
- 기한이 없다. 비서 카드의 "하루가 지나 닫힌 카드" 규칙을 쓰지 않는다.
- 질문 글, 이유, 선택지 이름은 맡은 에이전트가 쓴 글이라 지금 카드처럼 평문으로만 그린다. HTML 이나 Markdown 으로 해석하지 않는다(rule-57 의 신뢰하지 않는 글).

## 작업 항목

### 1. `web/src/components/chat/ask-card.tsx`

- `onSubmit(answers: string[][])` 로 바꾸고 `answer-body.tsx` 의 `AskSegment` 가 `formatAnswers` 로 글을 만든다.
- 선택 props: `closedText`(기본 "하루가 지나 닫힌 카드예요"), `sending`(참이면 누를 수 없고 보내기 단추가 보내는 중), `error`(카드 아래 `role="alert"`).
- 질문 위에 `why` 한 줄(`data-testid="ask-why"`), 선택지 목록 아래에 `reason`(`data-testid="ask-reason"`, 앞에 "추천 이유")을 보인다. 둘 다 없으면 지금 모양이다.

### 2. `web/src/components/chat/delegated-ask-card.tsx` 신규

`DelegatedAskCard({ card, ask, lineAgent, actions })`. 상태는 서버 `ANSWERED` 면 답함(서버 답), `CLOSED` 면 닫힘(`delegatedAskClosedText`), `OPEN` 이면 보낸 답이 있으면 답함, `actions.onAnswerAsk` 가 없으면 `readonly`, 그 밖은 열림이다. 보내면 한 번만 부르고(보내는 중에는 다시 부르지 않음) 실패하면 문구를 보인다. 물은 에이전트가 줄의 맡은 에이전트와 다르면 카드 위에 이름표(`data-testid="delegated-ask-agent"`)를 둔다. 카드 바깥 `data-testid="delegated-ask"`, `data-ask-id`.

### 3. 자리

- `work-subtask-row.tsx`: 상태 문구 아래, 넘기기 카드 위에 `line.asks` 를 `askId` 열쇠로 그린다.
- `task-card.tsx` 의 `SingleTaskCardView`: 진행 줄 아래에 `card.asks` 를 그린다. 접힌 카드에도 그려 그만둔 질문을 보인다(스펙 REQ6).
- `TaskCardActions` 에 `onAnswerAsk?: (card, askId, answers) => Promise<AskAnswerOutcome>` 을 더하고 `task-stop-actions.ts` 가 `answerDelegatedAsk` 를 부른 뒤 성공과 409 모두 `applyCard(taskCardKey(card), null)` 로 다시 읽는다.

### 4. 문서

- `docs/features/agent/delegated-ask/README.md` 의 "지금 동작하는 것" 에 화면 동작을 더한다. covers 에 새 웹 파일을 더한다.
- `docs/features/agent/delegated-work/spec.md` REQ1 에 고침 줄을 더한다(설계 "함께 고치는 문서" 의 PR3 줄).

### 5. 테스트

- `web/test/browser/delegated-ask.spec.ts` 신규, `work-card.spec.ts` 처럼 카드 목록과 답 API 를 대역한다. 데스크톱과 360px 두 폭.
  - 큰 작업 카드 줄 안의 열린 질문 카드: `why` 한 줄, 권장이 미리 골라짐, 이유, 손자 질문 이름표. 보내면 답 API 를 한 번 부르고 본문이 고른 값이며 대화에 내 메시지가 생기지 않는다. 다시 읽은 답함 카드는 "답했어요" 와 답을 보이고 누를 수 없다.
  - 하위 작업이 하나인 일 카드의 질문 카드에서 409 `ASK_ALREADY_ANSWERED` 면 문구를 보이고 다시 읽는다.
  - 그만둔 줄의 닫힌 카드는 흐리고 "그만둔 일이에요" 이며 누를 수 없다. 끝나지 못한 줄은 "끝나지 못한 일이에요".
- `web/test/browser/ask-card.spec.ts` 는 비서 카드 회귀로 그대로 돈다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm format:check
cd web && pnpm test:node
cd web && pnpm test:browser delegated-ask.spec.ts ask-card.spec.ts work-card.spec.ts task-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/ask-card.tsx` | 수정 |
| `web/src/components/chat/answer-body.tsx` | 수정 |
| `web/src/components/chat/delegated-ask-card.tsx` | 신규 |
| `web/src/components/chat/work-subtask-row.tsx` | 수정 |
| `web/src/components/chat/task-card.tsx` | 수정 |
| `web/src/components/chat/task-stop-actions.ts` | 수정 |
| `docs/features/agent/delegated-ask/README.md` | 수정 |
| `docs/features/agent/delegated-work/spec.md` | 수정 |
| `web/test/browser/delegated-ask.spec.ts` | 신규 |
