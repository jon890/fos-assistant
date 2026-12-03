# Phase 01. 플러그인과 두 검증기가 조건주문 만들기의 기본 만료일, 고액 동의, 거절 이유를 받는다

**Execution profile**: standard

## 목표

토스 플러그인의 운영 서버가 `prepare_trade` 하나로 일반 주문과 조건주문 만들기, 취소를 준비하고, 조건주문 실행 결과가 토스 거절 이유를 전한다.
Python 과 Java 검증기가 새 실행 원문(기본 만료일 기록, 동의 참)을 받는다.

**범위 외**: Control Plane 금융 준비의 개방 목록과 운영 선언, 문서는 phase 2 가 맡는다.

## 컨텍스트

**요구사항**: REQ4, REQ5, REQ6, REQ7, REQ8

**근거 문서**: `docs/features/connectors/tossinvest-conditional-order/spec.md`, `docs/features/connectors/tossinvest-conditional-order/design.md` 의 "PR4 운영 개방", "토스 거절 이유 전달", "고액 동의"

일반 주문의 같은 처리가 본보기다. 거절 분류와 `upstream` 은 `connectors/tossinvest/src/trading-body.ts` 의 `financialResult`, 동의 경고는 `prepare-trade.ts` 의 `notices`, Java 동의 검증은 `ConnectorOrderSnapshot`, Python 은 `connector_guard_validation.py` 의 일반 주문 갈래다.

## 의도 메모

- 준비 도구를 둘로 두는 방식은 설계가 버렸다. 보호 선언의 모양이 바뀌어 옛 Control Plane 이 토스 주문 전체를 닫는다.
- 승인 권한(`takeApproval`)은 env 를 지우며 꺼내므로 서버에서 한 번만 꺼낸다. 등록 함수가 각자 꺼내면 뒤 등록의 권한이 빈다.
- 기본 만료일은 의도 키에 든다(Java `requestKey` 의 `expireDate` 경로). 동의 칸은 의도 키에 넣지 않는다.

## 작업 항목

### 1. `connectors/tossinvest/src/` 의 등록을 합친다

- `trading-tools.ts` 의 등록 함수가 `prepare_trade` 하나와 일반 주문, 조건주문 실행 도구를 등록한다. `prepare_trade` 의 `tool` 은 두 종류의 도구를 함께 받고 `args` 는 모델 schema 의 합이다. 처리기는 `tool` 로 `prepareTrade` 나 `prepareConditionalTrade` 를 부른다.
- 운영 기본값은 `create_order`, `cancel_order`, `create_conditional_order`, `cancel_conditional_order` 다. 테스트 entry 는 정정 두 도구도 넘긴다.
- `conditional-tools.ts` 는 조건주문 실행 도구 하나를 등록하는 함수만 남기고 `prepare_conditional_trade` 를 지운다. 권한은 인자로 받는다.
- `tool-registration.ts` 의 조건주문 대체 설명을 지우고 `assistant.json` 의 설명을 쓴다. 정정 도구 대체 설명은 테스트 entry 용으로 남긴다.

### 2. 만료일 기본값과 조건주문 동의

- `conditional-body.ts`: 만들기 모델 schema 의 `expireDate` 를 선택으로, `confirmHighValueOrder` 를 boolean 으로 받는다. 정정은 지금처럼 거짓만 받는다. 만들기 실행 schema 는 `confirmHighValueOrder: true` 를 선택으로 받고, 본문은 참이면 참, 아니면 거짓을 보낸다.
- `prepare-conditional.ts`: 만들기에서 `expireDate` 가 없으면 `checkExpireDate` 와 같은 계산(KST 오늘부터 달력상 1년, 없는 날은 그 달 말일)으로 넣고 normalization 끝에 `{field: "expireDate", before: null, after}` 를 둔다. 참 동의는 실행 원문에 남기고 표시 블록에 `consent: "confirmHighValueOrder"` 경고 "1억원 이상 주문 동의를 함께 보내요" 를 더한다. 바뀐 표기 행은 "만료일 기본값" 으로 보인다.

### 3. 조건주문 거절 이유

- `conditional-result.ts`: 확인된 거절은 일반 주문과 같이 `TOSSINVEST_ORDER_REJECTED` 로, 401, 403, `account-not-found` 는 `apiErrorCode` 의 재연결 코드로 돌려준다. 공식 오류 형식이면 `upstream: {code, message, data}` 를 붙인다. 목록 밖은 `TOSSINVEST_OUTCOME_UNKNOWN` 에 같은 `upstream` 이다.
- 거절 목록에 정정과 취소의 409 `already-processing`(spec DECISION30), 정정의 422 `modify-restricted` 를 더한다.

### 4. 두 검증기

- `hermes/plugins/dashboard-profile-api/connector_conditional_validation.py` 와 `backend/.../financial/application/ConnectorConditionalSnapshot.java`: 만들기의 모델 입력에 `expireDate` 가 없을 수 있고, 그때 normalization 마지막 기록이 `{field: expireDate, before: null, after: 실행 원문 값}` 이어야 한다. 만들기의 참 동의는 실행 원문에도 참이어야 한다(경고 검사는 공통 검사가 한다).

### 5. 테스트

- `connectors/tossinvest/tests/`: 운영 서버 도구 목록(정정 없음, `prepare_conditional_trade` 없음), 기본 만료일과 윤년, 동의 경고, 조건주문 거절 코드와 `upstream`, 409 `already-processing` 의 `FAILED`, 목록 밖 코드의 `UNKNOWN` 과 `upstream`.
- `hermes/tests/`: 조건 검증기의 기본 만료일 기록과 동의 참. Python 왕복 대역이 `prepare_trade` 를 쓴다.
- Java: `ConnectorConditionalSnapshot` 의 같은 두 경우.

## 검증

```bash
cd connectors/tossinvest && bun run typecheck && bun test
cd hermes/tests && python3 -m unittest discover -p 'test_connector*.py'
cd backend && ./gradlew test --tests '*Conditional*Test'
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `connectors/tossinvest/src/trading-tools.ts` | 수정 |
| `connectors/tossinvest/src/conditional-tools.ts` | 수정 |
| `connectors/tossinvest/src/tool-registration.ts` | 수정 |
| `connectors/tossinvest/src/conditional-body.ts` | 수정 |
| `connectors/tossinvest/src/prepare-conditional.ts` | 수정 |
| `connectors/tossinvest/src/conditional-result.ts` | 수정 |
| `connectors/tossinvest/tests/**` | 수정 |
| `hermes/plugins/dashboard-profile-api/connector_conditional_validation.py` | 수정 |
| `hermes/tests/**` | 수정 |
| `backend/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorConditionalSnapshot.java` | 수정 |
| `backend/src/test/java/**` | 수정 |
