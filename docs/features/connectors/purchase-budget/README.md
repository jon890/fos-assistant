# 살 때 가계부 예산을 함께 알려 주기

상태: 구현됨

covers: `docs/features/connectors/purchase-budget/spec.md`, `docs/features/connectors/purchase-budget/flow.md`

물건을 살 때 비서가 가계부의 이번 달 예산과 쓴 돈을 읽고, 예산을 넘게 되면 고르기 전에 한 줄로 알려 주는 기능이다. 비서에게 주는 글과 품질 문항으로 구현했다. **실제 모델로는 아직 돌리지 않았고**, 가계부가 [필요한 값](spec.md#가계부-저장소에-요청할-것)을 주는지도 확인하는 중이다. 값이 오지 않으면 예산 이야기를 하지 않는다.

- 요구와 [권장안에 맡긴 결정](spec.md#권장안에-맡긴-결정)은 [스펙](spec.md)이 갖는다.
- 바꾸기 전과 바꾼 뒤 흐름의 그림은 [흐름 문서](flow.md)가 갖는다.
- 구매 자체는 [대화로 하는 쇼핑 구매 흐름](../purchase-flow/README.md)을 따른다. 산 뒤에 지출을 넣자고 묻는 일은 [이어서 하던 행동 제안](../../proactive/next-step-habit/README.md)이 맡는다.
