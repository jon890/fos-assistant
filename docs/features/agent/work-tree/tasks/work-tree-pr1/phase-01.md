# Phase 01. 실행하지 못한 승인의 까닭 코드와 닫기

**Execution profile**: standard

## 목표

시스템이 실행하지 못하고 닫은 승인을 까닭 코드로 나누고, 결과 모름 확인 API 가 그 줄도 닫게 하며, 옛 줄을 마이그레이션으로 확인 처리한다. 정책이 막은 승인을 다시 시도에서 빼고 원고가 바뀐 승인을 완료 열에서 빼려면 까닭이 나뉘어 있어야 한다.

**범위 외**: 완료한 일이 그 줄을 읽는 일(phase 02), 대화의 실패 카드와 다시 시도 단추(PR2).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/agent/work-tree/spec.md` 의 DECISION16, DECISION17, `docs/features/agent/work-tree/design.md` 의 "실행하지 못한 승인", "옛 결과 모름 승인과 옛 실행하지 못한 승인"

- 거절은 `ConnectorAction.refuse(reason, now)` 가 적는다. 실행 직전의 다시 판정은 `ConnectorActionApproval.beginApproval`, 원고 저장은 `ContentDraftSaveApproval.reserve` 와 `refuse` 다.
- 판정 결과 `ToolPolicyDecision` 의 `denyReason()` 이 `ActionDenyReason` 을 준다.
- 확인 API 는 `ConnectorActionApproval.acknowledge` 와 `ConnectorActionRepository.acknowledgeWhen` 이다.

## 의도 메모

- 원고 job 의 오류 코드(`job.stale(...)`)는 바꾸지 않는다. 화면 `content-draft-save-card.tsx` 가 그 값으로 문구를 고른다.
- 옛 `not_executable` 줄은 셋을 나누지 못한다. 마이그레이션이 확인 칸을 결정 시각과 같게 채워, 완료 열(확인 시각이 결정 시각보다 뒤인 줄만 담는다)에도 대기 열에도 없게 한다.

## 작업 항목

### 1. `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java`

`POLICY_DENIED = "policy_denied"`, `DRAFT_STALE = "draft_stale"` 상수와 실행하지 못한 까닭 묶음 `UNEXECUTED_CODES`(`not_executable`, `hidden_args`, `connection_changed`, `policy_denied`), 판정 `static boolean unexecuted(ActionStatus, String)` 을 더한다.

### 2. 까닭을 나누는 자리

- `ConnectorActionApproval.beginApproval`: 다시 판정이 `DENIED` 면 `ActionDenyReason` 이 `NOT_READY`, `POLICY_UNAVAILABLE` 일 때 `not_executable`, 그 밖은 `policy_denied`. 바인딩이나 manifest 가 없으면 `not_executable`.
- `ContentDraftSaveApproval`: 정책 판정 실패는 같은 기준, 원고 바뀜(`stale`)은 `draft_stale`.
- `ConnectorActionListener.closureNotice`: `policy_denied` 와 `draft_stale` 문구.

### 3. 확인 API 넓히기

`ConnectorActionApproval.acknowledge` 가 `UNKNOWN` 과 실행하지 못한 `REJECTED` 줄을 받는다. 그 밖은 `CONNECTOR_ACTION_NOT_PENDING`. `contracts/control-plane/connectors.yaml` 의 설명을 고친다.

### 4. 마이그레이션 `V20261206142743__connector_action_acknowledge_old_refusals.sql`

확인 칸이 생기기 전에 결과 모름이 된 줄은 `executed_at`, 실행하지 못한 줄(`not_executable`, `hidden_args`, `connection_changed`)은 `decided_at` 으로 `acknowledged_at` 을 채운다.

### 5. 문서

`backend/docs/data-schema.md` 의 `connector_action`, `docs/features/connectors/connector-policy/spec.md` 의 개정 줄.

### 6. 테스트

`ConnectorActionServiceTest` 에 정책 막음과 연결 미비의 까닭, 확인 API 의 실행하지 못한 줄과 거절 줄. `ContentDraftJobsTest` 의 원고 바뀜. 마이그레이션 테스트.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :app:test --tests '*ConnectorActionServiceTest' --tests '*ContentDraftJobsTest' --tests '*OldRefusalAcknowledgeMigrationTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/action/domain/ConnectorAction.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionListener.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/contentdraft/application/ContentDraftSaveApproval.java` | 수정 |
| `backend/core/src/main/resources/db/migration/V20261206142743__connector_action_acknowledge_old_refusals.sql` | 신규 |
| `contracts/control-plane/connectors.yaml` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/connector-policy/spec.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/ConnectorActionServiceTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/ContentDraftJobsTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/connector/OldRefusalAcknowledgeMigrationTest.java` | 신규 |
