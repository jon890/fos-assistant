# Phase 04. 대화의 기다림 글, 돌려주기, 승인 줄 서기, 열어 둔 탭(웹)

**Execution profile**: standard

## 목표

설계 "PR2 화면과 API" 화면 표의 대화 쪽 줄을 그린다.

**범위 외**: 띠와 보기 전용(phase 3), 서버(phase 1, 2).

## 컨텍스트

**요구사항**: REQ4, REQ7, REQ8, REQ9, REQ11

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "PR2 화면과 API"

- 작업 과정 줄: `web/src/components/chat/activity/activity-timeline.tsx`. 하위 작업 줄: 카드 부품(`TaskCardProgress` 를 그리는 곳). 넘기기 카드: `handoff-list.tsx`, `web/src/lib/handoff.ts`. 승인 카드: `ActionView` 를 그리는 곳. 브라우저 카드: `browser-card.tsx`, `use-browser-cards.tsx`.

## 의도 메모

- 돌려주기는 모두 `POST /api/v1/browser/give-back` 이다. 멈춘 일의 카드에서는 `handoffId` 를 함께 보낸다.
- 열어 둔 탭 카드는 옆 패널 화면을 `startTab` 으로 연다. 첫 탭 목록에 없으면 "탭이 닫혔어요".

## 작업 항목

### 1. 진행 중 작업 과정의 `browser_turn_wait` 줄: `detailKind` 가 `browser_human` 이면 "브라우저를 돌려주시면 이어 할게요" 와 "돌려주기". `browser_other`, `browser_gave_up` 은 서버 글(`detail`) 그대로다.
### 2. 하위 작업 줄: `progress.browserWait.reason` 이 `HUMAN` 이면 같은 글과 단추.
### 3. `HUMAN_BROWSER` 카드 단추를 "돌려주기" 로, give-back 에 카드 번호.

웹 라우트 `web/src/app/api/browser/give-back/route.ts` 가 본문(`handoffId`)을 Control Plane 에 넘기고 `web/src/lib/browser-api.ts` 의 `giveBackBrowser(handoffId?)` 가 보낸다. 계약 `GiveBackRequest` 는 PR1 에서 더했다.
### 4. 승인 카드의 `browserQueue` 글.
### 5. 열어 둔 탭 카드와 닫힌 탭 표시.
### 6. 단위 테스트와 `handoff-card.spec.ts`, `browser-card.spec.ts`.

## 검증

```bash
cd web && pnpm typecheck && pnpm test:node && pnpm lint
cd web && pnpm test:browser handoff-card.spec.ts browser-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/activity/activity-timeline.tsx` | 수정 |
| `web/src/components/chat/handoff-list.tsx` | 수정 |
| `web/src/lib/handoff.ts` | 수정 |
| `web/src/components/chat/browser-card.tsx` | 수정 |
| `web/src/components/chat/use-browser-cards.tsx` | 수정 |
| `web/test/browser/handoff-card.spec.ts` | 수정 |
| `web/test/browser/browser-card.spec.ts` | 수정 |
| `web/test/unit/handoff.test.ts` | 수정 |
| `web/src/app/api/browser/give-back/route.ts` | 수정 |
| `web/src/lib/browser-api.ts` | 수정 |
