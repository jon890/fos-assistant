# Phase 01. 질문 응답 읽기와 답 보내기 라우트

**Execution profile**: standard

## 목표

카드 응답의 `asks` 를 계약대로 읽는 타입과, 질문 카드의 답을 Control Plane 답 API 로 넘기는 웹 서버 라우트와 lib 도우미를 만든다. 화면 부품이 다음 phase 에서 이 값만 쓰게 한다.

**범위 외**: 화면 부품과 자리(phase 02), 도구 `ask_user`(PR4).

## 컨텍스트

**요구사항**: REQ2, REQ4, REQ6

**근거 문서**: `docs/features/agent/delegated-ask/spec.md`, `docs/features/agent/delegated-ask/design.md` 의 "카드 응답", "답하기", "질문의 상태"

- 서버 응답 모양은 `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/WorkAskView.java`(`askId`, `agent`, `questions`, `state`, `closedReason`, `answers`, `askedAt`)이고 질문 하나는 `AskContent.Question`(`header`, `text`, `why`, `multiple`, `options`, `reason`), 선택지는 `AskContent.Option`(`label`, `emoji`, `description`, `recommended`)이다. 일 카드와 `subtasks` 줄마다 `asks` 배열이 있다.
- 답 API 는 `POST /api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer`, 본문 `{"answers": string[][]}`, 성공 답 `{askId, state, answers}` 다(`DelegatedAskController`, `DelegatedAskDtos`). 이미 답했으면 409 `ASK_ALREADY_ANSWERED`, 끝난 일이면 409 `ASK_CLOSED`, 모양이 틀리면 400 `VALIDATION_FAILED`, 남의 것이면 `CONVERSATION_NOT_FOUND` 다.
- 카드 읽기는 `web/src/lib/task-card.ts` 의 `safeTaskCard`, 줄 읽기는 `web/src/lib/work-card.ts` 의 `safeSubtaskLine` 이다. 둘 다 Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59, `web/eslint.config.mjs` 의 `NODE_TEST_READ_FILES`).
- 본문이 있는 라우트의 본보기는 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/close/route.ts`(`readJsonBody`), 번호 검사와 다른 출처 막기는 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/stop/route.ts`(`rejectCrossOrigin`, `ID`)다(rule-55).
- 오류 문구는 `web/src/lib/connector-action-error.ts` 의 표가 갖고, 그 표에 있는 코드만 `connectorActionResponse` 가 브라우저로 넘긴다.

## 의도 메모

- 질문 모양은 비서 카드 타입 `Ask`(`web/src/lib/ask.ts`)를 그대로 쓰고 질문마다 `why`, `reason` 을 선택 칸으로 더한다. 새 질문 타입을 따로 두면 같은 부품(`AskCard`)을 두 타입으로 그려야 한다.
- 웹은 서버가 검사한 모양을 다시 확인만 한다. 길이 상한은 `ask.ts` 의 값과 같게 보고, 틀린 질문 카드는 버리고 로그를 남긴다(`keepValidRows`). 카드 하나가 틀렸다고 일 카드 전체를 버리지 않는다.

## 작업 항목

### 1. `web/src/lib/ask.ts`

`AskQuestion` 에 `why?: string | null`, `reason?: string | null` 을 더한다. 길이 상한 상수 `MAX_HEADER`, `MAX_TEXT`, `MAX_LABEL`, `MAX_DESCRIPTION` 을 export 한다. `parseAsk` 의 동작은 바꾸지 않는다.

### 2. `web/src/lib/delegated-ask.ts` 신규

- `DelegatedAskState = "OPEN" | "ANSWERED" | "CLOSED"`, `DelegatedAsk = { askId: number; agent: AgentLabel | null; ask: Ask; state; closedReason: "STOPPED" | "ENDED" | null; answers: string[][] | null; askedAt: string }`.
- `safeDelegatedAsks(value: unknown): DelegatedAsk[]`: 질문 1개부터 4개, 선택지 0개부터 6개, 길이 상한, 같은 이름의 선택지 없음, `emoji` 는 `emojiOf`(`block-text.ts`)로 확인한다. 틀린 줄은 `keepValidRows` 로 버린다.
- `delegatedAskClosedText(reason)`: `STOPPED` 는 "그만둔 일이에요", 그 밖은 "끝나지 못한 일이에요"(설계 "질문의 상태").
- `closeOpenAsks(asks)`: 열린 질문을 `CLOSED`, `STOPPED` 로 바꾼 목록. 화면이 그만둔 카드를 접을 때 쓴다.
- `safeAskAnswer(value)`: 답 API 성공 답 `{askId, state, answers}` 를 읽는다. 틀리면 null.
- `safeAnswersBody(value)`: 라우트가 받을 `answers`. 배열 1개부터 4개, 각 배열 1개부터 7개(선택지 6개와 직접 입력 하나), 각 값 1자부터 400자 문자열. 틀리면 null.
- `web/eslint.config.mjs` 의 `NODE_TEST_READ_FILES` 에 이 파일을 더한다.

### 3. `web/src/lib/task-card.ts`, `web/src/lib/work-card.ts`

`TaskCard` 와 `SubtaskLine` 에 `asks: DelegatedAsk[]` 를 더하고 `safeTaskCard`, `safeSubtaskLine` 이 `safeDelegatedAsks(row.asks)` 로 채운다. `withStopped` 가 접는 카드와 그만둠으로 바꾸는 줄의 `asks` 에 `closeOpenAsks` 를 적용한다. 테스트 대역은 타입 검사 밖이라 고치지 않는다.

### 4. `web/src/lib/connector-action-error.ts`

`ASK_ALREADY_ANSWERED: "이미 답한 질문이에요."`, `ASK_CLOSED: "끝난 일이라 답할 수 없어요."` 를 더한다.

### 5. 답 라우트 `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts` 신규

`rejectCrossOrigin`, `readJsonBody` 다음 대화 번호, 일과 질문 번호(양의 정수), `safeAnswersBody` 를 검사하고 `callControlPlane` 으로 `{ answers }` 를 넘긴다. 오류는 `connectorActionResponse`, 답이 `safeAskAnswer` 로 읽히지 않으면 502 다.

### 6. `web/src/lib/handoff-api.ts`

`answerDelegatedAsk(conversationId, workId, askId, answers)` 를 더한다. `callConnectorApi<AskAnswer>` 로 위 라우트를 부른다.

### 7. 테스트

- `web/test/unit/delegated-ask.test.ts` 신규: 응답 읽기(권장과 이유, 손자 이름표, 답함과 닫힘), 틀린 질문 카드 버리기, 닫힘 문구, `closeOpenAsks`, `safeAnswersBody` 경계, `withStopped` 가 열린 질문을 닫음으로 바꾸는 것.
- `web/test/node/delegated-ask-route.test.ts` 신규: `subtask-routes.test.ts` 처럼 라우트를 실제로 실행해 본문과 경로를 넘기는 것, 번호와 본문이 틀리면 Control Plane 을 부르지 않고 400, 다른 출처 403, 409 코드를 그대로 넘기는 것, 틀린 답은 502.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm format:check
cd web && node --test test/unit/delegated-ask.test.ts test/node/delegated-ask-route.test.ts test/unit/work-card.test.ts test/unit/task-card.test.ts test/node/subtask-routes.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/ask.ts` | 수정 |
| `web/src/lib/delegated-ask.ts` | 신규 |
| `web/src/lib/task-card.ts` | 수정 |
| `web/src/lib/work-card.ts` | 수정 |
| `web/src/lib/connector-action-error.ts` | 수정 |
| `web/src/lib/handoff-api.ts` | 수정 |
| `web/src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts` | 신규 |
| `web/eslint.config.mjs` | 수정 |
| `web/test/unit/delegated-ask.test.ts` | 신규 |
| `web/test/node/delegated-ask-route.test.ts` | 신규 |
