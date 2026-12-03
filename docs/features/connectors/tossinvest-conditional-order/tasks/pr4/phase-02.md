# Phase 02. 운영 선언과 금융 준비가 조건주문을 열고 문서와 스킬을 맞춘다

**Execution profile**: standard

## 목표

운영 `assistant.json` 이 조건주문 만들기와 취소를 선언하고, Control Plane 금융 준비가 고정 목록 대신 플러그인 선언으로 연다.
스킬과 사용자 안내, ADR 개정, 기능 README 가 지금 동작을 적는다.

**범위 외**: 정정 개방, 발동 알림, 첫 실제 확인(배포 뒤 소유자).

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ11

**근거 문서**: `docs/features/connectors/tossinvest-conditional-order/spec.md`, `docs/features/connectors/tossinvest-conditional-order/design.md` 의 "PR4 운영 개방", "실패와 일관성", "검증 전략", "문서와 ADR"

## 의도 메모

- 금융 준비는 `tool` 이 그 플러그인 `execution_guard.operations` 에 있는 실행 도구면 넘긴다. 정정은 운영 선언에 없으므로 준비, 승인, claim 의 선언 대조가 막는다.
- 연결 화면의 실행 방식 문구(`ConnectorToolPolicies.guardedTools`)도 같은 기준으로 바꿔 두 곳의 고정 목록을 함께 지운다.
- 평가 사용자에게는 토스 연결이 없어 조건주문 대화 동작은 첫 실제 확인으로 본다(설계 DECISION9).

## 작업 항목

### 1. `connectors/tossinvest/assistant.json`

- `create_conditional_order`, `cancel_conditional_order` 를 `FINANCIAL`, `always`, `outbound: false` 로 선언한다.
- `execution_guard.operations` 에 두 도구(`CREATE`, `CANCEL`), `kinds` 에 두 도구의 `CONDITIONAL` 을 더한다.
- 머리 설명, `prepare_trade`, 조건주문 조회 도구의 설명을 개방에 맞춘다.
- 플러그인 버전과 `CHANGELOG.md`.

### 2. Control Plane

- `ConnectorFinancialIntake`: `OPEN_OPERATIONS` 와 종류 검사를 지우고 선언한 도구면 넘긴다.
- `ConnectorToolPolicies`: `OPENED_GUARD_OPERATIONS`, `OPENED_GUARD_KINDS` 를 지우고 `guardedTools` 가 선언한 모든 실행 도구를 낸다.
- 테스트: `FinancialConditionalProducerRoundTripTest.productionManifestDeclaresNoConditionalWrite` 를 운영 선언이 만들기와 취소만 열고 정정은 없다는 테스트로 바꾼다. `FinancialPrepareReplyTest.openedGuardKindsMatchSnapshotKinds` 는 지운다. 금융 준비 가로채기가 선언한 조건주문 도구를 넘기고 선언하지 않은 정정 도구를 거절하는 테스트를 둔다.

테스트 파일은 `FinancialConditionalProducerRoundTripTest.java` 와 `FinancialPrepareReplyTest.java` 다.

### 3. 스킬과 문서

- `connectors/tossinvest/skills/tossinvest/SKILL.md`: 조건주문 만들기와 취소, 수익률 기준 안내(spec DECISION2), 고치기는 취소 결과가 성공으로 온 뒤 새 만들기 카드(DECISION5), 만료일을 말하지 않으면 비워 두기, 거절 이유와 동의 흐름.
- `docs/adr/ADR-20261013-financial-order-opening.md` 개정 절, 기능 README, `docs/features/connectors/tossinvest-connector/README.md` 의 조건주문 문장과 의도 키 표기(DECISION26), 409 문장(DECISION30), `docs/prd.md`, 플러그인 README, 루트 `README.md` 와 `README.ko.md`.
- 품질 묶음: 평가 사용자에게 토스 연결이 없어 조건주문 문항을 돌릴 수 없다(설계 DECISION9). PR 본문에 그 까닭을 적고 첫 실제 확인으로 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*Financial*Test' --tests '*ConnectorToolPolic*Test' --tests '*Conditional*Test'
cd connectors/tossinvest && bun test
node scripts/checks/check-connectors.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `connectors/tossinvest/assistant.json` | 수정 |
| `connectors/tossinvest/package.json` | 수정 |
| `connectors/tossinvest/CHANGELOG.md` | 수정 |
| `connectors/tossinvest/README.md` | 수정 |
| `connectors/tossinvest/skills/tossinvest/SKILL.md` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialIntake.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/connection/application/ConnectorToolPolicies.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialConditionalProducerRoundTripTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialPrepareReplyTest.java` | 수정 |
| `hermes/tests/**` | 수정 |
| `docs/**` | 수정 |
| `README.md` | 수정 |
| `README.ko.md` | 수정 |

## 인수 검증 계획

독립 verify 는 push 한 head 에서 토스 대역으로 실행한다. 실제 토스 계좌로 보내지 않는다.

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4 | 운영 `assistant.json` 과 조건 대역 | `prepare_trade` 로 조건주문 만들기를 준비하고 승인한다. 만료일 없이 한 번, 국내 소수 수량 한 번 | 카드 생성, 만들기 요청 정확히 1회, 기본 만료일 행이 카드에 보임, 실행 도구 직접 호출은 거절 | 로컬 테스트 | worker | push | PR 전 |
| REQ5 | 토스 앱에서 만든 것과 같은 원주문(수익률 기준 포함) | 조회한 번호로 취소를 준비하고 원주문을 바꾼 뒤 승인한다 | 바뀌지 않았으면 취소 1회, 바뀌었으면 전송 0회와 `FAILED` | 로컬 테스트 | worker | push | PR 전 |
| REQ6 | 운영 서버와 운영 선언 | 도구 목록과 `prepare_trade` 정정 요청 | 정정 도구 없음, 준비 거절 | 로컬 테스트 | worker | push | PR 전 |
| REQ7 | 조건 대역의 공식 거절과 409 처리 중, 목록 밖 코드 | 승인 뒤 결과를 읽는다 | 거절과 409 는 `FAILED`, 목록 밖은 `UNKNOWN`, 토스 글은 `upstream` 으로 전달 | 로컬 테스트 | worker | push | PR 전 |
| REQ8 | 동의 필요 거절 뒤 동의 참 준비 | 동의 카드 승인 | 동의 경고가 있는 카드만 참 전송 | 로컬 테스트 | worker | push | PR 전 |
| REQ11 | 살펴보기 트리, 허용 목록 밖 계좌, 같은 의도 대기 | 각 경우 준비를 부른다 | 줄 없이 거절, 같은 주문 거절 문구 | 로컬 테스트 | worker | push | PR 전 |
