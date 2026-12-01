# Phase 04. 화면 조작 실패의 오류 코드와 승인한 카드로 이어 가기

**Execution profile**: deep

## 목표

화면 조작 카드의 실패에 까닭마다 오류 코드를 적고, 사람이 연 대화에서 띄운 화면 조작 카드를 승인하면 결과가 자동 turn 으로 비서에게 돌아가게 한다. 그 카드를 승인할 때 자동 turn 수를 0 으로 돌린다.

**범위 외**: 문서(phase 05).

## 컨텍스트

**요구사항**: REQ26

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 승인한 카드로 이어 가기」, `backend/docs/adr/ADR-20261201-browser-approval-wake.md`, `docs/features/connector-policy.md` 의 「플러그인 승인」

- 결과 전달은 `ConnectorActionDetails` 의 `undeliveredResults`, `resultsFor`(자동 turn), `undeliveredClosures`(알림 줄만)가 나눈다. 자동 turn 을 여는 자리는 `DelegationWakeService.tryWake` 이고 `ConnectorActionListener` 가 사건마다 `NextTurnDispatcher.tryNext` 를 부른다.
- 사람 없는 실행 판정은 `SessionOwnerResolver.unattendedTree`, 깨우기 설정은 `LiveProperties<DelegationWakeProperties>` 다.

## 의도 메모

- 판정의 줄만 보는 부분은 도메인 `ControlPlaneActions.continues(ConnectorAction)` 에 둔다. 트리와 설정을 함께 보는 판정과 요청한 에이전트 이름은 새 컴포넌트 `BrowserApprovalWake` 가 갖고, `ConnectorActionDetails` 와 `ControlPlaneApprovals` 가 함께 쓴다. `ConnectorActionDetails` 는 `ConnectorActionService` 가 직접 만들므로 생성자로 받는다. 원고 저장 승인이 쓰는 생성자는 이어 가지 않는 것으로 둔다.
- 한 줄은 자동 turn 목록과 알림 줄 목록 가운데 하나에만 든다.
- 결과 글은 Control Plane 이 정한 글이라 `FAILED` 여도 모델 입력에 넣는다. 화면 글과 넣은 글은 결과 글에 없다.
- 결과를 모르는(`UNKNOWN`) 이어 가는 줄은 결과 글이 비어 있다. 알림 줄은 지금 알림 줄이 쓰던 「결과를 확인하지 못했어요. 내 브라우저 화면에서 상태를 확인해 주세요」 이고, 모델 입력은 지금 플러그인 줄처럼 다시 실행하지 말고 확인을 부탁하라는 안내다.

## 작업 항목

### 1. 오류 코드

- `ControlPlaneActionOutcome` 에 `errorCode` 칸. `failed(message, code)` 를 더한다.
- `BrowserPageActRunner`, `BrowserTabRunners`: `screen_changed`, `browser_stopped`, `unknown_tab`, `blocked_site`, `switched_off`, `human_held`, `taken_over`, `editor_cleared`.
- `ControlPlaneApprovals.record` 가 코드가 있으면 그 코드를, 없으면 `control_plane_failed` 를 적는다.

### 2. 이어 가기 판정

- `ControlPlaneActions.BROWSER_APPROVAL_TOOLS = Set.of(BROWSER_PAGE_ACT)` 와 `continues`: Control Plane 줄, 그 집합의 도구, 상태 `SUCCEEDED`, `FAILED`, `UNKNOWN`, 넘기기 없음, 오류 코드가 `human_held`, `taken_over` 가 아님.
- `BrowserApprovalWake`: `attended(action)` 는 그 줄의 실행 트리가 사람 없는 실행이 아님, `continues(action)` 는 위 판정과 깨우기 설정과 `attended`. `requester(action)` 은 그 줄의 에이전트가 대화의 에이전트와 다를 때 그 이름이다.
- `ConnectorActionDetails`: `undeliveredResults`, `resultsFor` 는 플러그인 줄과 이어 가는 줄을, `undeliveredClosures` 는 거절·만료 줄과 이어 가지 않는 Control Plane 줄을 낸다.
- `ConnectorActionResult` 에 Control Plane 줄인지와 요청한 에이전트 이름을 더한다.
- `ConnectorActionResultSource`: Control Plane 줄의 알림 줄은 결과 글이다. 모델 입력은 동작 이름, 상태, 오류 코드, 결과 글이고, 요청한 에이전트가 다르면 「요청한 에이전트: 이름」 과 그 에이전트에게 넘겨 이어서 맡기라는 한 줄을 더한다.
- `ControlPlaneApprovals.begin`: 이어 가는 도구이고 사람이 있는 트리의 줄을 승인하면 `ConversationWriter.resetAutoTurns` 를 부른다.
- 클래스 주석의 「승인 결과는 알림 줄로만」 을 고친다(`ControlPlaneApprovals`, `ControlPlaneActions`, `BrowserPageActRunner`, `ConnectorActionListener`).

### 3. 테스트

- 새 통합 테스트 `ControlPlaneBrowserWakeTest`(가짜 Hermes): 사람이 연 turn 이 띄운 카드를 승인하면 자동 turn 이 열리고 모델 입력에 결과 글과 오류 코드가 든다. 화면이 달라 하지 않은 결과도 연다. 거절, 만료, 넘긴 카드, `human_held`, `taken_over` 와 예약 작업·먼저 살펴보기 트리의 카드는 알림 줄만 남는다. 깨우기 설정을 끄면 알림 줄만 남는다. 앞 자동 turn 이 띄운 다음 카드를 사람이 승인하는 것을 사용자 메시지 없이 열한 번 되풀이해도 열한 번째 자동 turn 까지 열린다. 위임 결과를 전하는 turn 이 띄운 카드도 이어 간다. 본보기는 `ConnectorActionDeliveryWithoutWakeTest` 와 `ConnectorActionDeliveryTest` 다. 다른 에이전트가 요청한 카드는 입력에 그 이름이 든다.
- `BrowserPageActRunnerTest`, `BrowserTabRunnerTest`: 오류 코드.

## 검증

```bash
cd backend && ./gradlew test --tests '*ControlPlaneBrowserWakeTest' --tests '*BrowserPageActRunnerTest' --tests '*BrowserTabRunnerTest' --tests '*ConnectorActionServiceTest' --tests '*McpTaskToolsTest' --tests '*McpMemoryForgetToolTest' --tests '*McpConnectorAttachToolTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/application/dto/ControlPlaneActionOutcome.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRunners.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ControlPlaneApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ControlPlaneActions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/BrowserApprovalWake.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/ConnectorActionDetails.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/action/application/dto/ConnectorActionResult.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionResultSource.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorActionListener.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/ControlPlaneBrowserWakeTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserTabRunnerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/application/BrowserPageActRunnerTest.java` | 수정 |
