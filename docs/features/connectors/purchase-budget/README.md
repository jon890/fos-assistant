# 살 때 가계부 예산을 함께 알려 주기

상태: 스펙만

covers: `docs/features/connectors/purchase-budget/spec.md`, `docs/features/connectors/purchase-budget/flow.md`

물건을 살 때 비서가 가계부의 이번 달 예산과 쓴 돈을 읽고, 예산을 넘게 되면 고르기 전에 한 줄로 알려 주는 기능이다. 아직 구현하지 않았다.

- 요구와 [권장안에 맡긴 결정](spec.md#권장안에-맡긴-결정)은 [스펙](spec.md)이 갖는다.
- 지금 흐름과 바꿀 흐름의 그림은 [흐름 문서](flow.md)가 갖는다.
- 지금 구매는 [대화로 하는 쇼핑 구매 흐름](../purchase-flow/README.md)을 따르고 가계부를 읽지 않는다. 산 뒤에 지출을 넣자고 묻는 일은 [이어서 하던 행동 제안](../../proactive/next-step-habit/README.md)이 맡는다.
