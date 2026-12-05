# Phase 02. 블록 없는 이어진 답의 앞부분을 세 줄 높이로 보이고 문서를 맞춘다(화면)

**Execution profile**: standard

## 목표

결과 메시지의 `kind` 가 `CHECK_ANSWER` 이면 자세히 보기 Markdown 의 첫 선택 카드나 결과 카드 앞까지를 세 줄 높이로 잘라 바로 보이고, 전문은 자세히 보기에 둔다(스펙 DECISION29). 기능 문서를 지금 동작에 맞춘다.

**범위 외**: Control Plane 이 결과 메시지를 적는 일은 phase 01 이 끝냈다. `CHECK` 결과 메시지의 모양은 PR1 그대로다.

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/proactive/check-result-message/spec.md`(REQ12, DECISION28, DECISION29), `docs/features/proactive/check-result-message/design.md` 의 "승인 뒤 이어진 답(PR2)", "화면"

- 결과 메시지는 `web/src/components/chat/result-message.tsx` 의 `ResultMessage` 가 `AssistantRow` 안에 그린다. 줄 목록, 단추 줄(답장하기, 자세히 보기), 할 일 카드, 접힌 자세히 보기(`AnswerBody`) 차례다.
- 값은 `web/src/lib/room.ts` 의 `roomResultOf` 가 읽는다. `kind` 를 문자열로 들고 있다.
- 답을 카드와 Markdown 조각으로 나누는 일은 `web/src/lib/answer-blocks.ts` 의 `splitAnswer(content)` 가 한다. 조각 종류는 `markdown`, `ask`(선택 카드), `result`(결과 카드)다.
- 답장하기가 집는 글(`roomResultText`)은 `CHECK_ANSWER` 에서도 첫 줄 "이름의 결과" 와 빈 줄, 자세히 보기 전문이다. 바꾸지 않는다.

## 의도 메모

- 세 줄 높이는 원문 줄 수가 아니라 화면 폭으로 접힌 높이다. `line-clamp-3` 와 줄 높이의 세 배인 최대 높이를 함께 둔다. Markdown 안의 문단과 목록이 블록 요소라 `line-clamp` 만으로는 높이가 늘 수 있기 때문이다.
- compact Markdown 의 문단과 목록은 위아래 여백(`my-2`)을 갖는다. 상자 안 첫 요소의 위 여백을 0 으로 두어 세 줄이 온전히 보이게 한다.
- 카드로 시작하는 답은 바로 보이는 글이 없다. 앞부분 상자를 그리지 않고 자세히 보기 단추만 둔다.
- 앞부분에서도 카드를 그리지 않는다. 앞부분 글은 카드 앞 Markdown 조각만 쓴다.

## 작업 항목

### 1. `web/src/lib/room.ts` 의 `roomResultExcerpt`

`export function roomResultExcerpt(result: RoomResult): string` 를 더한다. `kind` 가 `CHECK_ANSWER` 가 아니면 빈 글이다. `splitAnswer(result.detail)` 의 앞에서부터 `markdown` 조각만 이어 붙이고 처음 `ask` 나 `result` 조각에서 멈춘다. 앞뒤 공백을 뗀다. 상수 `ROOM_RESULT_CHECK_ANSWER = "CHECK_ANSWER"` 를 둔다.

### 2. `web/src/components/chat/result-message.tsx`

- 줄이 없으면 줄 목록(`ul`)을 그리지 않는다.
- `roomResultExcerpt` 가 비지 않으면 줄 목록 자리에 `data-testid="result-excerpt"` 상자를 두고 `AnswerBody`(`density="compact"`)로 그린다. 상자는 `text-sm leading-6 line-clamp-3 max-h-18 overflow-hidden` 처럼 세 줄 높이로 자르고, 첫 자식의 위 여백을 0 으로 둔다(`[&>*:first-child>*:first-child]:mt-0` 처럼 실제 DOM 깊이에 맞춘다). 줄 높이는 `leading-6`(24px)이고 최대 높이는 그 세 배다.
- 컴포넌트 머리 Javadoc 에 `CHECK_ANSWER` 의 앞부분을 적는다.

### 3. 이 phase 를 검증하는 테스트

- `web/test/unit/result-message-lines.test.ts`: `roomResultExcerpt` 가 `CHECK` 에서 빈 글, `CHECK_ANSWER` 에서 첫 카드 앞 Markdown, 카드로 시작하는 답에서 빈 글을 돌려주는 사례.
- `web/test/browser/check-result-message.spec.ts`: 이력 끝에 `CHECK_ANSWER` 결과 메시지 셋(긴 여러 문단 답, 목록으로 시작하는 긴 답, `<ask>` 카드로 시작하는 답)을 더한 테스트 하나. 이름표가 그 에이전트이고, 회색 접힌 줄(`room-transfer`)과 "그 대화 열기" 가 없고, 앞부분 상자의 높이가 계산된 줄 높이의 2.5배 이상 3배 이하이며(데스크톱과 모바일), 자세히 보기를 펼치면 전문 끝 문장이 보이고, 카드로 시작하는 답에는 앞부분 상자가 없고 카드 단추도 바로 보이는 곳에 없다.

### 4. 문서

- `docs/features/proactive/check-result-message/README.md`: `상태:` 를 `구현됨` 으로, "지금 동작" 의 PR2 줄을 이어진 답이 결과 메시지(블록이 있으면 같은 줄 규칙, 없으면 앞부분 세 줄)로 남는다로 고친다. `covers:` 에 `CheckSpotAnswerResults.java` 를 더한다.
- `docs/features/proactive/README.md`: `node scripts/docs/move-features.ts` 로 영역 목록의 상태를 다시 만든다.
- `docs/features/proactive/proactive/README.md` 의 "대화에 남는 것": 승인 뒤 점검 자리에서 이어진 답도 결과 메시지로 남는다는 줄을 더한다.
- `docs/features/chat/single-chat-ui/design.md` 의 "사람이 없을 때 생긴 결과의 자리(PR1)" 표: 점검 자리에서 이어진 답은 결과 메시지로 남는다고 고친다(설계의 "함께 고칠 문서" PR2 행).
- `backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md` 의 "결과 메시지 개정" 줄에서 "(아직 구현하지 않았다)" 를, `docs/adr/ADR-20261130-room-results.md` 의 "개정(2026-12-04)" 줄에서 "(PR2 는 아직 구현하지 않았다)" 만 뗀다. 같은 ADR 의 다른 "아직 구현하지 않았다" 는 다른 결정의 것이라 두지 않는다.
- `docs/features/proactive/check-result-message/design.md`: "결과 메시지의 저장 모양" 표의 `detail` 칸에서 `CHECK_ANSWER` 를 "결과 블록 태그 앞까지의 답 글" 로 고치고, "실패와 일관성" 에 이어진 답의 결과 메시지를 만들지 못하면 로그만 남기고 옮긴 줄로 적지 않는다는 줄을 더한다.

## 검증

```bash
cd web && node --test test/unit/result-message-lines.test.ts
cd web && pnpm lint && pnpm typecheck
node --test test/repo/room-notice.test.ts test/repo/doc-files.test.ts
cd web && pnpm test:browser check-result-message.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/room.ts` | 수정 (`roomResultExcerpt`) |
| `web/src/components/chat/result-message.tsx` | 수정 (앞부분 세 줄 상자) |
| `web/test/unit/result-message-lines.test.ts` | 수정 |
| `web/test/browser/check-result-message.spec.ts` | 수정 |
| `docs/features/proactive/check-result-message/README.md` | 수정 |
| `docs/features/proactive/README.md` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/chat/single-chat-ui/design.md` | 수정 |
| `backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md` | 수정 |
| `docs/adr/ADR-20261130-room-results.md` | 수정 |
| `docs/features/proactive/check-result-message/design.md` | 수정 |
