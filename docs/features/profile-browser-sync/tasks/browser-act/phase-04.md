# Phase 04. 승인한 화면 조작 카드로 이어 가기

**Execution profile**: standard

## 목표

사람이 연 흐름의 화면 조작 카드를 승인하면 결과가 자동 turn 으로 비서에게 가고, 승인 순간 자동 turn 수를 0 으로 돌린다. 실패는 까닭마다 오류 코드를 적는다.

**범위 외**: 주의 카드(서비스 연결 기능 PR6).

## 컨텍스트

**요구사항**: REQ26

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 승인한 카드로 이어 가기」, DECISION15 부터 DECISION18, `backend/docs/adr/ADR-20261201-browser-approval-wake.md`

- 이 phase 를 시작하기 전에 `node scripts/pr/pr-size.mjs origin/main HEAD` 로 운영 코드 줄 수를 잰다. 이 phase 의 추정(약 350줄)을 더해 상한의 80% 를 넘으면 미룬다. 미룰 때는 index.json 의 `requirements` 와 phase 05 에서 REQ26 을 빼고 `deferred` 에 이 phase 를 올린다. verification-plan 의 REQ26 행과 배포 뒤 행의 「자동 turn 이 이어진다」 를 지운다. PR 본문 「남은 범위」 에 적는다.

## 작업 항목

### 1. 줄만 보는 판정

`ControlPlaneActions.BROWSER_APPROVAL_TOOLS` 와 `continues(action)`.

### 2. 오류 코드

`ControlPlaneActionOutcome.errorCode`, `BrowserPageActRunner` 와 `BrowserTabRunners`(`refused` 는 `switched_off`, `held` 는 `human_held`)가 코드 표대로 채우고 `ControlPlaneApprovals.record` 가 적는다.

### 3. 전달 목록

`ConnectorActionDetails` 가 트리(`SessionOwnerResolver.unattendedTree`)와 깨우기 설정을 함께 본 판정으로 `undeliveredResults`, `resultsFor` 에 더하고 `undeliveredClosures` 에서 뺀다. `ConnectorActionResultSource` 의 모델 입력(요청한 실행의 에이전트가 대화의 에이전트와 다르면 「요청한 에이전트」 줄과 이어 맡기라는 줄, DECISION18), `ConnectorActionListener` 의 깨우기.

### 4. 연속 상한

`ControlPlaneApprovals.begin` 에서, 이어 가는 도구이고 트리가 사람이 없는 실행이 아닐 때만 `ConversationWriter.resetAutoTurns`.

### 5. 테스트

`backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` 에 오류 코드를, 새 통합 테스트 `backend/src/test/java/com/bifos/assistant/chat/BrowserApprovalWakeTest.java`(`ConnectorDeliveryRetryTest` 와 같은 틀)에 검증 계획의 REQ26 사례를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.connector.*' --tests 'com.bifos.assistant.chat.BrowserApprovalWakeTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ControlPlaneActions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/dto/ControlPlaneActionOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionDetails.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionResultSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionListener.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRunners.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/BrowserApprovalWakeTest.java` | 신규 |
