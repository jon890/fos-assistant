# Phase 03. 대화에서 답하지 않은 선택 카드를 읽는다

**Execution profile**: standard

## 목표

`chat` 에 대화의 저장된 메시지로 답하지 않은 선택 카드를 고르는 읽기 서비스 `OpenAsks` 를 만든다. phase 04 의 `BriefingStops` 가 선택 카드 출처로 부른다.

**범위 외**: 어느 답이 "일하던 답" 인지 정하는 일과 입력창 답의 같은 일 판정(phase 04).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "선택 카드의 답함", 설계 DECISION3, DECISION5

- 판정 규칙은 앞 PR 의 `com.bifos.assistant.chat.reply.domain.AskAnswers.states(List<Line>, Set<Long>)` 가 갖는다. `Line(id, role, Supplier<String> content, steer, replyMessageId, List<Bubble>)`, `AskState(messageId, asks, answered, nextQuestionId)`
- 메시지: `ChatMessage`(`conversationId`, `role`, `content` 는 암호화라 읽을 때 푼다, `executionId`, `replacesMessageId`, `steerState`, `replyMessageId`, `sentParts`, `createdAt`), `ChatMessageRepository`
- 말풍선 경계: `SentParts.replies(content)` 는 가리킨 번호가 있는 글만 낸다. 웹 `sentBubbles` 는 본문과 경계가 어긋나면 본문 하나로 본다
- 웹 `visibleTurns` 는 답과 내 글 모두 마지막 버전만 그린다(`web/src/lib/message-versions.ts`). 같은 판정을 내려면 서버도 다른 메시지가 바꾼(`replacesMessageId` 로 가리킨) 버전을 모두 뺀다

## 의도 메모

- 본문은 판정에 필요한 답과 대상 글만 푼다(`Supplier`)

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` 수정

대화의 그 번호부터의 메시지를 번호 순으로 읽는 메서드(`findByConversationIdAndIdGreaterThanEqualOrderByIdAsc`).

### 2. `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java` 수정

`bubbles(String content)` 가 모든 글을 `PartReply`(가리킨 번호가 없으면 null)로 돌려주고, 본문과 경계가 맞지 않으면 빈 목록을 낸다(부르는 쪽이 본문 하나로 본다). `replies` 는 지금 동작 그대로다.

### 3. `backend/src/main/java/com/bifos/assistant/chat/reply/application/dto/OpenAsk.java` 신규

`record OpenAsk(Long messageId, Long executionId, Instant createdAt, String place, Long nextQuestionId)`. `place` 는 답하지 않은 첫 카드의 첫 질문 이름표, 없으면 묻는 문장 앞 20자다.

### 4. `backend/src/main/java/com/bifos/assistant/chat/reply/application/OpenAsks.java` 신규

`@Service`, `@Transactional(readOnly = true) List<OpenAsk> of(Long conversationId, Collection<Long> executionIds)`.

1. 그 실행들의 `ASSISTANT` 답 가운데 가장 이른 것의 번호부터 대화 끝까지 읽는다
2. 다른 메시지가 바꾼 버전(답과 내 글 모두)을 뺀다
3. `AskAnswers.states` 에 줄을 넘긴다. steer 는 `steerState != null`, 말풍선은 `SentParts.bubbles`
4. 카드 가운데 하나라도 답하지 않은 답만 `OpenAsk` 로 낸다. 실행 번호가 `executionIds` 에 없는 답은 넣지 않는다

### 5. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/chat/OpenAsksTest.java` 신규

공유 컨텍스트 통합 테스트(`@BackendIntegrationTest`)로 메시지를 저장소로 직접 넣고 `of` 를 부른다.

- 답하지 않은 카드가 든 답은 나오고 `place` 가 첫 질문 이름표다
- 바로 다음 내 글이 답 꼴이면 나오지 않는다. 그 글이 합친 행의 나눈 말풍선이어도 같다
- 다시 만든 답의 옛 버전에만 카드가 있으면 나오지 않는다. 고친 내 글의 옛 버전만 답 꼴이면 답하지 않은 것으로 본다
- `nextQuestionId` 가 바로 다음 내 글의 번호다
- 다른 실행의 답은 나오지 않는다

## 검증

```bash
(cd backend && ./gradlew test --tests 'com.bifos.assistant.chat.OpenAsksTest' --tests 'com.bifos.assistant.chat.AnswerBlocksTest' --tests '*SentParts*')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/conversation/infra/ChatMessageRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/SentParts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/dto/OpenAsk.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/reply/application/OpenAsks.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/OpenAsksTest.java` | 신규 |
