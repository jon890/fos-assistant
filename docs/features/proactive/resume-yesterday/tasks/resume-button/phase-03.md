# Phase 03. 누른 때 그 일의 멈춤을 다시 판정한다

**Execution profile**: deep

## 목표

브리핑 답 메시지와 항목 번호로 짚은 일을 찾고, 그 일의 멈춤마다 지금 상태를 다시 판정해 "살아 있는 카드로 간다", "다시 시킨다", "이미 풀렸다(까닭)" 가운데 하나로 정하는 `task` 의 판정 서비스를 만든다.
API 와 다시 시키기는 phase-04 가 이 판정 위에 만든다.

**범위 외**: API, 잠금과 표시 쓰기, 넘기기 닫기, 대기 줄(phase-04). 화면(phase-05).

## 컨텍스트

**요구사항**: REQ6, REQ8

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "이어 하기 API(PR2)" 1~4번과 판정 표, "짚은 일 기록"

- 짚은 일은 브리핑 줄 `proactive_check.resume_items` 의 `ResumeItems.Item`(`backend/src/main/java/com/bifos/assistant/proactive/check/domain/ResumeItems.java`)이다. `stops` 는 멈춤 열쇠(`action:<공개 번호>`, `ask:<메시지 번호>`, `question:<물은 실행 번호>`), `lead` 는 대표 멈춤, `resumedAt` 과 `released` 는 이 PR 이 쓴다.
- 브리핑 줄은 `ProactiveCheck`(`root_execution_id` 가 브리핑 turn 의 루트 실행)이고 엔티티는 `resume_items` 를 쓰지 않는다(`insertable = false, updatable = false`). 쓰기는 `ProactiveCheckRepository.recordResumeItems` 같은 전용 update 다(rule-68).
- 브리핑 답은 기본 대화(`ConversationPurpose.ROOM`)의 ASSISTANT 메시지이고 `chat_message.execution_id` 가 브리핑 루트 실행이다. 다시 만들기로 새 버전이 생겼으면 `replacesMessageId` 를 따라 첫 버전의 실행 번호로 찾는다.
- PR1 의 `BriefingStops`(`backend/src/main/java/com/bifos/assistant/task/application/BriefingStops.java`)가 멈춤을 고르는 규칙(지운 대화, 점검 대화, 사람이 없는 트리, 그만둔 카드, 실패한 일, 도는 일의 선택 카드, 만료 승인 뒤 새 줄, 입력창에 쓴 답으로 이어진 카드)을 모두 갖는다. 같은 규칙을 다시 쓰지 않고 이 클래스에 "지금도 멈춤인가" 를 묻는 메서드를 더한다.
- 승인과 넘기기의 지금 상태와 이어 갈 수 있는지는 phase-02 의 `StoppedWorkReads.states`, `resumable` 이다.

## 의도 메모

- 판정 결과 enum `ResumeOutcome`: `LIVE`, `RESUMED`, `ALREADY_RUNNING`, `STOPPED`, `FINISHED`. 이 phase 의 판정은 `RESUMED` 대신 "다시 시킬 멈춤 목록" 을 돌려준다.
- 선택 카드의 열림 기한은 웹 `web/src/lib/ask-state.ts` 의 `ASK_OPEN_MS`(24시간)와 같다. 서버 상수 옆에 그 파일을 적는다.
- `released` 에 든 열쇠는 늘 "다시 시킬 멈춤" 이다. 이 기능이 닫거나 그만둔 것이라 "그만둔 일이에요" 로 세지 않는다(설계 검증 전략 REQ8 행).
- CDP(`resumable`)는 트랜잭션 밖에서 부른다. 판정 서비스 메서드에 `@Transactional` 을 붙이지 않는다.

## 작업 항목

### 1. `BriefingStops.revisit`

- `public Map<String, Revisit> revisit(CurrentUser owner, Collection<String> keys, Instant since)`: `collect` 와 같은 읽기 전용 트랜잭션에서 `Scan` 을 돌리되, 짚은 기록으로 빼기와 50건 자르기를 하지 않는다. 그 열쇠의 멈춤마다 `Revisit(String key, RevisitState state, Long conversationId, boolean defaultChat, Integer askIndex, Long questionMessageId)` 를 돌려준다.
  - `RevisitState`: `OPEN`(`keep` 과 `live` 를 통과), `CONVERSATION_GONE`(지운 대화), `CARD_STOPPED`(그만둔 카드), `FAILED`(그 일의 마지막 실행이 실패), `RUNNING`(아직 도는 일의 선택 카드), `EXPIRED_CONTINUED`(만료 승인 뒤 같은 일에 새 줄), `ANSWERED`(선택 카드에 답했거나 입력창 답으로 이어짐), `UNATTENDED`(사람이 없는 트리).
  - 선택 카드는 `OpenAsks` 에 답하지 않은 카드로 나오지 않으면 Found 가 생기지 않는다. 그래서 열쇠가 `ask:` 인데 Found 가 없거나 `continued` 로 빠졌으면 `ANSWERED` 로 맵에 넣는다. 질문 열쇠가 열린 질문으로 나오지 않으면 `ANSWERED` 다.
  - `askIndex` 는 선택 카드의 답하지 않은 첫 카드 순번(phase-02 의 `OpenAsk.askIndex`), `questionMessageId` 는 그 멈춤의 이름 루트(`Found.nameRoot`) 실행의 사람 질문 번호다. phase-04 가 다시 시키는 글과 기록 구역에 쓴다.
- `keep` 의 판정을 `RevisitState` 를 돌려주는 작은 함수로 나눈다(`keep` 은 그 함수가 `OPEN` 인지로 바뀐다). `collect` 의 결과는 바뀌지 않아야 한다(`BriefingStopsTest` 가 그대로 통과).
- 파일이 500줄 상한(rule-44)을 넘으면 `Revisit` record 와 까닭 판정을 같은 패키지의 새 파일로 뺀다.

### 2. `BriefingResumeJudge`(신규)

- `backend/src/main/java/com/bifos/assistant/task/application/BriefingResumeJudge.java`.
- `ResumeFound find(CurrentUser user, Long messageId, String itemId)`: 메시지가 요청자의 기본 대화 ASSISTANT 답이고, 그 실행(다시 만든 버전이면 첫 버전의 실행)이 루트인 브리핑 줄이 있고, 그 줄의 `resume_items` 에 그 항목이 있어야 한다. 아니면 `ApiException(ErrorCode.CONVERSATION_NOT_FOUND)`(rule-49, 남의 대화와 같은 응답). `ResumeFound(Long checkId, Long conversationId, Long answerMessageId, ResumeItems.Item item)`.
  - 브리핑 줄 조회: `ProactiveCheckRepository` 에 `Optional<ProactiveCheck> findByUserIdAndTriggerAndRootExecutionId(Long userId, CheckTrigger trigger, Long rootExecutionId)` 를 더한다.
- 판정은 둘로 나눈다. `ResumeVerdict judgeStored(CurrentUser user, ResumeFound found, Instant now, Set<String> unresumable)` 는 DB 만 읽는다(CDP 없음). `unresumable` 은 이어 갈 수 없다고 이미 판정한 열린 넘기기의 열쇠다. `ResumeVerdict judge(CurrentUser user, ResumeFound found, Instant now)` 는 열린 넘기기마다 `StoppedWorkReads.resumable` 을 트랜잭션 밖에서 부른 뒤 `judgeStored` 를 부른다. phase-04 는 잠금 안에서 `judgeStored` 를 같은 `unresumable` 로 다시 부른다.
- `item.resumedAt()` 이 있으면 `ALREADY_RUNNING`. 아니면 `BriefingStops.revisit(user, item.stops(), item.stoppedAt().minus(SCAN_MARGIN))`(7일. 선택 카드의 멈춘 때는 답을 저장한 때라 같은 turn 의 플러그인 줄이 그보다 앞선다) 와 `StoppedWorkReads.states` 로 멈춤마다 아래 표로 나눈다. 대표 멈춤(`lead`)을 먼저, 나머지는 `stops` 순서로 본다.

| 멈춤 | 살아 있음(`LIVE` 대상) | 다시 시킨다 | 풀림의 까닭 |
| --- | --- | --- | --- |
| `released` 에 든 열쇠 | | 늘 | |
| `CONVERSATION_GONE`, `CARD_STOPPED` | | | 그만둠 |
| `FAILED`, `UNATTENDED` | | | 끝남 |
| `RUNNING`, `ANSWERED`, `EXPIRED_CONTINUED` | | | 이어 가는 중 |
| 승인 `PENDING`, `OPEN` | `expiresAt` 이 `now` 뒤 | `expiresAt` 이 지났다 | |
| 승인 `UNKNOWN` | 확인하지 않았다 | | 확인했다면 끝남 |
| 승인 `EXPIRED`, `OPEN` | | 늘 | |
| 승인 `REJECTED` | | | 그만둠 |
| 승인 그 밖(`EXECUTING`, `WAITING`, `SUCCEEDED`, `FAILED`) | | | 이어 가는 중 |
| 열린 넘기기, `OPEN` | `unresumable` 에 없다 | `unresumable` 에 있다 | |
| 닫힌 넘기기 | | `UNAVAILABLE` | `STOPPED` 는 그만둠, 그 밖은 이어 가는 중 |
| 선택 카드, `OPEN` | 기본 대화이고 저장한 지 24시간 전 | 그 밖 | |
| 질문, `OPEN` | 늘 | | |
| 맵에도 상태 줄에도 없는 열쇠(실패한 일 등) | | | 끝남 |

- 결과 `ResumeVerdict(ResumeOutcome outcome, ResumeTarget target, List<String> resend)`:
  - 살아 있는 멈춤이 있으면 맨 위의 것으로 `LIVE` 와 `ResumeTarget(kind, id, messageId, askIndex, conversationId, defaultChat)`. `kind` 는 `approval`, `handoff`, `ask`, `question`. `ask` 의 `askIndex` 는 `Revisit.askIndex` 다.
  - 살아 있는 것이 없고 다시 시킬 멈춤이 있으면 `outcome = null`(phase-04 가 `RESUMED` 로 만든다)과 `resend` 목록.
  - 모두 풀렸으면 그만둠이 하나라도 있으면 `STOPPED`, 끝남이 있으면 `FINISHED`, 그 밖은 `ALREADY_RUNNING`.
- 신규 `backend/src/main/java/com/bifos/assistant/task/application/dto/ResumeOutcome.java`. `ResumeVerdict`, `ResumeTarget`, `ResumeFound` 는 `task.application.dto` 에 둔다.

### 3. 테스트

- 신규 `backend/src/test/java/com/bifos/assistant/task/BriefingResumeJudgeTest.java`(통합 테스트, `BriefingStopsTest` 의 준비 도우미와 `FinishedWorkFixture` 를 따른다. 브리핑 줄은 `ProactiveCheck` 를 저장한 뒤 `recordResumeItems` 로 항목을 적는다):
  - 만료 전 승인 하나의 일은 `LIVE` 이고 대상이 그 승인이다. 승인 상태는 바뀌지 않는다.
  - 다른 대화의 승인은 `LIVE`, `defaultChat` 거짓, 대상 대화 번호가 그 대화다.
  - 만료된 승인(뒤 줄 없음), 탭이 사라진 로그인 넘기기(`resumable` 거짓, 대역 `BrowserLeftTabs` 나 연결을 끊어 만든다), 25시간 지난 선택 카드는 다시 시킬 멈춤이다.
  - 답한 선택 카드(카드의 답 꼴인 다음 내 글)와 입력창 답으로 같은 플러그인 일이 이어진 카드는 `ALREADY_RUNNING` 이다(`FINISHED` 가 아니다).
  - 마지막 실행이 실패한 일의 승인은 `FINISHED` 다.
  - 사람이 로그인을 마쳐 `DONE` 으로 닫힌 넘기기는 `ALREADY_RUNNING`, `STOPPED` 로 닫힌 넘기기와 지운 대화는 `STOPPED`, 거절한 승인은 `STOPPED`.
  - `released` 에 든 닫힌 넘기기는 다시 시킬 멈춤이고 `STOPPED` 가 아니다.
  - `resumedAt` 이 있으면 `ALREADY_RUNNING`.
  - 남의 메시지, 기본 대화가 아닌 답, 항목 번호가 없는 답은 `CONVERSATION_NOT_FOUND`.
- `BriefingStopsTest` 를 그대로 돌려 `collect` 가 바뀌지 않았음을 본다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.task.BriefingResumeJudgeTest' --tests 'com.bifos.assistant.task.BriefingStopsTest' --tests 'com.bifos.assistant.proactive.ProactiveCheckRepositoryTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingStops.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingResumeJudge.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingStop*.java` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/ResumeOutcome.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/ResumeVerdict.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/ResumeTarget.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/ResumeFound.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/RevisitState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/Revisit.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingResumeJudgeTest.java` | 신규 |
