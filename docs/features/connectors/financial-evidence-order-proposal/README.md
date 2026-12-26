# 금융 워크벤치 근거를 담은 주문 제안

상태: 일부 구현

covers: `connectors/tossinvest/skills/investment-hypothesis/references/order.md`, `hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json`, `connectors/tossinvest/assistant.json`

투자 가설에서 온 제안은 구현했다. 확인일의 판정과 공시를 근거로 보이고, 그 뒤 실행을 부탁받은 주문만 승인 카드로 넘긴다. 가설 없이 온톨로지의 검토된 주장과 문서를 근거로 삼는 제안은 구현 전이다. 범위와 인수 조건은 [스펙](spec.md)이 갖는다.

종목과 근거를 읽는 도구는 [금융 워크벤치](../financial-workbench/README.md)에, 주문 조회와 건별 승인 흐름은 [토스증권 플러그인](../tossinvest-connector/README.md)에 있다.

투자 가설을 확인한 뒤 이 제안으로 넘어오는 길은 [투자 가설 기능](../invest-hypothesis/README.md)이 갖는다.
