# 사이트마다 어디까지 해냈는지 기록하고 미리 알리기

상태: 일부 구현

covers: `docs/features/connectors/purchase-site-reach/spec.md`, `docs/features/connectors/purchase-site-reach/design.md`, `backend/core/src/main/java/com/bifos/assistant/user/application/PurchaseReach.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/PurchaseLoginReach.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/purchase/application/PurchaseReachNotices.java`

비서가 구매를 맡은 사이트마다 로그인, 상품 선택, 주문서, 결제 카드, 실제 결제 가운데 어디까지 해냈는지 기록한다. 실제 결제가 확인되지 않은 사이트에서 결제까지 맡기면 한 문장으로 미리 알린다. 기록과 안내를 구현했다. 사이트마다 끝까지 되게 고치는 일은 남아 있다.

- 요구와 사용자 결정, 확인할 사이트의 순서는 [스펙](spec.md)이 갖는다.
- 흐름 그림, 단계를 남기는 자리, 저장과 PR 나눔은 [설계](design.md)가 갖는다.
- 후보를 고르고 결제하는 흐름은 [대화로 하는 쇼핑 구매 흐름](../purchase-flow/README.md)이, 구매의 안전 경계는 [기본 비서가 맡는 쇼핑 주문](../shopping-order-by-model/README.md)이 갖는다. 이 기능은 둘 다 바꾸지 않는다.
