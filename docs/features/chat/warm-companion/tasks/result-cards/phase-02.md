# Phase 02. 결과 블록을 읽고 모양을 고르는 웹 파서

**Execution profile**: standard

## 목표

답 안의 `<result>` 블록을 읽어 결과 조각으로 나누고, 영수증, 접힌 내역, 줄 목록 가운데 모양을 고른다. 입력창 인용 상자의 미리보기가 블록 원문을 보이지 않게 한다.

**범위 외**: 카드 그리기(phase 04), Control Plane 안내(phase 03).

## 컨텍스트

형식과 칸별 상한, 판정 규칙은 설계 `docs/features/chat/warm-companion/design.md` 의 "결과 블록(PR3)" 이 정했다. 아래는 그 규칙을 코드로 옮기는 자리다.
`web/src/lib/ask.ts` 의 `parseAsk` 가 같은 꼴(태그 하나를 한 줄에, 속성은 큰따옴표, `readAttributes` 와 `unescape`)이므로 그 모양을 따른다. 글자 읽기는 phase 01 이 만든 `web/src/lib/block-text.ts` 에 있다.
이모지 판정은 `ask.ts` 의 `emojiOf` 와 같아야 한다(설계 표의 `item` 의 `emoji` 줄). `emojiOf` 를 `block-text.ts` 로 옮겨 두 파서가 함께 쓴다.

인용 미리보기 규칙은 설계 "실패와 일관성" 의 "답장 인용과 복사" 다. 서버 `ReplyViews.excerpt` 와 같은 규칙이어야 하고, 서버 쪽은 phase 03 이 고친다.

**요구사항**: REQ8

**근거 문서**: `docs/features/chat/warm-companion/spec.md` 의 "정리된 결과의 고르는 기준", `docs/features/chat/warm-companion/design.md`

## 의도 메모

- 숫자 칸(`total`, `value`, `delta`)이 상한을 넘으면 블록 전체를 코드 블록으로 보인다. 숫자를 자르면 틀린 금액이 보이기 때문이다(설계 DECISION14). 글 칸은 자르고 `…` 를 붙인다.
- 여는 줄은 속성이 붙어 `<ask>` 처럼 글자 비교로 찾지 못한다. 정규식 `^<result((?:\s+[a-z]+="[^"]*")*)\s*>$` 로 찾는다. 이 꼴이 아닌 `<result` 줄은 블록이 아니라 그냥 글이다.
- 흐르는 중 마지막 줄이 여는 줄의 앞부분이면(`"<result".startsWith(tail)` 이거나 `tail.startsWith("<result")`) 그 줄을 아직 그리지 않는다. `<ask>` 의 앞부분 숨기기와 같은 자리에서 한다.

## 작업 항목

### 1. `web/src/lib/result-block.ts` 신규

```ts
export type ResultItem = { label: string; note: string | null; value: string | null; emoji: string | null };
export type ResultBlock = { title: string; total: string | null; delta: string | null; since: string | null; items: ResultItem[] };
export type ResultLayout = "receipt" | "folded" | "lines";
export const RESULT_OPEN: RegExp;   // 위 의도 메모의 여는 줄 정규식
export const RESULT_CLOSE = "</result>";
export function parseResult(raw: string): ResultBlock | null;
export function resultLayout(block: ResultBlock): ResultLayout;
export function deltaDirection(delta: string): "up" | "down" | null; // `+` 면 up, `-` 나 `−` 면 down
```

- `parseResult` 는 빈 줄을 빼고 첫 줄이 여는 줄, 마지막 줄이 `</result>`, 그 사이가 모두 `^<item((?:\s+[a-z]+="[^"]*")*)\s*>(.*)<\/item>$` 일 때만 읽는다.
- `title` 이 비었거나 항목 이름이 비었으면 `null`. 항목이 0개거나 50개를 넘으면 `null`.
- 상한: `title` 60, `total` 40, `delta` 40, `since` 20, 항목 이름 120, `note` 160, `value` 40. 숫자 칸이 넘으면 `null`, 글 칸이 넘으면 상한에서 자르고 `…`.
- `since` 는 `delta` 가 없으면 버린다(null).
- `resultLayout`: 값이 있는 항목이 0개면 `lines`, 5개 이하면 `receipt`, 6개 이상이면 `folded`.

### 2. `web/src/lib/block-text.ts` 에 `emojiOf` 옮기기

`ask.ts` 의 `emojiOf`, `SEGMENTER`, `MAX_EMOJI` 를 옮겨 `export` 하고 `ask.ts` 와 `result-block.ts` 가 가져온다.

### 3. `web/src/lib/answer-blocks.ts` 의 `splitAnswer` 확장

- `AnswerSegment` 에 `{ kind: "result"; result: ResultBlock }` 을 더한다.
- 블록을 여는 줄이 `<ask>` 면 `</ask>` 까지, `RESULT_OPEN` 이면 `</result>` 까지 모은다. 닫히면 각 파서로 읽고, `null` 이면 원문 코드 블록 조각이다. 펜스와 네 칸 들여쓰기 규칙은 두 블록에 같다.
- 흐름이 끝났는데 닫히지 않은 블록은 원문 코드 블록이다. 흐르는 중이면 그리지 않는다(지금 `<ask>` 와 같다).
- 흐르는 중 마지막 줄 숨기기에 `<result` 앞부분을 더한다.

### 4. `web/src/lib/reply.ts` 의 `excerptOf`

줄을 차례로 보며 `<ask>` 부터 `</ask>` 까지는 빼고, 여는 줄이 `RESULT_OPEN` 인 블록은 `title` 한 줄로 바꾼다. 빼는 동안 처음 만난 `<question>` 의 `header` 나 묻는 문장을 기억한다. 블록을 다 지나 남은 글이 없으면 그 문장을 미리보기로 쓴다. 닫히지 않은 블록은 끝까지 뺀다.
그 뒤는 지금처럼 빈 줄을 빼고 앞 두 줄, 줄마다 200자다. 줄 단위 규칙이라 펜스 안 예시도 같은 규칙을 받는다. 서버 `ReplyViews.excerpt` 와 똑같이 맞추려고 펜스를 따로 보지 않는다.

### 5. 테스트

- `web/test/unit/result-block.test.ts` 신규: 설계 예시 블록을 읽으면 제목, 합계, 차이, 항목 3개. 세 모양 판정(값 0개는 `lines`, 3개 `receipt`, 6개 `folded`, 값이 있는 것 2개와 없는 것 5개 섞임은 `receipt`). `title` 없음, 낯선 줄, 항목 51개, `value` 41자는 `null`. `note` 161자는 160자와 `…`. 어긋난 이모지(`"ab"`, 두 이모지)는 `emoji` 만 `null`. `deltaDirection` 의 `+`, `-`, `−`, 기호 없음.
- `web/test/unit/answer-blocks.test.ts`: 결론 문장 뒤 결과 블록이 `markdown`, `result` 조각. 블록 둘이 쓴 순서대로 각각 조각. `<result>` 와 `<ask>` 가 한 답에 함께 있음. 펜스 안과 네 칸 들여쓴 `<result>` 는 글. 닫히지 않은 블록은 흐름이 끝나면 코드 블록, 흐르는 중이면 숨김. 흐르는 중 마지막 줄이 `<res` 나 `<result title="11월` 이면 숨김. 어긋난 블록은 원문이 든 코드 블록.
- `web/test/unit/reply.test.ts`: 결과 블록이 든 답의 미리보기가 결론 문장과 블록 제목. `<ask>` 하나뿐인 답은 첫 질문의 이름표.
- `web/test/unit/ask.test.ts`: 기존 이모지 테스트가 `emojiOf` 를 옮긴 뒤에도 통과한다.

## 검증

```bash
cd web && node --test test/unit/result-block.test.ts test/unit/answer-blocks.test.ts test/unit/reply.test.ts test/unit/ask.test.ts test/unit/todo.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/result-block.ts` | 신규 |
| `web/src/lib/block-text.ts` | 수정 (`emojiOf` 를 옮겨 옴) |
| `web/src/lib/ask.ts` | 수정 (`emojiOf` 가져오기) |
| `web/src/lib/answer-blocks.ts` | 수정 (결과 블록 나누기) |
| `web/src/lib/reply.ts` | 수정 (`excerptOf` 의 블록 처리) |
| `web/src/components/chat/answer-body.tsx` | 수정 (새 결과 조각 종류를 타입 검사가 받게 비워 둔다. 카드는 phase 04 가 그린다) |
| `web/test/unit/result-block.test.ts` | 신규 |
| `web/test/unit/answer-blocks.test.ts` | 수정 |
| `web/test/unit/reply.test.ts` | 수정 |
| `web/test/unit/ask.test.ts` | 수정 (필요하면 가져오는 경로) |
