# 사용자와 로그인

상태: 구현됨

관리자가 사용자를 더하고 끄며, 사용자가 로그인하고 그 활동이 기록되는 기능이다.

covers: `backend/user/src/main/java/com/bifos/assistant/user/`, `backend/core/src/main/java/com/bifos/assistant/agent/application/FirstAgentCreator.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/HermesProfileProvisioner.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentPersonProfiles.java`, `backend/core/src/main/java/com/bifos/assistant/agent/application/AllowedPersonProfileNames.java`, `web/src/app/signin/`, `web/src/app/signout/`, `web/src/app/admin/people/`, `web/src/lib/control-plane.ts`

관리자가 화면에서 한 번 더하면 Control Plane 이 허용 목록과 Hermes profile, key, MCP 토큰을 만들고, 그 사람이 처음 로그인할 때 기본 비서가 생긴다. 관리자가 끄면 다음 요청부터 막히고, 정리를 예약하면 30일 뒤 데이터를 지운다.
더하기와 되돌리기, 로그인 기록, 첫 에이전트, 끄기와 세션 끊기, 정리, 관리자 영역의 메뉴는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

## 정한 규칙

- **관리하는 자리는 하나다**: 관리 동작과 관리자 전용 표시는 `/admin` 아래에만 둔다. 화면 곳곳에 흩어져 있어 관리자가 사용자를 더하는 곳을 찾지 못한 일이 있었다(2026-10-02).
- **일반 화면은 모두 같다**: `ADMIN` 도 일반 화면에서는 `MEMBER` 와 같은 표시를 본다. 다른 사용자의 화면이 어떤지 자기 화면으로 알 수 있어야 한다(2026-10-02).
- **입구도 하나다**: 이름 메뉴의 "관리자 화면" 으로만 들어간다([화면 틀 스펙](../../chat/app-shell/spec.md) 의 DECISION10).
- **그리지 않는 값은 보내지도 않는다**: 금액, 모델, 토큰 같은 내부 값은 `MEMBER` 의 응답에서 Control Plane 이 뺀다. 화면에서만 가리면 브라우저의 개발자 도구로 보인다(2026-10-02). 응답마다 빼는 값은 [대화](../../chat/chat/flow.md#역할에-따라-응답에서-빼는-값) 가 갖는다.
- **모델 단계의 예외**: 모델 단계를 고르는 곳의 모델 이름과 강도는 모두에게 보인다([모델 사용량의 정한 규칙](../../admin/model-usage/README.md#정한-규칙)).
- **오류 코드는 뺀 값에 들지 않는다**: 화면이 코드를 사람 말로 바꾸는 데 쓴다. 빼면 모든 실패가 같은 문구가 된다(2026-10-02).
- **조회 경로를 두 벌 만들지 않는다**: 같은 조회는 일반 경로가 요청자의 역할을 보고 줄인다. 그룹 전체의 설정만 에이전트에 기대지 않는 관리자 경로로 읽는다(2026-10-02).
- **서버 권한은 줄이지 않는다**: 그룹 공용 기억과 그룹 공개 에이전트를 고치는 `ADMIN` 의 권한은 일반 화면에서도 그대로다. 같게 하는 것은 표시와 내부 값이다(2026-10-02).
- **감수하는 점**: 관리자가 대화하다 실패 원인을 보려면 관리자 영역으로 옮겨 그 실행을 찾아야 한다.

**꺼진 사용자의 데이터 정리**

지우는 순서와 되풀이의 구조는 [ADR-20261101 / user-purge](../../../../backend/docs/adr/ADR-20261101-user-purge.md) 가, 지우고 남기는 것의 전체 목록은 [흐름의 사용자 정리](flow.md#사용자-정리) 가 갖는다.

- **끄기만으로는 지우지 않는다**: 관리자가 끈 사용자에게 따로 「정리 예약」 을 건다. 실수로 끈 사용자의 데이터가 사라지지 않게 하고, 지울 범위를 먼저 보여 준다(사용자 결정 2026-11-01).
- **30일을 기다린다**: 그 안에 다시 켜면 예약이 취소되고 아무것도 지워지지 않는다. 지우면 되돌릴 수 없어 길게 둔다(사용자 결정 2026-11-01).
- **개인의 것은 지운다**: 대화, 파일, 개인 기억, 할 일, 연결, 비공개 에이전트다. 주인이 돌아오지 않을 글을 계속 갖지 않는다(사용자 결정 2026-11-01).
- **함께 쓰던 것은 남긴다**: 그룹에 공개한 에이전트는 켜진 관리자에게 넘기고 그룹의 기억과 설정은 그대로 둔다. 다른 사용자가 쓰고 있기 때문이다(사용자 결정 2026-11-01).
- **기록은 본문 없이 남긴다**: 사용량 기록, 본문 없는 이력, 꺼진 허용 목록 줄이다. 사라진 사용자는 번호로만 남는다(사용자 결정 2026-11-01).
- **넘겨받을 관리자가 없으면 미룬다**: 예약은 받고 아무것도 지우지 않는다. 켜진 관리자가 생기거나 예약을 취소하면 풀린다(2026-11-02).

## 처음 볼 곳

- 사람을 더하는 순서: `backend/user/src/main/java/com/bifos/assistant/user/application/PersonRegistrar.java`
- 로그인 경로: `backend/user/src/main/java/com/bifos/assistant/user/presentation/SignInController.java`
- 첫 로그인의 기본 비서: `backend/core/src/main/java/com/bifos/assistant/agent/application/FirstAgentCreator.java`
- 꺼진 사용자 막기: `backend/shared/src/main/java/com/bifos/assistant/shared/auth/ControlPlaneJwtFilter.java`, `web/src/lib/control-plane.ts`
- 정리: `backend/user/src/main/java/com/bifos/assistant/user/application/UserPurger.java`
- 결정: [ADR-018](../../../../backend/docs/adr/ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md), [ADR-059](../../../adr/ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md), [ADR-20261101 / user-purge](../../../../backend/docs/adr/ADR-20261101-user-purge.md)
