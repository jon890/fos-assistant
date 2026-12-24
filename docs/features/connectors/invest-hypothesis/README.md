# 투자 가설을 가상으로 실험하고 주문 제안으로 넘기기

상태: 설계까지

covers: `connectors/tossinvest/assistant.json`, `hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json`

사용자가 세운 투자 가설을 [금융 워크벤치](../financial-workbench/README.md)의 온톨로지에 적고, 등록한 날의 주가로 가상으로 사 둔 뒤 정한 날에 공시와 시세로 맞았는지 확인하는 기능이다. 아직 구현하지 않았다.

- 요구와 사용자 결정은 [스펙](spec.md), 있는 기능으로 채우는 방법과 PR 나누기는 [설계](design.md), 그림은 [흐름](flow.md)이 갖는다.
- 주문 제안에 무엇을 보이고 언제 승인 카드로 넘기는지는 [근거를 담은 주문 제안](../financial-evidence-order-proposal/spec.md)이 갖는다.
