# 사용자 브라우저 기능

상태: 구현됨

사용자마다 하나씩 두는 브라우저를 띄우고 원격 화면과 비서의 브라우저 도구를 제공하는 기능이다. 사용자 쪽 설정은 "외부 서비스 연결" 화면의 브라우저 칸 하나다.

covers: `backend/core/src/main/java/com/bifos/assistant/browser/`, `browser-image/`, `web/src/components/browser/`, `web/src/app/browser/`, `web/src/components/connector/browser-section.tsx`, `web/src/app/admin/browsers/`, `web/packages/shared/src/lib/browser-api.ts`, `web/src/components/chat/handoff-screen.tsx`, `web/src/components/chat/use-conversation-handoffs.tsx`, `web/src/components/chat/use-conversation-todo.tsx`

상태 전이와 점검, 설정, API, 로그인 유지, 로그인 화면, 대화 위 화면, 브라우저 서비스 연결의 실제 흐름과 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 결정과 근거는 [ADR-20261007 / user-browser](../../../../browser-image/docs/adr/ADR-20261007-user-browser.md) 가 갖는다.

처음 볼 곳은 이렇다.

- 상태 전이: `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserService.java`, 점검은 `backend/core/src/main/java/com/bifos/assistant/browser/application/UserBrowserSweeper.java`
- 로그인 화면: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java`, 화면 부품은 `web/src/components/browser/browser-screen.tsx`
- 창 목록과 닫기, 화면 비우기, 카드 그림은 `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceWindows.java`
- 대화의 카드 자리 화면: `web/src/components/chat/handoff-screen.tsx`
- 브라우저 이미지: `browser-image/`. 이미지와 실행 인자는 이 저장소가, 우리 환경 값은 운영 저장소가 갖는다([ADR-20261207 / browser-image-headful](../../../../browser-image/docs/adr/ADR-20261207-browser-image-headful.md))

## 정한 규칙

- **자동으로 멈추기**: 쓰지 않은 채 10분이 지나면 멈춘다. 브라우저 하나가 수백 MB 를 쓰기 때문이다(2026-10-07).
- **사람을 기다리는 동안**: 질문, 구매 카드, 열린 화면 넘기기처럼 사람을 기다리는 일이 있으면 1시간까지 켜 둔다. 답하러 온 사람이 하던 화면을 잃지 않게 한다(2026-11-16, 2026-12-24 에 늘림).
- **동시에 켤 수**: 기본 2대이고, 차면 새로 켜지 않는다. 남이 쓰는 브라우저를 멈추고 자리를 뺏지 않는다(2026-10-07).
- **평가용 사용자**: 가족의 수에 세지 않고 모두 합쳐 한 대까지 따로 둔다. 평가가 가족의 자리를 쓰지 않게 한다(2026-12-10).
- **지우기**: 사용자가 "모든 사이트에서 로그아웃" 을 누르면 컨테이너와 프로필 폴더를 지운다. 로그인 상태가 그 폴더에만 있어 모두 풀린다(2026-10-07).
- **사용자를 끄기**: 브라우저는 멈추고 프로필은 남긴다. 다시 켰을 때 로그인을 잇게 한다(2026-10-07).
- **관리자의 권한**: 모든 브라우저의 상태를 보고 멈추거나 지울 수 있지만, 남의 화면은 열지 못한다. 화면에는 로그인한 개인 정보가 보인다(2026-10-07).
- **화면은 하나만**: 한 브라우저의 원격 화면은 한 곳에서만 연다. 새로 열면 앞의 화면이 닫힌다(2026-10-07).

시간과 수는 `application.yml` 의 `assistant.browser` 가 갖는 운영 값이다.
