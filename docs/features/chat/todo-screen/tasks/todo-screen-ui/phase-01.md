# Phase 01. 승인 묶음 줄의 대상 이름을 채운다

**Execution profile**: standard

## 목표

완료한 일 응답의 승인 묶음 줄 `detail.members[].label` 을 대화의 묶음 카드가 보이는 줄 이름과 같은 글로 채운다. 지금은 늘 null 이라 화면이 "N번째" 만 보인다.

**범위 외**: 화면 그리기(phase 03), 완료한 일의 줄 분류(PR1a 에서 끝남).

## 컨텍스트

- 웹의 묶음 카드는 `web/src/components/chat/approval-group.tsx` 의 `itemLabel` 로 한 건을 부른다. `approvalArgs(action.argsJson)` 의 첫 `core` 줄 값이고, 없으면 `${index + 1}번째` 다.
- `approvalArgs` 규칙(`web/src/lib/connector-action.ts`): 인자 JSON 이 객체가 아니면 null. 최상위 키 순서대로 빈 값(null, 빈 글, 빈 배열, 빈 객체)을 건너뛰고, 짧은 값(숫자, 불린, 줄바꿈 없는 80자 이하 글)을 앞에서 둘까지 `core` 로 둔다. 짧은 값이 하나도 없으면 모든 줄이 `core` 다. 값 글은 문자열 그대로, 숫자와 불린은 글, 객체와 배열은 2칸 들여쓴 JSON 이다.
- 화면에 가는 `argsJson` 은 Control Plane 이 가린 값이다. `ConnectorActionDetails.view(action, manifest).argsJson()` 이 카드가 받는 값과 같다(Control Plane 동작은 `ControlPlaneActions.cardArgs` 로 서버 칸을 뺀다).
- 서버는 `FinishedApprovals.since` 가 승인 줄마다 manifest 를 이미 읽는다. `FinishedItems.approvals` 가 묶음의 `FinishedMember` 를 만든다.

**요구사항**: REQ4

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "펼친 내용(PR1)" 승인 묶음 줄

## 의도 메모

- 인자 JSON 전체를 응답에 넣지 않는다(설계). 서버가 이름 한 줄만 만든다.
- 두 모듈의 규칙은 같은 입력 표 `test/fixtures/approval-item-label.json` 으로 맞춘다. 선례는 `test/fixtures/financial-approval-v1.json` 을 backend 테스트가 `Path.of("../test/fixtures/...")` 로 읽는 것이다.
- 2칸 들여쓴 JSON 은 Jackson 의 기본 pretty printer 와 공백이 달라 직접 쓴다. 표에 객체와 배열 사례를 둔다.

## 작업 항목

### 1. `connector/action/domain/ApprovalItemLabel.java`(새)

`connector.approval` 에는 domain 층이 없고, 인자 해석은 `connector.action.domain`(`ControlPlaneActions`)에 있어 그 옆에 둔다.

`static String of(String cardArgsJson)` 이 위 규칙으로 첫 `core` 값을 낸다. 객체가 아니거나 보일 값이 없으면 null.

### 2. `FinishedApproval` 에 `label` 칸, `FinishedApprovals.since` 가 채움

`ConnectorActionDetails.view(action, manifest).argsJson()` 을 `ApprovalItemLabel.of` 에 넘긴다.

### 3. `FinishedItems.approvals` 가 `new FinishedMember(..., approval.label())` 로 넣는다

### 4. 테스트

- `test/fixtures/approval-item-label.json`: `[{ "args": <JSON 글이나 null>, "label": <글이나 null> }]` 사례 표. 짧은 글, 빈 값 건너뛰기, 긴 글만 있을 때 첫 값, 숫자와 불린, 객체와 배열, 객체가 아닌 인자, 깨진 JSON, 모두 빈 값.
- `backend/src/test/java/com/bifos/assistant/connector/ApprovalItemLabelTest.java`: 표를 읽어 모두 맞는지.
- `web/test/node/approval-item-label.test.ts`: 같은 표를 `approvalArgs` 의 첫 core 값으로 맞춘다.
- `FinishedWorkServiceTest` 의 묶음 사례가 `label` 을 확인한다.

## 검증

```bash
cd backend && ./gradlew test --tests '*ApprovalItemLabelTest' --tests '*FinishedWorkServiceTest' --tests '*FinishedApprovalsTest'
cd web && node --test test/node/approval-item-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ApprovalItemLabel.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinishedApproval.java` | 수정 (label 칸) |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java` | 수정 (label 채움) |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedItems.java` | 수정 (members label) |
| `backend/src/test/java/com/bifos/assistant/connector/ApprovalItemLabelTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/application/FinishedItemsTest.java` | 수정 (생성자 칸) |
| `test/fixtures/approval-item-label.json` | 신규 |
| `web/test/node/approval-item-label.test.ts` | 신규 |
