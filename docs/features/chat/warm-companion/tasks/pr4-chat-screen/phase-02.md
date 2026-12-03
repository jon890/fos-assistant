# Phase 02. 도는 작업 과정을 청록 알약 한 줄로 그린다

**Execution profile**: standard

## 목표

답이 도는 동안 작업 과정의 접힌 줄을 옅은 청록 알약으로 그리고, 누르면 알약 아래 카드 상자에 지금의 펼친 목록을 보인다. 끝나면 지금의 접힌 상자 줄로 돌아간다.

**범위 외**: 끝난 작업 과정의 모양, 작업 과정 패널.

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "대화 화면(PR4)" 표 "작업 과정 한 줄" 행

- `web/src/components/chat/activity/activity-block.tsx`(373줄)의 `RunningLine` 이 도는 줄, `OutcomeIcon` 이 끝난 줄 아이콘이다. 도는지는 `props.mode === "live" && props.state.endedAt === null` 이다.
- 반짝임은 `web/src/app/globals.css` 의 `.activity-shimmer` 이고 줄인 움직임 설정에서 멈춘다.
- 토큰 `pill`, `pill-foreground`, `signal` 은 PR1 이 청록 값으로 넣었다.

## 의도 메모

- 400줄 상한 때문에 `RunningLine` 과 `OutcomeIcon` 을 먼저 새 파일 `activity-line.tsx` 로 옮기는 커밋(이동만)을 나누고, 모양을 바꾸는 커밋을 뒤에 둔다.
- 알약 안 글자는 모두 `pill-foreground` 다. 반짝임은 `pill-foreground` 와 `foreground` 사이를 오가 어느 순간에도 4.5:1 아래로 내려가지 않는다.

## 작업 항목

### 1. `web/src/components/chat/activity/activity-line.tsx` 로 이동

- `RunningLine`, `OutcomeIcon` 을 그대로 옮기고 `activity-block.tsx` 가 import 한다. 동작은 바꾸지 않는다.

### 2. 알약 모양

- `activity-block.tsx`: 도는 동안 바깥 상자의 `rounded-lg border border-border bg-card` 를 빼고, 단추를 `rounded-full bg-pill text-pill-foreground` 로, 펼친 안쪽을 `mt-2 rounded-lg border border-border bg-card` 상자로 그린다(위 테두리 대신). 펼침 화살표도 `text-pill-foreground` 다. 도는지 표시로 `data-pill` 을 단다.
- `RunningLine` 에 `pill` 속성을 두고, 켜면 대상 글과 걸린 시간을 `text-muted-foreground` 대신 상속 글자색으로, 반짝임을 `.activity-shimmer-pill` 로 쓴다.
- `globals.css`: `.activity-shimmer-pill` 을 `--color-pill-foreground` 와 `--color-foreground` 사이 그라데이션으로 더하고, 줄인 움직임 규칙에 함께 넣는다.

### 3. 이 phase 를 검증하는 `web/test/browser/activity-progress.spec.ts`

- 첫 사례("답을 만드는 동안 한 줄이...")에 도는 동안 작업 과정 블록에 `data-pill` 이 있고, 끝난 블록에는 없다는 단언을 더한다. 알약의 바탕과 대비는 phase 04 의 새 spec 이 본다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/activity-progress.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/activity/activity-line.tsx` | 신규 (이동) |
| `web/src/components/chat/activity/activity-block.tsx` | 수정 |
| `web/src/app/globals.css` | 수정 (알약 반짝임) |
| `web/test/browser/activity-progress.spec.ts` | 수정 |
