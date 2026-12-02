# Phase 02. 웹 카드가 승인 안내와 줄어드는 남은 시간, 시간 지남을 보이고 5분 자동 원격 화면을 없앤다

**Execution profile**: standard

## 목표

카드 응답의 `approval` 을 받아 "휴대폰에서 승인해 주세요" 아래에 안내 글, 1초마다 줄어드는 남은 시간, 승인 패널 단추를 그린다. 남은 시간이 0 이거나 `expired` 면 "시간이 지났어요" 를 보인다. 5분이 지나도 원격 화면을 저절로 열지 않는다.

**범위 외**: 카드 단추와 "다시 요청" 을 누를 때의 요청(미룬 phase 04). 누를 수 없는 단추를 보이지 않도록 `ApprovalPanel` 은 `onAction`, `onRetry` 를 받을 때만 단추를 그린다.

## 컨텍스트

**요구사항**: REQ18, REQ19

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 REQ18, REQ19, `docs/features/browser/in-chat-login/design.md` 의 "PR6 승인 화면 읽기" 의 응답과 카드.

- 응답 검사는 `web/src/lib/handoff-login.ts` 의 `safeLoginCardState` 다. 모르는 칸을 버리므로 `approval` 을 받아들이게 고쳐야 카드가 승인 칸을 받는다.
- 카드 상태와 2초 다시 읽기는 `web/src/components/chat/use-login-card.ts`, 그림은 `web/src/components/chat/login-card.tsx`(264줄) 다. 승인 부분은 새 파일로 뺀다.
- 화면 문구는 해요체와 제품 용어(rule-58), 외부 글은 글자 그대로(rule-57 보다 좁게 Markdown 해석 없음)다.

## 의도 메모

- 남은 시간은 받은 시각에 `remaining` 초를 더한 끝 시각으로 두고, 다음 읽기에 `remaining` 이 없으면 앞 끝 시각을 그대로 쓴다. 새 값이 오면 그 값으로 맞춘다.
- `approval` 이 없으면 지금 카드("휴대폰에서 승인해 주세요", "로그인을 마쳤어요", "화면 보기")가 그대로다(스펙 DECISION62).
- 시간이 지난 카드는 "로그인을 마쳤어요" 를 숨긴다. 서버가 같은 호스트에서 승인 화면이 사라진 것을 보면 `approval` 이 없어져 지금 카드로 돌아간다.

## 작업 항목

### 1. `web/src/lib/handoff-login.ts`

- `export type LoginApprovalAction = { id: string; label: string; resend: boolean }`, `export type LoginApproval = { guide: string[]; remaining: number | null; expired: boolean; actions: LoginApprovalAction[] }`.
- `LoginCardState` 에 `approval: LoginApproval | null` 을 더한다. `safeLoginCardState` 는 `approval` 이 없거나 null 이면 null, 있으면 모양을 본다: `guide` 는 문자열 3개 이하 각 100자 이하, `remaining` 은 null 이나 0~1800 정수, `expired` 는 boolean, `actions` 는 4개 이하이고 `id` 는 `/^[0-9a-f]{8,64}$/`, `label` 은 30자 이하 문자열, `resend` 는 boolean. 어긋나면 상태 전체가 null(지금 규칙과 같다).
- `export const LOGIN_ACTION_ID_PATTERN` 을 둔다(phase 04 의 라우트가 쓴다).

### 2. `web/src/components/chat/use-login-card.ts`

- `SETTLED_LIMIT_MS` 와 그 자동 원격 화면 열기를 지운다. `settledSince` 도 쓰지 않으면 지운다.
- `approvalDeadline` 을 둔다(`accept` 에서 `approval.remaining` 이 있으면 `Date.now() + remaining * 1000`, `approval` 이 null 이면 null, `remaining` 만 없으면 그대로).
- `approval` 이 있는 동안 1초 간격 시각(`now`)을 갱신해 `remainingSeconds` 와 `expired`(`approval.expired` 이거나 끝 시각이 지남)를 돌려준다.

### 3. `web/src/components/chat/approval-panel.tsx` 신규

`ApprovalPanel({ approval, remainingSeconds, expired, busy, onAction, onRetry })`. 안내 글은 `<p>` 에 글자 그대로, 남은 시간은 "남은 시간 4:59" 로(`data-testid="login-approval-remaining"`, 1초마다 읽어 주지 않게 `aria-live` 를 두지 않는다), 단추는 `Button size="sm" variant="outline"`. `expired` 면 안내 대신 "시간이 지났어요" 와 "다시 요청" 단추. 이 phase 에서는 `onAction`, `onRetry` 를 받지 않는 부모가 `busy` 를 참으로 넘겨 단추를 막는다.

### 4. `web/src/components/chat/login-card.tsx`

`LoginForm` 의 `settled` 이고 `state.approval` 이 있으면 단계 문구 아래에 `ApprovalPanel` 을 그리고, `expired` 면 "로그인을 마쳤어요" 단추와 그 단추를 가리키는 단계 문구(`loginCardText` 의 SETTLED 문구)를 숨긴다. 시간 지남은 `ApprovalPanel` 의 "시간이 지났어요" 가 알린다.

### 5. 테스트

- `web/test/browser/login-card.spec.ts` 수정: "휴대폰 승인을 5분 넘게 기다리면 그 자리에 화면을 연다" 를 "5분이 지나도 원격 화면을 열지 않는다" 로 바꾼다. 새 사례: `approval` 이 있는 `SETTLED` 카드에 안내 글, "남은 시간 4:59" 가 보이고 `page.clock` 으로 1초 뒤 "4:58" 이 되며 단추 "다른 방법으로 인증" 이 보인다. 첫 응답이 `remaining: 2` 이고 그 뒤 다시 읽기의 응답은 `remaining: null`(앞 끝 시각을 그대로 쓴다)인 대역에서 시계를 3초 넘기면 "시간이 지났어요" 와 "다시 요청" 이 보이고 "로그인을 마쳤어요" 와 그 단계 문구가 없다. `approval` 이 null 이면 지금 카드다. 안내 글에 `<b>x</b>` 나 `**x**` 를 넣어도 글자 그대로 보인다.
- `web/test/unit/handoff-login.test.ts` 수정: `safeLoginCardState` 가 `approval` 을 받아들이고, `guide` 4개, `remaining` 1801, `id` 의 대문자나 짧은 값이면 null 이다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm format:check
cd web && node --test test/unit/handoff-login.test.ts
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/login-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `web/src/components/chat/approval-panel.tsx` | 신규 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
