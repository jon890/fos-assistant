# Phase 02. 결과 메시지를 화면에 그린다

**Execution profile**: standard

## 목표

기본 대화의 결과 메시지를 가운데 회색 줄이 아니라 에이전트 이름표를 단 답 줄로 그린다. 아이콘 줄, 답장하기와 자세히 보기 단추, 그 아래 할 일 제안 카드, 접힌 자세히 보기를 둔다.

**범위 외**: 블록 없는 이어진 답의 세 줄 높이(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ4, REQ5, REQ6, REQ9

**근거 문서**: `docs/features/proactive/check-result-message/design.md` 의 "화면", "할 일 제안 카드(PR1)", "승인 줄(PR1)"

- `SYSTEM` 줄은 `web/src/components/chat/message-bubble.tsx` 가 `SystemMessage` 로 넘긴다. 답 줄의 이름표는 `assistant-row.tsx` 의 `AssistantRow` 가 그린다.
- 할 일 카드는 `use-conversation-todo.tsx` 가 `useRoomFollowUps({ shownAnswers })` 로 만들고, 답 아래에는 `forAnswer(executionId)` 로 그린다. `shownAnswers` 는 맡긴 일, 승인, 넘기기, 상품 카드의 자리도 정하므로 바꾸지 않는다.
- 다른 대화 승인 자리의 주소는 `elsewhere-lines.tsx` 가 만든다.
- 플러그인 아이콘은 `components/connector/connector-identity.tsx` 의 `ConnectorIcon` 이 그린다. 종류 아이콘은 `components/chat/activity/activity-icon.tsx` 와 같은 lucide 아이콘에서 고른다.
- `message-list.tsx`(400줄)와 `use-conversation-todo.tsx`(382줄)는 웹 파일 길이 상한(400)에 닿아 있다. 새 동작은 새 파일에 두고 두 파일은 몇 줄만 바꾼다.

## 의도 메모

- 설계의 "실패와 일관성" 이 정한 배포 차례대로, 화면이 새 머리를 읽는 일을 Control Plane 이 새 머리를 쓰는 일(phase 3, 4)보다 앞에 둔다. PR 크기 상한에 닿으면 phase 3 부터 다음 PR 로 미룬다.

- 할 일 카드는 context 로 결과 메시지 컴포넌트에 넘긴다. `message-list.tsx` 를 고치지 않으려는 것이다.
- 플러그인 아이콘은 `connector` 의 카탈로그 캐시만 읽는 가벼운 조회(`GET /api/v1/connectors/icons`)로 받는다. 결과 메시지가 처음 보일 때 한 번 읽고 화면이 열린 동안 둔다. 못 찾으면 기본 아이콘이다.
- 줄 글은 텍스트 노드로만 그린다. 링크는 `ORIGINAL`(지금 링크 검사를 한 번 더 한다), `CONNECTIONS`(`/connections`), `APPROVAL` 셋만 그린다. 모르는 종류는 글만 그린다.
- 답장하기는 메시지 전체를 집는다. 복사, 다시 생성, 버전 넘기기는 두지 않는다.

## 작업 항목

### 1. 플러그인 아이콘 조회

- `connector/connection/application/ConnectorIcons.java`: 카탈로그 캐시에서 `{id, title, icon}` 목록. 읽지 못하면 빈 목록.
- `connector/connection/presentation/ConnectorConnectionController.java`: `GET /connectors/icons`.
- `web/src/app/api/connectors/icons/route.ts`, `web/src/lib/connector-icons.ts`(`useConnectorIcons()`).

### 2. 승인 자리 주소

`elsewhere-lines.tsx` 에 `elsewhereHref(conversationId)` 를 두고 `ElsewhereLines` 와 결과 메시지가 함께 쓴다.

### 3. 결과 메시지 컴포넌트

`web/src/components/chat/result-message.tsx`: `AssistantRow` 에 저장된 `agent` 를 넘겨 그린다. 줄마다 아이콘(플러그인, 웹 `Globe`, 일반, 경고 겹침, 질문, 승인, 제안)과 평문, 링크. "답장하기", "자세히 보기"(펼치면 `AnswerBody` 로 `detail`), 아래 할 일 카드. 읽지 못한 결과는 "결과를 보이지 못했어요" 줄이다.

### 4. 연결

- `message-bubble.tsx`: `SYSTEM` 이고 `roomResultOf` 가 값을 주면 `ResultMessage` 를 그린다.
- `web/src/components/chat/result-todos.tsx`: `ResultTodosContext` 와 `visibleResultRoots(turns)`.
- `use-conversation-todo.tsx`: 할 일 카드에만 쓰는 번호 묶음(`shownAnswers` 와 보이는 결과 메시지의 `rootExecutionId`)을 `useRoomFollowUps` 에 넘기고 `resultTodos`(`followUps.forAnswer`)를 돌려준다.
- `conversation-session-view.tsx`(392줄): `result-todos.tsx` 의 감싸는 컴포넌트 `ResultTodosProvider` 로 `MessageList` 를 감싼다. import 한 줄과 감싸는 두 줄만 더해 400줄을 넘지 않게 한다.

### 5. 테스트

- `backend/src/test/java/com/bifos/assistant/connector/ConnectorIconsTest.java`: 카탈로그 값, 읽기 실패 시 빈 목록.
- `web/test/browser/check-result-message.spec.ts`(데스크톱, 모바일): 결과 메시지 이력을 응답에 더해 REQ1(이름표, 회색 줄과 "살펴봤어요" 글 없음), REQ3(발견 3줄과 "외 2건", 원문 링크 주소, 자세히 보기 5건과 "왜 중요한지"), REQ4(질문 글, 답장하기 뒤 답장 표시), REQ5(제안 줄과 카드 2장, 받아들이면 챙기는 할 일로 바뀜), REQ6(경고 줄, 플러그인 아이콘, 연결 화면 링크, 링크 없는 경고 줄), REQ9(승인 줄 링크 주소), 모델 글의 Markdown 링크가 그려지지 않음, 읽지 못한 결과 메시지는 "결과를 보이지 못했어요" 로 보임.
- `web/test/unit/result-message-lines.test.ts`: 모르는 줄 종류와 모르는 링크 종류는 글만 남고 링크가 없다(`result-message.tsx` 가 쓰는 링크 판정 함수를 `web/src/lib/room.ts` 에 두고 본다).

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ConnectorIconsTest' --tests '*ConnectorConnectionControllerTest'
cd web && node --test test/unit/result-message-lines.test.ts
cd web && pnpm exec tsc --noEmit
cd web && pnpm exec eslint src/components/chat src/lib src/app/api/connectors
node scripts/checks/check-file-length.mjs
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser check-result-message.spec.ts room-results.spec.ts room-follow-ups.spec.ts chat-reply.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorIcons.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/dto/ConnectorIconView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/presentation/ConnectorConnectionController.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorIconsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorConnectionControllerTest.java` | 수정 |
| `web/src/app/api/connectors/icons/route.ts` | 신규 |
| `web/src/lib/connector-icons.ts` | 신규 |
| `web/src/components/chat/elsewhere-lines.tsx` | 수정 |
| `web/src/components/chat/result-message.tsx` | 신규 |
| `web/src/components/chat/result-todos.tsx` | 신규 |
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/browser/check-result-message.spec.ts` | 신규 |
| `web/test/unit/result-message-lines.test.ts` | 신규 |
| `web/src/lib/room.ts` | 수정 |
