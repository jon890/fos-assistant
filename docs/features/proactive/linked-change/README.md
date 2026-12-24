# 예매나 구매가 바뀌면 딸린 기록을 맞추자고 먼저 제안하기

상태: 설계까지

covers: `docs/features/proactive/linked-change/spec.md`, `docs/features/proactive/linked-change/design.md`

비서를 거친 예매나 구매가 취소되거나 바뀌면, 비서가 딸린 가계부 지출과 일정에서 안 맞는 것을 찾아 카드로 먼저 맞추자고 제안하는 기능이다. 사용자가 밖에서 직접 취소하거나 바꾼 뒤 대화에서 말해도 제안한다. 아직 구현하지 않았다.

- 요구와 결정은 [스펙](spec.md)이 갖는다.
- 바꿀 모듈과 묶음의 저장 형식, 지침의 초안, 검증 문항, PR 나눔은 [설계](design.md)가 갖는다.
- 구매부터 기록을 맞추기까지의 여정은 [흐름 그림](../../../flows/linked-change.md)이 갖는다.
- 지금은 [이어서 하던 행동 제안](../next-step-habit/README.md)이 끝난 구매 뒤의 가계부 등록만 권한다. 취소되거나 바뀐 뒤에는 사용자가 따로 부탁해야 고친다.
