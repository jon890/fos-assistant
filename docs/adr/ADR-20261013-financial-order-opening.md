## ADR-20261013 / financial-order-opening: 모델은 주문을 준비만 하고, 실제 주문은 사용자가 승인해야 나간다

**모델에게는 준비 도구 하나만 준다. 주문을 보내는 도구는 모델 목록에 없고, 승인한 뒤 Control Plane 이 부른다.**
한 계좌는 한 사용자에게만 연다.

## 왜

도구 호출을 판정하는 hook 은 고장 났을 때 호출을 그대로 통과시킬 수 있다. 돈이 나가는 도구를 hook 하나로 지킬 수는 없다.
준비 도구는 읽기만 하므로 판정 없이 돌아도 주문이 나가지 않는다.
실행 도구는 Control Plane 이 준 일회용 권한이 있어야 보내므로 여기서 한 번 더 막힌다.

예를 들어 "애플 10만 원어치 사 줘" 라고 하면 모델은 준비를 부르고, 사용자는 카드에서 계좌와 금액을 보고 승인한다. 그때 주문이 한 번 나간다.

## 정한 것

- **준비 도구**: 정책 판정이 준비 호출을 금융 준비로 넘긴다. hook 의 답은 언제나 막힘이고, 준비가 되면 승인 번호를 함께 준다.
- **여는 동작**: 플러그인 선언의 `operations` 에 있는 실행 도구만 연다. 토스증권은 일반 주문과 조건주문의 만들기와 취소다. 정정은 선언하지 않는다.
- **직접 호출**: 실행 도구를 바로 부르면 거절한다.
- **계좌**: 운영 허용 목록에 `계좌 순번:사용자 메일` 로 적는다. 형식이 틀리거나 같은 계좌가 두 번 나오면 기동을 멈춘다.
- **관문**: 해시 key 파일과 계좌 허용 목록이 없으면 준비, 승인, claim 이 모두 거절된다. 따로 켜고 끄는 스위치는 두지 않는다.
- **승인 카드**: 저장한 요약과 실제로 보낼 계좌 순번을 보인다. 요약을 열지 못하면 승인 단추를 그리지 않는다. 한 건씩 승인한다.
- **표시 블록**: 플러그인이 카드의 제목과 줄을 만들 수 있다. Control Plane 이 모양을 검사하고 `ref` 가 붙은 값을 실행 내용과 대조한다.
- **사람이 없는 실행**: 먼저 살펴보기 안에서는 준비하지 않는다. 일반 예약 작업은 승인 줄을 만들고 사람을 기다린다.
- **같은 주문**: 승인을 기다리거나, 실행 중이거나, 결과를 모르는 같은 주문이 있으면 새로 준비하지 않고 그 상태를 알린다. 승인 기한이 지난 줄은 막지 않는다.
- **거절의 까닭**: 플러그인이 선언한 거절 코드와 연결 상태 문제는 모델에게 알린다. 나머지 검사는 어디에 걸렸는지 밝히지 않는다.

## 고르지 않은 방법

- **실행 도구를 모델 목록에 두고 hook 이 준비로 바꾸기**: 실행 도구를 모델에게 숨기는 장치 둘을 풀어야 한다.
- **계좌 하나를 가족이 함께 쓰기**: 계좌 단위로 합계를 보려면 다른 사용자의 암호화한 줄을 열어야 했다.
- **조건주문 전용 준비 도구**: 보호 선언의 모양을 바꿔야 하고, 옛 Control Plane 이 새 선언을 읽지 못하면 모든 주문이 닫힌다.

## 감수하는 점

- 카드의 계좌 순번은 사용자에게 익숙한 값이 아니다. 연결 화면의 계좌 선택지와 대조해야 한다.
- 모델이 부른 도구와 승인 줄의 도구 이름이 다르다.
- 조건주문만 따로 닫는 장치는 없다. 문제가 생기면 플러그인 선언을 되돌려 배포한다.

---

- **날짜**: 2026-10-13, 같은 주문의 안내 2026-11-03, 거절의 까닭 2026-12-03, 조건주문 2026-12-04
- **status**: `accepted`
- **정한 사람**: 사용자
- **관련 코드**: [`ConnectorFinancialIntake`](../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialIntake.java), [`ConnectorFinancialProducer`](../../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorFinancialProducer.java), [`ConnectorFinancialGate`](../../backend/core/src/main/java/com/bifos/assistant/connector/financial/application/ConnectorFinancialGate.java)
- **관련 문서**: [토스증권 플러그인](../features/connectors/tossinvest-connector/README.md), [조건주문 설계](../features/connectors/tossinvest-conditional-order/design.md), [금융 준비와 승인](../features/connectors/connector-policy/flow.md#금융-snapshot-producer-와-금융-승인)
- **관련 결정**: [금융 실행 내용의 저장](ADR-20261010-financial-execution-guard.md), [보내지 않은 주문의 판정](ADR-20261012-financial-unsent-proof.md), [해시 key 교체](../../backend/docs/adr/ADR-20261013-financial-digest-key-rotation.md)
