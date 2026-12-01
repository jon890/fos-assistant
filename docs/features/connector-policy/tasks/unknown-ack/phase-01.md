# Phase 01. 확인 시각 칸과 확인 API, 기다림 셈

**Execution profile**: standard

## 목표

결과를 모르는(`UNKNOWN`) 승인 줄에 확인 시각을 적는 API 를 만들고, 다른 대화의 셈과 맡긴 일 카드의 「확인 필요」 판정에서 확인한 줄을 뺀다.

**범위 외**: 웹 카드와 목록, 기능 문서(phase 02).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ4, REQ5

**근거 문서**: `docs/features/connector-policy/spec.md` 의 「결정」 과 「기술 설계」, `backend/docs/data-schema.md` 의 「마이그레이션 작성 규칙」

- 상태는 `UNKNOWN` 그대로 둔다. `ConnectorFinancialConflicts`, `FinancialOrderLimits`, `ConnectorUnknownResends`, `ConnectorFinancialGate`, `ConnectorConversationActionPurge` 는 고치지 않는다.
- 확인 API 는 거절(`ConnectorActionApproval.reject`, `requirePending`)과 같은 모양이다. `ConnectorActionRepository.findByPublicIdForUpdate` 로 잠그고 `user.id()` 로 소유를 본다. 남의 줄은 `ConnectorActionDetails.notFound()`, `UNKNOWN` 이 아니면 `CONNECTOR_ACTION_NOT_PENDING` 이다.
- 커밋 뒤 `ConnectorActionSignals.publish` 로 `ConnectorActionChanged` 를 낸다. 판단 피드백(`feedback.record`)은 남기지 않는다.

## 의도 메모

- 새 상태(`ACKNOWLEDGED`)는 기각했다. 상태로 줄을 고르는 안전 규칙 다섯 곳이 함께 바뀌어야 하고 하나라도 빠지면 금융 재전송이 열린다.
- 새 표는 만들지 않는다. 승인 줄과 1:1 값이다.

## 작업 항목

### 1. 마이그레이션 `backend/src/main/resources/db/migration/V20261201034135__connector_action_acknowledged_at.sql`

`ALTER TABLE connector_action ADD COLUMN acknowledged_at DATETIME(6) NULL COMMENT '...'` 한 줄. 주석은 「사용자가 결과를 모르는 줄을 확인했다고 누른 시각(UTC). 누르지 않았으면 NULL」.

### 2. `ConnectorAction` 의 칸과 `ConnectorActionRepository.acknowledge`

`ConnectorAction` 은 499줄로 파일 길이 상한(500줄)에 닿아 있다. 칸 `@Column(name = "acknowledged_at") private Instant acknowledgedAt;` 만 더하고(뜻은 `data-schema.md` 가 갖는다), 세 줄짜리 `agentId` Javadoc 을 한 줄로 줄여 500줄 안에 둔다. 쓰기는 엔티티 메서드 대신 전용 갱신 `ConnectorActionRepository.acknowledge(Long id, Instant now)`(`@Modifying(flushAutomatically = true, clearAutomatically = true)`, `where a.id = :id and a.status = :unknown and a.acknowledgedAt is null`, 상태는 매개변수로 넘긴다)로 한다.

### 3. `ConnectorActionApproval.acknowledge`, `ConnectorActionService.acknowledge`

`transactions.execute` 안에서 `findByPublicIdForUpdate` 로 잠그고 소유와 상태를 본 뒤, 시각이 비었으면 전용 갱신을 부르고 `findById` 로 다시 읽는다. 트랜잭션 뒤 `signals.publish`, 응답은 `details.view`. `ConnectorActionService` 는 위임만 한다.

### 4. 응답 칸 `acknowledgedAt`

`ConnectorActionView` 와 `ConnectorActionDtos.ActionView` 에 `Instant acknowledgedAt` 을 더한다. 기존 호환 생성자는 `null` 을 넘긴다.

### 5. `ConnectorActionController` 의 `POST /api/v1/connector-actions/{actionId}/acknowledge`

거절과 같은 응답 조립(원고, 금융, 상한 변경, 주문서 요약)을 쓴다.

### 6. 승인 줄 목록

`ConnectorActionDetails.listForConversation` 이 `PENDING` 전부와 끝난 줄 최근 20개에 더해, 확인하지 않은 `UNKNOWN` 전부(`findByConversationIdAndUserIdAndStatusAndAcknowledgedAtIsNullOrderByIdAsc`)를 낸다. 20개 밖으로 밀린 줄도 카드로 그려 확인할 수 있게 한다(스펙 DECISION13).

### 7. 셈과 판정

- `WaitingRow` 와 `TaskActionRow` 에 `Instant acknowledgedAt` 을 더하고 `ConnectorHandoffRepository` 의 두 조회에서 `a.acknowledgedAt` 을 읽는다.
- `findWaitingElsewhere` 의 승인 조건을 `a.status in :waiting and a.acknowledgedAt is null` 로 바꾼다.
- `ElsewhereWaits` 는 `acknowledgedAt == null` 인 승인만 센다.
- `TaskActionRow.shownApproval`, `needsAction` 은 확인한 `UNKNOWN` 을 뺀다.

### 8. 테스트

- `ConnectorActionServiceTest`: 확인하지 않은 `UNKNOWN` 이 끝난 줄 20개 밖이어도 목록에 나오고 확인하면 빠짐, 확인 뒤 상태 `UNKNOWN` 과 시각, 반복 확인의 시각 유지, 남의 줄과 관리자 `CONNECTOR_ACTION_NOT_FOUND`, `PENDING` 줄 `CONNECTOR_ACTION_NOT_PENDING`, 확인 뒤에도 같은 재시도 식별자 호출이 새 승인을 기다림.
- `ConnectorActionControllerTest`: 새 경로가 `acknowledgedAt` 을 담은 응답을 돌려주고 없는 줄은 404. 목록 응답에 `acknowledgedAt` 칸이 있다.
- `ElsewhereWaitsTest`: 확인한 `UNKNOWN` 을 세지 않고, 확인하지 않은 `UNKNOWN` 은 세며, 확인한 줄의 열린 넘기기는 넘기기로 센다.
- `DelegatedTaskCardsTest`: 확인한 `UNKNOWN` 만 남은 카드는 `NEEDS_ACTION` 이 아니라 마지막 실행의 상태이고(스펙 DECISION14) 그 줄을 카드 안 승인 목록에 넣지 않는다.
- `FinancialConditionalProducerRoundTripTest`: 확인한 금융 `UNKNOWN` 뒤에도 같은 의도의 새 준비와 ticket 발급이 거절되고 `FinancialOrderLimits.spentToday` 가 그대로다. 이 테스트는 `bun install --frozen-lockfile --cwd hermes/connectors/tossinvest` 가 먼저 필요하다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.connector.ConnectorActionServiceTest' --tests 'com.bifos.assistant.connector.ConnectorActionControllerTest' --tests 'com.bifos.assistant.connector.handoff.*' --tests 'com.bifos.assistant.connector.approval.application.FinancialConditionalProducerRoundTripTest'
cd backend && ./gradlew qualityCheck
node scripts/checks/check-file-length.mjs
node scripts/checks/check-mysql-migration.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201034135__connector_action_acknowledged_at.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/infra/ConnectorActionRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionDetails.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/dto/ConnectorActionView.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/presentation/ConnectorActionDtos.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/domain/WaitingRow.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/domain/TaskActionRow.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/infra/ConnectorHandoffRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/handoff/application/ElsewhereWaits.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorActionServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorActionControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/ElsewhereWaitsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/handoff/DelegatedTaskCardsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConditionalProducerRoundTripTest.java` | 수정 |
