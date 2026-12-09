# Phase 01. 계약과 서버: screen 사건, 카드의 changed, 기다림 칸의 HELD

**Execution profile**: standard

## 목표

웹이 탭 없이 지금 화면만 그릴 수 있게 계약과 Control Plane 응답을 먼저 바꾼다. 계약을 코드보다 먼저 고친다.

**범위 외**: 웹 화면(phase 02, 03). 서버의 `tabs` 사건과 `tab` 입력 지우기, 넘기기 응답의 `tab` 비우기(다음 브라우저 PR. 옛 웹이 `tab` 이 빈 LOGIN, HUMAN_STEP 넘기기를 버리기 때문이다).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6(붙잡힌 기다림의 글과 링크를 화면에 보내는 칸)

**근거 문서**: `docs/features/browser/browser-single-screen/spec.md`, `docs/features/browser/browser-single-screen/design.md` 의 "원격 화면", "답 안의 브라우저 카드", "붙잡힌 동안의 기다림", "PR2 화면과 API"

- 원격 화면 세션은 `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java` 다. 이미 지금 화면을 따라가고 `tab` 입력을 버린다. `tabs` 사건은 `sendTabs()` 가 보낸다.
- 지금 화면은 `BrowserCurrentScreen.snapshot()` 이 `BrowserWindowSnapshot(current, pages)` 로 준다. 창 순서의 맨 앞(`windows.order` 의 첫 창)이 바탕 화면이다.
- 답의 카드는 `browser/runcard/application/BrowserRunFrames.java` 와 `BrowserRunTabs.java`, 응답은 `chat/turn/presentation/BrowserFrameController.java` 다. `UserBrowser.screenSince()` 가 이번 켜기와 마지막 화면 인계 가운데 나중 시각이다.
- 기다림 사유: `McpBrowserTurnWaitTool` 이 `BrowserToolSites` 에 `browser_held` 와 붙잡은 일의 내부 대화 번호를 이미 적는다. `ChatRunEvents` 가 끝 `tool` 사건에 `detailKind` 만 보낸다. 하위 작업 줄은 `connector/handoff/application/WorkTaskCards.withBrowserWaits` 가 `HUMAN`, `OTHER` 만 만든다.
- 차례 줄 `browser/lock/application/BrowserTurnLine.java` 의 `whileHuman`, `peek` 이 `HELD` 답을 정한다. 붙잡은 열쇠의 대화 번호는 `conversations` 맵에 있다.

## 의도 메모

- 끝난 실행의 카드 기록을 지우는 지금 동작(`BrowserRunTabs.find`)은 그대로 둔다. 끝난 답의 카드는 chat-service-connection 스펙 DECISION99(사용자 결정)에 따라 그리지 않기 때문이다. 설계의 해당 문장은 phase 03 이 고친다.
- `changed` 인 카드는 그림을 주지 않는다. 다른 일의 화면이 앞 답의 카드에 보이지 않게 하려는 것이다.
- 붙잡은 대화의 번호는 요청자가 주인이고 지워지지 않은 대화일 때만 공개 번호로 바꾼다. 아니면 null 이다.
- 기다림 줄의 조회는 차례 줄의 상태를 바꾸지 않는 읽기여야 한다. `request`, `await` 를 부르지 않는다.

## 작업 항목

### 1. 계약

- `contracts/control-plane/browser.yaml`: 화면 사건에 `screen` 을 더하고 스키마 `BrowserScreenView`(`title` string, `url` string, `attached` boolean, 모두 required)를 둔다. `tabs` 사건 설명에 옛 웹을 위해 한 배포 동안 남긴다고 적는다.
- `contracts/control-plane/chat.yaml`: `BrowserCardResponse` 를 `required: [site, live, changed]` 로 바꾸고 `tabId` 를 뺀다. `browserWait.reason` enum 에 `HELD` 를 더하고 `conversationId`(uuid, nullable, required)를 더한다. 채팅 사건의 `detailKind` enum 에 `browser_held` 를 더하고 `detailConversationId`(uuid, nullable)를 더한다.
- 웹의 계약 생성물은 Git 이 추적하지 않는다. `pnpm --dir web contracts` 로 다시 만든다.

### 2. 원격 화면의 `screen` 사건

- `BrowserWindowSnapshot` 에 `boolean attached` 를 더한다. 지금 화면이 창 순서의 첫 창(바탕 화면)이 아니고 중계가 만든 플러그인 창(`Windows.plugins` 에 적힌 창)도 아니면 참이다. 플러그인이 넘긴 탭은 넘긴 화면 자체라 딸린 창으로 보지 않는다. 그래야 결제나 본인 인증 넘기기에서 그 탭의 주소가 바뀔 때 끝을 묻는다(스펙 DECISION26). 플러그인 창이 연 팝업은 참이다. 빈 화면을 새로 만든 경우는 거짓이다.
- `BrowserScreenSession` 이 `start`, 연결 복구, `pollTabs` 에서 `screen` 사건 `{title, url, attached}` 를 보낸다. `pollTabs` 는 앞서 보낸 값과 다를 때만 보낸다. `tabs` 사건은 그대로 보낸다.

### 3. 답의 브라우저 카드

- `RunCard(site, live, changed)`, `BrowserCardResponse(site, live, changed)` 로 바꾼다. `BrowserRunFrames.card` 는 브라우저가 켜져 있고 `screenSince` 가 `RunTab.at` 보다 나중이면 `changed` 가 참이다. `frame` 은 `changed` 면 비어 있다.

### 4. 기다림 칸

- `BrowserTurnLine` 에 읽기 전용 `heldBy(key, human)` 를, `BrowserTurnSeats` 에 `heldBy(userId, key)` 를 더한다(`BrowserTurns.java` 는 파일 길이 상한 500줄에 닿아 있어 더하지 않는다. `ChatEvent.java` 도 상한까지 11줄이라 새 생성자를 만들지 않고 `withDetailKind` 를 넓힌다). 그 열쇠가 붙잡힌 자리(승인 대기나 질문 카드의 `PENDING` 자리, 넘기기 카드가 만든 사람 차지) 때문에 기다리면 붙잡은 일의 대화 번호(없으면 null)를 담은 값을 주고, 아니면 비어 있다.
- `TaskCardProgress.BrowserWait(reason, ahead, conversationId)` 로 바꾸고 `HELD` 상수를 더한다. `WorkTaskCards.withBrowserWaits` 는 `heldBy` 가 있으면 `HELD`, 글은 "다른 작업이 확인을 기다리고 있어요" 다.
- `ChatEvent` 에 `detailConversationId` 를 더하고 `ChatRunEvents` 가 `BrowserToolSites.waitDetail` 의 대화 번호를 공개 번호로 바꿔 보낸다.
- 공개 번호는 `chat/conversation/application/ConversationAccess` 의 새 메서드 `openablePublicId(userId, conversationId)` 로 얻는다. 요청자의 지우지 않은 대화이고 점검 종류가 아닐 때만 값이 있다. `ChatRunEvents` 와 `WorkTaskCards` 가 함께 쓴다. `browser` 는 내부 대화 번호만 돌려주고 `chat` 을 모른다.
- `BrowserTurnSeats.heldBy` 는 사람 차지 여부를 `BrowserTurns.humanNow(userId)` 로 스스로 읽는다. 하위 작업 줄의 글은 서버가 "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요" 로 주고, 웹은 그 줄에 링크만 더한다.

### 5. 테스트

`BrowserScreenSessionTest`(screen 사건과 `tab` 입력 버림), `BrowserCurrentScreenTest`(팝업은 attached 참, 플러그인 창은 거짓), `BrowserRunFramesTest`, `BrowserFrameControllerTest`(changed), `BrowserTurnsTest`(heldBy 가 상태를 바꾸지 않음, PENDING 과 넘기기 카드 사람 차지에서 대화 번호), `WorkTaskCardsTest`(HELD 와 공개 번호, 남의 대화면 null), `ChatRunEventsBlockedToolTest` 나 같은 폴더의 새 테스트(끝 사건의 `detailConversationId`).

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserScreenSessionTest' --tests '*BrowserCurrentScreenTest' --tests '*BrowserRunFramesTest' --tests '*BrowserRunTabsTest' --tests '*BrowserFrameControllerTest' --tests '*BrowserTurnsTest' --tests '*ChatRunEvents*'
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*WorkTaskCardsTest' --tests '*Contract*'
cd backend && ./gradlew spotlessCheck checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `contracts/control-plane/browser.yaml` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `contracts/changes/single-screen-pr2.major.md` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/ConversationAccess.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/dto/BrowserHeldBy.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserCurrentScreen.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/BrowserWindowSnapshot.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/runcard/application/BrowserRunFrames.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/runcard/application/dto/RunCard.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnLine.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/BrowserCardResponse.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/presentation/BrowserFrameController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatRunEvents.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/dto/ChatEvent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardProgress.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnSeats.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserCurrentScreenTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/runcard/application/BrowserRunFramesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/presentation/BrowserFrameControllerTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/turn/application/ChatRunEventsBlockedToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 수정 |
