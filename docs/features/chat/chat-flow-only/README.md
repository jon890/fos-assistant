# 확인할 카드는 대화 흐름에 두기

상태: 구현됨

사람이 확인할 카드를 모두 대화 흐름에 그리는 기능이다. 대화 옆 할 일 패널은 [할 일 화면](../todo-screen/README.md) 이 없앴고, 챙기는 할 일과 끝난 일은 메인 내비게이션의 "할 일" 화면이 보인다. 합의한 결정은 [스펙](spec.md)이 갖는다.

covers: `web/src/components/chat/use-conversation-todo.tsx`, `web/src/components/chat/todo-entry-focus.ts`, `web/src/components/chat/use-flow-entry.ts`, `web/src/components/chat/elsewhere-section.tsx`, `web/src/lib/card-list.ts`, `web/src/lib/loose-offer.ts`, `web/src/components/chat/use-card-read.ts`

카드를 그리는 자리와 카드로 가는 흐름의 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 카드 종류가 함께 쓰는 자리, 셈, 변경 표시: `web/src/lib/card-list.ts`
- 대화별 읽기와 다시 읽는 때: `web/src/components/chat/use-card-read.ts`
- 카드 종류를 자리 묶음에 넣는 곳: `web/src/components/chat/use-conversation-todo.tsx`
- 알림으로 들어올 때 카드로 가기: `web/src/components/chat/use-flow-entry.ts`
