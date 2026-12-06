# Phase 02. 줄 그만두기와 줄 결과 읽기의 웹 라우트

**Execution profile**: standard

## 목표

화면이 부를 웹 라우트 둘과 API 함수를 만든다. 화면 부품(phase 03)과 커밋을 나눠 라우트의 실패 범위를 줄인다.

**범위 외**: 화면 부품과 브라우저 테스트(phase 03).

## 컨텍스트

- 서버 API: `POST /api/v1/chat/conversations/{c}/works/{w}/subtasks/{s}/stop`(`ConnectorHandoffController.stopSubtask`, 답은 `TaskStopView`, 카드는 그만둔 뒤의 일 카드이고 아직 카드가 아니면 비어 있다), `GET .../works/{w}/subtasks/{s}/result`(`WorkSubtaskController.result`, `subtaskId`, `status`, `text`).
- 웹 라우트는 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/stop/route.ts` 의 꼴(rule-55, 같은 출처 검사, 번호 검사, 모양 검사)을 따른다. Node 테스트는 `web/test/node/work-stop-route.test.ts` 의 꼴이다.

**요구사항**: REQ6(줄 결과 읽기), REQ7(줄 그만두기)

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "그만두기", "줄 읽기 API"

## 의도 메모

- 결과 읽기 GET 은 대화 카드 읽기 라우트처럼 같은 출처 검사를 두지 않는다. 읽기만 한다.

## 작업 항목

### 1. 라우트와 API 함수

- `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/stop/route.ts`(신규): 일 그만두기 라우트와 같은 검사와 답.
- `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/result/route.ts`(신규): GET, 모양 검사 `safeSubtaskResult`(`work-card.ts`).
- `web/src/lib/handoff-api.ts`: `stopSubtask`, `readSubtaskResult`.

### 2. 이 phase 를 검증하는 `web/test/node/subtask-routes.test.ts`(신규)

두 라우트가 서버 경로로 넘기는 것, 번호 검사(400), 같은 출처 검사(403), 모양이 틀린 답(502).

## 검증

```bash
cd web && node --test test/node/subtask-routes.test.ts test/node/work-stop-route.test.ts
cd web && pnpm typecheck && pnpm lint
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/stop/route.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/result/route.ts` | 신규 |
| `web/src/lib/handoff-api.ts` | 수정 |
| `web/test/node/subtask-routes.test.ts` | 신규 |
