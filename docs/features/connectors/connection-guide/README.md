# 연결마다 할 수 있는 일과 안전 장치 설명

상태: 일부 구현

covers: `docs/features/connectors/connection-guide/spec.md`

연결 화면에서 저장한 로그인마다 비서가 그 연결로 할 수 있는 일과, 그 연결을 안전하게 지키는 방법을 함께 보이는 기능이다. 플러그인 연결 상세는 플러그인을 없앨 때까지 지금 화면 그대로 둔다. 요구와 결정은 [스펙](spec.md) 이, 응답 계약과 공통 줄의 문장, PR 나눔은 [설계](design.md) 가 갖는다. 저장한 로그인 목록 응답이 줄마다 설명(`guide`)을 준다. 화면은 아직 그리지 않는다.

연결 화면은 [플러그인 연결](../connector/README.md) 과 [대화로 하는 서비스 연결](../chat-service-connection/README.md) 이, 도구의 판정과 승인은 [플러그인 도구 정책과 승인](../connector-policy/README.md) 이 갖는다.
