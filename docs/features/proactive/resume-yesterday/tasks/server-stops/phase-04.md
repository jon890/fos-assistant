# Phase 04. 한 사용자의 멈춘 일을 모으고 일 하나로 묶고 짚은 것을 뺀다

**Execution profile**: standard

## 목표

`task` 의 새 `BriefingStops.collect(owner, now)` 가 승인과 넘기기 줄, 일하던 답의 답하지 않은 선택 카드, 맡은 에이전트의 열린 질문을 모아 설계의 빼는 규칙을 적용하고, 일 하나로 묶어 `BriefingContext.Stop` 목록(이른 것부터 50건, 번호 `r1` 부터)을 낸다.

**범위 외**: 발화가 이 목록을 부르는 일과 설정 연결(phase 05), 선택 카드의 답함 읽기(phase 03 의 `OpenAsks`). PR2 의 넘기기 이어 가기 판정(`HandoffButtons.blocked` 꺼내기)은 이 PR 이 부르지 않아 PR2 로 미룬다.

## 컨텍스트

**요구사항**: REQ2, REQ3

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "멈춘 일 모으기", "일 하나로 묶기", "짚은 일 기록", 설계 DECISION4, DECISION5, DECISION6, DECISION10, DECISION13, 스펙 DECISION2, DECISION10, DECISION12, DECISION15, DECISION17

- 카드 묶음: `DelegatedTaskCards.bundles(user, conversationId)`(패키지 안 메서드, 부르는 쪽이 트랜잭션)과 `TaskCardBundle`, `TaskCardView`(`answerExecutionId`, `taskId`, `workId`, `state`, `title`, `subtasks`, `asks`), `TaskActionRow`
- 질문: 질문 카드 PR1 이 머지돼 일 카드의 `TaskCardView.asks`(`WorkAskView`, `AskState.OPEN`)로 이미 계산된다. 이 phase 가 질문 출처를 넣는다(설계 "다른 기능과 맞물리는 곳"). 일로 올리기(질문 카드 PR5)는 아직 없어 "올린 일" 빼기는 그 PR 이 더한다
- 넘기기 사이트 이름: `HandoffSiteNames.of(ConnectorAction)`(패키지 안, CDP 를 불러 트랜잭션 밖), 플러그인 이름: `ConnectorHandoffs.titleOf(String)`
- 넘기기 단계 이름: `HandoffNeed` 값마다 한 줄(로그인과 연결은 사이트와 서비스 이름을 붙인다)
- 전달 기록: `ResultDeliveryRecorder.delegationTurns(conversationId)`(맡긴 실행 번호 → 결과를 전한 turn 의 실행 번호)
- 내 브라우저 도구: `WithheldToolContent.browser(toolName)`, 사건은 `execution_event` 의 `TOOL_STARTED`
- 대화: `OwnConversations.activeOf(user, ids)`(지운 대화는 빠진다), `ConversationPurpose.isCheck()`, 기본 대화는 `ROOM`
- 이름: `AnswerTexts.ofMessages(conversationId, ids)` 로 루트 실행의 `question_message_id` 글을 읽는다
- 짚은 일: phase 01 의 `ProactiveCheckRepository.findResumeItemsSince(userId, now - window - 1일)`
- 선택 카드: phase 03 의 `OpenAsks.of(conversationId, executionIds)` 와 `OpenAsk.nextQuestionId`
- 멈춤 열쇠 꼴(PR2 가 같은 꼴로 읽는다): 승인과 넘기기 `action:<공개 번호>`, 선택 카드 `ask:<메시지 번호>`, 맡은 에이전트의 질문 `question:<물은 실행 번호>`
- 같은 패키지 밖에서 쓰지 않는 정적 도우미는 package-private 으로 둔다(구조 규칙 "application 직하에는 빈만 둔다")

## 의도 메모

- "뒤에 내 글이 하나라도 있으면 답함" 으로 넓히는 안은 기각했다(설계 DECISION5). 바로 다음 내 글 하나와 같은 일 판정으로 좁힌다
- 카드 계산은 다시 만들지 않는다. 카드에 든 멈춤은 그 카드의 열쇠, 카드 밖 승인과 넘기기는 트리 루트, 결과를 전한 답의 선택 카드는 전달 기록으로 찾은 원래 루트다(설계 DECISION6)
- 사이트나 서비스 이름으로 갈라지는 코드를 더하지 않는다
- 모으기의 예외는 phase 05 의 발화가 잡고 로그만 남긴다

## 작업 항목

### 1. 저장소 조회

`AgentExecutionRepository` 는 파일 길이 상한(500줄)에 가까워 새 조회를 `task` 의 새 저장소에 모은다.

- `backend/src/main/java/com/bifos/assistant/task/infra/StopActionRow.java` 신규: `publicId, conversationId, originExecutionId, connectorId, status, need, handoffAt, createdAt, decidedAt, expiresAt`
- `backend/src/main/java/com/bifos/assistant/task/infra/BriefingStopQueries.java` 신규(`Repository<AgentExecution, Long>`, JPQL):
  - `findStopRows(userId, since, statuses)`: 대화가 있고 `createdAt >= since` 이거나 넘기기 시각이 `since` 뒤이며, 상태가 `PENDING`, `EXPIRED` 이거나 주인이 확인하지 않은 `UNKNOWN` 이거나 닫히지 않은 넘기기인 판정 줄
  - `findDecisionOrigins(userId, since)`: 그 기간의 모든 판정 줄의 `originExecutionId, connectorId, createdAt`
  - `findBrowserToolExecutions(userId, since)`: 그 사용자의 기간 안 실행의 `TOOL_STARTED` 사건 가운데 도구 이름에 `browser` 나 `service_connect` 가 든 것의 실행 번호와 도구 이름. 정확한 판정은 `WithheldToolContent.browser` 로 Java 에서 한다
  - `findTrees(roots)`: `id in :roots or rootExecutionId in :roots` 인 실행
  - `findByQuestionMessageIds(ids)`: 그 질문 메시지로 돈 루트 실행
  - `findOpenQuestionConversations(userId, since)`: `ask.askedAt >= since and ask.answeredAt is null` 인 실행의 대화 번호

### 2. `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReads.java` 신규

`task` 가 부르는 공개 읽기 입구. 머리 주석에 CDP 를 부르는 메서드는 트랜잭션 밖에서만 부른다고 적는다.

- `bundles(CurrentUser, conversationId)`: 읽기 전용 트랜잭션을 열고 `DelegatedTaskCards.bundles` 를 부른다
- `place(UUID publicId)`: 그 판정 줄을 읽어 멈춘 자리 글을 낸다. 로그인 `<사이트> 로그인`, 연결 `<서비스> 연결`, 그 밖 넘기기는 단계 이름(보안 확인, 기기 인증, 자동 접속 확인, 화면 확인, 직접 쓰는 중, 결제, 탭 확인, 마지막 단계), 승인 `<플러그인> 승인`, 결과를 모르는 승인 `<플러그인> 결과 확인`

### 3. `backend/src/main/java/com/bifos/assistant/task/application/BriefingStops.java` 신규

`@Service`, `List<Stop> collect(CurrentUser owner, Instant now, Duration window)`. 트랜잭션을 열지 않고 읽기마다 짧은 읽기 전용 트랜잭션을 쓴다(넘기기 사이트 이름이 CDP 를 부른다). 순서:

1. 넘기기와 승인 줄, 판정 줄 출처, 브라우저 도구 사건을 기간으로 읽고 실행을 읽어 트리 루트마다 일 판정(플러그인 번호 묶음, 브라우저 여부)을 만든다
2. 일 판정이 있는 루트의 대화마다 전달 기록으로 결과를 전한 turn 을 원래 루트에 연결하고, `OpenAsks.of` 로 답하지 않은 선택 카드를 읽는다. 바로 다음 내 글로 돈 turn 의 트리가 같은 플러그인이나 둘 다 브라우저면 이어진 것으로 뺀다
3. 답하지 않은 질문이 있는 대화와 위 멈춤의 대화의 카드 묶음을 읽고, 일 카드의 열린 질문을 멈춤으로 더한다
4. 일 열쇠로 묶는다: 카드에 든 승인과 넘기기와 질문은 `answer:<answerExecutionId>`(없으면 `task:<taskId>`, `work:<workId>`), 카드 밖 승인과 넘기기는 `answer:<트리 루트>`, 선택 카드는 `answer:<답 실행>` 이고 결과를 전한 turn 이면 `answer:<원래 루트>`
5. 뺀다: 멈춘 때가 기간 앞, 루트(결과를 전한 turn 이면 원래 루트도)가 `unattended`, 대화가 지웠거나 점검 종류, 일의 카드가 `STOPPED`, 일의 마지막에 시작한 실행이 `FAILED`, 만료 승인 뒤 같은 일에 새 판정 줄이 있음, 열쇠가 모두 짚은 것
6. 일마다 대표 멈춤(가장 이른 것), 이름 후보(카드 작업 이름, 일 카드는 첫 하위 작업 이름, 그 밖은 루트 질문 첫 줄 30자, 없으면 대화 제목), 멈춘 자리, 기본 대화인지를 정하고, 멈춘 때 순으로 50건까지 `r1` 부터 번호를 붙인다

### 4. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/task/BriefingStopsTest.java` 신규

`ElsewhereWaitsTest` 처럼 실행 줄과 판정 줄, 메시지를 직접 넣고 `collect` 를 부른다.
들어가는 것: 로그인 넘기기, 연결 넘기기, 승인, 만료 승인, 결과를 모르는 승인, 플러그인 판정 줄이 있는 답의 답하지 않은 선택 카드, 내 브라우저 도구만 쓴 답의 답하지 않은 선택 카드, 일 카드의 열린 질문, 다른 대화의 승인, 맡긴 일의 결과를 전한 답의 선택 카드.
들어가지 않는 것: 답 꼴로 답한 카드, 입력창 답으로 같은 플러그인 일이 이어진 카드, 승인한 줄, 만료 뒤 같은 일에 새 판정 줄이 생긴 만료 승인, 실행이 실패한 일, 그만둔(`STOPPED`) 카드의 승인, 아직 도는 일의 카드, 도구 없는 답의 카드, 웹 검색 도구만 쓴 답의 카드, `unattended` 루트의 카드와 승인, 점검 대화의 줄, 짚은 열쇠, 8일 된 줄, 남의 줄.
묶기: 한 루트의 로그인과 승인이 한 항목, 맡긴 일의 승인과 그 결과를 전한 답의 선택 카드가 한 항목. 51건이면 이른 50건.
멈춘 자리 글: 로그인 넘기기는 `<사이트> 로그인`, 승인은 `<플러그인> 승인`, 결과를 모르는 승인은 `<플러그인> 결과 확인`, 선택 카드는 첫 질문 이름표다. 열쇠는 위 꼴(`action:`, `ask:`, `question:`)이다.

## 검증

```bash
(cd backend && ./gradlew test --tests 'com.bifos.assistant.task.BriefingStopsTest' --tests 'com.bifos.assistant.connector.handoff.ElsewhereWaitsTest' --tests 'com.bifos.assistant.chat.OpenAsksTest')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/infra/StopActionRow.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/infra/BriefingStopQueries.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReads.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingStops.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingStopsTest.java` | 신규 |
