# Phase 01. 결과 메시지의 저장 모양과 읽을 수 있는 글

**Execution profile**: standard

## 목표

기본 대화의 `SYSTEM` 줄 하나로 결과 메시지를 적고 읽는 규칙(머리 `[결과 메시지] ` 와 버전 번호가 붙은 JSON)을 Control Plane 과 화면 양쪽에 둔다. 답장 인용과 답장 상자가 JSON 대신 사람이 읽는 글을 쓰게 한다.

**범위 외**: 결과 메시지의 줄을 만드는 규칙(phase 4), 화면 컴포넌트(phase 2).

## 컨텍스트

**요구사항**: REQ1, REQ4, REQ8

**근거 문서**: `docs/features/proactive/check-result-message/spec.md`, `docs/features/proactive/check-result-message/design.md` 의 "결과 메시지의 저장 모양"

- 지금 옮긴 줄은 `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomLines.java` 의 `TRANSFER_HEAD` 로 알아보고, `isTransfer` 를 쓰는 곳(`ChatTurnRouting`, `TurnQuestions`, `ReplyInput`, `ReplyTargets`, `MessagePages`)이 옮긴 줄 규칙을 건다. 새 머리도 `isTransfer` 가 참이 되면 그 규칙이 그대로 걸린다(설계 DECISION2).
- 화면 쪽은 `web/src/lib/room.ts` 의 `ROOM_TRANSFER_HEAD`, `roomTransferOf`, `isRoomInterjection` 이고, `test/repo/room-notice.test.ts` 가 두 머리 글자를 대조한다.
- 답장 상자 앞부분은 서버 `chat/turn/presentation/ReplyViews.excerpt` 와 화면 `web/src/lib/reply.ts` 의 `excerptOf` 가 같은 줄 규칙으로 만든다.

## 의도 메모

- JSON 은 domain 이 아니라 `chat.conversation.application` 에서 읽고 쓴다. domain 의 `RoomLines` 는 머리 글자 판정만 갖는다.
- 읽을 수 있는 글은 첫 줄 `"<이름>의 결과"`(이름이 한글이 아닌 글자로 끝나면 `"<이름> 의 결과"`), 줄마다의 `text`, 빈 줄, `detail` 이다. 화면 쪽 같은 함수와 표본 하나로 대조해 어긋나지 않게 한다.
- 모르는 버전이나 읽지 못한 JSON 은 "결과를 보이지 못했어요" 로 읽는다.

## 작업 항목

### 1. `RoomLines` 에 새 머리

`RESULT_HEAD = "[결과 메시지] "` 를 두고 `isTransfer` 가 두 머리 모두 참이게 한다. `isResult(ChatMessage)` 를 더한다.

### 2. 결과 메시지 값과 읽고 쓰기

- `chat/conversation/application/dto/RoomResult.java`: `RoomResult(int v, String kind, Agent agent, List<Line> lines, Long rootExecutionId, String detail)` 와 중첩 record `Agent(code, name, icon, color)`, `Line(type, text, Source source, Link link)`, `Source(kind, connectorId, title)`, `Link(kind, url, conversationId)`. `conversationId` 는 대화의 공개 번호(UUID) 문자열이다. 빈 칸은 JSON 에 쓰지 않는다.
- `chat/conversation/application/RoomResults.java`: `content(RoomResult)` 는 머리와 JSON, `read(String content)` 는 머리와 `v == 1` 을 확인한 `Optional<RoomResult>`, `readable(String content)` 는 결과 메시지면 읽을 수 있는 글, 읽지 못하면 "결과를 보이지 못했어요", 결과 메시지가 아니면 원문이다.

### 3. `RoomNotices.result(Long userId, RoomResult result)`

`detail` 의 그림 경로를 `MediaPathMask.strip` 으로 가린 뒤 `RoomResults.content` 로 적는다. 쓰기와 실패 처리는 지금 `transfer` 와 같다.

### 4. 답장 인용과 답장 상자

`ReplyInput.appendQuote` 는 결과 메시지면 `RoomResults.readable` 의 글을 인용한다(바깥 글 감싸기는 그대로). `ReplyViews.of` 도 결과 메시지면 읽을 수 있는 글로 앞부분을 만든다.

### 5. 화면 `web/src/lib/room.ts` 와 `web/src/lib/reply.ts`

- `ROOM_RESULT_HEAD`, 타입 `RoomResult`, `roomResultOf(content)`(머리와 `v === 1`, 모양이 틀리면 `{ unreadable: true }` 꼴로 알린다), `roomResultText(content)` 를 더한다. `isRoomInterjection` 이 결과 메시지도 끼어든 줄로 본다.
- `replyTargetOf` 가 결과 메시지 `SYSTEM` 줄도 집고, 앞부분은 `roomResultText` 의 글로 만든다.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/chat/RoomResultsTest.java`: 쓴 글을 다시 읽는다, 모르는 버전과 틀린 JSON 은 "결과를 보이지 못했어요", 표본 `test/repo/fixtures/room-result.json` 의 읽을 수 있는 글이 `test/repo/fixtures/room-result.txt` 와 같다, `RoomLines.isTransfer` 가 새 머리도 참이다.
- `backend/src/test/java/com/bifos/assistant/chat/RoomNoticesTest.java`: `result` 가 머리와 JSON 을 적고 그림 경로를 가린다.
- `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/ReplyViewsTest.java`: 결과 메시지를 집은 답장 상자 앞부분이 읽을 수 있는 글이다.
- `test/repo/room-notice.test.ts`: 새 머리가 Java 와 같다, 같은 표본의 화면 쪽 읽을 수 있는 글이 `room-result.txt` 와 같다, 결과 메시지는 끼어든 줄이다.
- `test/repo/room-notice.test.ts` 는 읽지 못한 JSON 과 모르는 버전이 "결과를 보이지 못했어요" 로 읽히는 것도 본다.
- `web/test/unit/reply.test.ts`: 결과 메시지를 집으면 JSON 이 아닌 읽을 수 있는 글이 앞부분이다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*RoomResultsTest' --tests '*RoomNoticesTest' --tests '*ReplyViewsTest' --tests '*ChatReplyTurnTest'
node --test test/repo/room-notice.test.ts
cd web && node --test test/unit/reply.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomLines.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/dto/RoomResult.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/application/RoomResults.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/RoomNotices.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/ReplyInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ReplyViews.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/RoomResultsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/RoomNoticesTest.java` | 수정 |
| `test/repo/fixtures/room-result.json` | 신규 |
| `test/repo/fixtures/room-result.txt` | 신규 |
| `test/repo/room-notice.test.ts` | 수정 |
| `web/src/lib/room.ts` | 수정 |
| `web/src/lib/reply.ts` | 수정 |
| `web/test/unit/reply.test.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/ReplyViewsTest.java` | 수정 |
