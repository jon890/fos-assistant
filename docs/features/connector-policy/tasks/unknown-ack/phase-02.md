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
- 손댈 웹 파일이 모두 파일 길이 상한(400줄)에 닿아 있다(`approval-card.tsx` 396, `approval-list.tsx` 399, `content-draft-save-card.tsx` 395, `connector-action.ts` 395). 단추와 요청, 오류 표시는 새 파일 `web/src/components/chat/unknown-acknowledge.tsx` 의 `UnknownAcknowledge` 하나에 두고 두 카드가 같이 쓴다. `approval-list.tsx` 는 먼저 `useBulkApproval` 을 `approval-bulk.ts` 로, 원고 카드는 미리보기 부품을 `content-draft-snapshot-view.tsx` 로 옮기는 이동만 한 커밋을 이 phase 커밋 앞에 따로 만든다(이 표에 넣지 않는다).
- 확인하지 않은 원고 `UNKNOWN`(승인 줄 상태 기준)은 `finished` 에서 뺀다(DECISION12). job 만 있는 카드는 승인 줄 상태를 몰라 지금처럼 접는다.

## 작업 항목

### 1. `web/src/lib/connector-action.ts`, `web/src/components/chat/unknown-acknowledge.tsx`

`ConnectorAction` 에 `acknowledgedAt?: string | null` 을 더한다. 확인 요청은 `callConnectorApi` 로 새 컴포넌트 파일에서 보낸다. 컴포넌트는 안내 글(경고), 「확인했어요」 단추, 실패 오류를 그리고 성공하면 `onChanged(응답)`, 실패하면 오류를 보이고 `onChanged(null)` 을 부른다.

### 2. `web/src/lib/connector-action-route.ts`, `web/src/app/api/connector-actions/[actionId]/acknowledge/route.ts`

정제에 `acknowledgedAt` 을 더하고 새 라우트를 만든다.

### 3. `web/src/components/chat/approval-card.tsx`

`UNKNOWN` 이고 확인하지 않은 줄의 블록을 `UnknownAcknowledge` 로 바꿔 안내 글을 DECISION7 로 하고 「닫기」(`approval-dismiss`) 대신 「확인했어요」(`approval-acknowledge`)를 둔다. 보내는 동안 막고, 실패하면 오류를 보이고 다시 읽는다(`send` 의 처리와 같다).

### 4. `web/src/components/chat/content-draft-save-card.tsx`

`action` 에 `acknowledgedAt` 을 받는다. 승인 줄이 `UNKNOWN` 이고 확인하지 않았으면 「닫기」 대신 「확인했어요」(`content-draft-acknowledge`)를 두고, job 이 `UNKNOWN` 이면 안내 글을 DECISION7 의 원고 문구로 한다. job 이 뒤늦게 끝났으면 그 결과 글을 그대로 둔다(DECISION15). 확인한 원고 줄과 job 만 있는 카드는 지금처럼 끝난 저장으로 보인다(DECISION9). 성공하면 그 화면에서 카드를 닫는다(`onDismiss`).

### 5. `web/src/components/chat/approval-list.tsx`

이동 커밋 뒤에 `all` 에서 `acknowledgedAt` 이 찬 일반 줄(원고 요약이 없는 줄)을 뺀다. 원고 줄은 남기고, 승인 줄이 `UNKNOWN` 이고 확인하지 않은 원고 줄은 접지 않는다(DECISION12).

### 6. 테스트

- `web/test/node/connector-action-route.test.ts`: `acknowledgedAt` 이 옮겨지고 모양이 틀리면 `null` 이다.
- `web/test/browser/approval-card.spec.ts`: 지금의 「실행했는지 모르는 줄은 … 닫을 수 있다」 테스트(`approval-dismiss` 를 누른다)를 바꾼다. `UNKNOWN` 카드에 DECISION7 문구와 「확인했어요」 가 있고 「닫기」 가 없으며, 누르면 확인 요청을 보내고 카드가 사라진다. 확인한 줄은 처음부터 그려지지 않는다.
- `web/test/browser/content-snapshot-save.spec.ts`: 지금의 `UNKNOWN` 원고 테스트(접혀 있다가 펼치면 옛 문구)를 바꾼다. 확인하지 않은 `UNKNOWN` 원고 카드는 접히지 않고 DECISION7 문구와 「확인했어요」 가 있으며 「닫기」 가 없다. 확인한 원고 줄은 「끝난 저장 N건」 뒤에 단추 없이 접힌다.

### 7. 문서

- `docs/features/connector-policy.md` 「화면」 표의 `UNKNOWN` 줄과 상태 표의 `UNKNOWN` 줄.
- `docs/features/single-chat-ui/design.md` 의 「위 막대 한 줄(PR1)」 셈과 그만두기 4번의 `UNKNOWN` 설명.
- `docs/features/mobile-default-chat/design.md` 의 「확인 필요」 줄과 카드에 딸린 승인 카드 목록 줄.
- 구현이 끝나면 이 계획 폴더 `docs/features/connector-policy/tasks/unknown-ack/` 를 지운다(AGENTS.md 「tasks 는 구현 문서만 담는다」).
- `backend/docs/data-schema.md` 의 `connector_action` 칸 설명에 `acknowledged_at`.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && node --test test/node/connector-action-route.test.ts
cd web && pnpm exec playwright test --config test/browser/playwright.config.ts test/browser/approval-card.spec.ts test/browser/content-snapshot-save.spec.ts
cd web && pnpm format:check
node scripts/checks/check-file-length.mjs
node --test test/repo/doc-links.test.ts test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/connector-action.ts` | 수정 |
| `web/src/components/chat/unknown-acknowledge.tsx` | 신규 |
| `web/src/lib/connector-action-acknowledge.ts` | 신규 |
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
| `docs/privacy.md` | 수정 |
