# Phase 01. 받은 범위와 합치기 순수 함수, 웹 라우트, 요청 함수

**Execution profile**: standard

## 목표

화면 상태와 떨어진 순수 함수로 페이지 응답을 받은 줄과 받은 범위에 합치는 규칙을 만든다. 상태 훅(phase 02)이 이 함수만 부른다.

**범위 외**: 훅과 화면 연결(phase 02), 브라우저 테스트(phase 03).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/chat/chat-paging/design.md` 의 "인터페이스와 데이터" 와 "웹 상태"

- 서버 응답은 `{ messages: MessageView[], hasOlder, hasNewer }` 이다(`backend/.../ChatDtos.java` 의 `MessagePageView`). 인자는 `before`, `after`, `around`, `aroundExecution` 중 하나다.
- 단위는 응답 안에서 다른 줄의 `replacesMessageId` 가 가리키지 않는 줄이다. 범위의 `low`, `high` 는 단위 번호다.
- 마지막 범위는 위쪽이 열려 있다. 대화 단위 SSE 로 받은 저장 줄이 그 범위에 든다. 그래서 줄을 범위에 넣을 때는 "그 줄의 단위 번호 이하의 가장 큰 `low`" 를 고른다.
- 버전 접기와 줄 배치는 `web/src/components/chat/visible-turns.ts` 의 `visibleTurns` 를 범위마다 부른다.

## 작업 항목

### 1. `web/src/lib/message-pages.ts` 신규

- 타입 `MessagePage`, `PageRange = { low, high }`, `PageState = { ranges, hasOlder }`.
- `unitIdsOf(messages)`, `rangeOf(messages)`.
- `mergeTurns(previous, page, kind)`: `latest` 는 응답의 가장 작은 번호부터 가장 큰 번호 사이의 저장 줄과 임시 줄을 응답으로 바꾸고 응답보다 큰 저장 줄을 남긴다. 나머지는 번호로 덮어쓰기만 한다. 내용이 같은 줄은 이전 객체를 둔다.
- `mergeRanges(previous, page, request, topSavedId)`: 설계 표의 `before`, `after`, 최근, `around` 규칙. 맞닿거나 겹치면 합친다.
- `splitByRanges(turns, ranges)`: 저장 줄을 범위마다 나누고 임시 줄은 마지막 범위에 둔다.

### 2. `web/src/app/api/chat/conversations/[conversationId]/messages/page/route.ts` 신규

인자 하나만 숫자로 확인해 Control Plane 에 넘긴다(rule-55).

### 3. 요청 함수

`web/src/lib/chat-api.ts` 에 `fetchMessagePage(conversationId, cursor)`, `web/src/lib/memory-use-api.ts` 의 `readMemoryUses` 에 실행 번호 목록 인자를 더한다. 기억 사용 라우트는 `executionIds` 를 넘긴다.

### 4. `web/test/node/message-pages.test.ts`

합치기, 범위 합치기, SSE 로 먼저 받은 줄 보존, 범위마다 접기(빈 구간 아래 첫 답이 위 범위 질문에 붙지 않음), 버전 사슬이 경계에 걸린 경우.

## 검증

```bash
cd web && node --test test/node/message-pages.test.ts
cd web && pnpm typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/message-pages.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/messages/page/route.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/memory-uses/route.ts` | 수정 |
| `web/src/lib/chat-api.ts` | 수정 |
| `web/src/lib/memory-use-api.ts` | 수정 |
| `web/test/node/message-pages.test.ts` | 신규 |
