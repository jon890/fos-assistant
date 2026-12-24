# 되풀이한 부탁의 예약 제안

상태: 설계까지

covers: `docs/features/proactive/repeat-schedule/spec.md`, `docs/features/proactive/repeat-schedule/design.md`

사용자가 같은 부탁을 3번 되풀이하면 비서가 "매주 월요일 아침에 해 둘까요?" 처럼 예약을 제안하는 기능이다. 아직 구현하지 않았다. 구현하기 전까지 예약 작업은 사용자가 대화에서 부탁하거나 예약 작업 화면에서 만들 때만 생긴다.

요구와 결정, 미결정은 [스펙](spec.md)이, 지금 흐름과 바꿀 흐름의 그림, 구조와 PR 순서는 [기술 설계](design.md)가 갖는다.

지금 동작하는 이웃 기능은 아래 문서에서 본다.

- [맡길 일 목록](../../agent/task-catalog/README.md): 하루 한 번 만드는 비서의 제안과 할 일 화면의 "추천" 탭. 이 기능이 다시 쓸 구조다
- [예약 작업](../schedule/README.md): 예약한 일을 만들고 때가 되면 돌리는 기능
- [이어서 하던 행동 제안](../next-step-habit/README.md): 일이 끝난 뒤 이어서 하던 행동을 대화에서 권하는 기능
