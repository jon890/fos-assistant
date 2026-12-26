# 플러그인 연결

상태: 구현됨

covers: `connectors/`, `backend/core/src/main/resources/connector/removed.txt`, `backend/core/src/main/java/com/bifos/assistant/connector/`, `web/src/components/connector/`, `web/src/app/connections/`, `web/src/app/admin/connections/`, `hermes/plugins/dashboard-profile-api/`

사용자가 플러그인에 계정을 연결하고 그 연결을 에이전트에 붙이는 기능이다.
플러그인은 따로 도는 실행 주체가 아니라 에이전트가 쓰는 외부 서비스의 MCP 도구 묶음이다. 사용자와 플러그인마다 하나인 것이 **연결**이고, 그 연결을 에이전트에 붙인 것이 **바인딩**이다([ADR-20261204 / connector-binding](../../../../connectors/docs/adr/ADR-20261204-connector-binding.md)).
등록과 확인, 기본 비서나 독립 기능 에이전트에 저절로 붙이기, 바인딩 설치와 반영, 떼기, 실패 처리의 실제 흐름과 화면, 대시보드 plugin 계약, API 는 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

제거한 플러그인의 이름은 `removed.txt` 가 갖는다. 예전에 만든 연결은 연결 화면에서 사용할 수 없는 항목으로 표시된다.

처음 볼 곳은 이렇다.

- 연결과 바인딩: `backend/core/src/main/java/com/bifos/assistant/connector/` 의 `ConnectorConnectionService`, `ConnectorBindingService`, `ConnectorDetachments`, `ConnectorBindingApplier`
- 연결 뒤 붙이기: `ConnectionAttachments`, 독립 기능의 에이전트는 `SpecialistAgentCreator`, 화면은 `web/src/components/connector/connector-connected-notice.tsx`
- 화면: `web/src/app/connections/`, `web/src/components/connector/`, 관리자는 `web/src/app/admin/connections/`
- 대시보드 plugin: `hermes/plugins/dashboard-profile-api/`
- 플러그인 만드는 방법과 `assistant.json` 칸: [플러그인 만들기](../../../../connectors/README.md). 플러그인 하나의 개발 내용은 [Gmail 플러그인](../gmail-connector/README.md), [토스증권 플러그인](../tossinvest-connector/README.md) 처럼 기능 폴더마다 있다.
- 대화 turn 안에서 붙은 도구를 부르는 판정과 승인은 [플러그인 도구 정책과 승인](../connector-policy/flow.md) 이 갖는다.
- 여러 기능을 거치는 여정은 [로그인과 인증이 이어지기까지](../../../flows/login-auth.md) 와 [API 나 플러그인으로 안 되는 일을 내 브라우저로 끝내기까지](../../../flows/browser-fallback.md) 가 한 장으로 보인다.

## 정한 규칙

| 규칙 | 까닭 | 정한 날 |
| --- | --- | --- |
| 누구나 자기 계정으로 쓸 수 있는 공개 서비스의 플러그인은 이 저장소에 두고 기여를 받는다 | 선언 형식이 바뀔 때 플러그인도 함께 고치고 검사한다 | 2026-12-03 |
| 특정 설치의 주소나 운영자 계정이 필요한 플러그인은 그 서비스의 저장소에 둔다 | 공개 저장소에 운영 값이 들어오지 않게 한다 | 2026-12-03 |
| 이 저장소의 플러그인은 머지해 배포하면 운영 목록에 저절로 든다. 다른 저장소의 것은 운영자가 목록에 적는다 | 머지 리뷰가 운영에 올릴지를 함께 정한다 | 2026-12-24 |

커리어 플러그인은 서비스 전용이지만 이 저장소에 두는 예외다. 갖출 것과 검사는 [플러그인 만들기](../../../../connectors/README.md) 가 갖는다.
