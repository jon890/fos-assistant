# Phase 03. 선택 카드의 모양, 빠른 답, 카드 상태

**Execution profile**: standard

## 목표

`ask-card.tsx` 가 질문마다 고른 모양(목록 행, 알약 칩, 이모지 타일)으로 그리고, 질문이 하나이고 하나만 고르는 카드는 누르면 바로 보내며, 카드가 열림, 답함, 닫힘, 읽기 전용 넷 가운데 하나로 보인다.

**범위 외**: 승인 카드(phase 04). 말풍선(PR4).

## 컨텍스트

**요구사항**: REQ3, REQ4, REQ5

**근거 문서**: `docs/features/chat/warm-companion/spec.md` 의 "선택 카드의 고르는 기준" 과 REQ3~REQ5, `docs/features/chat/warm-companion/design.md` 의 "선택 카드(PR2)"

- `AskCard` 는 두 곳에서 쓴다. `web/src/components/chat/answer-body.tsx`(답 안)와 `web/src/components/chat/use-conversation-todo.tsx`(할 일 탭, 늘 열림).
- 카드 상태의 재료: `message-list.tsx` 가 `visible` 목록의 줄마다 `MessageBubble` 을 그리고, `MessageBubble` 이 `AnswerBody` 에 `nextUserMessage`, `onAnswer` 를 넘긴다. 지금 `nextUserMessage` 는 바로 다음 줄만 본다.
- 가짜 Hermes 의 선택 카드 대본은 `test/e2e/fake-hermes/scenario-fixtures.ts` 의 `specialOutputFor` 에 있다(`ASK_CARD_PROBE`). 새 대본을 같은 곳에 더하고 `test/e2e/fake-hermes.ts` 의 다시 내보내기 목록에 넣는다.
- 대비 계산은 `web/test/browser/color.ts` 의 `readDrawnPair`, `contrast` 를 쓴다.

## 의도 메모

- 빠른 답이 아닌 카드는 지금처럼 `radio`, `checkbox` 를 쓴다. 입력은 `sr-only` 로 두고 모양은 감싼 `label` 이 그린다. 기존 테스트의 `getByRole("radio" | "checkbox")` 가 그대로 통한다.
- 빠른 답 카드의 선택지는 `<button type="button" aria-pressed>` 다. 누르면 `formatAnswers(ask, [[label]])` 로 바로 `onSubmit` 한다.
- 고른 선택지는 `border-primary bg-primary-soft` 바탕과 본문 글자색, `lucide-react` 의 `Check` 표시를 함께 쓴다(색만으로 구분하지 않는다). 설명 글은 고른 바탕 위에서 `text-foreground-soft` 다.
- "추천" 알약은 `rounded-full border border-input bg-card text-foreground font-semibold` 이고 주색 면은 쓰지 않는다(rule-56).
- 흐림(`opacity-50`)은 설계 DECISION7 의 예외다. 흐린 글은 비활성 요소라 대비 기준에서 빠진다.

## 작업 항목

### 1. `web/src/components/chat/ask-card.tsx`

- 속성 `active: boolean` 을 `state: "open" | "answered" | "closed" | "readonly"` 로 바꾼다. 누를 수 있는 것은 `open` 뿐이다.
- 고른 것의 처음 값은 `initialChoices(ask)` 다. 질문마다 `askLayout(question)` 으로 모양을 고르고 `orderedOptions(question)` 순서로 그린다.
- `rows`: 줄마다 이모지(있으면), 이름, 설명, 추천 알약, 여러 개 고르기면 줄 끝 체크 표시. `chips`: `rounded-full` 칩 안에 이모지와 이름. `tiles`: `grid grid-cols-2`, 큰 이모지 아래 이름, 개수가 홀수면 마지막 타일이 `col-span-2`. 모든 선택지와 "직접 입력" 은 `min-h-11`(44px) 이상.
- 각 선택지 요소에 `data-testid="ask-option"`, 모양 묶음에 `data-layout={layout}`, 카드에 `data-state={state}`.
- 빠른 답(`quickAnswer(ask)`): 보내기 단추가 없다. "직접 입력" 단추를 누르면 입력칸과 그 옆 보내기 단추(`data-testid="ask-custom-submit"`, 44px)가 열린다.
- 그 밖: 지금처럼 `ask-submit` 단추. 여러 개 고르기 질문 하나뿐인 카드의 글은 "다 골랐어요 (N개)", 나머지는 지금처럼 "답 보내기".
- `answered`: 고른 것만 강조하고 나머지 선택지는 `opacity-50`, 모두 누를 수 없다. 카드 아래 성공색 `Check` 와 "답했어요", 보낸 답 한 줄(`data-testid="ask-answered"`). `closed`: 카드 내용을 `opacity-50` 으로 흐리고 흐린 영역 밖 카드 아래에 "새 질문이 와서 지난 카드는 닫혔어요"(`text-muted-foreground`, `data-testid="ask-closed"`). `readonly`: 열림 모양에서 누를 수만 없다.
- 지난 카드의 고른 값을 되찾는 지금 규칙(`answered` 배열에서 선택지와 직접 입력 나누기)은 그대로 쓴다.
- 보내기 단추(`ask-submit`)는 `open` 에서만 그린다. 읽기 전용과 닫힘은 카드 안에서 고른 값(처음 골라 둔 추천 포함)을 그대로 보이고 누를 수만 없다. 보내는 중에 누른 선택지가 고른 모양으로 남게 하려는 것이다.
- 답함의 "보낸 답 한 줄" 은 질문마다 고른 값을 쉼표로 붙이고 질문 사이에 " / " 를 넣은 한 줄이다(넘치면 말줄임).
- 보내는 답(`answerOf`)은 화면 순서(`orderedOptions`)가 아니라 원래 선택지 순서(`question.options`)로 모은다. 화면 순서로 모으면 여러 개 고르기에서 `recoverAnswers` 가 실패해 답한 카드가 닫힘으로 보인다.

### 2. 카드 상태를 정하는 곳

- `web/src/components/chat/answer-body.tsx`: 새 속성 `superseded?: boolean`. 카드마다 `onAnswer` 가 있고 마지막 카드면 `open`, 되찾은 답이 있으면 `answered`, `superseded` 이거나 마지막 카드가 아니면 `closed`, 그 밖 `readonly`.
- `web/src/components/chat/message-bubble.tsx`: `superseded` 를 받아 `AnswerBody` 에 넘긴다.
- `web/src/components/chat/message-list.tsx`: `superseded` 는 이 줄이 `ASSISTANT` 이고 `visible` 에서 뒤에 다른 `ASSISTANT` 줄이 있을 때 참. `nextUserMessage` 는 뒤 줄 가운데 `SYSTEM` 줄을 건너뛴 첫 줄이 steer 가 아닌 `USER` 일 때 그 글.
- `web/src/components/chat/use-conversation-todo.tsx`: `active` 대신 `state="open"`.

### 3. 가짜 Hermes 대본

`test/e2e/fake-hermes/scenario-fixtures.ts` 에 대본 넷을 더한다. 넷째는 `ASK_ROWS_MULTI_PROBE`("설명 여러 개 고르기 카드 검사", 설명 있는 `multiple="true"` 질문 하나)다. 이름은 `ASK_QUICK_PROBE`("빠른 답 카드 검사", 이모지 모두 있는 하나 고르기 질문 하나, 선택지 셋, 둘째에 `recommended="true"`), `ASK_CHIPS_PROBE`("여러 개 고르기 카드 검사", `multiple="true"` 질문 하나, 이모지 일부), `ASK_ROWS_PROBE`("설명 카드 검사", 하나 고르기 질문 하나, 설명 있는 선택지). `test/e2e/fake-hermes.ts` 의 내보내기 목록에 넷을 더한다.

### 4. `web/test/browser/ask-card.spec.ts`

기존 테스트는 선택지와 단추 이름이 그대로라 고치지 않아도 통하는지 먼저 돌려 본다. Playwright 의 `check()` 는 감춘 입력을 누를 때 그 입력의 `label` 이 맞은 자리를 받아 준다. 그래도 실패하면 `getByTestId("ask-option").filter({ hasText })` 로 감싼 칸을 누르게 바꾼다. 새 테스트를 360px(`page.setViewportSize({ width: 360, height: 780 })`)에서 더한다.

- 세 모양: 대본마다 `data-layout` 이 `tiles`, `chips`, `rows` 이고, 모든 `ask-option` 과 "직접 입력" 칸, 빠른 답의 `ask-custom-submit` 높이가 44px 이상.
- 설명이 있는 여러 개 고르기(`ASK_ROWS_MULTI_PROBE`, 대본 넷째)는 `rows` 이고 고른 줄에만 체크 표시가 있다.
- 빠른 답 전송 실패: 첫 `/api/chat/stream` 을 503 으로 돌려주면 카드가 다시 `open` 이고 누른 선택지가 골라진 채 남으며, 다시 누르면 간다(`보낸 답이 전송에 실패하면` 기존 테스트와 같은 가로채기). 타일 셋이면 마지막 타일 폭이 앞 타일의 두 배에 가깝다.
- 추천: 추천 선택지가 맨 앞이고 "추천" 글과 함께 처음부터 고른 표시(`aria-pressed="true"` 또는 `checked`)다. 고른 선택지에 `Check` 표시(`svg`)가 있고 계산된 `border-color` 가 `--primary` 값이다. 두 밝기에서 추천 알약 글자와 고른 선택지 이름 글자의 대비가 4.5 이상이다.
- 빠른 답: `ASK_QUICK_PROBE` 카드에 `ask-submit` 이 없고, 선택지 하나를 누르면 사용자 메시지가 "{이름표}: {이름}" 한 줄로 간다(이모지 없음). 직접 입력을 누르고 적은 뒤 `ask-custom-submit` 으로 보낸다.
- 여러 개 고르기: `ASK_CHIPS_PROBE` 에서 둘을 고르면 단추가 "다 골랐어요 (2개)" 이고 누르면 간다. 질문 둘 카드(`ASK_CARD_PROBE`)는 둘 다 고르기 전에 보내기가 꺼져 있다(기존 테스트가 본다).
- 답함: 빠른 답으로 보낸 뒤 그 카드가 `data-state="answered"`, "답했어요" 와 보낸 답, 고르지 않은 선택지의 `opacity` 0.5, 모든 선택지 비활성.
- 닫힘: 카드에 답하지 않고 입력창으로 다른 글을 보내 새 답이 오면 앞 카드가 `data-state="closed"` 이고 "새 질문이 와서 지난 카드는 닫혔어요" 가 보인다.
- 알림 줄이 끼어도 답함: `page.route` 로 `messages/page` 조회 응답을 가로채(`web/test/browser/chat-delegation-wake.spec.ts` 의 `routeMessagesWithWake` 와 같은 방법) 모든 줄 번호를 열 배로 벌리고, 카드 답 번호에 5 를 더한 번호로 `notice` 가 있는 `SYSTEM` 줄 하나를 끼운다. 줄 번호가 이어져 있어 그대로는 사이에 끼울 번호가 없기 때문이다. 다시 읽은 카드가 `answered` 다.
- 스크린샷: 위 모양 테스트에서 360px 와 1280px, 라이트와 다크로 카드를 `testInfo.outputPath("warm-ask-<모양>-<폭>-<밝기>.png")` 에 남긴다.

### 5. 문서

`docs/features/chat/chat/README.md` 의 선택 카드 절: 형식 예시에 `emoji`, `recommended` 를 더하고, "질문 카드가 갈리는 지점" 표에 빠른 답, 모양 판정(원본은 `askLayout`), 답함과 닫힘 줄을 반영한다. 모양 기준 표는 옮겨 적지 않고 warm-companion 스펙을 가리킨다.

## 검증

```bash
cd web && node --test test/unit/ask.test.ts
cd web && pnpm typecheck && pnpm lint
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/ask-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/ask-card.tsx` | 수정 |
| `web/src/components/chat/answer-body.tsx` | 수정 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 |
| `test/e2e/fake-hermes.ts` | 수정 |
| `web/test/browser/ask-card.spec.ts` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
