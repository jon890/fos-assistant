# Phase 02. 플러그인 쓰기와 보내기의 기록과 결과

**Execution profile**: standard

## 목표

카드 없이 허용한 플러그인 쓰기와 승인 카드로 실행한 플러그인 쓰기가 실행 전에 한 줄을 남기고, 결과가 채워지게 한다.

**범위 외**: 셸 명령(PR5b), Control Plane 동작 승인 줄(예약 작업 지우기, 기억 지우기, 연결 붙이기)은 플러그인 쓰기가 아니라 기록하지 않는다.

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/agent/open-agent-tools/design.md` 의 "쓰기 계약" 표

- `ConnectorPolicyService` 는 497줄이라 기록은 새 협력자 `ConnectorWorkLogs` 가 맡고 판정 트랜잭션 안의 저장 한 줄을 바꾼다.
- 맥락(사용자, 에이전트와 그때 이름, 대화 공개 번호, 실행 번호)은 `orchestration.application.WorkLogContexts.of(AgentExecution)` 가 만든다. `worklog` 는 `chat` 과 `usage` 를 모른다.
- 결과는 `orchestration.application.dto.PluginCallEnded` 사건(실행 기록 hook)으로 키를 다시 만들어 채운다. 승인 카드 줄은 `ConnectorActionApproval.record` 와 `ConnectorFinancialApproval` 의 결과 저장이 채운다. 실행이 끝나면 `ExecutionCompletionRecorder` 가 그 실행의 빈 결과를 `UNKNOWN` 으로 채운다.
- 요약은 "<플러그인 이름> 에서 <도구 제목>을 했다" 이고 인자를 넣지 않는다. 종류는 선언이 `grantable: false` 면 `SEND`, 아니면 `WRITE` 다. 위험도 `READ` 는 기록하지 않는다.

## 작업 항목

### 1. 판정의 기록

허용이고 위험도가 `READ` 가 아니면 `connector_action` 저장과 같은 트랜잭션에서 기록한다. 기록 예외는 트랜잭션을 되돌리고 막는 답이다.

### 2. 승인 카드의 기록과 결과

`beginApproval` 트랜잭션(금융은 실행 전 snapshot 트랜잭션)에서 승인 줄 번호를 키로 기록한다. 결과 저장에서 같은 줄을 채운다.

### 3. hook 과 실행 마무리의 결과

`PluginCallEnded` 를 듣는 `WorkLogCallResults`, `ExecutionCompletionRecorder` 의 마무리.

### 4. 이 phase 를 검증하는 `ConnectorPolicyWorkLogTest`

허용한 쓰기가 답 전에 줄을 남기는지, 기록 실패면 막고 `connector_action` 도 남지 않는지, 승인 카드 실행 전 줄과 결과 채우기, hook 사건과 실행 마무리의 결과 경합을 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ConnectorPolicyWorkLogTest' --tests '*ConnectorPolicyServiceTest' --tests '*ConnectorActionServiceTest' --tests '*ExecutionCompletionRecorderTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorWorkLogs.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkLogContexts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkLogCallResults.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionCompletionRecorder.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorPolicyWorkLogTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/ConnectorActionServiceTest.java` | 수정 (생성자 인자) |
| `backend/src/test/java/com/bifos/assistant/usage/ExecutionContextSourceTest.java` | 수정 (생성자 인자) |
