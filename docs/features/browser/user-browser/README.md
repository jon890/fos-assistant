# 사용자 브라우저 기능

상태: 구현됨

맡은 일마다 배정한 브라우저를 띄우고 원격 화면과 비서의 브라우저 도구를 제공하는 기능이다. 사용자 쪽 설정은 "외부 서비스 연결" 화면의 브라우저 칸 하나다.

covers: `backend/core/src/main/java/com/bifos/assistant/browser/`, `browser-image/`, `web/src/components/browser/`, `web/src/app/browser/`, `web/src/components/connector/browser-section.tsx`, `web/src/app/admin/browsers/`, `web/packages/shared/src/lib/browser-api.ts`, `web/src/components/chat/handoff-screen.tsx`, `web/src/components/chat/use-conversation-handoffs.tsx`, `web/src/components/chat/use-conversation-todo.tsx`

어느 일이 브라우저를 받는지는 [일마다 브라우저 흐름](../browser-per-subtask/flow.md) 이 갖는다. 상태 전이와 점검, 설정, API, 로그인 유지, 로그인 화면, 대화 위 화면, 브라우저 서비스 연결의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 결정과 근거는 [ADR-20261007 / user-browser](../../../adr/ADR-20261007-user-browser.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 상태 전이: `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java`, 점검은 `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java`
- 로그인 화면: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java`, 화면 부품은 `web/src/components/browser/browser-screen.tsx`
- 창 목록과 닫기, 화면 비우기, 카드 그림은 `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceWindows.java`
- 대화의 카드 자리 화면: `web/src/components/chat/handoff-screen.tsx`
- 브라우저 이미지: `browser-image/`. 이미지와 실행 인자는 이 저장소가, 우리 환경 값은 운영 저장소가 갖는다([ADR-20261207 / browser-image-headful](../../../adr/ADR-20261207-browser-image-headful.md))
