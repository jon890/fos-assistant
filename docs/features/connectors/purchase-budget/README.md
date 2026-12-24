# 살 때 가계부 예산을 함께 알려 주기

상태: 일부 구현

covers: `docs/features/connectors/purchase-budget/spec.md`, `docs/features/connectors/purchase-budget/flow.md`

물건을 살 때 비서가 가계부의 이번 달 예산과 쓴 돈을 읽고, 예산을 넘게 되면 고르기 전에 한 줄로 알려 주는 기능이다. 비서에게 주는 글과 품질 문항은 고쳤고, 실제 모델로는 아직 돌리지 않았다. 구매를 맡은 비서에게 가계부 도구가 있어야 동작하므로 [선행 조건](spec.md#구현의-선행-조건)도 남아 있다.

- 요구와 [권장안에 맡긴 결정](spec.md#권장안에-맡긴-결정)은 [스펙](spec.md)이 갖는다.
- 지금 흐름과 바꿀 흐름의 그림은 [흐름 문서](flow.md)가 갖는다.
- 지금 구매는 [대화로 하는 쇼핑 구매 흐름](../purchase-flow/README.md)을 따른다. 산 뒤에 지출을 넣자고 묻는 일은 [이어서 하던 행동 제안](../../proactive/next-step-habit/README.md)이 맡는다.
