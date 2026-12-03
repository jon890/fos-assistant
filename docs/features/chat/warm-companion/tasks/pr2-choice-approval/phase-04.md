# Phase 04. 같은 크기 두 단추, 행동 이름, 구매 요약

**Execution profile**: standard

## 목표

승인 카드와 원고 저장 카드, 맡긴 일 그만두기 확인 창의 단추를 같은 높이와 폭의 두 칸(거절 왼쪽, 승인 오른쪽)으로 바꾸고, 승인 단추 글을 `approveLabel(action)` 이 고르며, 구매 요약을 큰 상품 이름과 예상 합계, "결제는 직접 해 주세요" 초록 띠로 다시 그린다.

**범위 외**: 대화 밖 확인 창(`components/ui/alert-dialog` 공용 부품). 플러그인이 단추 글을 선언하는 칸(설계 DECISION6).

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/chat/warm-companion/spec.md` 의 "확인과 승인 단추의 고르는 기준" 과 REQ6, `docs/features/chat/warm-companion/design.md` 의 "승인 단추 묶음(PR2)"

- 승인 카드 `web/src/components/chat/approval-card.tsx` 의 단추 줄은 지금 승인, 거절, 대화 허락, 묻지 않기가 한 줄로 흐른다. `approvalBlocked(action)`(`financial-summary.tsx`)이 참이면 승인 단추가 없다.
- 승인 줄 타입은 `web/src/lib/connector-action.ts` 의 `ConnectorAction` 이다. 구매는 `checkout`, 금융은 `financial`(`operation` 은 `CREATE`/`CANCEL`, `side` 는 `BUY`/`SELL`), 플러그인 카드는 `display` 칸이다.
- **설계와 다른 점**: 설계 표의 "주문 상한 변경 요약(`limitChange`)" 칸은 지금 승인 줄 응답에 없다. 새 응답 칸을 만들지 않는다는 설계에 따라 그 줄은 빼고, 이 phase 가 설계 표에서 그 줄을 지운다.
- 단추 높이는 `Button` 에 `className="min-h-11"` 로 44px 를 준다.

## 의도 메모

- 거절 글은 "그만두기" 다. 승인 단추를 넓히면 손이 승인 쪽으로 쏠리므로 두 칸은 `grid grid-cols-2 gap-2` 로 같은 폭이다.
- 초록 띠는 `CheckoutSummaryView` 에만 둔다. 금융 승인에는 붙지 않는다.
- 맡긴 일 그만두기 확인 창은 글("취소", "그만두기")은 두고 바닥 줄에만 `grid grid-cols-2` 를 준다.

## 작업 항목

### 1. `web/src/lib/connector-action.ts` 의 `approveLabel(action)`

`checkout` 이 있으면 "주문서까지 채우기", `financial.operation` 이 `CREATE` 이고 `side` 가 `BUY` 면 "매수 주문 넣기", `SELL` 이면 "매도 주문 넣기", `CANCEL` 이면 "주문 취소하기", 그 밖(`display` 만 있음 포함) "승인".

### 2. `web/test/unit/connector-action.test.ts`

위 여섯 줄을 하나씩 확인한다(구매, 매수, 매도, 취소, 플러그인 카드, 그 밖).

### 3. `web/src/components/chat/approval-card.tsx`

- `PENDING` 이면 `grid grid-cols-2 gap-2` 줄에 왼쪽 "그만두기"(`variant="outline"`, `data-testid="approval-reject"`), 오른쪽 `approveLabel(action)` 단추(`data-testid="approval-approve"`). 막힌 줄은 "그만두기" 하나가 `col-span-2`.
- "이 대화에서 계속 허용 (24시간)" 과 `GrantMenu` 는 그 아래 줄에 지금처럼 `variant="ghost"` 로 두고 `min-h-11` 을 준다.

### 4. `web/src/components/chat/checkout-summary.tsx`

맨 위에 상품 이름(`text-base font-semibold`, `data-testid="approval-checkout-title"`)과 예상 합계(`text-2xl font-bold tabular-nums`, `data-testid="approval-checkout-total"`), 그 아래 작은 `dl` 에 판매처, 옵션, 수량, 상품 금액, 배송비(`approval-checkout-shipping` 유지). 결제 안내 문단은 `<Notice variant="success" data-testid="approval-checkout-band">`(rule-56 "안내는 Notice". 성공색 바탕과 체크 아이콘을 이미 준다) 안에 아이콘과 굵은 "결제는 직접 해 주세요" 뒤 지금 문장으로 옮긴다.

### 5. 원고 저장, 묶음, 그만두기 확인 창

- `web/src/components/chat/content-draft-save-card.tsx`: 단추 줄을 같은 두 칸으로, 왼쪽 "그만두기"(`content-draft-reject`), 오른쪽 "승인"(`content-draft-approve`). 원고를 못 읽으면 "그만두기" 가 `col-span-2`.
- `web/src/components/chat/approval-group.tsx`: 머리의 접기 단추와 "N건 모두 승인" 에 `min-h-11` 만 준다.
- `web/src/components/chat/task-card-menu.tsx`: `AlertDialogFooter` 에 `className="grid grid-cols-2 gap-2"` 를 주고 두 단추에 `min-h-11` 을 준다.

### 6. 바뀐 글을 쓰는 안내와 기존 테스트

막힌 카드에 뜨는 안내도 단추 글에 맞춘다. `approval-card.tsx` 의 `HiddenArgsNotice` 는 "거절한 뒤" 를 "그만둔 뒤" 로, `financial-summary.tsx` 의 요약을 못 연 안내는 "거절만 할 수 있어요" 를 "그만두기만 할 수 있어요" 로 바꾸고 `approval-card.spec.ts` 의 같은 글 단언을 고친다.


승인 카드 단추를 글로 찾는 기존 테스트는 `web/test/browser/approval-card.spec.ts` 안에만 있다(2026-12-03 `git grep` 확인. 다른 spec 의 "거절" 은 할 일 제안과 기억 제안 카드다). 그 파일 안에서 "거절" 과 "승인" 글로 찾는 곳을 새 글로 고친다.

### 7. `web/test/browser/approval-card.spec.ts` 에 360px 테스트

- 구매 카드: 큰 상품 이름과 합계, 초록 띠의 "결제는 직접 해 주세요", "그만두기" 와 "주문서까지 채우기" 단추의 경계 상자 높이와 폭이 같고(1px 이내) 높이 44px 이상, 거절이 왼쪽.
- 금융 매수 카드: 띠가 없고 승인 단추가 "매수 주문 넣기".
- 글을 정하지 않은 일반 줄: "그만두기" 와 "승인". 계속 허용과 묻지 않기 단추가 두 단추 아래에 남는다.
- 막힌 줄(가려진 인자): "그만두기" 하나의 폭이 카드 안 폭과 같다.

- 스크린샷: 구매 카드를 360px 와 1280px, 라이트와 다크로 `testInfo.outputPath("warm-approval-checkout-<폭>-<밝기>.png")` 에 남긴다.

### 8. `web/test/browser/task-card.spec.ts` 와 `web/test/browser/content-snapshot-save.spec.ts`

원고 저장 카드의 준비는 `content-snapshot-save.spec.ts` 에 있다. "사용자가 거절하면" 테스트에 "그만두기" 가 왼쪽, "승인" 이 오른쪽이고 폭이 같으며 44px 이상이라는 단언을 더한다.


그만두기 확인 창("이 일을 그만둘까요?")을 여는 기존 테스트에 두 단추의 경계 상자 폭이 같다(1px 이내)는 단언을 더한다.

### 9. 문서

- `docs/features/connectors/connector-policy/README.md`: 승인 카드 표의 단추 글("거절" 을 "그만두기" 로, 승인 단추 글은 `approveLabel` 이 고른다)과 두 칸 배치.
- `docs/features/connectors/naver-shopping/README.md`: "주문서까지 가 보기" 1단계의 카드 문장에 큰 상품 이름과 합계, 초록 띠, "주문서까지 채우기" 단추를 반영한다.
- `docs/features/chat/warm-companion/design.md`: 승인 단추 글 표에서 `limitChange` 줄을 지우고, 주문 상한 변경 줄은 응답에 따로 오는 요약이 없어 "승인" 이라고 적는다. 검증 전략 REQ6 의 "일곱 줄" 을 "표의 줄" 로 고친다.
- `docs/features/chat/warm-companion/README.md`: `covers:` 줄에 고친 부품을 더하고 "선택 카드와 승인 단추 묶음(PR2)" 를 구현 전 목록에서 빼고 지금 동작 한 문단으로 옮긴다.

## 검증

```bash
cd web && node --test test/unit/connector-action.test.ts test/unit/ask.test.ts
cd web && pnpm typecheck && pnpm lint && pnpm format:check
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/approval-card.spec.ts test/browser/ask-card.spec.ts test/browser/task-card.spec.ts test/browser/content-snapshot-save.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connector-action.ts` | 수정 |
| `web/test/unit/connector-action.test.ts` | 수정 |
| `web/src/components/chat/approval-card.tsx` | 수정 |
| `web/src/components/chat/checkout-summary.tsx` | 수정 |
| `web/src/components/chat/financial-summary.tsx` | 수정 |
| `web/src/components/chat/content-draft-save-card.tsx` | 수정 |
| `web/src/components/chat/approval-group.tsx` | 수정 |
| `web/src/components/chat/task-card-menu.tsx` | 수정 |
| `web/test/browser/approval-card.spec.ts` | 수정 |
| `web/test/browser/task-card.spec.ts` | 수정 (그만두기 확인 창의 두 단추 폭) |
| `web/test/browser/content-snapshot-save.spec.ts` | 수정 (원고 저장 카드의 단추 순서와 폭) |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
| `docs/features/chat/warm-companion/design.md` | 수정 |
| `docs/features/chat/warm-companion/README.md` | 수정 |
