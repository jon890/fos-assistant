# Phase 04. 웹 카드 단추와 "다시 요청", 기능 README

**Execution profile**: standard

## 목표

승인 카드의 단추와 "다시 요청" 이 웹 서버 라우트를 거쳐 `login/action`, `login/retry` 를 부르고, 받은 상태로 카드를 다시 그린다. 기능 README 를 지금 동작으로 고친다.

**범위 외**: 서버 동작(phase 03).

## 컨텍스트

**요구사항**: REQ18, REQ19

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR6 카드 단추와 누르기", "PR6 다시 요청".

- 본문 없는 단계 라우트는 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts` 다. `action` 만 본문을 받게 넓힌다. 출처 확인(`rejectCrossOrigin`)과 오류 넘기기(`loginFailure`)는 그대로 쓴다.
- 클라이언트 호출은 `web/src/lib/handoff-login.ts` 의 `callLoginStep` 이다(rule-55).

## 의도 메모

- 라우트는 `action` 본문을 1KB 까지만 읽고 JSON 의 `action` 이 `LOGIN_ACTION_ID_PATTERN` 에 맞을 때만 `{action}` 하나로 다시 만들어 넘긴다. 다른 칸은 넘기지 않는다.
- 누르는 동안과 다시 요청하는 동안은 카드의 단추를 막아 두 번 보내지 않는다. 서버의 10초 간격 규칙이 남은 경합을 막는다.

## 작업 항목

### 1. `web/src/lib/handoff-login.ts`

`LOGIN_STEPS` 에 `"action"`, `"retry"` 를 더하고 `LOGIN_ACTION_BODY_LIMIT = 1024` 를 둔다. `callLoginStep(conversationId, handoffId, step, body?)` 가 `action` 일 때 JSON 본문을 보낸다.

### 2. `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts`

`action` 이면 본문을 상한까지 읽어(넘으면 400, 지금 `login/route.ts` 안의 `readLimited` 를 `web/src/lib/handoff-login-route.ts` 로 옮겨 두 라우트가 함께 쓴다) JSON 으로 풀고 `action` 을 검사한 뒤 `{action}` 을 `callControlPlane` 의 JSON 본문으로 넘긴다. 다른 단계는 지금처럼 본문 없이 넘긴다.

### 3. `web/src/components/chat/use-login-card.ts` 와 `web/src/components/chat/login-card.tsx`

`pressApproval(id)` 와 `retryApproval()` 을 더한다. 보내는 동안 `sending` 을 참으로 두고, 결과를 `accept(state, true)` 로 받으며 실패하면 오류 문구를 보인다. `ApprovalPanel` 의 `onAction`, `onRetry` 에 연결하고 `busy` 는 `sending` 이다. 다시 요청이 칸을 돌려주면 지금 칸 카드가 된다.

### 4. `docs/features/browser/in-chat-login/README.md`

"요구" 의 휴대폰 승인 줄을 지금 동작(승인 화면이면 안내, 남은 시간, 단추와 시간 지남의 "다시 요청", 원격 화면은 "화면 보기" 로만)으로 고치고, "카드로 넣는 로그인" 아래에 승인 카드 절(판정 원본은 설계의 "PR6 승인 화면 읽기", "PR6 카드 단추와 누르기", "PR6 다시 요청")과 API 표의 `login/action`, `login/retry` 줄, 진행 기록 수명(값 10분, 탭과 잠금은 마지막 요청부터 10분)을 더한다.

### 5. 테스트

- `web/test/browser/login-card.spec.ts` 수정: 단추 "다른 방법으로 인증" 을 누르면 `login/action` 에 `{action: id}` 를 보내고 돌아온 `CODE` 상태로 인증번호 칸이 보인다. 시간이 지난 카드의 "다시 요청" 이 `login/retry` 를 한 번 부르고 돌아온 새 `approval` 을 보인다. 누르는 동안 단추가 막혀 두 번 눌러도 요청은 하나다.
- `web/test/unit/handoff-login.test.ts` 수정: `LOGIN_STEPS` 에 `action`, `retry` 가 있다.
- `web/test/node/handoff-login-route.test.ts` 수정: `action` 라우트가 `{action}` 만 넘기고 다른 칸은 버린다. 맞지 않는 번호, JSON 이 아닌 본문, 1KB 넘는 본문은 400 이고 Control Plane 을 부르지 않는다. 다른 출처는 막힌다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm format:check
cd web && node --test test/node/handoff-login-route.test.ts test/unit/handoff-login.test.ts
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/login-card.spec.ts
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser:pure test/browser/login-screen-script.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/[step]/route.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts` | 수정 |
| `web/src/lib/handoff-login-route.ts` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/src/components/chat/approval-panel.tsx` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/node/handoff-login-route.test.ts` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
