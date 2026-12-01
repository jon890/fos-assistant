# Phase 02. 웹 카드의 「확인했어요」 와 문서

**Execution profile**: standard

## 목표

일반 승인 카드와 원고 저장 카드에 「확인했어요」 를 두고, 확인한 줄을 승인 목록과 수에서 뺀다. 기능 문서를 지금 동작에 맞춘다.

**범위 외**: 서버(phase 01).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3

**근거 문서**: `docs/features/connector-policy/spec.md` 의 DECISION7, DECISION8, DECISION9, DECISION12, DECISION13

- 서버 라우트는 거절 라우트(`web/src/app/api/connector-actions/[actionId]/reject/route.ts`)와 같은 모양이다.
- 응답 정제 `web/src/lib/connector-action-route.ts` 의 `safeAction` 은 허용 목록이다. `acknowledgedAt` 을 문자열이나 `null` 로만 옮긴다.
- 「다른 대화에서 기다리는 것」 절(`elsewhere-section.tsx`)과 맡긴 일 카드는 같은 `useApprovalList` 와 `ApprovalCard` 를 쓰므로 따로 고치지 않는다.

## 의도 메모

- 확인한 원고 카드는 `seen` 에 남아 job 만 있는 카드로 되살아나지 않는다(DECISION13). 확인한 줄은 `all` 에서 뺀다.
- 손댈 웹 파일이 모두 파일 길이 상한(400줄)에 닿아 있다(`approval-card.tsx` 396, `approval-list.tsx` 399, `content-draft-save-card.tsx` 395, `connector-action.ts` 395). 단추와 요청, 오류 표시는 새 파일 `web/src/components/chat/unknown-acknowledge.tsx` 의 `UnknownAcknowledge` 하나에 두고 두 카드가 같이 쓴다. `approval-list.tsx` 는 먼저 `useBulkApproval` 을 `web/src/components/chat/approval-bulk.ts` 로 옮기는 이동만 한 커밋을 따로 만든다.
- 확인하지 않은 원고 `UNKNOWN`(승인 줄 상태 기준)은 `finished` 에서 뺀다(DECISION12). job 만 있는 카드는 승인 줄 상태를 몰라 지금처럼 접는다.

## 작업 항목

### 1. `web/src/lib/connector-action.ts`, `web/src/components/chat/unknown-acknowledge.tsx`

`ConnectorAction` 에 `acknowledgedAt?: string | null` 을 더한다. 확인 요청은 `callConnectorApi` 로 새 컴포넌트 파일에서 보낸다. 컴포넌트는 안내 글(경고), 「확인했어요」 단추, 실패 오류를 그리고 성공하면 `onChanged(응답)`, 실패하면 오류를 보이고 `onChanged(null)` 을 부른다.

### 2. `web/src/lib/connector-action-route.ts`, `web/src/app/api/connector-actions/[actionId]/acknowledge/route.ts`

정제에 `acknowledgedAt` 을 더하고 새 라우트를 만든다.

### 3. `web/src/components/chat/approval-card.tsx`

`UNKNOWN` 블록의 안내 글을 DECISION7 로 바꾸고 「닫기」(`approval-dismiss`) 대신 「확인했어요」(`approval-acknowledge`)를 둔다. 보내는 동안 막고, 실패하면 오류를 보이고 다시 읽는다(`send` 의 처리와 같다).

### 4. `web/src/components/chat/content-draft-save-card.tsx`

승인 줄 상태가 `UNKNOWN` 이면 안내 글을 DECISION7 의 원고 문구로, 「닫기」 를 「확인했어요」(`content-draft-acknowledge`)로 바꾼다.

### 5. `web/src/components/chat/approval-list.tsx`

이동 커밋 뒤에 `all` 에서 `acknowledgedAt` 이 찬 줄을 뺀다. `finished` 가 승인 줄이 `UNKNOWN` 이고 확인하지 않은 원고 줄을 끝난 것으로 보지 않게 한다.

### 6. 테스트

- `web/test/node/connector-action-route.test.ts`: `acknowledgedAt` 이 옮겨지고 모양이 틀리면 `null` 이다.
- `web/test/browser/approval-card.spec.ts`: `UNKNOWN` 카드의 「확인했어요」 가 확인 요청을 보내고 카드가 사라진다. 확인한 줄은 처음부터 그려지지 않는다.
- `web/test/browser/content-snapshot-save.spec.ts`: 원고 `UNKNOWN` 카드가 접히지 않고 「확인했어요」 가 있다.

### 7. 문서

- `docs/features/connector-policy.md` 「화면」 표의 `UNKNOWN` 줄과 상태 표의 `UNKNOWN` 줄.
- `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」 셈과 그만두기 4번의 `UNKNOWN` 설명.
- `docs/features/mobile-default-chat/design.md` 의 「확인 필요」 줄.
- `backend/docs/data-schema.md` 의 `connector_action` 칸 설명에 `acknowledged_at`.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && node --test test/node/connector-action-route.test.ts
cd web && pnpm exec playwright test --config test/browser/playwright.config.ts test/browser/approval-card.spec.ts test/browser/content-snapshot-save.spec.ts
node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connector-action.ts` | 수정 |
| `web/src/components/chat/unknown-acknowledge.tsx` | 신규 |
| `web/src/components/chat/approval-bulk.ts` | 신규 (이동) |
| `web/src/lib/connector-action-route.ts` | 수정 |
| `web/src/app/api/connector-actions/[actionId]/acknowledge/route.ts` | 신규 |
| `web/src/components/chat/approval-card.tsx` | 수정 |
| `web/src/components/chat/content-draft-save-card.tsx` | 수정 |
| `web/src/components/chat/approval-list.tsx` | 수정 |
| `web/test/node/connector-action-route.test.ts` | 수정 |
| `web/test/browser/approval-card.spec.ts` | 수정 |
| `web/test/browser/content-snapshot-save.spec.ts` | 수정 |
| `docs/features/connector-policy.md` | 수정 |
| `docs/features/single-chat-ui/design.md` | 수정 |
| `docs/features/mobile-default-chat/design.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
