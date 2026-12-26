# ADR-018: 사람을 더하는 일은 Control Plane 이 Hermes 를 HTTP 로 불러 끝까지 한다

- **status**: `accepted`

**관리자가 화면에서 사람을 더하면 Control Plane 이 허용 목록과 Hermes profile, key 를 함께 만든다. 운영 서버에 들어갈 필요가 없다.**

## 왜

전에는 사람 하나를 더하려면 환경 변수를 고치고, 운영 서버에서 profile 과 key 를 만들고, 관리 화면에서 에이전트를 등록해야 했다. 주인이 될 사용자는 로그인해야 생기므로 관리자가 두 번 나눠 들어와야 했다.

Hermes 를 HTTP 로만 부르므로 profile 만들기는 할 수 없는 일로 보았다. 실제로 확인해 보니 Hermes 대시보드에 profile 을 관리하는 API 가 있었다.

## 정한 것

- **관리자가 더할 때**: 허용 목록에 넣고, 대시보드로 profile 을 만들고, key 를 profile 과 우리 쪽 두 곳에 같이 쓴다. 하나라도 실패하면 만든 것을 되돌린다.
- **첫 로그인 때**: 사용자와 기본 비서가 함께 생긴다. Hermes 에 모델을 묻지 않아 Hermes 가 답하지 않아도 로그인은 막히지 않는다.
- **허용 목록**: 환경 변수가 아니라 데이터베이스에 둔다.
- **대시보드 인증**: 우리 plugin 이 서비스 토큰으로 정해진 경로만 연다. 목록은 [plugin 문서](../../../hermes/plugins/dashboard-profile-api/README.md) 가 갖는다.
- **profile 지우기**: Control Plane 이 만들었다는 표식이 있는 profile 만 지울 수 있다.
- **`clone_from` 을 쓰지 않는다**: 본뜬 profile 의 `API_SERVER_KEY` 까지 복사되어 key 하나로 두 profile 이 열린다.

## 고르지 않은 방법

- **profile 을 만드는 서버를 새로 둔다**: Hermes 가 이미 주는 것을 다시 만들고 컨테이너 하나를 더 관리해야 한다.
- **대시보드의 사람용 로그인 비밀값을 넘긴다**: 대시보드의 모든 API 가 함께 열린다.
- **Control Plane 에 Docker 를 다루는 권한을 준다**: 운영 서버의 root 권한을 주는 것과 같다.
- **서버 작업을 스크립트 하나로 줄인다**: 운영 서버에 들어가는 일이 남는다.
- **관리자가 더할 때 에이전트까지 만든다**: 주인 없는 비공개 에이전트라는 상태가 생긴다.

## 감수하는 점

- Control Plane 이 Hermes 의 profile 을 만들고 key 를 쓸 수 있다. 침입당하면 닿는 범위가 그만큼 넓어서, 여는 경로를 좁히고 만든 표식이 있는 profile 만 지운다.
- 대시보드의 확장 지점에 기대므로 Hermes 를 올릴 때 확인해야 한다.
- 허용 목록이 비면 아무도 들어오지 못한다. 첫 관리자를 넣는 절차는 비공개 운영 저장소가 갖는다.

---

- 날짜: 2026-09-21
- 관련 코드
  - 관리자가 더할 때: `backend/user/src/main/java/com/bifos/assistant/user/application/PersonRegistrar.java`
  - 첫 로그인 때: `backend/core/src/main/java/com/bifos/assistant/agent/application/FirstAgentCreator.java`
- 관련 문서: [사용자와 로그인](../../../docs/features/platform/users/flow.md), [Hermes 의 profile 만들기](../../../hermes/docs/contract/profile-provisioning.md)
