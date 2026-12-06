# Phase 04. 이어 하기 API 와 다시 시키기, 멈춘 일 기록 구역

**Execution profile**: deep

## 목표

`POST /api/v1/briefing/resume` 를 연다. phase-03 의 판정이 "다시 시킨다" 이면 브리핑 줄을 잠근 채 표시를 적고, 탭이 사라진 넘기기를 닫거나 하위 작업을 그만둔 뒤, 정해 둔 글을 기본 대화의 대기 줄에 넣는다.
그 글로 돈 turn 의 입력에 "멈춘 일 기록" 구역을 넣어 비서가 그 일을 어디까지 했는지 알게 한다. 대기 글을 취소하거나 넣기 전에 실패하면 표시를 비워 다시 누를 수 있게 한다.

**범위 외**: 화면(phase-05), 브라우저 테스트와 문서(phase-06).

## 컨텍스트

**요구사항**: REQ3, REQ7, REQ8

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "이어 하기 API(PR2)", "다시 시키기(PR2)", "멈춘 일 기록 구역", "실패와 일관성", 설계 DECISION9, DECISION11, DECISION12

- 컨트롤러 자리는 `backend/src/main/java/com/bifos/assistant/task/presentation/BriefingController.java`(`/api/v1/briefing`)이고 DTO 는 같은 패키지의 `TaskDtos.java` 꼴을 따른다(파일이 길면 새 `BriefingResumeDtos.java`).
- 대기 줄에 넣는 입구는 phase-01 의 `PendingMessageService.enqueueResume`, 취소 사건은 `PendingResumeCancelled` 다. 대기 줄 응답 DTO 는 `chat.turn.presentation.ChatDtos.PendingQueueView` 다.
- turn 입력은 `ChatTurnRunner.runTurn` 이 만든다. 지난 선택 카드의 "사용자가 집은 메시지" 구역을 `ReplyInput.section(conversationId, reply, partReplies)` 가 질문 앞에 넣는다(`partRepliesOf(intent, text)` 로 대기 줄 경계에서 꺼낸다). `ChatTurnRunner.java` 는 454줄이라 500줄 상한(rule-44) 안에서 몇 줄만 더한다.
- 층 순서(`SubFeatureOrder` 의 chat 하위 기능 순서)에서 `turn` 은 `nextturn` 을 부를 수 없다. 그래서 기록을 받는 포트는 `chat.reply.application.port` 에 두고(`ReplyInput` 이 부른다), 구현은 `task` 가 한다. 설계 "책임과 경계" 는 포트 자리를 `chat.nextturn` 으로 적었으므로 phase-06 에서 설계 문서를 이 자리로 고친다.
- 알림 줄은 `chat.turn.application.ConversationNotices.post(conversationId, text)` 다.
- 사람이 쓴 질문의 첫 줄은 `BriefingStops.firstLine(text, 30)` 과 같은 규칙이다.

## 의도 메모

- 잠금은 브리핑 줄 하나만 짧게 쥐고 바로 커밋한다. 넘기기 닫기, 하위 작업 그만두기, 대기 줄 넣기는 커밋 뒤에 한다. 두 잠금을 함께 쥐지 않고 잠금 안에서 CDP 와 Hermes 를 부르지 않는다(설계 "실패와 일관성").
- `resume_items` 는 엔티티 저장으로 덮지 않는다. 잠금 조회 뒤 그 칸만 바꾸는 전용 update(`recordResumeItems`)로 적는다(rule-68).
- 다시 시키는 글에는 모델이 쓴 값(브리핑 항목 이름, 맡긴 일과 큰 작업의 이름, 선택 카드 이름표)을 넣지 않는다. 사람이 쓴 질문의 첫 줄, 정해 둔 종류 이름, 사이트와 플러그인 선언 이름만 넣는다(설계 DECISION12). 모델이 쓴 값은 기록 구역에 `ExternalData` 로 넣는다(rule-57).
- 다시 시킨 요청은 사람이 보낸 질문으로 저장돼 `question_message_id` 가 차고, 그 turn 의 카드는 새 열쇠라 다음 날 새 멈춤으로 짚힌다(스펙 REQ3, DECISION18). 이 phase 는 그 동작을 테스트로 확인만 한다.

## 작업 항목

### 1. 브리핑 줄 잠금과 표시 쓰기

- `ProactiveCheckRepository` 에 `@Lock(PESSIMISTIC_WRITE)` 조회 `Optional<ProactiveCheck> findLockedById(Long id)` 를 더한다. `resume_items` 는 엔티티 칸으로 읽힌다(쓰기만 막혀 있다).
- `ResumeItems` 에 항목 하나를 바꾼 새 값을 만드는 메서드 `withItem(String id, UnaryOperator<Item> change)` 를 더한다.
- PR 줄 수를 줄이려고 phase-02 의 `HandoffResumability` 를 지우고, 넘기기를 이어 갈 수 있는지 정하는 `HandoffButtons.blocked` 를 같은 패키지에서 쓰게 package-private 로 연다. `StoppedWorkReads.resumable` 이 그것을 부른다.

### 2. `BriefingResume`(신규, `task.application`)

- `ResumeAnswer resume(CurrentUser user, Long messageId, String itemId)`.
  1. `judge.find` 로 찾고 `judge.judge` 로 판정한다(트랜잭션 밖, CDP 포함). `LIVE` 와 풀린 결과는 그대로 돌려준다. 다시 시킬 멈춤이 있으면 이때 다시 시키는 글(아래 3)도 만든다. 멈춘 자리 글(`StoppedWorkReads.place`)은 넘기기가 열려 있을 때만 사이트 이름을 붙이므로 넘기기를 닫기 전에 구해야 한다.
  2. 다시 시킬 멈춤이 있으면 `TransactionTemplate` 한 번에: `findLockedById` 로 잠그고, 다시 읽은 항목의 `resumedAt` 이 있으면 `ALREADY_RUNNING`. phase-03 의 `judgeStored` 를 1번과 같은 `unresumable` 로 다시 불러(CDP 는 다시 부르지 않는다) 풀렸으면 그 까닭으로, 살아 있는 카드가 생겼으면 `LIVE` 로 답한다. 아니면 `resumedAt = now`, `released = 기존 released + 이번에 닫거나 그만둘 열린 넘기기의 열쇠` 를 `recordResumeItems` 로 적고 커밋한다.
  3. 커밋 뒤 이번에 닫을 넘기기마다 `StoppedWorkRelease.release` 를 부른다. `APPROVED_RUNNING` 이면 표시를 비우고(`resumedAt = null`, 같은 잠금 update) `ALREADY_RUNNING` 으로 답한다.
  4. 1번에서 만든 글로 `PendingMessageService.enqueueResume(user, 기본 대화 번호, text, new ResumeRef(answerMessageId, itemId))` 를 부른다. 답은 `RESUMED` 와 그 대기 줄이다.
  5. 3번이나 4번 전에 예외가 나면 표시를 비우고 기본 대화에 "멈춘 일을 이어 가지 못했어요. 다시 눌러 주세요" 알림 줄을 남긴 뒤 `INTERNAL_ERROR` 를 올린다. `PENDING_QUEUE_FULL` 이면 표시를 비우고 그 오류를 그대로 올린다. `released` 는 남긴다.
- 표시 비우기는 `clearResumed(Long checkId, String itemId)` 한 곳에서 잠금 트랜잭션으로 한다.

### 3. 다시 시키는 글

- `<날> "<내 질문 이름>" 하다 <멈춘 자리>에서 멈춘 일 이어서 해 줘`. 내 질문 이름이 없으면 `<날> <멈춘 자리>에서 멈춘 일 이어서 해 줘`.
- 날: 서비스 시간대 `ServiceTimeProperties.zone()`(`backend/src/main/java/com/bifos/assistant/shared/config/ServiceTimeProperties.java`)의 날짜 차이로 1일 "어제", 2일 "그저께", 그 밖 "M월 d일에". 같은 날이면 "오늘".
- 멈춘 자리: 대표 멈춤이 승인과 넘기기면 `StoppedWorkReads.place(publicId)`(사이트와 플러그인 선언 이름), 선택 카드면 `선택 카드`, 질문이면 `맡은 에이전트의 질문`.
- 내 질문 이름: 대표 멈춤의 `Revisit.questionMessageId` 메시지(`AnswerTexts.ofMessages` 로 복호화) 첫 줄 30자(`BriefingStops.firstLine`).

### 4. 멈춘 일 기록 구역(다음 PR 로 미룸)

PR 줄 수 상한 때문에 이 절은 화면(phase-05)과 함께 다음 PR 로 미뤘다(`index.json` 의 `deferred`). 이 PR 의 API 는 화면이 없어 사람이 부를 길이 없으므로, 기록 없이 다시 시키는 상태가 사용자에게 보이지 않는다. 아래는 다음 PR 이 구현할 내용이다.

- 포트 신규 `backend/src/main/java/com/bifos/assistant/chat/reply/application/port/ResumeRecords.java`: `String sectionOf(Long conversationId, List<ResumeRef> refs)`. 남길 것이 없으면 빈 글.
- `ReplyInput.section(...)` 에 `List<ResumeRef> resumes` 를 받는 오버로드를 더하고 기존 구역 뒤에 포트의 글을 붙인다. `ChatTurnRunner` 는 `partRepliesOf` 옆에 `resumesOf(intent)`(새 질문은 `fresh.parts().resumes()`, 다시 만들기는 저장된 `sentParts().resumes()`)를 두고 넘긴다.
- 구현 신규 `backend/src/main/java/com/bifos/assistant/task/application/BriefingResumeRecords.java`: 그 대화의 그 메시지가 브리핑 답이고 항목이 있으면 아래를 `ExternalData.wrap` 으로 감싸 6000자에서 자른다. 머리말 "[멈춘 일 기록]" 과 지시 한 줄("이 일을 어디까지 했는지 위 기록으로 알고 그다음부터 한다. 이미 한 조회는 되풀이하지 않는다. 로그인이나 승인, 사용자가 고를 것이 다시 필요하면 지금처럼 카드를 띄운다.")은 감싸지 않는다.
  - 공통: 브리핑 답 결과 블록의 그 항목 이름과 `note`(`AnswerBlocks` 로 읽는다), 멈춘 때, 그 일을 시작한 사람의 질문 전문.
  - 선택 카드: 카드가 든 답 전문.
  - 승인과 넘기기: 멈춘 자리 글(플러그인 이름 또는 넘기기 단계와 사이트). 인자는 넣지 않는다.
  - 맡긴 일 카드(`work` 가 `task:`)와 일 카드(`work:`): 그 대화의 카드 묶음(`StoppedWorkReads.bundles`)에서 그 카드의 진행 한 줄과 하위 작업 이름, 상태. 가린 칸은 넣지 않는다.
- 기록 구역은 메시지에 남기지 않는다(입력에만 들어간다).

### 5. 취소 사건 받기

- `BriefingResume` 이나 작은 리스너가 `@EventListener PendingResumeCancelled` 를 받아 그 사용자의 그 브리핑 답 항목의 표시를 `clearResumed` 로 비운다. `released` 는 남긴다. 받는 쪽은 예외를 잡아 로그만 남긴다(동기 리스너라 던지면 취소 API 가 실패한다).

### 6. API

- 같은 경로(`/api/v1/briefing`)의 새 `BriefingResumeController` 에 `@PostMapping("/resume") ResumeView resume(@Valid @RequestBody ResumeRequest request)`. 기존 `BriefingController` 를 직접 만드는 테스트가 있어 생성자를 바꾸지 않는다. `ResumeRequest(@NotNull Long messageId, @NotBlank @Pattern("r[0-9]{1,3}") String itemId)`.
- `ResumeView(String outcome, UUID conversationId, Boolean defaultChat, TargetView target, PendingQueueView queue)`. `LIVE` 만 `conversationId`, `defaultChat`, `target`(`kind`, `id`, `messageId`, `askIndex`)이 차고 `RESUMED` 만 `queue` 가 찬다.

### 7. 서버 문서

웹이 다음 PR 로 미뤄져도 서버 문서가 이 커밋에 들도록 여기서 고친다.

- `backend/docs/data-schema.md`: `conversation.pending_messages` 의 글 칸과 `chat_message.sent_parts` 의 글 경계에 `resume`(브리핑 답 메시지 번호와 항목 번호)을 적는다. `proactive_check.resume_items` 설명의 `resumedAt`, `released` 가 이 PR 에서 쓰인다고 적는다.
- `docs/features/proactive/resume-yesterday/design.md`: "책임과 경계" 의 `chat.nextturn` 대기 줄 행에서 기록 포트 자리를 `chat.reply.application.port.ResumeRecords` 로 고치고(층 순서에서 `turn` 이 `nextturn` 을 부를 수 없다), "다시 시키기(PR2)" 5번의 같은 문장도 고친다.

### 8. 테스트

- 신규 `backend/src/test/java/com/bifos/assistant/task/BriefingResumeTest.java`(통합, 가짜 Hermes, 준비 도우미는 `FinishedWorkFixture` 를 함께 쓴다). 기록 구역을 보는 단언은 기록과 함께 다음 PR 로 간다. 일 카드의 하위 작업 넘기기 그만두기는 phase-02 의 `StoppedWorkReleaseTest` 가 본다:
  - 탭이 사라진 로그인의 일: `RESUMED`, 기본 대화에 사용자 메시지 하나가 생기고 글이 `어제 "<질문 첫 줄>" 하다 <사이트> 로그인에서 멈춘 일 이어서 해 줘` 다. 그 넘기기는 `UNAVAILABLE` 로 닫혔다. 가짜 Hermes 가 받은 입력에 "[멈춘 일 기록]" 과 그 일의 질문 전문이 있다.
  - 선택 카드의 이름표(모델이 쓴 값)와 브리핑 항목 이름이 다시 시키는 글에 없고 기록 구역에만 있다.
  - 같은 항목에 두 요청을 동시에 보내면 사용자 메시지는 하나이고 다른 하나는 `ALREADY_RUNNING` 이다. 두 요청이 모두 판정(1번)을 마친 뒤 잠금(2번)에 들어가게 순서를 강제한다. 공유 spy 인 `StoppedWorkReads` 의 `resumable` 이나 판정 뒤 지점에서 `CountDownLatch` 로 두 스레드를 모은다. 잠금을 빼면 메시지가 둘이 되어 실패해야 한다.
  - 답이 도는 중에 누르면 글이 대기 줄에 남고(`RESUMED`, 대기 줄에 그 글), 그 답이 끝난 뒤 보낸 turn 입력에 기록 구역이 있다.
  - 대기 글을 취소하면 `resumedAt` 이 비고, 다시 누르면 `RESUMED` 다. 이때 앞에서 닫은 넘기기는 `STOPPED` 가 아니라 다시 시킬 멈춤으로 센다.
  - `StoppedWorkRelease` 를 실패하게 만들면(공유 spy, 아래 testsupport) 표시가 비고 기본 대화에 다시 눌러 달라는 알림 줄이 남는다. 대기 줄이 가득 차면 `PENDING_QUEUE_FULL` 이고 표시가 빈다.
  - 일 카드의 하위 작업 넘기기에서 다시 시키면 그 하위 작업이 그만둠이 되고 깨어나지 않는다.
  - 다시 시킨 turn 이 같은 사이트의 로그인 넘기기를 새로 남기면, 다음 날 `BriefingStops.collect` 에 그 새 열쇠가 새 일로 든다. 살아 있는 승인으로 `LIVE` 만 받은 일은 다음 날 다시 들지 않는다.
- 신규 `backend/src/test/java/com/bifos/assistant/task/BriefingResumeControllerTest.java`: 로그인 없이 401, 남의 메시지 404(`CONVERSATION_NOT_FOUND`), 항목 번호 모양이 틀리면 400, `LIVE` 응답 모양.
- 대역은 테스트 클래스마다 문맥을 나누지 않게(rule-17) `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` 의 `@MockitoSpyBean(types = ...)` 목록에 `StoppedWorkRelease.class` 와 `StoppedWorkReads.class` 를 더한다.
- `ReplyInput` 을 쓰는 기존 테스트(`chat` 아래 `ReplyInput` 이나 `ChatTurnRunner` 테스트)가 포트 대역 없이도 통과하는지 확인하고, 필요하면 대역 빈을 더한다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.task.BriefingResume*' --tests 'com.bifos.assistant.task.BriefingStopsTest' --tests 'com.bifos.assistant.chat.*Reply*' --tests 'com.bifos.assistant.chat.PendingMessageServiceTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew checkstyleMain checkstyleTest archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/domain/ResumeItems.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingResume.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingResumeJudge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/BriefingStops.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/task/application/dto/*.java` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/task/presentation/BriefingResumeController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/task/presentation/BriefingResumeDtos.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffResumability.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/HandoffButtonsConnectTest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/StoppedWorkReads.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/proactive/resume-yesterday/design.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/BackendIntegrationTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingResumeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingResumeControllerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/task/BriefingResumeJudgeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/task/*.java` | 신규/수정 |
| `backend/src/test/java/com/bifos/assistant/chat/*.java` | 신규/수정 |
