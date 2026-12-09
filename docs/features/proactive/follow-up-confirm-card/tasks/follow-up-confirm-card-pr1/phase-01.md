# Phase 01. 카드 사건 종류와 보관 예외

**Execution profile**: standard

## 목표

판단 피드백 사건에 카드 종류 `FOLLOW_UP_CONFIRM` 을 더하고, 보관 기간 정리와 replay 읽기 모델에서 뺀다. 누르지 않은 카드가 365일 뒤 사라지지 않게 하려는 것이다.

**범위 외**: 카드를 만들고 읽는 서비스와 API(phase 02).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/design.md` 의 "카드 저장", `backend/docs/data-schema.md` 의 `decision_feedback_event`

- 선례는 맡길 일 카드의 `TASK_CATALOG_STOP`(`backend/core/src/main/java/com/bifos/assistant/taskcatalog/application/CatalogStopLedger.java`)이다.
- 보관 정리는 `DecisionFeedbackCleaner.clean` 이 `FeedbackEventRepository.findSubjectsLastOccurredBefore` 로 대상을 고른다.
- `FeedbackEvent.marksAttentionOnly` 가 replay 읽기 모델에서 뺄 종류를 정한다.

## 의도 메모

- 마지막 사건이 오래된 카드만 남기는 대신 종류 전체를 정리 대상에서 뺀다. 카드 사건은 대화와 사용자를 지울 때 지워진다.
- enum 값은 지우지 않는다. 저장된 이름을 읽지 못하게 된다.

## 작업 항목

### 1. `FeedbackSubjectType` 에 `FOLLOW_UP_CONFIRM("follow_up_confirm")`

맨 뒤에 더한다. `StoredEnumNamesTest` 의 목록에도 더한다.

### 2. 보관 정리와 replay 에서 빼기

`findSubjectsLastOccurredBefore` 가 `FOLLOW_UP_CONFIRM` 을 고르지 않게 하고, `marksAttentionOnly` 에 이 종류를 더한다.

### 3. `ReactionLedger.eventsOfConversation`

그 사용자의 그 대화에서 그 종류의 사건을 번호 순으로 읽는 메서드와 저장소 쿼리를 더한다. phase 02 가 쓴다.

### 4. 문서

`backend/docs/data-schema.md` 의 `decision_feedback_event` 절, ADR-20261007 / decision-feedback 의 개정 줄, `docs/features/proactive/proactive/flow.md` 의 "보관과 삭제" 에 카드 사건과 보관 예외를 적는다.

### 5. 테스트

`AttentionReactionControlTest`(보관 정리 사례가 있는 곳)에 보관 기간이 지나도 카드 사건이 남는 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*AttentionReactionControlTest' --tests '*StoredEnumNamesTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/feedback/domain/type/FeedbackSubjectType.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/feedback/domain/FeedbackEvent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/feedback/infra/FeedbackEventRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/feedback/application/ReactionLedger.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/architecture/StoredEnumNamesTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/attention/AttentionReactionControlTest.java` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `backend/docs/adr/ADR-20261007-decision-feedback.md` | 수정 |
| `docs/features/proactive/proactive/flow.md` | 수정 |
