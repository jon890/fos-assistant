# Phase 02. 카드 응답이 일 하나를 카드 하나로 내고 상태를 줄 상태로 계산한다

**Execution profile**: standard

## 목표

`GET /api/v1/chat/conversations/{conversationId}/tasks` 가 일마다 일 카드 하나(`workId`)를 내고, 하위 작업 실행은 따로 맡긴 일 카드가 되지 않는다.
카드 상태와 줄 상태는 하위 작업 줄과 판정 줄로 계산하고, 카드가 되는 때는 하위 작업 수로 정한다.

**범위 외**: 알림 줄 없애기와 웹은 다음 PR(index.json deferred). 큰 작업 카드와 줄을 그리는 화면, 줄 결과 읽기 API, 위 막대 셈은 PR2. 브라우저 대기 줄의 앞에 선 수는 PR3.

## 컨텍스트

**요구사항**: REQ2, REQ5

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`(REQ2, REQ5, DECISION12, DECISION19, DECISION20, DECISION27), `docs/features/agent/multi-task-card/design.md` 의 "하위 작업의 상태" 의 줄 상태 표, "카드 응답"

- 카드는 `connector/handoff/application/DelegatedTaskCards.java`(427줄)가 실행 줄과 판정 줄(`TaskActionRow`, `ConnectorHandoffRepository.findTaskRows`)에서 만든다. `delegation_key` 가 있는 실행을 모두 읽으므로 지금은 하위 작업 실행이 맡긴 일 카드 하나씩으로 보인다.
- "다 했어요" 뒤 turn 묶기는 `DelegatedTaskCards.Tasks.bind` 가 한다. 하위 작업의 넘기기는 글 없이 닫히므로(PR1-2) 묶으면 상관없는 turn 이 일 카드에 묶인다.
- 하위 작업 줄은 `orchestration` 이 갖는다. `connector` 는 `orchestration` 위라 `orchestration.application` 의 공개 서비스로 읽는다. 다른 기능의 `infra` 저장소를 바로 쓰지 않는다(rule-5, `ArchitectureRules`).
- 카드가 되는 시각 기준(`card-after`, 30초)은 `DelegationProperties.cardAfter()` 다.
- 일 묶음 상태는 phase 1 의 `ResultDeliveryReads.byWork(conversationId)` 로 읽는다.
- 진행 한 줄은 `ExecutionProgress.lines`, `lastTools` 를 쓰는 `DelegatedTaskCards.withProgress` 와 같은 규칙이다.

## 의도 메모

- 일 카드 조립은 새 클래스로 둔다. `DelegatedTaskCards` 가 500줄 상한에 가깝다(설계 "책임과 경계" 의 `connector` 칸).
- 줄의 확인 필요는 `SubtaskWaits` 를 다시 부르지 않고 같은 판정 줄(`TaskActionRow.needsAction`)로 본다. 카드 조회가 이미 읽은 줄이고, `PAUSED` 인데 사람 손이 없으면(승인한 실행만 돎) 진행 중이라는 설계 표와 같은 결과다.
- 카드 상태 계산은 Spring 없는 순수 함수로 두어 줄 상태 조합마다 단위 테스트한다.

## 작업 항목

### 1. 하위 작업 줄을 읽는 공개 서비스

새 `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` 와 새 `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkSubtaskView.java`.

`List<WorkSubtaskView> of(Long userId, Long conversationId)`: 그 사용자의 그 대화의 줄을 일 번호, 순번 순으로 낸다. 칸은 `subtaskId`, `workId`, `seq`, 이름(`SubtaskTexts.name`), `agentId`, `status`, `dependsOn`, `originExecutionId`, `questionMessageId`, `currentExecutionId`, `resultExecutionId`, `queuedAt`(일을 만든 시각은 첫 줄의 이 값), `workStoppedAt`, `workFinishedAt`. 저장소 질의 `DelegatedSubtaskRepository.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc`.

### 2. 줄 상태와 카드 상태 계산

새 `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkCardState.java`(package-private 정적 함수). `application.dto` 의 enum 을 돌려주므로 `domain` 에 두지 않고(`PackageLayoutRules` 의 domain 은 dto 를 쓰지 않는다), 빈이 아닌 공개 타입을 막는 규칙 때문에 같은 패키지에서만 쓴다. 단위 테스트도 같은 패키지에 둔다.

- `line(status, previousStatuses, needsAction)`: 설계의 줄 상태 표. `RUNNING` 은 진행 중, `PAUSED` 는 사람 손이 있으면 확인 필요 아니면 진행 중, `WAITING` 은 앞이 모두 `SUCCEEDED` 면 차례 대기 아니면 앞 작업 대기(앞이 `FAILED`, `SKIPPED` 면 못 함, `STOPPED` 면 그만둠으로 보임), `BROWSER_WAIT` 는 브라우저 대기, 끝 상태는 끝남, 실패, 못 함, 그만둠.
- `card(lines, workStopped, summarizing)`: 확인 필요 줄이 있으면 `NEEDS_ACTION`. 아니면 끝나지 않은 줄이 있거나 `summarizing` 이면 `RUNNING`. `workStopped` 면 `STOPPED`. 끝남이 있으면 `SUCCEEDED`, 실패나 못 함이 있으면 `FAILED`, 아니면 `STOPPED`.
- 새 `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineState.java`(줄 상태 enum: `RUNNING`, `QUEUED`, `WAITING_PREVIOUS`, `BROWSER_WAIT`, `NEEDS_ACTION`, `SUCCEEDED`, `FAILED`, `SKIPPED`, `STOPPED`).

### 3. 일 카드 조립

새 `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java`, 새 `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java`.

- 일마다 줄의 실행(하위 작업 자신과 손자, `agent_execution.subtask_id`)과 판정 줄(그 실행이 낸 줄)을 모은다. 줄마다 `SubtaskLineView(subtaskId, name, agent, state, progress, handoffIds, approvalIds)`. `progress` 는 진행 중이거나 확인 필요인 줄의 `currentExecutionId` 실행 한 줄이다.
- `summarizing`: `work_finished_at` 이 있고 `work_stopped_at` 이 없고 `SUCCEEDED` 줄이 있으며 묶음이 없거나 `DELIVERING` 이다. 화면 한 줄은 phase 4 가 정해 둔 글로 그린다.
- `TaskCardView` 칸: `taskId` null, `workId`, `answerExecutionId` 와 `anchorMessageId`(설계 "카드 응답" 표), `state`, `agent` 는 첫 줄, `progress` 는 가장 늦게 시작한 진행 중 줄의 것, `handoffIds`, `approvalIds` 는 줄마다의 것을 모은 것, `resultExecutionId` 는 끝남이고 묶음이 `DELIVERED` 일 때만 묶음의 마지막 시도 실행(실패한 시도의 실행에는 답 메시지가 없다), `resultMessageId` null, `resultDelivery` 는 묶음 번호와 상태(새 `connector/handoff/application/dto/DeliveryRef.java`, `deliveryId`, `status`), `subtasks`.
- 카드가 되는 때: 줄이 둘 이상이면 늘. 하나면 그 줄에 넘기기나 승인 줄이 있거나 일을 만든 뒤 `card-after` 가 지났을 때. 아직이면 `recheckAt` 후보는 일을 만든 시각 더하기 `card-after`.

### 4. `TaskCardView` 와 `DelegatedTaskCards` 를 고친다

- `connector/handoff/application/dto/TaskCardView.java` 에 `workId`, `anchorMessageId`, `summarizing`, `resultDelivery`(`DeliveryRef`), `subtasks` 칸을 더한다. 맡긴 일 카드는 `workId`, `anchorMessageId`(= `answerExecutionId` 와 같은 자리이므로 null), `resultDelivery` 가 null, `summarizing` 거짓, `subtasks` 빈 목록이다. 생성자를 부르는 곳을 모두 고친다(`grep -rn "new TaskCardView("`).
- `DelegatedTaskCards.read`: `subtaskId()` 가 있는 실행과 그 실행이 낸 판정 줄을 맡긴 일 카드 조립에서 뺀다. `Tasks.bind` 는 하위 작업 실행이 낸 넘기기를 묶지 않는다.
- `cards(...)`: 맡긴 일 카드와 `WorkTaskCards` 의 일 카드를 합쳐 `answerExecutionId`(없으면 `anchorMessageId`) 순으로 내고, `recheckAt` 은 둘 가운데 이른 것이다.
- `task(...)`: `taskId` 가 null 인 일 카드는 고르지 않는다. 일 카드의 그만두기는 이미 있는 `/works/{workId}/stop` 경로다.
- `connector/handoff/presentation/ConnectorHandoffController.java` 의 `stopSubtask`, `stopWork` 는 지금 응답 `card` 를 늘 비운다. 그만둔 뒤의 그 일 카드를 `WorkTaskCards.card(user, conversationId, workId)` 로 읽어 채우고 비우던 까닭의 주석을 지운다.

### 5. 테스트

- 새 `backend/src/test/java/com/bifos/assistant/connector/handoff/application/WorkCardStateTest.java`(단위): 줄 상태 표의 각 행, 카드 상태(확인 필요 우선, 기다리는 줄만 남은 카드는 진행 중, 결과를 정리하는 중은 진행 중, 끝남이 섞인 실패는 끝남, 모두 실패나 못 함은 실패, 모두 그만둠은 그만둠, 일 그만두기는 그만둠).
- 새 `backend/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java`(통합, 카드 API 를 HTTP 로 부른다. `DelegatedTaskCardsTest` 의 호출 방식을 따른다): 하위 작업 셋인 일은 저장 직후 카드 하나이고 `subtasks` 가 셋이며 하위 작업 실행이 따로 카드가 되지 않는다. 하나인 일은 30초 전에 카드가 아니고 `recheckAt` 이 일을 만든 시각 뒤 30초다(시계 고정). 줄 하나가 로그인 넘기기에서 멈추면 그 줄과 카드가 `NEEDS_ACTION` 이고 `handoffIds` 에 그 넘기기가 있다. 모두 끝나 결과 답 전이면 `summarizing` 참, 결과 답이 끝나면 `SUCCEEDED` 와 `resultExecutionId`. 다른 사용자의 대화는 `CONVERSATION_NOT_FOUND`. `/works/{workId}/stop` 응답의 `card` 가 그만둠인 그 일 카드다. 결과 답이 실패한 끝난 일은 `resultDelivery.status` 가 `FAILED` 이고 `resultExecutionId` 가 비어 있다. 하위 작업의 넘기기를 닫은 뒤 시작한 상관없는 사람 turn 이 일 카드에 묶이지 않는다.
- `DelegatedTaskCardsTest` 의 기존 사례가 통과한다(맡긴 일 카드는 새 칸만 비어 있다).

### 6. 문서

- `docs/features/chat/mobile-default-chat/spec.md` DECISION1, DECISION18, DECISION24, REQ3, DECISION21 과 `docs/features/chat/mobile-default-chat/design.md` 의 "맡긴 일 카드의 상태 모델": 개정 줄로 큰 작업 카드 스펙을 가리킨다. 30초 기준은 하위 작업이 하나인 일에만, 카드 하나는 일 하나, 하위 작업의 "다 했어요" 는 글 없이 이어 가고 turn 을 묶지 않는다.
- `docs/features/agent/delegated-work/spec.md` DECISION6: 같은 개정 줄.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.connector.handoff.*' --tests 'com.bifos.assistant.orchestration.*'
cd backend && ./gradlew archTest checkstyleMain checkstyleTest
node --test test/repo/doc-files.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/WorkSubtaskView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkCardState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/DeliveryRef.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/WorkCardsView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskLineView.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/WorkTaskCards.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/dto/TaskCardView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/DelegatedTaskCards.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/application/WorkCardStateTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/WorkTaskCardsTest.java` | 신규 |
| `docs/features/chat/mobile-default-chat/spec.md` | 수정 |
| `docs/features/chat/mobile-default-chat/design.md` | 수정 |
| `docs/features/agent/delegated-work/spec.md` | 수정 |
