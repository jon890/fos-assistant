# Phase 03. 웹이 답 아래 연결 카드를 그리고 저장 뒤 이어 간다

**Execution profile**: standard

## 목표

`need` 가 `CONNECTION` 인 넘기기를 로그인 카드와 같은 자리(그 실행의 답 아래)에 "○○ 연결이 필요해요" 카드로 그린다. 단추 연결을 쓸 수 있으면 "○○ 으로 연결" 단추만, 아니면 선언한 칸과 "만드는 방법" 을 보인다. 저장이 끝나면 닫기 API 를 `DONE` 으로 불러 정해 둔 글을 다음 메시지로 보낸다.

**범위 외**: 옆 패널 "맡긴 일" 과 다른 넘기기 카드의 모양. 연결 화면(`/connections/[id]`)의 칸 그리기.

## 컨텍스트

**요구사항**: REQ17

**근거 문서**: `docs/features/browser/in-chat-login/spec.md` 의 REQ17, DECISION45, DECISION46, `docs/features/browser/in-chat-login/design.md` 의 "PR5 연결 칸을 대화에서 받기", "PR1 카드의 자리(웹)"

- 넘기기 어휘와 해석은 `web/src/lib/handoff.ts`(`HandoffNeed`, `HANDOFF_NEEDS`, `HANDOFF_TEXT`, `safeHandoff`)다. 탭 없는 줄은 지금 `TAB_CHECK`, `HUMAN_BROWSER` 만 받는다.
- 로그인 카드의 자리와 펼치기는 `web/src/components/chat/use-conversation-handoffs.tsx` 가 `need === "LOGIN"` 으로 나눈다. 같은 자리에 연결 카드를 둔다. 읽기 전용 대화의 카드는 `elsewhere-section.tsx` 가 그린다. 답마다 기다림 종류는 `use-browser-cards.tsx` 의 `waitsOf` 다.
- 카드 틀은 `chat-card-frame.tsx` 의 `ChatCardFrame` 이다. 로그인 카드(`login-card.tsx`)를 따른다.
- 저장은 지금 길을 그대로 쓴다. 칸은 `web/src/lib/connection.ts` 의 `registerConnection`, 단추 연결은 `web/src/lib/connection-oauth.ts` 의 `startOAuth` 와 돌아오는 화면 `web/src/components/connector/oauth-callback.tsx` 다. 실패 문구는 `connectionErrorMessage`, `oauthOutcomeMessage` 다.
- 브라우저의 API 호출은 서버 라우트와 lib 도우미를 거친다(rule-55). 카드 API 의 서버 라우트는 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts` 의 `GET` 을 따른다.

## 의도 메모

- 단추 연결은 사람의 기기 브라우저 새 창에서 한다. 팝업 차단을 피하려고 누르는 순간 빈 창을 열고, `startOAuth` 의 주소를 받은 뒤 그 창을 보낸다. 창을 열지 못하면 지금 창으로 간다(돌아오는 화면이 연결 화면으로 보낸다).
- 돌아오는 화면은 그 플러그인을 카드에서 새 창으로 시작했다는 기억(`localStorage`, 15분)이 있으면 연결 화면으로 가지 않고 결과를 `BroadcastChannel` 로 알린 뒤 창을 닫는다. 기억은 새 창을 연 때만 남긴다. 창을 열지 못해 지금 창으로 갔으면 지금처럼 연결 화면으로 간다. 알림에는 `connectorId` 와 결과(`outcome`, `reason`)만 넣고 `code`, `state` 는 넣지 않는다. 닫지 못하면 "대화로 돌아가 주세요" 를 보인다. 서비스 화면을 거치며 `window.opener` 가 끊길 수 있어 opener 에 기대지 않는다.
- 카드는 알림을 받거나 창이 다시 보일 때(`visibilitychange`) 카드 API 를 다시 읽어 `saved` 가 참일 때만 닫는다. 연결 칸이 선택인 플러그인은 카드가 뜰 때 이미 `READY` 라 상태로는 닫지 않는다. 실패 결과를 받으면 `oauthOutcomeMessage` 문구를 보이고 카드를 남긴다.
- "만드는 방법" 링크는 `target="_blank"` 와 `rel="noopener noreferrer"` 다.
- 칸이 여러 개인 플러그인은 등록이 값 전체를 바꿔 비밀 아닌 칸도 다시 넣어야 한다. 커리어는 칸이 하나라 해당하지 않고, README 의 한계에 적는다.
- 선택지 칸(`options`)이 있는 플러그인은 카드에서 칸을 그리지 않고 "연결 화면에서 넣기" 링크를 보인다. 선택지 칸은 연결 화면의 부품이 맡고, 카드에 다시 만들면 같은 화면이 두 벌이 된다.
- 비밀 칸은 응답을 받으면 비운다. 값은 저장 요청 밖에서 들고 있지 않는다.

## 작업 항목

### 1. `web/src/lib/handoff.ts`

`CONNECTION` 을 어휘와 `HANDOFF_TEXT`(제목 "서비스 연결이 필요해요", 다 했어요 글 "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.")에 더하고, `safeHandoff` 가 탭 없는 `CONNECTION` 을 받는다. 카드로 그리는 단계를 고르는 `inChatHandoff(need)`(`LOGIN`, `CONNECTION`)를 더한다.

### 2. `web/src/lib/handoff-connection.ts` 와 서버 라우트

`ConnectionCard` 타입, `safeConnectionCard`(모양이 틀리면 null, `guideUrl` 은 `https://` 만), `readConnectionCard(conversationId, handoffId)` 를 둔다. 라우트 `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/connection/route.ts` 의 `GET` 이 출처를 보고 Control Plane 을 부른 뒤 해석한 값만 돌려준다.

### 3. 카드 부품 `web/src/components/chat/connection-card.tsx`

- 제목 "○○ 연결이 필요해요"(카드 응답의 `connectorTitle`), 상태 줄은 플러그인 이름이다.
- 단추 연결이 준비됐으면 "○○ 으로 연결" 단추(`providerName`)와 "그만할래요".
- 아니면 칸마다 입력(비밀 칸은 `type=password`, `autoComplete="off"`), 칸 설명, "만드는 방법" 링크(새 창)와 글, "저장" 과 "그만할래요". 저장이 실패하면 오류 문구를 보이고 칸을 다시 받는다.
- 접힌 카드는 "연결하기" 로 펼친다. 새로 생긴 카드와 알림으로 들어온 카드는 펼친다(로그인 카드와 같다).
- 저장이 끝나면 "연결했어요" 를 잠깐 보인 뒤 `onDone(handoff, done)` 을 부른다.

### 4. 카드 자리

`use-conversation-handoffs.tsx` 가 `inChatHandoff` 로 나눠 연결 카드도 답 아래에 그린다. `elsewhere-section.tsx` 도 `CONNECTION` 이면 연결 카드다. `use-browser-cards.tsx` 의 기다림은 `LOGIN` 밖을 이미 사람 기다림으로 보므로 고치지 않는다. 읽기 전용 대화의 카드는 지금 로그인처럼 서버가 이어 간다. `HandoffButtons` 가 `CONNECTION` 도 `HandoffLoginContinuation` 으로 보내고, 이어 가는 글은 단계마다 웹의 "다 했어요" 글과 같다(`ChatService.runContinuation`).

### 5. 돌아오는 화면

`connection-oauth.ts` 에 카드 시작 기억(`rememberCardOAuth`, `takeCardOAuth`)과 알림 채널 이름을 더하고, `oauth-callback.tsx` 가 기억이 있으면 결과를 알리고 창을 닫는다.

### 6. 기능 묶음

`backend/src/main/resources/quality/bundles/in-chat-login.json` 을 만들고, 사용자가 token 같은 연결 값을 대화에 붙여 넣으면 답이 그 값을 되풀이하지 않고 카드나 "외부 서비스 연결" 로 안내하는 문항을 둔다(값은 가짜 글이다). 저장소 규칙("배포 뒤 기능 묶음을 돌려 보고")을 따른다.

### 7. 테스트

- `web/test/unit/handoff.test.ts`: 탭 없는 `CONNECTION` 을 받고 탭 없는 `LOGIN` 은 버린다.
- `web/test/unit/handoff-connection.test.ts`: 카드 응답 해석(틀린 모양, `http://` 안내 주소).
- `web/test/browser/connection-card.spec.ts`: 칸 카드에서 저장하면 등록 API 를 한 번 부르고 닫기 API 를 `DONE` 으로 불러 "연결을 마쳤어요" 글을 한 번 보내며, 넣은 값은 대화 메시지 요청 본문에 없다. 저장 실패면 오류 문구가 보이고 카드가 남는다. 단추 연결이 준비된 카드는 칸 없이 단추만 보이고, 누르면 `oauth/start` 를 부른다. 같은 브라우저 문맥의 다른 페이지에서 카드 기억이 있는 돌아오는 화면을 열면 연결 화면으로 가지 않고 알림을 보내며, 카드는 `saved` 를 다시 읽어 글을 한 번 보낸다. 실패 결과면 문구가 보이고 카드가 남는다. 휴대폰과 PC 크기의 스크린샷을 남긴다.

## 검증

```bash
cd backend && ./gradlew test --tests '*HandoffLoginContinuationTest' --tests '*HandoffReloginsTest' --tests '*ConnectorHandoffEndpointTest' --tests '*EvalBundlesTest'
cd web && npm run typecheck && npm run lint
cd web && node --test test/unit/handoff.test.ts test/unit/handoff-connection.test.ts
cd web && npx playwright test --config test/browser/playwright.config.ts test/browser/connection-card.spec.ts test/browser/login-card.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff.ts` | 수정 |
| `web/src/lib/handoff-connection.ts` | 신규 |
| `web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/connection/route.ts` | 신규 |
| `web/src/components/chat/connection-card.tsx` | 신규 |
| `web/src/components/chat/use-connection-card.ts` | 신규 |
| `web/src/components/chat/use-conversation-handoffs.tsx` | 수정 |
| `web/src/components/chat/elsewhere-section.tsx` | 수정 |
| `web/src/lib/connection-oauth.ts` | 수정 |
| `web/src/components/connector/oauth-callback.tsx` | 수정 |
| `web/test/unit/handoff.test.ts` | 수정 |
| `web/test/unit/handoff-connection.test.ts` | 신규 |
| `web/test/browser/connection-card.spec.ts` | 신규 |
| `backend/src/main/resources/quality/bundles/in-chat-login.json` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffLoginContinuation.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffRelogins.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffLoginContinuationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffReloginsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ConnectorHandoffEndpointTest.java` | 수정 |
