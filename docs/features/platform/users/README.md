# 사용자와 로그인

상태: 구현됨

관리자가 사용자를 더하고 끄며, 사용자가 로그인하고 그 활동이 기록되는 기능이다.

covers: `backend/user/src/main/java/com/bifos/assistant/user/`, `backend/core/src/main/java/com/bifos/assistant/agent/application/FirstAgentCreator.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/HermesProfileProvisioner.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentPersonProfiles.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AllowedPersonProfileNames.java`, `web/src/app/signin/`, `web/src/app/signout/`, `web/src/app/admin/people/`, `web/src/lib/control-plane.ts`

관리자가 화면에서 한 번 더하면 Control Plane 이 허용 목록과 Hermes profile, key, MCP 토큰을 만들고, 그 사람이 처음 로그인할 때 기본 비서가 생긴다. 관리자가 끄면 다음 요청부터 막히고, 정리를 예약하면 30일 뒤 데이터를 지운다.
더하기와 되돌리기, 로그인 기록, 첫 에이전트, 끄기와 세션 끊기, 정리, 관리자 영역의 메뉴는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 사람을 더하는 순서: `backend/user/src/main/java/com/bifos/assistant/user/application/PersonRegistrar.java`
- 로그인 경로: `backend/user/src/main/java/com/bifos/assistant/user/presentation/SignInController.java`
- 첫 로그인의 기본 비서: `backend/core/src/main/java/com/bifos/assistant/agent/application/FirstAgentCreator.java`
- 꺼진 사용자 막기: `backend/shared/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java`, `web/src/lib/control-plane.ts`
- 정리: `backend/user/src/main/java/com/bifos/assistant/user/application/UserPurger.java`
- 결정: [ADR-018](../../../../backend/docs/adr/ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md), [ADR-059](../../../adr/ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md), [ADR-20261101 / user-purge](../../../../backend/docs/adr/ADR-20261101-user-purge.md)
