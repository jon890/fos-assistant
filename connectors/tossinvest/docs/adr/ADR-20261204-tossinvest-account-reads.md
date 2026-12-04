## ADR-20261204 / tossinvest-account-reads: 토스증권 계좌의 보유, 잔고, 주문 내역은 승인 없는 읽기 도구로 둔다

- **Date**: 2026-12-04
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-20261008 / tossinvest-connector](archive/ADR-20261008-tossinvest-connector.md)

### 결정

토스증권 플러그인의 조회 도구는 계좌의 보유 종목, 주문 가능 금액, 주문과 거래 내역까지 모두 `READ` 이고 호출마다 승인받지 않는다. 연결 확인과 바인딩 제한은 `single_binding: true`, `sandbox_required: true` 다([ADR-20261008 / connector-binding-guards](../../../../docs/adr/ADR-20261008-connector-binding-guards.md)).

토스증권 키에는 권한 범위가 없어 조회만 하는 연결의 키로도 주문할 수 있다. 그래서 키가 셸에 닿지 않게 실행 공간을 요구한다.

계좌번호 원문은 입력으로 받지 않고 결과에도 끝 네 자리만 넣는다. 계좌는 연결할 때 고른 계좌 순번으로 정한다.

주문 넣기와 취소는 이 결정의 범위가 아니다. 준비 도구와 실행마다의 승인은 [ADR-20261013 / financial-order-opening](../../../../docs/adr/ADR-20261013-financial-order-opening.md) 이 갖는다.

목록 도구는 한 호출에 API 를 한 번 불러 한 쪽만 읽고, 다음 쪽은 받은 `nextCursor` 로 다시 부른다. 공식 문서의 계좌 API 호출 한도가 초당 1회(2026-10-08 확인)라 한 호출이 여러 쪽을 이어 읽지 않는다.

### 이유와 결과

연결이 붙은 에이전트는 그 주인만 쓰므로 승인이 막아 줄 상대가 없다. 계좌 조회를 `SENSITIVE` 로 두면 쓰기를 허용하지 않은 먼저 살펴보기와 예약 작업이 계좌를 보지 못한다. 메일 본문을 `READ` 로 둔 Gmail 과 같은 판단이다.

대가로 보유와 잔고가 모델 공급자에게 간다. 사용자가 받아들였다(2026-10-08). 시세의 제3자 제공 금지 조항이 모델 공급자 전송에 걸리는지는 확인하지 못했다.

현재 도구 목록과 위험도는 [플러그인 선언](../../assistant.json) 에 있다.
