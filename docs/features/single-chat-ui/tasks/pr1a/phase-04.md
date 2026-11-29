# Phase 04. 화면이 옮긴 줄, 알림 줄, 조용한 예약 turn 을 그린다

**Execution profile**: standard

## 목표

기본 대화 화면이 옮긴 줄을 첫 줄과 「펼쳐 보기」 로, 알림 줄을 갈 곳 링크와 함께, 알릴 것 없이 끝난 예약 turn 을 한 줄로 접어 그린다. 작업 화면에서 대화 방식 칸을 뺀다.

**범위 외**: 할 일 카드와 옆 패널(PR1a2), 화면 틀과 알림 갈 곳 바꾸기(PR1b).

## 컨텍스트

**요구사항**: REQ4, REQ13

**근거 문서**: `docs/features/single-chat-ui/design.md` 의 「사람이 없을 때 생긴 결과의 자리」 와 「할 일과 알림의 새 자리」

- 대화방 요약 줄은 `web/src/lib/room.ts` 가 첫 줄 글로 알아보고 접어 그린다. 옮긴 줄도 같은 방식으로 머리 `[옮긴 결과]` 로 알아본다.
- 알림의 갈 곳 해석은 `web/src/lib/notification.ts` 의 `notificationHref` 다.
- 작업 화면의 대화 방식 칸은 `web/src/components/task/task-form.tsx` 와 `web/src/lib/task.ts` 다.
- 다시 생성 단추와 질문·답 묶음은 `web/src/components/chat/visible-turns.ts`, `message-list.tsx` 가, 답장으로 집기는 `web/src/lib/reply.ts` 가 정한다. 끼어든 줄을 묶음 머리와 마지막 답 판정에서 뺀다.

## 작업 항목

### 1. `web/src/lib/room.ts` 와 메시지 그리기

- 옮긴 줄 판정(`transferredLine`)과 첫 줄, 본문을 나누는 함수. 메시지 목록이 요약 줄처럼 접어 그린다.
- 조용한 예약 turn 묶음 판정(`silentScheduledRuns`): 「예약 작업 「이름」 을 시작했어요」 알림 줄, 그 뒤 사용자 지시, 답이 `[SILENT]` 인 묶음을 「예약 작업 「이름」 · 알릴 것이 없어 조용히 끝났어요」 한 줄로 접는다.
- 메시지 응답의 `notice` 가 있는 알림 줄에 `notificationHref` 링크를 붙인다.

### 2. 작업 화면

- 작업 만들기·고치기 폼에서 대화 방식 칸을 뺀다.

### 3. 테스트

- `test/repo/room-notice.test.ts`: 옮긴 줄의 머리가 backend 의 `RoomLines` 와 같음, 옮긴 줄 판정과 나누기, 조용한 예약 turn 묶음 판정.
- 브라우저 테스트(`web/test/browser/` 의 대화 화면 spec): 옮긴 줄의 첫 줄과 펼치기, 알림 줄 링크, 접힌 조용한 예약 turn.

## 검증

```bash
cd web && pnpm lint && pnpm typecheck && pnpm test:node
node --test test/repo/room-notice.test.ts
cd web && pnpm test:browser room-results agent-team-room chat-reply tasks
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `test/repo/room-notice.test.ts` | 수정 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/message-types.ts` | 수정 |
| `web/src/components/chat/system-message.tsx` | 수정 |
| `web/src/components/chat/use-conversation-history.ts` | 수정 |
| `web/src/components/chat/visible-turns.ts` | 수정 |
| `web/src/components/task/task-form.tsx` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `web/src/lib/reply.ts` | 수정 |
| `web/src/lib/room.ts` | 수정 |
| `web/src/lib/task.ts` | 수정 |
| `web/test/browser/room-results.spec.ts` | 신규 |
