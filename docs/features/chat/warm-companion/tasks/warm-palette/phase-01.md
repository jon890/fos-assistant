# Phase 01. 색, 모서리, 그림자 토큰을 따뜻한 동반자 값으로 바꾼다

**Execution profile**: standard

## 목표

`web/src/app/globals.css` 의 토큰 값만 바꿔 모든 화면이 한 번에 새 팔레트를 쓰게 하고, 라이트와 다크의 대비를 토큰 짝 테스트로 고정한다.

**범위 외**: 낮은 표면(`bg-muted`)으로 상태를 보이던 부품과 링크(phase 02), CI 스크린샷 올리기와 문서(phase 03).

## 컨텍스트

**요구사항**: REQ1, REQ2

**근거 문서**: `docs/features/chat/warm-companion/spec.md` 의 "팔레트", `docs/features/chat/warm-companion/design.md` 의 "색 토큰(PR1)" 표와 모서리, 그림자 표, "검증 전략" 의 REQ1, REQ2 줄.

- 토큰 이름은 그대로 두고 값만 바꾼다(설계 DECISION1). `code-*` 와 `agent-*` 는 그대로다.
- 값은 hex 로 적는다(`web/test/unit/design-tokens.test.ts` 의 "색 변수 값은 모두 hex 로 적는다").
- 브라우저 테스트는 색 값을 박지 않고 토큰과 비교한다(ADR-051 "감당할 것"). 대비 계산은 `web/test/browser/color.ts` 의 `contrast` 를 쓴다.
- body 의 바탕은 `web/src/app/layout.tsx` 의 `bg-background` 가 칠한다.

- 설계 "PR 나눔" 은 라임 점을 전제로 한 `text-signal`, `ring-pill`(`chat/activity/activity-block.tsx`)이 새 값에서 어긋나면 고치라고 한다. 새 `signal` 은 바탕 위 4.9:1 이고 `pill` 은 옅은 청록 테두리가 되어 어긋나지 않으므로 이 PR 은 고치지 않는다. 새 ADR 의 감당할 것이 라임 점 문장을 대신한다.

## 작업 항목

### 1. `web/src/app/globals.css`

- `:root` 와 `.dark` 의 색 값을 설계 "색 토큰(PR1)" 표대로 바꾼다. `accent-foreground`, `secondary-foreground`, `card-foreground`, `popover-foreground` 는 본문 글자 값이다.
- `@theme inline` 의 `--radius-lg` 를 `1.25rem`, `--radius-xl` 을 `1.375rem`, `--radius-2xl` 을 `1.75rem` 으로 바꾼다.
- `@theme inline` 에 `--shadow-float: var(--float-shadow);` 를 더하고 `:root` 에 `--float-shadow: 0 6px 18px -10px rgba(120, 60, 20, 0.35);`, `.dark` 에 `--float-shadow: 0 6px 18px -10px rgba(0, 0, 0, 0.6);` 를 둔다.
- 라이트 `--card-shadow` 를 `0 1px 2px rgba(80, 50, 30, 0.08), 0 6px 18px rgba(80, 50, 30, 0.06)` 으로 바꾼다. 다크는 그대로다.
- 파일 끝 모서리 주석의 쓰는 곳을 설계 모서리 표에 맞춘다.

### 2. `web/test/unit/design-tokens.test.ts`

- 새 테스트: `@theme inline` 에 `--shadow-float: var(--float-shadow)` 가 있고 `:root` 와 `.dark` 가 `--float-shadow` 를 선언한다. 하나라도 빠지면 실패한다.

### 3. `web/test/browser/design-tokens.spec.ts`

- `CONTRAST_PAIRS` 에 `minimum: 7` 짝 `--foreground` 와 `--background`, `--card`, `--muted`, `--primary-soft`, `--accent` 를 더하고, 4.5 짝에 `--foreground-soft` 와 `--primary-soft`, `--pill`, `--accent`, `--destructive-foreground` 와 `--destructive`, `--accent-foreground` 와 `--accent`, `--signal` 과 `--background`, `--card` 를 더한다. 첫 짝에서 `--foreground` 를 빼 7 짝으로 옮긴다. 새 목록을 따로 만들지 않는다.
- 새 테스트 "다섯 화면의 바탕과 주 단추가 그 밝기의 토큰 값이다": `/new`, `/settings`, `/connections`, `/use-cases`, `/admin` 마다 두 밝기에서 body 의 `backgroundColor` 가 `--background` 와 같다. `/new` 에서 글을 넣어 켠 보내기 단추의 바탕이 `--primary` 와 같다. 밝기를 바꿔 읽기 전에 body 와 단추의 `transition` 을 끈다. 휴대폰 폭의 설정 첫 화면은 `main` 을 숨기므로 보임 대신 `aria-busy="false"` 를 기다린다. 라이트와 다크의 `--background` 와 `--primary` 가 서로 다르다(밝기를 바꾸면 함께 바뀐다).

## 검증

```bash
cd web && pnpm test:node -- test/unit/design-tokens.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && pnpm test:browser test/browser/design-tokens.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/globals.css` | 수정 (색 값, 모서리, 그림자 토큰) |
| `web/test/unit/design-tokens.test.ts` | 수정 (float-shadow 선언 검사) |
| `web/test/browser/design-tokens.spec.ts` | 수정 (대비 짝과 다섯 화면 토큰 비교) |
