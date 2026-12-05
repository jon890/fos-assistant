# Phase 01. 질문 칸과 저장, 하위 작업의 기다림에 질문 합치기

**Execution profile**: standard

## 목표

맡은 실행의 질문을 `agent_execution` 의 칸에 암호화해 저장하고, 하위 작업이 열린 질문을 사람 손 기다림으로 보아 멈췄다가 답이 있으면 같은 session 에 답 글로 다시 실행하게 한다.

**범위 외**: 답 API 와 카드 응답(phase 02), 손자 질문의 이어 가기(PR2), `ask_user` 도구(PR4), 조용한 시간 미루기(PR5).

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/agent/delegated-ask/design.md` 의 "질문의 저장", "질문의 상태", "멈춤과 이어 가기", "알림"

- 하위 작업의 전이는 `Subtasks.settleRunning`, `resumeIfReady` 가 `SubtaskWaits.of` 의 답(`SubtaskWaitState`)으로 정한다. 질문의 기다림은 port 를 넓히지 않고 `orchestration` 이 스스로 판정해 합친다(설계 DECISION3).
- 다시 실행 입력은 `SubtaskRunner.inputOf` 가 `waits.resumeInput` 으로 만든다. 그 뒤에 자기 질문의 답 글을 붙인다.
- 엔티티에 매핑하지 않은 칸을 native 쿼리로만 읽고 쓰는 본보기는 `usage/execution/infra/ExecutionProgressRepository.java` 다. 암호화 본보기는 `orchestration/infra/SubtaskTexts.java` 다.
- `Subtasks.java` 는 파일 길이 상한(500)에 가깝다. 합치는 코드는 새 클래스에 둔다.

## 의도 메모

- 엔티티에 칸을 매핑하지 않는다. 실행 줄은 끝날 때 엔티티로 다시 저장되어 매핑하면 옛 값이 답을 덮을 수 있다.
- 열린 손자 질문도 막는 기다림에 든다(설계 "멈춤과 이어 가기" 표). 답 글은 하위 작업 자신의 실행이 물은 것만 넣는다. 손자 답은 PR2 가 다룬다.
- 질문이 닫히면(줄이 `FAILED`, `STOPPED`) 같은 사용자 잠금의 트랜잭션에서 알림을 읽음으로 바꾼다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261204150005__execution_delegated_ask.sql`

`agent_execution` 에 `ask_text MEDIUMTEXT`, `ask_key_id BIGINT`, `asked_at`, `ask_notified_at`, `ask_answered_at`(`DATETIME(6)`) 을 NULL 로 더한다. 색인은 미룬 알림을 찾는 PR5 가 더한다.

### 2. `usage/execution/infra/DelegatedAskRepository.java`, `DelegatedAskRow.java`

`open`(asked_at 이 빌 때만), `markNotified`, `answer`(asked_at 이 있고 ask_answered_at 이 빌 때만), `findBySubtask`(자기 실행인지 함께), `findByIds`, `clearOf(conversationId)`. `ConversationExecutionPurge.eraseBodies` 가 `clearOf` 를 부른다.

### 3. `orchestration/domain/AskContent.java` 와 `orchestration/application/DelegatedAsks.java`

`AskContent` 는 `{"version":1,"questions":[...],"answers":[[...]]}` 모양이다. `DelegatedAsks` 는 질문 열기(`open`, 알림 `DELEGATED_QUESTION` 을 `notifyOnce` 로 같은 트랜잭션에 만들고 `ask_notified_at` 적기), 하위 작업의 질문 읽기와 상태 계산, 기다림 합치기(`merge`), 답 글(`resumeInput`), 닫힌 질문 알림 읽음(`resolveClosed`)을 맡는다. 원인 번호는 `delegated-ask:<실행 번호>` 의 이름 기반 UUID 다.

### 4. `Subtasks`, `SubtaskRunner` 연결

`settleRunning`, `resumeIfReady` 가 `DelegatedAsks.merge` 를 거친 기다림을 쓴다. `FAILED`, `STOPPED` 로 옮기거나 그만둘 때 `resolveClosed` 를 부른다. `SubtaskRunner.inputOf` 가 답 글을 붙인다.

### 5. 알림 종류 `NotificationKind.DELEGATED_QUESTION` 과 웹 타입 `web/src/lib/notification.ts`

### 6. 이 phase 를 검증하는 `backend/src/test/java/com/bifos/assistant/orchestration/DelegatedAskResumeTest.java`

`SubtaskTestSupport` 를 상속한다. 실행 중인 하위 작업 실행에 `DelegatedAsks.open` 으로 질문을 열고 실행을 끝내면 줄이 `PAUSED` 이고 알림이 하나 생긴다. 실행이 도는 동안 답을 적으면 실행 끝에 바로 다시 실행하고 두 번째 입력에 답 줄이 있다. 질문을 연 실행이 실패하면 알림이 읽음이 된다.

## 검증

```bash
cd backend && ./gradlew test --tests '*DelegatedAskResumeTest' --tests '*SubtaskPauseResumeTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204150005__execution_delegated_ask.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRepository.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/infra/DelegatedAskRow.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/subagent/application/ConversationExecutionPurge.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/AskContent.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/DelegatedAsks.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/SubtaskRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/notification/domain/type/NotificationKind.java` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/DelegatedAskResumeTest.java` | 신규 |
