# Phase 06. 「지금 볼 것」 과 알림 목록을 지우고 대화 쪽 알림을 기본 대화로 데려가며 문서를 맞춘다

**Execution profile**: standard

## 목표

`/now`, `/notifications` 를 기본 대화로 넘기고 「지금 볼 것」 화면과 알림 목록, 그 단추와 점을 지운다. 대화 쪽 알림과 갈 곳 없는 푸시를 `/` 로 데려간다. 이번 PR 의 문서를 고친다.

**범위 외**: `GET /api/v1/attention` 과 판정 층(design DECISION25).

## Blocked 조건

- PR1a2(할 일 카드와 옆 패널 절)가 main 에 없으면 할 일과 승인 카드의 자리가 없다 → 코디네이터에게 묻고 기다린다. 머지됐으면 main 을 합친 뒤 시작한다.

## 컨텍스트

**요구사항**: REQ4(나머지)

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「할 일과 알림의 새 자리」 의 「알림이 데려가는 곳」, 「지운 것」

- 갈 곳 해석은 `web/src/lib/notification.ts` 의 `notificationHref`, 푸시의 갈 곳 없음은 `web/src/lib/push-open.ts` 의 `NOTIFICATION_LIST_PATH` 다.
- 「지금 볼 것」 은 `app/now/`, `components/now/`, `components/shell/now-*.tsx`, `components/chat/attention-line.tsx`, 알림 목록은 `components/notification/notification-list.tsx` 다. 알림 SSE 구독(`notifications-provider.tsx`)은 남긴다.

## 의도 메모

- `HANDOFF_REQUESTED`, `APPROVAL_REQUESTED` 의 탭 여는 검색어는 `/` 에 붙이고, `/` 가 기본 대화로 넘길 때 옮긴다.
- 「할 일 더하기」 와 할 일 창(`components/now/add-follow-up-button.tsx`, `follow-up-dialog.tsx`)은 PR1a2 가 옆 패널로 옮긴 뒤 지운다. 옮기지 않았으면 남긴다.
- PR1a2 의 `elsewhere` 가 있으면 phase 4 의 확인 필요 수에 더한다.

## 작업 항목

### 1. `notification.ts`, `push-open.ts`, `app/(home)/page.tsx` 의 검색어 옮기기

### 2. `app/now/page.tsx`, `app/notifications/page.tsx` 를 `/` 로 넘긴다. 지울 부품을 지운다

### 3. 문서: `docs/features/app-shell.md`, `web/docs/code-architecture.md`, `docs/features/chat.md`, `docs/features/attention.md`, `docs/features/assistant-hub.md`, `docs/features/memory.md`, `docs/features/mobile-default-chat/spec.md`(DECISION7), `docs/features/single-chat-ui/design.md`(구현 상태)

### 4. 계획서 `docs/features/single-chat-ui/tasks/pr1b/` 를 지운다

### 5. 테스트

- `web/test/node/notification*.test.ts`, `web/test/unit/push-open.test.ts`: 대화 쪽 갈 곳이 `/`, 갈 곳 없음이 `/`.
- 브라우저: `now.spec.ts`, `notifications.spec.ts` 를 지우거나 넘기기 확인으로 줄인다. 나머지 `/now`·`/new` 를 쓰는 spec 을 고친다.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node && pnpm test:unit
scripts/dev/check-local.sh --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/notification.ts` | 수정 |
| `web/src/lib/push-open.ts` | 수정 |
| `web/src/app/now/page.tsx` | 수정 |
| `web/src/app/notifications/page.tsx` | 수정 |
| `web/src/components/now/now-screen.tsx` | 삭제 |
| `web/src/components/shell/now-link.tsx` | 삭제 |
| `web/src/components/chat/attention-line.tsx` | 삭제 |
| `docs/features/app-shell.md` | 수정 |
| `web/docs/code-architecture.md` | 수정 |
| `docs/features/chat.md` | 수정 |
| `docs/features/attention.md` | 수정 |
| `docs/features/assistant-hub.md` | 수정 |
| `docs/features/memory.md` | 수정 |
| `docs/features/mobile-default-chat/spec.md` | 수정 |
| `web/test/unit/push-open.test.ts` | 수정 |
