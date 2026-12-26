# 화면 틀과 메뉴 배치

상태: 구현됨

대화에 집중하도록 네 곳(대화, 할 일, 보관함, 연결)의 떠 있는 메뉴, 이름 단추로 여는 "설정" 화면, 입력창, 작업 과정 표시를 배치하는 기능이다.

covers: `web/src/components/shell/app-shell.tsx`, `web/src/components/shell/places.tsx`, `web/src/components/shell/place-of.ts`, `web/src/components/shell/settings-area.ts`, `web/src/components/shell/settings-account.tsx`, `web/src/components/shell/settings-button.tsx`, `web/src/components/shell/archive-tabs.tsx`, `web/src/components/chat/composer.tsx`, `web/src/components/chat/add-menu.tsx`, `web/src/components/chat/start-screen.tsx`

처음 배치의 요구와 결정은 스펙 [`app-shell/spec.md`](spec.md), 구조와 실패 처리는 설계 [`app-shell/design.md`](design.md) 가 갖는다. 사이드바, 이름 메뉴, 대화 목록, 「지금 볼 것」 은 [기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 REQ1-REQ4, REQ6 이 네 곳의 메뉴와 설정 묶음, 위 막대 한 줄로 바꿨다. 그 구조는 [설계](../single-chat-ui/design.md) 의 「화면 틀(PR1)」, 「위 막대 한 줄(PR1)」 이 갖는다.

틀을 고르는 흐름과 네 곳, 설정 묶음의 규칙은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 화면 틀: `web/src/components/shell/app-shell.tsx`
- 설정 묶음: `web/src/components/shell/settings-area.ts`
- 네 곳: `web/src/components/shell/places.tsx`
- 이름 단추: `web/src/components/shell/settings-button.tsx`
