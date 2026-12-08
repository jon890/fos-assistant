# 대화로 하는 쇼핑 구매 흐름

상태: 일부 구현

covers: `docs/features/connectors/purchase-flow/spec.md`

사용자가 "자주 산 두유 최저가 찾아서 사 줘" 한마디로 지난 구매 찾기, 판매처 비교, 판매처 고르기, 주문 진행, 결제 넘기기까지 막힘 없이 이어 가는 기능이다.
지난 구매 찾기부터 상품 고르기 카드, 주문서까지 가는 길 찾기, 최종 구매 승인, 맡긴 일 카드 한 장으로 이어 가기까지 PR 마다 켜진 동작과 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 요구와 결정은 [스펙](spec.md), 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금은 PR1(승인 뒤 주문서까지 가는 길 찾기)부터 PR7 웹(카드 한 장의 화면 쪽)과 PR6b 서버(다시 찾기, 막힌 넘기기의 다시 하기, 승인 카드의 배송지)까지 켜졌다. 그 단추와 배송지 줄을 그리는 화면은 PR7b 웹이다.

처음 볼 곳은 이렇다.

- 상품 고르기 카드 서버: Control Plane 의 카드 줄 `product_offer` 와 대화 카드 API. 카드 도구 선언은 플러그인의 `execution_guard.offer_tool`
- 쇼핑 플러그인의 도구와 주문서 확인: [네이버 쇼핑 플러그인](../naver-shopping/README.md)
- 구매 탭 허락: [에이전트의 내 브라우저 조작](../../browser/agent-browser/flow.md) 의 "구매 탭 허락"
- 맡긴 일 카드: [큰 작업 카드](../../agent/multi-task-card/README.md)
