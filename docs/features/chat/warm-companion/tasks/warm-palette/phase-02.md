# Phase 02. 낮은 표면으로 상태를 보이던 곳과 링크를 새 팔레트에 맞춘다

**Execution profile**: standard

## 목표

새 `muted` 가 라이트 바탕과 거의 같아(1.03:1) 보이지 않게 된 상태 표시를 `accent` 로 옮기고, 안내 색과 구분되지 않는 링크를 본문 글자색 밑줄로 바꾼다.

**범위 외**: 영역 바탕으로 쓰는 `bg-muted`(설정과 관리자 옆 막대, 카드 안 낮은 상자, 코드 블록). 이 상자들은 상태를 알리지 않는다(설계 "낮은 표면으로 상태를 보이던 곳").

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "링크", "낮은 표면으로 상태를 보이던 곳", DECISION12, DECISION13.

- `muted-foreground` 는 `accent` 위에서 4.04:1 이다. 마우스를 올린 동안만 보이는 바탕과 비활성 요소는 기준에서 빠진다. 늘 보이는 고른 줄의 보조 글자는 `foreground-soft` 로 바꾼다.

## 작업 항목

### 1. 공통 부품

- `web/src/components/ui/button.tsx`: `default`, `secondary`, `destructive` 의 `disabled:not-data-loading:bg-muted` 를 `bg-accent` 로, `outline` 과 `ghost` 의 `hover:bg-muted`, `aria-expanded:bg-muted` 를 `bg-accent` 로.
- `web/src/components/ui/tabs.tsx`: `TabsList` 의 `bg-muted` 를 `bg-accent` 로, `TabsTrigger` 의 `text-muted-foreground` 를 `text-foreground-soft` 로.
- `web/src/components/ui/skeleton.tsx`: `bg-muted` 를 `bg-accent` 로.
- `web/src/components/ui/badge.tsx`: `ghost` 변형의 `hover:bg-muted` 를 `hover:bg-accent` 로.
- `web/src/components/ui/table.tsx`: 줄의 `hover:bg-muted/50`, `has-aria-expanded:bg-muted/50`, `data-[state=selected]:bg-muted` 를 `accent` 로.

### 2. 화면 부품의 상태 바탕

`web/src/` 에서 `hover:bg-muted`, `aria-selected:bg-muted`, `has-checked:bg-muted`, `data-[highlight=true]:bg-muted` 를 `accent` 로 바꾼다. 대상은 `rg -n "(hover|aria-selected|has-checked|data-\[highlight=true\]):bg-muted" web/src` 의 결과 전부다.
늘 칠해져 있는 고른 줄의 보조 글자는 `accent` 위 4.04:1 이라 `foreground-soft` 로 바꾼다.

- `chat/model-picker.tsx`: 줄 `label` 에 `group/row`, 모델 줄에 `group-has-checked/row:text-foreground-soft`. `chat/model-category-list.tsx` 는 줄 안에 보조 글자가 없어 바탕만 바꾼다.
- `chat/skill-command-menu.tsx`: 줄에 `group/option`, 설명에 `group-aria-selected/option:text-foreground-soft`.
- `workspace/workspace-entry-list.tsx`: 고른 줄(`selected`)의 아이콘, 크기, 시각 칸을 `text-foreground-soft` 로.

바탕 위에서 `bg-muted` 로 모양을 보이던 셋도 `accent` 로 옮긴다. 바탕과 1.03:1 이 되어 모양이 사라지기 때문이다.

- `chat/pending-queue.tsx` 의 대기 메시지 알약. 그 안 "끼우는 중" 은 `text-foreground-soft`.
- `chat/message-list.tsx` 의 "원래 메시지를 불러오지 못했어요" 안내.
- `memory/expandable-row.tsx` 의 `tone="review"` 바탕. 그 줄의 짧은 표시(`-meta`)는 `text-foreground-soft`.

### 3. 링크

`web/src/components/chat/markdown-components.tsx` 의 `a` 클래스를 `underline underline-offset-2` 로 바꾼다. 색 클래스를 두지 않아 둘러싼 본문 글자색을 쓴다.

### 4. 테스트

- `web/test/browser/color.ts` 에 `readDrawnPair(locator)` 를 더한다. 그 요소의 계산된 글자색과, 그 요소부터 위로 올라가며 처음 투명하지 않은 `backgroundColor` 를 돌려준다.
- `web/test/browser/design-tokens.spec.ts`
  - "비활성 보내기 단추" 테스트의 기대 바탕을 `--accent` 로 바꾼다.
  - 새 테스트 "360px 에서 답 본문 링크는 밑줄이 있고 칠해진 바탕과 대비 4.5 이상이다": `page.setViewportSize({ width: 360, ... })` 로 폭을 정하고, `markdown-tilde.spec.ts` 처럼 대화의 메시지 쪽 응답을 가로채 답을 링크 하나로 바꾼다. 두 밝기에서 링크의 `text-decoration-line` 이 `underline` 이고 `readDrawnPair` 대비가 4.5 이상이다.
- `web/test/browser/model-choice.spec.ts`: 새 테스트 "두 밝기에서 고른 줄은 accent 바탕이고 그 안 모델 글자가 바탕과 대비 4.5 이상이다". 줄과 그 안 요소의 `transition` 을 끄고 읽는다.
- `readDrawnPair` 는 반투명 바탕도 칠해진 것으로 본다. 반투명 바탕(`bg-accent/50`) 위 글자에는 쓰지 않는다.

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && pnpm test:browser test/browser/design-tokens.spec.ts test/browser/model-choice.spec.ts test/browser/chat-queue.spec.ts test/browser/admin-workspaces.spec.ts test/browser/memory.spec.ts
cd web && pnpm test:node
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/ui/button.tsx` | 수정 |
| `web/src/components/ui/tabs.tsx` | 수정 |
| `web/src/components/ui/skeleton.tsx` | 수정 |
| `web/src/components/ui/badge.tsx` | 수정 |
| `web/src/components/ui/table.tsx` | 수정 |
| `web/src/components/chat/markdown-components.tsx` | 수정 (링크 밑줄) |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/skill-command-menu.tsx` | 수정 |
| `web/src/components/chat/model-picker.tsx` | 수정 |
| `web/src/components/chat/model-category-list.tsx` | 수정 |
| `web/src/components/chat/reply-menu.tsx` | 수정 |
| `web/src/components/chat/reply-box.tsx` | 수정 |
| `web/src/components/memory/expandable-row.tsx` | 수정 |
| `web/src/components/memory/memory-filter.tsx` | 수정 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/shell/settings-shell.tsx` | 수정 |
| `web/src/components/shell/admin-shell.tsx` | 수정 |
| `web/src/components/admin/overview-failures-card.tsx` | 수정 |
| `web/src/components/usage/skill-usage-list.tsx` | 수정 |
| `web/src/components/usage/execution-table.tsx` | 수정 |
| `web/src/components/agent/agent-introduction-section.tsx` | 수정 |
| `web/src/components/use-cases/use-case-list.tsx` | 수정 |
| `web/src/components/chat/pending-queue.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/workspace/workspace-entry-list.tsx` | 수정 |
| `web/test/browser/color.ts` | 수정 (readDrawnPair) |
| `web/test/browser/model-choice.spec.ts` | 수정 (고른 줄 대비) |
| `web/test/browser/design-tokens.spec.ts` | 수정 |
