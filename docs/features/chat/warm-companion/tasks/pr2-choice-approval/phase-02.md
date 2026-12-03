# Phase 02. 선택지 속성 읽기와 모양 판정 함수

**Execution profile**: standard

## 목표

`web/src/lib/ask.ts` 가 선택지의 `emoji`, `recommended` 를 읽고, 화면이 쓸 순수 판정 함수 `askLayout`, `quickAnswer`, `orderedOptions`, `initialChoices` 를 둔다.

**범위 외**: 카드 컴포넌트(phase 03). `splitAnswer` 를 옮기는 일(PR3).

## 컨텍스트

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "선택 카드(PR2)" 표 두 개, `docs/features/chat/warm-companion/spec.md` 의 "선택 카드의 고르는 기준"

- `parseAsk` 는 모르는 속성을 버린다. `readAttributes` 로 이미 모든 `[a-z]+="..."` 를 읽는다.
- `formatAnswers`, `recoverAnswers` 는 바꾸지 않는다. 보내는 글에 이모지를 넣지 않는다.

## 의도 메모

- 이모지가 어긋나면 그 이모지만 버리고 카드는 그린다(설계 DECISION9). 구조가 어긋난 블록만 코드 블록이다.
- 이모지 판정: `Intl.Segmenter` 로 글자 묶음이 하나이고, `\p{Extended_Pictographic}` 이나 국기 문자(`\p{Regional_Indicator}`)를 담고, 16자(UTF-16 길이) 이하일 때만 받는다.

## 작업 항목

### 1. `web/src/lib/ask.ts`

- `AskOption` 을 `{ label; description; emoji: string | null; recommended: boolean }` 으로 넓힌다. `parseAsk` 가 `emoji` 는 위 판정을 통과할 때만, `recommended` 는 값이 `"true"` 일 때만 채운다.
- `export type AskLayout = "free" | "rows" | "chips" | "tiles"`. `askLayout(question)`: 선택지 없음 `free`, 설명이 하나라도 있으면 `rows`, `multiple` 이면 `chips`, 모든 선택지에 이모지가 있으면 `tiles`, 그 밖 `chips`.
- `quickAnswer(ask)`: 질문이 하나이고 `multiple` 이 아니고 선택지가 있으면 참.
- `orderedOptions(question)`: 추천 선택지를 원래 순서로 앞에, 나머지를 원래 순서로 뒤에 둔 새 배열.
- `initialChoices(ask): string[][]`: 하나 고르기는 `orderedOptions` 의 첫 추천 하나, 여러 개 고르기는 추천 모두.

### 2. `web/test/unit/ask.test.ts`

- 기존 `deepEqual` 기대값의 선택지에 `emoji: null, recommended: false` 를 더한다.
- `askLayout` 다섯 줄: 선택지 없음, 설명 하나와 이모지 모두(=`rows`), `multiple` 과 이모지 모두(=`chips`), 이모지 모두(=`tiles`), 이모지 일부(=`chips`). 한 블록 안 두 질문의 모양이 다르다.
- 이모지 버림: 글자(`"A"`), 이모지 둘(`"🍜🍣"`), 17자 이상, 빈 값은 `null` 이고 카드는 읽힌다. 국기(`"🇰🇷"`)와 합자(`"👨‍👩‍👧"`)는 받는다.
- `recommended="yes"` 는 거짓이다. `orderedOptions` 의 순서, `initialChoices` 의 하나 고르기 첫 추천과 여러 개 고르기 추천 모두.
- `quickAnswer`: 질문 하나 하나 고르기 참, 질문 둘 거짓, `multiple` 거짓, 선택지 없음 거짓.

## 검증

```bash
cd web && node --test test/unit/ask.test.ts
cd web && pnpm typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/ask.ts` | 수정 |
| `web/test/unit/ask.test.ts` | 수정 |
