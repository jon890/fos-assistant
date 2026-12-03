# Phase 01. 답 조각 나누기를 `answer-blocks.ts` 로 옮긴다

**Execution profile**: standard

## 목표

`web/src/lib/ask.ts` 의 `splitAnswer` 와 글자 읽기 도우미를 새 파일로 옮긴다. 다음 phase 가 `<result>` 블록을 같은 나누기에 더할 자리를 만든다.

**범위 외**: 동작 변경. 결과 블록은 phase 02 가 더한다.

## 컨텍스트

설계 `docs/features/chat/warm-companion/design.md` 의 "책임과 경계" 는 나누는 함수를 `web/src/lib/answer-blocks.ts` 로 옮기고, 옮기는 커밋과 결과 블록을 더하는 커밋을 나누라고 정했다.
설계는 글자 읽기(`readAttributes`, `unescape`, `asCodeBlock`)도 `answer-blocks.ts` 에 두라고 적었다. 그러면 `answer-blocks.ts` 가 `parseAsk` 를 가져오고 `ask.ts` 가 `readAttributes` 를 가져오는 순환 import 가 생긴다.
그래서 글자 읽기는 `web/src/lib/block-text.ts` 에 두고 `ask.ts`, 다음 phase 의 `result-block.ts`, `answer-blocks.ts` 가 모두 그것을 가져온다. 의존 방향은 `answer-blocks → ask, result-block → block-text` 한쪽이다. 이 phase 에서 설계의 그 줄을 고친다.

`web/src/lib/todo.ts` 는 node 테스트에서도 읽히므로 상대 경로에 `.ts` 를 붙여 가져온다(`./ask.ts` 처럼). 새 파일끼리도 같은 방식이다.

**요구사항**: REQ8 (옮기기만 한다. phase 02 가 REQ8 의 결과 블록을 더할 준비)

**근거 문서**: `docs/features/chat/warm-companion/design.md`

## 의도 메모

- 이동만 한다. 함수 본문과 주석은 바꾸지 않는다. 이동 커밋이 동작 변경과 섞이면 리뷰가 diff 를 읽기 어렵다.
- `ask.test.ts` 의 `splitAnswer` 테스트는 새 `web/test/unit/answer-blocks.test.ts` 로 옮긴다. `parseAsk` 와 판정 함수 테스트는 남긴다.

## 작업 항목

### 1. `web/src/lib/block-text.ts` 신규

`ask.ts` 의 `readAttributes`, `unescape`, `asCodeBlock` 을 그대로 옮겨 `export` 한다. 파일 머리 주석에 "`<ask>` 와 `<result>` 블록 파서가 함께 쓰는 글자 읽기" 라고 적는다.

### 2. `web/src/lib/answer-blocks.ts` 신규

`ask.ts` 의 `AnswerSegment` 타입, `OPEN`, `CLOSE` 를 쓰는 `splitAnswer` 를 옮긴다. `parseAsk` 와 `Ask` 는 `./ask.ts` 에서, `asCodeBlock` 은 `./block-text.ts` 에서 가져온다. `ask.ts` 의 `OPEN`, `CLOSE` 는 `parseAsk` 도 쓰므로 `ask.ts` 에서 `export const ASK_OPEN`, `ASK_CLOSE` 로 내보내 함께 쓴다.

### 3. 가져오는 곳 고치기

- `web/src/lib/ask.ts`: 옮긴 함수와 타입을 지우고 `./block-text.ts` 에서 `readAttributes`, `unescape` 를 가져온다.
- `web/src/lib/todo.ts`: `splitAnswer` 를 `./answer-blocks.ts` 에서 가져온다.
- `web/src/components/chat/answer-body.tsx`: `splitAnswer`, `AnswerSegment` 를 `@/lib/answer-blocks` 에서 가져온다.

### 4. 테스트 옮기기

`web/test/unit/ask.test.ts` 의 `splitAnswer` 를 쓰는 테스트를 `web/test/unit/answer-blocks.test.ts` 로 옮긴다. 공용 상수(`BLOCK` 같은 것)가 필요하면 새 파일에 같은 값으로 둔다.

**테스트 예외**: 동작이 같은 이동이라 새 테스트가 없다. 옮긴 테스트와 남은 테스트를 그대로 돌린다.

## 검증

```bash
cd web && node --test test/unit/ask.test.ts test/unit/answer-blocks.test.ts test/unit/todo.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/block-text.ts` | 신규 |
| `web/src/lib/answer-blocks.ts` | 신규 |
| `web/src/lib/ask.ts` | 수정 (옮긴 함수 삭제, 가져오기) |
| `web/src/lib/todo.ts` | 수정 (가져오는 경로) |
| `web/src/components/chat/answer-body.tsx` | 수정 (가져오는 경로) |
| `web/test/unit/ask.test.ts` | 수정 (splitAnswer 테스트를 옮김) |
| `web/test/unit/answer-blocks.test.ts` | 신규 |
| `docs/features/chat/warm-companion/design.md` | 수정 (글자 읽기의 자리를 `block-text.ts` 로) |
