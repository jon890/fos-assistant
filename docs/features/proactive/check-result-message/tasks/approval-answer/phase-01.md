# Phase 01. 점검 자리의 이어진 답을 결과 메시지로 적는다(Control Plane)

**Execution profile**: standard

## 목표

승인 뒤 점검 자리(`ConversationPurpose.CHECK_RUN`)에서 이어진 자동 turn 의 답을 기본 대화에 옮긴 줄 대신 결과 메시지로 적는다.
답에 결과 블록이 있으면 PR1 과 같은 줄 규칙의 `CHECK`, 없으면 답 전문을 자세히 보기에 둔 `CHECK_ANSWER` 다. 블록의 제안은 처음 살펴보기와 같은 길로 저장한다.

**범위 외**: 화면이 `CHECK_ANSWER` 의 앞부분을 세 줄 높이로 그리는 일과 문서 갱신은 phase 02 다. 보관함 대화(`CHAT` 등)의 자동 답은 지금 옮긴 줄 그대로다(스펙 DECISION15).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/proactive/check-result-message/spec.md`, `docs/features/proactive/check-result-message/design.md` 의 "승인 뒤 이어진 답(PR2)", "결과 메시지의 저장 모양", "줄을 만드는 규칙"

지금 흐름:

- `DelegationWakeService.runAutoTurn` 이 turn 잠금을 든 채 `chat.runDelegationResults` 를 돌리고 `transferToRoom(owner, conversationId, turn)` 을 부른다. `transferToRoom` 은 기본 대화(`ROOM`)가 아닌 모든 대화의 답을 `RoomNotices.transfer` 로 `[옮긴 결과] 「제목」 에 결과가 왔어요` 줄로 적는다. 점검 자리도 여기에 든다.
- PR1 의 살펴보기 결과는 `CheckResultMessages.write(run, conversationId)` 가 만든다. 사실(`facts`)을 읽고 `CheckResultLines.build(material, facts)` 로 줄을 만들어, 비지 않았으면 `RoomNotices.result(userId, RoomResult)` 로 적는다.
- 블록 판정은 `ProactiveCheckResults.answer` 안에 있다. 이미 알린 것은 `announcedSince(after)`(최근 보고의 `announced`)로 읽고, 발견마다 `FindingJudgement.judge(finding, check.startedAt(), now, announced)` 로 판정한다. 기간은 `ProactiveCheckProperties.digestWindow()` 다.
- 블록의 제안은 `FollowUpService.proposeSuggestion(executionId, items)` 가 저장한다. 상한, 중복, 거절 쿨다운은 그 안(`FollowUpSuggestions`)이 갖는다.
- `chat` 은 `proactive` 보다 아래층이다. `chat.nextturn` 이 `proactive` 를 직접 부르지 못하므로 port 를 둔다(`chat/nextturn/application/port/` 아래, 예: `DelegationOutputClip`).
- `ProactiveCheck.conversationId` 가 점검 자리 번호다. 인덱스 `idx_proactive_check_conversation_session (conversation_id, hermes_root_session_id)` 가 `conversation_id` 로 찾는 질의를 받는다.

## 의도 메모

- port 가 실패(예외)하면 로그만 남기고 아무것도 적지 않는다. 설계 "실패와 일관성" 의 쓰기 실패 규칙과 같고, 검사하지 않은 블록이 섞인 답을 옮긴 줄로 내보내지 않는다. 정상 경로에서 port 는 사실 하나를 읽지 못해도 그 사실 없이 만든다(`CheckResultMessages.quietly`).
- 이어진 답은 보고를 새로 만들지 않는다(설계). 그래서 `ProactiveCheck` 줄을 바꾸지 않는다.
- 이어진 turn 은 사건 묶음(`EventBatch`)을 모른다. 사실의 `event` 는 null 이다.
- 점검 자리에 살펴보기 줄이 없으면 블록과 상관없이 `CHECK_ANSWER` 로 적는다. 살펴보기 줄 없이 만든 자리는 곧바로 지우므로(`ProactiveCheckService`) 닿지 않는 방어이고, 판정 기준 시각이 없어 블록을 판정하지 않는다.
- `CHECK_ANSWER` 의 자세히 보기에는 결과 블록 태그 앞까지만 넣는다. 읽지 못한 블록의 JSON 이 화면에 보이지 않게 한다. 남은 글이 비면 적지 않는다.
- 판정 코드를 두 벌로 만들지 않는다. `announcedSince` 를 정적 도우미로 꺼내 두 곳이 같이 쓰고, 사실 읽기와 줄 만들기는 `CheckResultMessages` 의 메서드 하나를 같이 쓴다.

## 작업 항목

### 1. port 와 요청 값

- 신규 `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/port/CheckSpotAnswers.java`: `Optional<RoomResult> resultOf(CheckSpotAnswer answer)`. 비어 있으면 기본 대화에 아무것도 적지 않는다.
- 신규 `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/dto/CheckSpotAnswer.java`: `record CheckSpotAnswer(Long userId, Long conversationId, Long agentId, Long rootExecutionId, String text)`.

### 2. `DelegationWakeService.transferToRoom`

- 대화 종류가 `CHECK_RUN` 이면 `checkSpotAnswers.resultOf(new CheckSpotAnswer(owner.id(), conversation.id(), conversation.agentId(), turn.executionId(), turn.assistantText()))` 를 부르고, 값이 있으면 `roomNotices.result(owner.id(), result)` 로 적는다. 비면 적지 않는다.
- port 가 `RuntimeException` 을 내면 로그(대화 번호와 예외 종류만)만 남긴다.
- 그 밖의 대화 종류는 지금 그대로다. 생성자에 `CheckSpotAnswers` 를 더한다. Javadoc 을 고친다.

### 3. `RoomResult`

- `public static final String CHECK_ANSWER = "CHECK_ANSWER";` 를 더하고 `kind` 의 Javadoc 에 적는다.

### 4. 판정 도우미 꺼내기

- `ProactiveCheckResults.announcedSince(Instant)` 를 `static Announced announcedSince(ProactiveCheckRepository checks, Long userId, Long agentId, Instant after)` 로 바꾸고, `Announced` 레코드를 패키지 안에서 보이게 한다. `answer` 는 같은 값으로 부른다. 동작은 같다.
- `CheckResultMessages` 에 `Optional<RoomResult> message(Long agentId, Long conversationId, Long rootId, EventBatch event, CheckResultMaterial material)`(늘 `CHECK`)를 두고 `write` 가 그것을 쓴다. `facts` 가 `ProactiveCheckRun` 대신 `event` 를 받게 바꾼다. 인스턴스 메서드 `agentOf` 를 패키지 안에서 보이게 한다.

### 5. 블록 밖 글 꺼내기

- `CheckResultParser` 에 `public String withoutBlock(String answer)` 를 더한다. 느슨한 태그를 지금 `read` 처럼 맞춘 뒤, 첫 `OPEN_TAG` 앞까지를 앞뒤 공백을 떼어 돌려준다. 태그가 없으면 원문을 그대로(공백만 떼어) 돌려준다.

### 6. 살펴보기 줄 찾기

- `ProactiveCheckRepository` 에 `Optional<ProactiveCheck> findFirstByConversationIdOrderByIdDesc(Long conversationId)` 를 더한다. 자동 수집 MySQL 검사(`RepositoryQueryMysqlTest`)가 받는 인자 모양이라 따로 더하지 않는다.

### 7. port 구현 `CheckSpotAnswerResults`

신규 `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckSpotAnswerResults.java`(`@Component`, `CheckSpotAnswers` 구현).

1. 살펴보기 줄을 `findFirstByConversationIdOrderByIdDesc` 로 찾는다.
2. 블록을 `parser.read(text)` 로 읽는다. 블록이 없거나 살펴보기 줄이 없으면 `CHECK_ANSWER`: `lines` 는 비고, `detail` 은 `parser.withoutBlock(text)`, `rootExecutionId` 는 이어진 turn 의 루트, 이름표는 `CheckResultMessages.agentOf(살펴보기 줄의 agentId, 없으면 요청의 agentId)`. `detail` 이 비면 빈 값이다.
3. 블록이 있으면: `announcedSince(checks, check.userId(), check.agentId(), now - digestWindow)` 로 이미 알린 것을 읽고, 발견마다 `FindingJudgement.judge(finding, check.startedAt(), now, keys)` 로 판정한다. 재료는 `new CheckResultMaterial(새 발견, block.questions(), block.sourceFailures(), renderer.render(block, judged))` 다.
4. 블록 제안이 있으면 `followUps.proposeSuggestion(rootExecutionId, items)` 로 저장한다. 실패는 로그만 남긴다. 저장한 뒤에 줄을 만든다(제안 수가 맞게).
5. `resultMessages.message(check.agentId(), conversationId, rootExecutionId, null, material)` 를 돌려준다. 다섯 칸이 모두 비면 빈 값이다.

### 8. 이 phase 를 검증하는 테스트

- 신규 `backend/src/test/java/com/bifos/assistant/proactive/CheckSpotAnswerMessageTest.java`(`@BackendIntegrationTest`, `@DelegationWakeEnabled`, `ProactiveTestSupport` 상속). 준비: 쓰기를 허용한 에이전트의 단추 살펴보기가 첫 turn 에서 살펴보기 트리의 `PENDING` 승인 줄을 만든다(`CheckResultMessageTest.approvalLine` 과 같은 방법). 그 뒤 승인 줄을 `SUCCEEDED` 로 바꾸고(실행 시각과 결과 글 포함) `ConnectorActionChanged(점검 자리 번호, 승인 공개 번호)` 를 내 자동 turn 을 연다. 대역 Hermes 의 다음 답을 사례마다 바꾼다.
  - 블록(새 발견 하나, 제안 둘)이 있는 답: 기본 대화에 새 결과 메시지가 하나 더 생기고 `kind` 가 `CHECK`, 이름표 코드가 그 에이전트, 줄에 `FINDING` 과 `할 일 2건을 제안했어요` 가 있고, `rootExecutionId` 가 이어진 turn 의 루트다. `[옮긴 결과]` 줄이 없다. `follow_up` 에 그 루트로 낸 `PROPOSED` 줄이 2개이고 그 `conversation_id` 가 기본 대화다(결과 메시지 아래 카드로 붙는 열쇠).
  - 처음 살펴보기가 발견 X 와 승인 줄을 남겨 보고를 만든 뒤 이어진 답이 X 만 다시 낸다: 새 결과 메시지가 없다(이미 알린 것 판정).
  - 블록이 없는 답: `kind` 가 `CHECK_ANSWER`, 이름표 코드가 그 에이전트, 줄이 비고, `detail` 이 답 글이다. `[옮긴 결과]` 줄이 없다.
  - 블록이 있는데 다섯 칸이 모두 빈 답(무소식, 제안 없음): 새 결과 메시지가 없다.
- `backend/src/test/java/com/bifos/assistant/proactive/CheckResultParserTest.java`: `withoutBlock` 이 블록 앞 글만 돌려주고, 닫히지 않은 블록과 느슨한 태그도 잘라내며, 태그가 없으면 원문을 돌려주는 사례.
- 기존 `backend/src/test/java/com/bifos/assistant/chat/DelegationWakeServiceTest.java` 는 보관함 대화의 옮긴 줄을 그대로 본다. 고치지 않고 다시 돌린다.

## 검증

```bash
cd backend && ./gradlew test --tests '*CheckSpotAnswerMessageTest' --tests '*CheckResultParserTest' --tests '*CheckResultMessageTest' --tests '*DelegationWakeServiceTest' --tests '*ProactiveCheckTurnTest' --tests '*ArchitectureRulesTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/port/CheckSpotAnswers.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/dto/CheckSpotAnswer.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/chat/nextturn/application/DelegationWakeService.java` | 수정 (점검 자리의 답을 port 로 결과 메시지로 적는다) |
| `backend/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomResult.java` | 수정 (`CHECK_ANSWER`) |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 (이미 알린 것 읽기를 정적 도우미로) |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultMessages.java` | 수정 (결과 메시지 만들기를 메서드 하나로) |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultParser.java` | 수정 (`withoutBlock`) |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 (자리 번호로 찾기) |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckSpotAnswerResults.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/CheckSpotAnswerMessageTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/CheckResultParserTest.java` | 수정 |
