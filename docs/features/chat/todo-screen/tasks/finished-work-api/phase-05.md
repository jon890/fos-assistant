# Phase 05. 승인 묶음의 대상 이름

**Execution profile**: standard

## 목표

승인 묶음 줄의 `members[].label` 을 대화의 묶음 카드가 보이는 대상 이름과 같은 규칙으로 채운다(스펙 REQ4 의 "대상 목록", 설계 "펼친 내용(PR1)" 의 승인 묶음 줄).

**이 phase 는 PR 크기의 자를 선이다.** phase 04 를 커밋한 뒤 `node scripts/pr/pr-size.mjs` 로 운영 코드 줄 수를 재서 1200줄(상한 1500줄의 80%)을 넘었으면 이 phase 를 하지 않고 index 의 `deferred` 로 옮긴다. 그때 `label` 은 늘 null 이고 화면은 "N번째" 를 보인다. 화면은 뒤 PR 이라 사용자에게 달라지는 것이 없다.

**범위 외**: 문서(phase 06).

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "펼친 내용(PR1)" 승인 묶음 줄

- 웹 규칙: `web/src/components/chat/approval-group.tsx` 의 `itemLabel` 은 `approvalArgs(action.argsJson)?.rows.find((row) => row.core)` 의 `value`, 없으면 `${index + 1}번째` 다. `approvalArgs`(`web/src/lib/connector-action.ts`)는 값이 빈 인자(`null`, 빈 글, 빈 배열, 빈 객체)를 건너뛰고, 숫자, 불린, 줄바꿈 없는 80자 이하 글을 앞에서 두 개까지 핵심으로 본다. 그런 값이 없으면 모든 줄이 핵심이다. 값 글은 `readableValue` 다(문자열은 그대로, 숫자와 불린은 JS 글, 객체와 배열은 `JSON.stringify(v, null, 2)`).
- 인자는 가림을 거친 `ConnectorActionView.argsJson()` 에서 읽는다. 원문을 쓰지 않는다. 인자 본문이 지워진 줄(`body_erased_at`)은 null 이다.
- 공개 순수 계산은 `domain` 에 둔다(rule-70, `PackageLayoutRules` 의 application 공개 클래스 규칙).

## 의도 메모

- JS 와 Jackson 의 글 꼴이 다른 곳이 있다. 둘을 같게 만든다.
  - 숫자: `1.0` 은 JS 에서 `1` 이다. `BigDecimal.stripTrailingZeros().toPlainString()` 으로 맞춘다.
  - 키 순서: JS `Object.entries` 는 정수처럼 읽히는 키(`"0"`, `"12"`)를 오름차순으로 앞에 두고 나머지는 넣은 순서다. 같은 순서로 돈다.
  - 객체와 배열 값: Jackson 기본 들여쓰기(`"a" : 1`)가 JS(`"a": 1`)와 다르다. 대상 이름으로 객체나 배열 값이 뽑히면 null 을 준다(화면은 "N번째"). 핵심 값이 없어 모든 줄이 핵심인 드문 경우에만 생기고, 여러 줄 글은 대상 이름으로도 맞지 않는다. 이 차이는 Javadoc 에 적는다.
- 입력 표는 Java 테스트와 웹 테스트에 같은 사례로 둔다. 두 모듈 사이에서 파일을 함께 읽게 하지 않는다(모듈 경계).

## 작업 항목

### 1. 대상 이름 계산

- `backend/src/main/java/com/bifos/assistant/connector/action/domain/ApprovalItemLabel.java`(신규, final, private 생성자): `public static String of(String argsJson)`. 위 규칙과 의도 메모대로. JSON 객체로 읽히지 않으면 null.
- `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinishedApproval.java`(수정): 마지막 칸 `String itemLabel`.
- `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java`(수정): view 의 `argsJson()` 으로 `ApprovalItemLabel.of` 를 부른다. 본문이 지워진 줄은 null.
- `backend/src/main/java/com/bifos/assistant/finishedwork/application/FinishedItems.java`(수정, phase 04 에서 다른 이름으로 나눴으면 묶음을 만드는 그 파일): `FinishedMember.label` 에 `itemLabel` 을 넣는다.

### 2. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/connector/action/ApprovalItemLabelTest.java`(신규, 단위): 짧은 글, 빈 값 건너뛰기, 80자 넘는 글 뒤의 짧은 글, 긴 글만 있을 때 첫 줄, 정수와 `1.0` 과 불린, 정수 키 순서(`{"b":"x","1":"y"}` 는 `y`), 객체 값만 있을 때 null, 객체가 아닌 JSON, null 입력.
- `web/test/unit/connector-action.test.ts`(수정): 위 사례 가운데 객체 값 사례를 뺀 같은 입력으로 `approvalArgs(...)?.rows.find((row) => row.core)?.value` 가 Java 기대값과 같은지 본다.
- `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java`(수정): 승인 묶음 사례에서 `members[].label` 이 인자의 첫 짧은 값인지 본다.
- `backend/src/test/java/com/bifos/assistant/connector/approval/FinishedApprovalsTest.java`(수정): `itemLabel` 이 차는지, 본문이 지워진 줄은 null 인지 본다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*ApprovalItemLabelTest' --tests '*FinishedApprovalsTest' --tests '*FinishedWorkServiceTest' --tests '*ArchitectureRulesTest')
(cd web && node --test test/unit/connector-action.test.ts)
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/connector/action/domain/ApprovalItemLabel.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/FinishedApproval.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/FinishedApprovals.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/finishedwork/application/*.java` | 신규/수정 |
| `backend/src/test/java/com/bifos/assistant/connector/action/ApprovalItemLabelTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/FinishedApprovalsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/finishedwork/FinishedWorkServiceTest.java` | 수정 |
| `web/test/unit/connector-action.test.ts` | 수정 |
