# 화면 틀과 메뉴 배치

상태: 구현됨

대화에 집중하도록 다섯 곳(대화, 할 일, 사용 사례, 연결, 설정)의 탭 바와 옆 막대, "설정" 화면, 입력창, 작업 과정 표시를 배치하는 기능이다.

covers: `web/src/components/shell/app-shell.tsx`, `web/src/components/shell/places.tsx`, `web/src/components/shell/place-of.ts`, `web/src/components/shell/settings-area.ts`, `web/src/components/shell/settings-account.tsx`, `web/src/components/chat/composer.tsx`, `web/src/components/chat/attach-menu.tsx`, `web/src/components/chat/start-screen.tsx`

처음 배치의 요구와 결정은 스펙 [`app-shell/spec.md`](spec.md), 구조와 실패 처리는 설계 [`app-shell/design.md`](design.md) 가 갖는다. 사이드바, 이름 메뉴, 대화 목록, 「지금 볼 것」 은 [기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 REQ1-REQ4, REQ6 이 탭 바와 옆 막대, 설정 묶음, 위 막대 한 줄로 바꿨다. 그 구조는 [설계](../single-chat-ui/design.md) 의 「화면 틀(PR1)」, 「위 막대 한 줄(PR1)」 이 갖는다.

틀을 고르는 흐름과 다섯 곳, 설정 묶음의 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 화면 틀: `web/src/components/shell/app-shell.tsx`
- 설정 묶음: `web/src/components/shell/settings-area.ts`
- 다섯 곳: `web/src/components/shell/places.tsx`
