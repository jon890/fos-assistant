# Phase 04. 새 최상위 패키지 finishedwork 가 네 기록을 완료한 일 줄로 모으고 HTTP 경로를 연다

**Execution profile**: standard

## 목표

`finishedwork` 패키지의 서비스가 phase 01 과 03 의 입구를 불러 최근 7일의 끝난 일을 한 목록(`today`, `from`, `items`)으로 만든다.
줄이 되는 것과 되지 않는 것, 맡긴 일 줄에 넣기, 승인 묶음, 펼친 내용, "대화에서 보기" 갈 곳을 여기서 정하고 `GET /api/v1/finished-work` 로 낸다.

**범위 외**: 승인 묶음의 대상 이름(뒤 PR, index 의 deferred), 문서(phase 05). 화면(뒤 PR, index 의 deferred).

## 컨텍스트

**요구사항**: REQ3, REQ4

**근거 문서**: `docs/features/chat/todo-screen/spec.md` 의 REQ3, REQ4, DECISION5, DECISION10 부터 DECISION24, `docs/features/chat/todo-screen/design.md` 의 "완료한 일 응답(PR1)", "줄이 되는 것과 되지 않는 것(PR1)", "펼친 내용(PR1)", "대화에서 보기(PR1)", 결정 DECISION1, DECISION4, DECISION5, DECISION10, DECISION14, DECISION15

- 층 순서: `finishedwork` 는 `TopLevelPackageOrder.ORDER` 에서 `task` 와 `attention` 사이다. 패키지가 처음 생기는 이 phase 에서 넣는다(넣지 않으면 "층 순서에 없다" 위반). 부르는 것은 `followup`, `worklog`, `connector`, `usage`, `chat`, `shared` 의 application 과 dto 뿐이다. `infra` 를 부르지 않는다.
- 패키지 배치는 `<기능>.<역할>`([rule-70](../../../../../code-rules/rule-70.md) 부터). 역할 폴더는 `application`, `application/dto`, `domain`, `domain/type`, `presentation` 을 쓴다. application 바로 아래 public 클래스는 Spring 빈이어야 하고, 서비스의 중첩 타입은 private 이다(rule-25). 응답 record 는 `application/dto` 에, 순수 계산은 `domain` 에 둔다.
- 컨트롤러 꼴은 `FollowUpController`(`backend/src/main/java/com/bifos/assistant/followup/presentation/FollowUpController.java`)를 따른다. 주인은 `CurrentUserProvider.require()` 다. 요청 인자를 받지 않는다. 컨트롤러 테스트 꼴은 `ConnectorActionControllerTest` 의 `MockMvcBuilders.standaloneSetup` 이다.
- 범위: `ServiceTimeProperties.zone()`(`shared/config`) 과 `Clock` 으로 `today = LocalDate.now(clock.withZone(zone))`, `from = today.minusDays(6).atStartOfDay(zone).toInstant()`. 줄의 `day` 는 끝난 시각의 서비스 시간대 날짜다.
- **사람이 있는 실행**은 그 실행의 트리 루트가 phase 01 의 `ExecutionAgentQuery.attendedRoots` 에 들고, 그 대화가 점검 대화(`ConversationPurpose.CHECKS`)가 아닌 실행이다. 루트는 `ExecutionAgentQuery.treeRootIdsOf` 로 번호 목록을 한 번에 읽는다. 루트를 찾지 못하면 사람이 없다.
- 원본 하나가 예외를 던지면 응답 전체가 실패한다(설계 "실패와 일관성"). 잡아서 비우지 않는다.

## 의도 메모

- 맡긴 일 줄의 제목 글("<에이전트>에게 맡긴 일")은 웹 카드 부품과 같은 함수로 화면이 만든다(설계 "줄이 되는 것과 되지 않는 것" 의 제목 칸). 서버는 `title` 을 비우고 `agent`(이름표)를 준다. 같은 글을 서버와 웹 두 곳에 두지 않으려는 것이다.
- 실패 까닭은 사람 말로 바꾸지 않고 `errorCode` 를 준다(설계 DECISION10).
- 결과 한 줄은 결과 답 본문의 첫 문장만 준다. 본문 전체를 응답에 넣지 않는다.

## 작업 항목

### 1. 응답 형

`backend/src/main/java/com/bifos/assistant/finishedwork/` 아래에 둔다.

- `domain/type/FinishedKind.java`: `TASK`, `FOLLOW_UP`, `APPROVAL`, `AGENT`.
- `domain/type/FinishedState.java`: `DONE`, `FAILED`, `DROPPED`, `UNKNOWN`. 설계의 "상태 대응" 표를 Javadoc 에 옮기지 않고 그 표를 가리킨다.
- `application/dto/FinishedWorkView.java`: `record FinishedWorkView(LocalDate today, LocalDate from, List<FinishedItem> items)`.
- `application/dto/FinishedItem.java`: `record FinishedItem(String key, FinishedKind kind, FinishedState state, Instant finishedAt, LocalDate day, String title, AgentLabel agent, FinishedDetail detail, ChatPlace chat)`.
  - `key` 는 설계의 `task:<번호>`, `work:<번호>`, `follow-up:<공개 번호>`, `approval:<공개 번호>`, `approvals:<첫 줄 공개 번호>`, `log:<공개 번호>`.
  - `title`: 할 일은 할 일 제목, 승인한 일은 `FinishedApproval.title`, 비서가 한 일은 작업 기록 `summary`, 맡긴 일은 null.
- `application/dto/FinishedDetail.java`: `record FinishedDetail(String result, String errorCode, Instant dueAt, String target, String acknowledgeNotice, List<FinishedLine> lines, List<FinishedMember> members)`. 종류마다 쓰는 칸은 설계 "펼친 내용(PR1)" 의 표다. 쓰지 않는 칸은 null 이나 빈 목록이다. `acknowledgeNotice` 는 승인한 일의 상태가 `UNKNOWN` 일 때만 차고, 원고 저장이면 `CONTENT_DRAFT`, 아니면 `ACTION` 이다. 화면이 지금 카드의 결과 모름 안내 글을 고르는 데 쓴다.
- `application/dto/FinishedLine.java`: 맡긴 일 안의 줄. `record FinishedLine(FinishedKind kind, String title, String target, FinishedState state, Instant finishedAt)`. 쓰기는 `AGENT` 와 작업 기록 요약, 승인은 `APPROVAL` 과 승인 제목이다.
- `application/dto/FinishedMember.java`: 승인 묶음의 한 건. `record FinishedMember(UUID actionId, FinishedState state, String label)`. 이 phase 에서는 `label` 을 늘 null 로 둔다. 뒤 PR 이 채운다(index 의 deferred). null 이면 화면이 "N번째" 를 쓴다.
- `application/dto/ChatPlace.java`: `record ChatPlace(UUID conversationId, Long executionId, Long messageId, String card)`. `executionId` 와 `messageId` 가운데 하나만 찬다.

### 2. 첫 문장 자르기

- `backend/src/main/java/com/bifos/assistant/finishedwork/domain/FirstSentence.java`(final 유틸): `static String of(String markdown)`.
  - 마크다운 기호를 지운다: 줄 머리의 `#`, `>`, `-`, `*`, `1.` 목록 표시, 강조 `**`, `__`, `*`, `_`, 인라인 코드 백틱, 링크 `[글](주소)` 는 글만, 코드 블록은 통째로 건너뛴다.
  - 앞의 빈 줄을 건너뛰고 첫 줄바꿈, 또는 `.`, `?`, `!`, `。` 뒤에 공백이나 끝이 오는 자리까지 자른다(소수점 `3.5` 는 자르지 않는다).
  - 120자를 넘으면 120자에서 자르고 `…` 를 붙인다. 이 상한은 설계가 구현 계획에 맡긴 값이다(설계 "펼친 내용(PR1)").
  - 빈 글이나 null 은 null.

### 3. 모으기

- `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedWorkService.java`(`@Service`): `@Transactional(readOnly = true) FinishedWorkView list(CurrentUser user)`.
  1. 범위를 정한다.
  2. `ClosedFollowUps.since`, `FinishedApprovals.since`, `WorkLogReads.settledWrites` 를 읽는다.
  3. `FinishedTaskCards.since(user, from, 승인 줄의 대화 번호들)` 를 읽는다.
  4. 모든 실행 번호(카드의 `anchorExecutionId`, 승인 origin, 작업 기록 실행, 할 일 `proposedByExecutionId`)의 루트를 한 번에 읽고 `attendedRoots` 로 사람 판정을 한 번 한다. 대화 사실은 `ConversationFacts.of`(번호)와 `byPublicIds`(작업 기록) 두 번에 읽는다.
  5. 아래 분류로 줄을 만들고 끝난 시각 내림차순으로 정렬한다.
- `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedItems.java`(package-private 또는 `@Component`): 분류와 줄 만들기. 서비스 하나가 500줄을 넘지 않게 나눈다. 묶음 만들기가 길면 `ApprovalGroups.java` 로 더 나눈다.

분류 규칙(설계 "줄이 되는 것과 되지 않는 것(PR1)" 을 그대로 옮긴다):

| 원본 | 줄이 되는 조건 | 가는 곳 |
| --- | --- | --- |
| 카드 | `finishedAt >= from` 이고 사람이 있는 카드 | 맡긴 일 줄. 상태는 `SUCCEEDED`→`DONE`, `FAILED`→`FAILED`, `STOPPED`→`DROPPED` |
| 승인 줄 | 카드의 `actionIds` 에 든다 | 그 카드가 끝났고 범위 안이고 사람이 있으면 그 맡긴 일 줄의 `lines`. 끝나지 않았으면 보이지 않는다. 사람이 없는 카드면 따로 줄 |
| 승인 줄 | 어느 카드에도 들지 않는다 | 따로 줄(승인한 일이나 묶음). origin 의 계기를 보지 않는다(스펙 DECISION24) |
| 작업 기록 | 키가 `ConnectorWorkLogs.CARD_PREFIX` 나 `BrowserPageActRunner.KEY_PREFIX` 로 시작한다 | 보이지 않는다(승인한 일 쪽이 보인다) |
| 작업 기록 | 실행이 어느 카드의 `executionIds` 에 든다 | 그 카드가 끝났고 범위 안이고 사람이 있으면 그 줄의 `lines`. 그 밖은 보이지 않는다 |
| 작업 기록 | 어느 카드에도 들지 않는다 | 사람이 있는 실행이면 따로 줄(비서가 한 일), 아니면 보이지 않는다 |
| 할 일 | `DONE`, `DROPPED` | 할 일 줄. 대화와 계기를 가리지 않는다 |

승인 묶음: 따로 줄이 될 승인 가운데 원고 저장(`contentDraft`), 위험도 `FINANCIAL`, `PURCHASE`, 도구 이름 없음을 뺀 줄을(웹 `approval-grouping.ts` 의 `action.financial != null` 조건은 위험도 `FINANCIAL` 에 든다. 금융 요약은 위험도 `FINANCIAL` 인 줄에만 붙는다, `ConnectorActionController.list`) (origin 루트, `connectorId`, `toolName`) 로 묶어 둘 이상이면 한 줄이다. 묶음의 상태는 실패가 하나라도 있으면 `FAILED`, 아니면 `UNKNOWN` 이 있으면 `UNKNOWN`, 아니면 `DONE`. 끝난 시각은 가장 늦은 `executedAt`, 열쇠는 `approvals:<가장 이른 executedAt 줄의 공개 번호>`, 제목은 첫 줄의 제목이다. `members` 는 실행 순이다.

펼친 내용:

- 맡긴 일: `result` 는 `DONE` 이면 결과 답(`resultExecutionId` 면 `AnswerTexts.ofExecutions`, `resultMessageId` 면 `ofMessages`)의 `FirstSentence.of`, `errorCode` 는 `FAILED` 일 때 카드의 `errorCode`, `lines` 는 끝난 시각 오름차순.
- 할 일: `dueAt`.
- 승인한 일: `target` 은 `FinishedApproval.pluginName`(플러그인 이름), `acknowledgeNotice`.
- 비서가 한 일: `target` 은 작업 기록 `target`.

"대화에서 보기"(`chat`): 그 줄의 대화가 요청자의 지우지 않은 기본 대화(`ROOM`)일 때만 찬다.

| 종류 | `executionId` | `messageId` | `card` |
| --- | --- | --- | --- |
| 맡긴 일 | `answerExecutionId` | `answerExecutionId` 가 없고 `anchorMessageId` 가 있으면 그것 | 카드 `key` |
| 할 일 | `proposedByExecutionId` 의 루트. 없으면 `chat` 이 null | | |
| 승인한 일, 묶음 | origin 의 루트 | | |
| 비서가 한 일 | 작업 기록 실행의 루트 | | |

### 4. HTTP 경로와 층 순서

- `backend/src/main/java/com/bifos/assistant/finishedwork/presentation/FinishedWorkController.java`(신규): `@RestController @RequestMapping("/api/v1/finished-work")`, `@GetMapping FinishedWorkView list()` 가 `service.list(currentUser.require())` 를 그대로 낸다. 클래스 Javadoc 이 계약 문서(`docs/features/chat/todo-screen/design.md` 의 "완료한 일 응답(PR1)")를 가리킨다.
- `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java`(수정): `ORDER` 에서 `"task"` 다음, `"attention"` 앞에 `"finishedwork"`.

### 5. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/finishedwork/FirstSentenceTest.java`(신규, 단위): 마침표, 물음표, 줄바꿈, 소수점, 120자 넘는 글, 머리글과 목록과 링크와 코드 블록이 섞인 마크다운, 빈 글.
- `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java`(신규, `@BackendIntegrationTest`, `TestClock` 을 `2026-12-04T03:00:00Z`(한국 시각 12월 4일 정오)로). 원본마다 기록을 직접 만든다(다른 테스트의 준비 도우미를 따른다: 할 일은 `FollowUpService`, 작업 기록은 `WorkLogWriter`, 승인 줄과 실행은 `DelegatedTaskCardsTest` 의 방식). 사례:
  1. 범위: 한국 시각 11월 27일 23:59 에 닫은 할 일은 없고 11월 28일 00:00 에 닫은 할 일은 있다. `today` 는 `2026-12-04`, `from` 은 `2026-11-28`
  2. 네 종류와 상태 대응: 끝난 맡긴 일(끝남, 실패, 그만둠), 할 일(끝냄, 그만둠), 승인(끝남, 실패, 결과 모름), 작업 기록(끝남, 실패, 결과 모름)
  3. 빠지는 것: 예약 작업 루트(`unattended`) 아래의 쓰기와 그 아래 위임 자식의 카드와 쓰기, 점검 대화의 쓰기, `SHELL`, `SECRET`, 결과가 빈 작업 기록, 거절과 만료한 승인, 받아들이기 전 제안
  4. 예약 작업이 띄운 승인을 사람이 승인한 줄은 승인한 일로 있다(스펙 DECISION24)
  5. 승인 카드 쓰기가 한 번만: 같은 승인의 `connector-card:` 작업 기록 줄은 없고 승인한 일 줄만 있다
  6. 승인 묶음: 같은 답, 같은 플러그인, 같은 도구의 승인 둘은 한 줄(`approvals:`)이고 `members` 둘, 하나가 실패면 묶음 상태 `FAILED`. 다른 도구의 승인은 따로 줄
  7. 맡긴 일 안의 쓰기와 승인: 끝난 카드 안 실행의 쓰기와 카드 안 승인은 따로 줄이 없고 그 맡긴 일 줄의 `lines` 에 든다. 실행 중인 카드 안 쓰기는 어디에도 없다
  8. 사람이 맡긴 일의 결과 turn(사람 있는 트리)에서 한 쓰기는 비서가 한 일 줄이다(스펙 DECISION23)
  9. 지운 대화의 할 일과 쓰기는 줄이 있고 `chat` 이 null 이다. 기본 대화의 줄은 `chat.conversationId` 가 기본 대화의 공개 번호이고 `executionId` 가 루트 번호다. 맡긴 일 줄의 `chat.card` 는 `task:<번호>` 다
  10. 결과 한 줄: 끝난 맡긴 일의 `detail.result` 가 결과 답 첫 문장이다. 실패 카드의 `detail.errorCode` 가 실행의 오류 코드다
  11. 다른 사용자의 기록은 어느 종류로도 나오지 않는다
  12. 사람이 없는 카드(예약 작업 루트가 맡긴 일) 안에서 사람이 승인한 줄은 따로 승인한 일 줄이고, 그 카드 안의 쓰기는 어디에도 없다
  13. 결과 모름 승인의 `detail.acknowledgeNotice` 가 `ACTION`, 원고 저장 결과 모름은 `CONTENT_DRAFT` 다
- `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkControllerTest.java`(신규): 서비스를 mock 으로 두고 JSON 칸 이름(`today`, `from`, `items[].key`, `kind`, `state`, `finishedAt`, `day`, `title`, `agent`, `detail`, `chat`)과 날짜 꼴(`2026-12-04`), 서비스가 요청자의 `CurrentUser` 로 불리는지 본다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*FirstSentenceTest' --tests '*FinishedWorkServiceTest' --tests '*FinishedWorkControllerTest' --tests '*FinishedTaskCardsTest' --tests '*TopLevelPackageOrderTest' --tests '*ArchitectureRulesTest')
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/finishedwork/domain/type/FinishedKind.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/domain/type/FinishedState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/domain/FirstSentence.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/FinishedWorkView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/FinishedItem.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/FinishedDetail.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/FinishedLine.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/FinishedMember.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/dto/ChatPlace.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedWorkService.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedItems.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/presentation/FinishedWorkController.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkControllerTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/FirstSentenceTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java` | 신규 |
