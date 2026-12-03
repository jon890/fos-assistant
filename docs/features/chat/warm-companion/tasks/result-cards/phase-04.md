# Phase 04. 결과 카드를 그리고 표를 둥근 카드에 담는다

**Execution profile**: standard

## 목표

phase 02 의 결과 조각을 영수증, 접힌 내역, 줄 목록 카드로 그린다. 답 본문의 마크다운 표 감싸개를 둥근 카드로 바꾸고, 기본 대화의 옮긴 줄 본문도 같은 답 그리기를 쓴다. 가짜 Hermes 답으로 브라우저에서 확인하고 스크린샷을 남기고, 기능 문서를 맞춘다.

**범위 외**: 답 말풍선, 사람 말풍선, 작업 과정 알약(PR4). `AnswerBody` 에 `bubbles` 속성을 더하지 않는다.

## 컨텍스트

모양은 설계 `docs/features/chat/warm-companion/design.md` 의 "결과 블록(PR3)" 표(`receipt`, `folded`, `lines`)와 그 아래 차이 알약, 카드, 표 감싸개 문단이 정했다.

- 그리는 자리: `web/src/components/chat/answer-body.tsx` 의 `AnswerBody` 는 `splitAnswer` 조각을 `Markdown` 이나 `AskSegment` 로 그린다. `result` 조각은 새 `ResultCard` 로 그린다.
- 펼치기: `web/src/app/globals.css` 의 `@utility collapsible` 과 `web/src/components/chat/activity/activity-block.tsx` 282줄 근처의 쓰는 법(`data-open`, 안쪽 칸의 `aria-hidden` 과 `inert`)을 따른다.
- 표 감싸개: `web/src/components/chat/markdown-components.tsx` 의 `table`. #1144 가 정한 동작(표는 감싸개 폭 안에서 칸 글 줄바꿈, 칸 최소 폭 `min-w-16`, 최소 폭 합이 넓을 때만 가로 넘김)은 그대로 둔다. 감싸개 클래스만 `rounded-md border border-border` 에서 `rounded-lg border border-border bg-card` 로 바꾼다. 그 동작의 테스트는 `web/test/browser/chat.spec.ts` 에 있고 이 phase 에서 다시 돈다.
- 옮긴 줄: `web/src/components/chat/system-message.tsx` 73줄의 `<Markdown density="compact">{transfer.body}</Markdown>` 를 `AnswerBody`(답할 수 없는 상태, `density="compact"`)로 바꾼다. `AnswerBody` 에 `density?: "comfortable" | "compact"` 를 더해 `Markdown` 에 넘긴다.
- 가짜 Hermes: `test/e2e/fake-hermes/scenario-fixtures.ts` 의 `ASK_PROBE_OUTPUTS` 와 `specialOutputFor` 가 입력 글에 맞는 답을 준다. 같은 방식으로 결과 블록 답을 더하고 `test/e2e/fake-hermes.ts` 의 다시 내보내는 목록에 더한다.
- 대비 계산: `web/test/browser/color.ts` 의 `contrast`, `readDrawnPair`. 사용 예는 `web/test/browser/ask-card.spec.ts` 의 두 밝기 대비 테스트다.
- 스크린샷: `ask-card.spec.ts` 의 `shootCard` 와 같은 방법으로 `testInfo.outputPath("warm-result-...png")` 에 남긴다. CI 가 `warm-*.png` 를 올린다.

웹 파일 길이 상한은 400줄이다(`scripts/checks/check-file-length.mjs`). `result-card.tsx` 가 넘을 것 같으면 모양별 부품을 `result-card-parts.tsx` 로 나눈다.

**요구사항**: REQ7, REQ8

**근거 문서**: `docs/features/chat/warm-companion/spec.md` REQ7, REQ8, "정리된 결과의 고르는 기준", `docs/features/chat/warm-companion/design.md`

## 의도 메모

- 옮긴 줄 본문을 `AnswerBody` 로 바꾸면 그 본문에도 `stripMediaPaths` 가 걸린다. 답과 같은 규칙이라 의도한 동작이다. `density` 의 타입은 이미 있는 `MarkdownDensity` 다.
- 옮긴 줄 변경은 `web/test/browser/room-results.spec.ts` 의 옮긴 줄 본문에 결과 블록을 넣어, 펼친 뒤 결과 카드가 보이고 원문 태그가 없는지 본다.
- 접힌 카드 테스트는 접힌 동안과 펼친 뒤 모두 합계가 보이는지 본다. 영수증 테스트는 360px 에서 돈다.

- 차이 알약은 늘고 줄음을 좋고 나쁨으로 칠하지 않는다. `bg-accent` 바탕, `text-foreground-soft` 글자, 화살표 아이콘(`lucide-react` 의 `ArrowUp`, `ArrowDown`)이다. `muted` 는 카드 면과 거의 같아 쓰지 않는다.
- 이모지 동그라미는 `bg-primary-soft` 위 이모지라 글자 대비 대상이 아니다. 이모지 없는 항목은 동그라미를 두지 않는다.
- 주색 면은 쓰지 않는다(rule-56). 결과 카드에는 주 단추가 없다.
- 흐르는 중 카드가 나타나도 입력창이 다시 만들어지지 않는다(rule-69). 조각 목록 `key` 는 지금처럼 순번이다.

## 작업 항목

### 1. `web/src/components/chat/result-card.tsx` 신규

`export function ResultCard({ block }: { block: ResultBlock })`. 바깥은 `data-testid="result-card"`, `data-layout={resultLayout(block)}`, `rounded-lg border border-border bg-card shadow-card` 와 안쪽 여백이다.

- `receipt`: 제목(작은 글, `text-foreground-soft`), 합계가 있으면 `data-testid="result-total"` 큰 글자(`text-3xl font-bold tabular-nums`)와 그 옆 차이 알약(`data-testid="result-delta"`), 점선(`border-dashed`) 아래 항목 줄(`data-testid="result-item"`: 이모지 동그라미, 이름, 그 아래 `note`, 오른쪽 `value` 는 `tabular-nums`), 합계가 있으면 맨 아래 "합계" 줄.
- `folded`: 제목, 큰 합계와 차이 알약, "내역 N건" 단추(`data-testid="result-toggle"`, `aria-expanded`, 높이 44px 이상). 누르면 `collapsible` 로 항목 줄을 펼친다. 접힌 동안 항목은 `inert`.
- `lines`: 제목, 줄마다 이모지 동그라미(36px, `rounded-full bg-primary-soft`), 굵은 이름, 그 아래 `note` 한 줄(`text-foreground-soft`).
- 합계가 없으면 큰 숫자 없이 제목만 둔다. 값이 없는 항목은 값 칸이 빈 줄이다.
- 차이 알약은 `rounded-full bg-accent px-2.5 py-1 text-xs font-semibold text-foreground-soft`, `deltaDirection` 이 `up` 이면 `ArrowUp`, `down` 이면 `ArrowDown`, 그 밖은 아이콘 없음. `since` 가 있으면 "지난달 대비" 처럼 뒤에 붙인다.

### 2. `web/src/components/chat/answer-body.tsx`

- `result` 조각을 `<ResultCard key={index} block={segment.result} />` 로 그린다. 카드는 위아래 `my-3` 간격을 둔다.
- `density` 속성을 더해 `Markdown` 에 넘긴다.
- `tailFades` 는 바꾸지 않는다. 마지막 조각이 카드면 흐림을 그리지 않는 지금 규칙이 그대로 맞는다.

### 3. `web/src/components/chat/markdown-components.tsx`

표 감싸개 클래스를 `rounded-lg border border-border bg-card` 로 바꾼다. 다른 줄은 그대로다.

### 4. `web/src/components/chat/system-message.tsx`

옮긴 줄의 펼친 본문을 `<AnswerBody content={transfer.body} streaming={false} density="compact" />` 로 바꾼다. `onAnswer` 를 넘기지 않아 카드는 읽기만 된다.

### 5. 가짜 Hermes 답

`test/e2e/fake-hermes/scenario-fixtures.ts` 에 입력 글 셋과 답을 더한다.

- `RESULT_RECEIPT_PROBE = "결과 카드 검사"`: "이번 달 올리브영에서 47,800원 썼어요." 한 문장 뒤 설계 예시 블록(항목 3개, `total`, `delta="+12,300원"`, `since="지난달"`).
- `RESULT_FOLDED_PROBE = "접힌 결과 카드 검사"`: 결론 문장 뒤 값이 있는 항목 7개 블록(`total` 있음).
- `RESULT_LINES_PROBE = "브리핑 결과 카드 검사"`: "좋은 아침이에요." 뒤 값 없는 항목 3개(가계부, 증권, 날씨 이모지와 한 문장 note) 블록. 아침 브리핑 답의 모양이다.

### 6. 브라우저 테스트 `web/test/browser/result-card.spec.ts` 신규

- 영수증: `RESULT_RECEIPT_PROBE` 를 보내면 답에 결론 문장이 보이고, `result-card` 의 `data-layout` 이 `receipt`, `result-item` 3개, `result-total` 이 "47,800원", "합계" 줄, 차이 알약에 "+12,300원" 과 "지난달". 답 글에 `<result` 와 `<item` 이 보이지 않는다.
- 접힌 내역: `RESULT_FOLDED_PROBE` 는 `data-layout` 이 `folded`, "내역 7건" 단추가 `aria-expanded="false"` 이고 항목이 보이지 않는다. 누르면 `true` 이고 항목 7개가 보인다. 단추 높이 44px 이상.
- 줄 목록: `RESULT_LINES_PROBE` 는 `data-layout` 이 `lines`, 항목 3개에 이모지와 설명, 값 칸과 큰 합계가 없다.
- 대비: 360px, 두 밝기에서 차이 알약 글자, 항목 설명 글자, 제목 글자와 그린 바탕의 대비가 4.5 이상이다(`readDrawnPair`, `contrast`).
- 스크린샷: 세 카드를 360px 과 1280px, 라이트와 다크에서 `warm-result-<모양>-<폭>-<밝기>.png` 로 남긴다.
- 표: `web/test/browser/chat.spec.ts` 의 표 테스트가 쓰는 입력으로 표 감싸개가 `bg-card` 의 계산된 바탕(`--card` 값)과 둥근 모서리(`border-radius` 가 `--radius-lg` 값)를 가진다는 단언을 그 테스트 파일에 더한다.

### 7. 기능 문서

- `docs/features/chat/warm-companion/README.md` 의 `covers:` 줄에 이 PR 이 고친 부품(웹 `answer-blocks.ts`, `block-text.ts`, `result-block.ts`, `reply.ts`, `result-card.tsx`, `system-message.tsx`, Control Plane `ResultBlockInstructions`, `AnswerFormatInstructions`, `ProactiveCheckInstructions`, `ReplyViews`)을 더하고, "PR3 은 구현 전이다" 문장을 지금 동작으로 바꾼다. 상태 줄은 "일부 구현" 그대로다(마지막 PR 이 바꾼다).
- 구현이 설계와 달라진 곳이 있으면 `docs/features/chat/warm-companion/design.md` 의 해당 줄을 고친다.
- `node scripts/docs/move-features.ts` 를 돌려 영역 목록이 바뀌지 않았는지 본다.

## 검증

줄마다 저장소 root 에서 실행한다.

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && node --test test/unit/answer-blocks.test.ts test/unit/result-block.test.ts
node scripts/checks/check-file-length.mjs
node --test test/repo/doc-files.test.ts test/repo/doc-links.test.ts test/repo/doc-code-references.test.ts
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser result-card.spec.ts chat.spec.ts room-results.spec.ts ask-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/result-card.tsx` | 신규 |
| `web/src/components/chat/answer-body.tsx` | 수정 |
| `web/src/components/chat/markdown-components.tsx` | 수정 |
| `web/src/components/chat/system-message.tsx` | 수정 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 |
| `test/e2e/fake-hermes.ts` | 수정 |
| `web/test/browser/result-card.spec.ts` | 신규 |
| `web/test/browser/chat.spec.ts` | 수정 |
| `web/test/browser/room-results.spec.ts` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
