# 일이 끝난 뒤 이어서 하던 행동 제안

상태: 일부 구현

covers: `docs/features/proactive/next-step-habit/spec.md`, `docs/features/proactive/next-step-habit/design.md`

비서가 일을 끝낸 뒤 사용자가 이어서 시킨 행동을 개인 지식에 남기고, 다음에 같은 종류의 일이 끝나면 그 행동을 카드로 먼저 제안하는 기능이다.
구매 뒤 가계부 등록이 첫 사례다. 요구와 결정은 [스펙](spec.md) 이, 구조와 PR 나눔은 [설계](design.md) 가 갖는다.

지금 들어온 범위는 PR 1 과 PR 2 다. 제안 지침은 아직 없다.

- 습관 문서(`next-step-`)를 따로 남기고 정비 규칙에서 빼며, 보관한 문서의 key 는 새 문서가 쓰지 않는다.
- 예약 작업, 먼저 살펴보기, 하루 정리처럼 사람이 시작하지 않은 일의 실행은 습관 문서를 보거나 고치거나 보관하지 못한다.
