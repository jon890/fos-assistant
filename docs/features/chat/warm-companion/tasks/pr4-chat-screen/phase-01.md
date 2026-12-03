# Phase 01. 답의 글 문단을 흰 말풍선으로 묶고 사람 말풍선을 주색으로 칠한다

**Execution profile**: standard

## 목표

비서 답의 글 문단은 왼쪽 흰 말풍선에, 사람이 보낸 말은 오른쪽 주색 말풍선에 담는다. 표, 코드, 그림, 카드는 말풍선 밖 대화 폭에 둔다.

**범위 외**: 작업 과정 알약(phase 02), 위 막대와 탭 바, 입력창(phase 03), 브라우저 테스트(phase 04).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/chat/warm-companion/spec.md`, `docs/features/chat/warm-companion/design.md` 의 "대화 화면(PR4)" 와 "말풍선으로 묶기"

- 답 본문은 `web/src/components/chat/answer-body.tsx` 가 `splitAnswer` 로 마크다운 조각과 카드(`<ask>`, `<result>`)를 나눠 그린다. 카드는 마크다운 조각 밖이라 묶기를 하지 않아도 말풍선 밖이다.
- 마크다운은 `web/src/components/chat/markdown.tsx` 가 그리고, rehype 플러그인은 `web/src/components/chat/markdown-plugins.ts` 에 있다(Node 테스트가 `.tsx` 를 읽지 못해 나눠 둔다).
- 사람 말풍선 상자는 `web/src/components/chat/user-bubble.tsx` 의 `UserBubbleBox` 한 곳이다(instant-bubble 이 모았다). 저장된 행(`message-bubble.tsx`)과 대기 말풍선(`queued-bubble.tsx`)이 함께 쓴다.
- 웹 운영 파일은 400줄 상한이다(`scripts/checks/check-file-length.mjs`). `message-bubble.tsx` 는 377줄이라 더하는 줄을 최소로 한다.

## 의도 메모

- 말풍선 클래스는 플러그인(`.ts`)이 아니라 `markdown.tsx` 가 옵션으로 넘긴다. 클래스 문자열을 부품 쪽에 모은다.
- 맨 위 자식 가운데 표, `pre`(코드와 mermaid), 그림 하나뿐인 문단만 밖에 두고 나머지(문단, 제목, 목록, 인용, 가로줄, 출처 절, 각주 절)는 안에 둔다. 모르는 요소를 안에 두면 글이 말풍선 밖으로 새지 않는다.
- 옮긴 줄(`system-message.tsx`), 작업 과정, 스킬 미리보기, 관리자 화면의 `Markdown` 은 `bubbles` 를 켜지 않는다.

## 작업 항목

### 1. `web/src/components/chat/markdown-plugins.ts` 에 `rehypeAnswerBubbles`

- `rehypeAnswerBubbles(options: { className: string })` 를 내보낸다. 트리의 맨 위 자식을 차례로 보며 이어진 글 요소를 `{ tagName: "div", properties: { dataAnswerBubble: "", className } }` 하나로 감싼다.
- 밖에 두는 판정 `outsideBubble(node)`: `table`, `pre`, 그리고 요소 자식이 모두 `img` 이고 공백 아닌 글이 없는 `p`.
- 말풍선 사이의 공백 글 노드(`"\n"`)는 열린 말풍선이 있으면 그 안에, 없으면 그대로 둔다.

### 2. `web/src/components/chat/markdown.tsx` 의 `bubbles` 속성

- `bubbles?: boolean`. 켜면 rehype 목록 맨 끝에 `[rehypeAnswerBubbles, { className: ANSWER_BUBBLE_CLASS }]` 를 더한다(흐림과 줄바꿈 뒤).
- `ANSWER_BUBBLE_CLASS = "my-3 w-fit max-w-full rounded-xl rounded-tl-sm border border-border bg-card px-4 py-2.5 first:mt-0 last:mb-0 [&>*:first-child]:mt-0 [&>*:last-child]:mb-0"`.

### 3. `web/src/components/chat/answer-body.tsx` 와 `message-bubble.tsx`

- `AnswerBody` 에 `bubbles?: boolean` 을 더해 마크다운 조각에 넘긴다. `message-bubble.tsx` 의 답 행만 `bubbles` 를 켠다. `system-message.tsx` 는 그대로다.

### 4. 사람 말풍선 `user-bubble.tsx`, 스킬 칩, `version-switcher.tsx`

- `UserBubbleBox`: `bg-primary-soft` 를 `bg-primary text-primary-foreground` 로, 초점 테두리에 `group-focus-visible:outline-offset-2` 를 더한다.
- 스킬 칩(`message-bubble.tsx`)은 `bg-card text-foreground` 로 바꾼다.
- `VersionSwitcher` 에 `onPrimary?: boolean` 을 두고, 켜면 글자 `text-primary-foreground`, 단추 `text-primary-foreground hover:bg-primary-strong hover:text-primary-foreground` 를 준다. 사용자 말풍선의 버전 넘기기가 켠다.

### 5. 이 phase 를 검증하는 `web/test/node/chat-markdown-plugins.test.ts`

- 문단, 표, 문단 순서의 답이 말풍선 둘과 그 사이 표로 나온다. 목록과 제목, 출처 절은 말풍선 안이다. 코드 블록과 그림 하나뿐인 문단은 밖이다. 표만 있는 답은 말풍선이 없다.

## 검증

```bash
cd web && node --test test/node/chat-markdown-plugins.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/markdown-plugins.ts` | 수정 (`rehypeAnswerBubbles`) |
| `web/src/components/chat/markdown.tsx` | 수정 (`bubbles`) |
| `web/src/components/chat/answer-body.tsx` | 수정 (`bubbles` 전달) |
| `web/src/components/chat/message-bubble.tsx` | 수정 (답 말풍선 켜기, 스킬 칩) |
| `web/src/components/chat/user-bubble.tsx` | 수정 (주색 말풍선) |
| `web/src/components/chat/version-switcher.tsx` | 수정 (`onPrimary`) |
| `web/test/node/chat-markdown-plugins.test.ts` | 수정 |
