# 투자 가설을 가상으로 실험하고 주문 제안으로 넘기기

상태: 일부 구현

covers: `connectors/tossinvest/skills/investment-hypothesis/SKILL.md`, `connectors/tossinvest/skills/investment-hypothesis/references/watch.md`, `connectors/tossinvest/skills/investment-hypothesis/references/record.md`, `connectors/tossinvest/skills/investment-hypothesis/references/order.md`, `connectors/tossinvest/skills/investment-hypothesis/references/after-buy.md`, `backend/quality/src/main/resources/quality/bundles/invest-hypothesis.json`, `connectors/tossinvest/assistant.json`, `hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json`

사용자가 세운 투자 가설을 [금융 워크벤치](../financial-workbench/README.md)의 온톨로지에 적고, 등록한 날의 주가로 가상으로 사 둔 뒤 정한 날에 공시와 시세로 맞았는지 확인하는 기능이다. 지금은 가설을 등록해 가상으로 사 두고, 정한 날에 판정해 알리고, 부탁받으면 판정을 기록하고, 맞은 가설을 사자고 하면 근거를 담은 주문 제안을 보인 뒤 승인 카드로 넘기고, 사거나 판 체결을 가상 매수가와 비교해 보인 뒤 연결하자고 한 것만 가설에 연결하는 데까지 구현했다. 닫은 가설을 되돌아보고 거기서 배운 점을 다음 가설에 먼저 보이는 일은 [그림](flow.md#산-뒤의-바꿀-흐름)과 설계만 있고 아직 만들지 않았다.

- 요구와 사용자 결정은 [스펙](spec.md), 있는 기능으로 채우는 방법과 PR 나누기는 [설계](design.md), 그림은 [흐름](flow.md)이 갖는다.
- 실제 LLM 확인은 로컬 스택의 [로컬 가짜 플러그인](../../../../infra/local/README.md#로컬-가짜-플러그인)으로 한다.
- 주문 제안에 무엇을 보이고 언제 승인 카드로 넘기는지는 [근거를 담은 주문 제안](../financial-evidence-order-proposal/spec.md)이 갖는다.
