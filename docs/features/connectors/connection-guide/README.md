# 연결마다 할 수 있는 일과 안전 장치 설명

상태: 구현됨

covers: `docs/features/connectors/connection-guide/spec.md`

연결 화면에서 저장한 로그인마다 비서가 그 연결로 할 수 있는 일과, 그 연결을 안전하게 지키는 방법을 함께 보이는 기능이다. 플러그인 연결 상세와 대화의 연결 카드는 [연결하기 전과 뒤에 할 수 있는 일과 비밀값 보관 설명](../connection-explain/README.md) 이 갖는다. 요구와 결정은 [스펙](spec.md) 이, 응답 계약과 공통 줄의 문장, PR 나눔은 [설계](design.md) 가 갖는다. 저장한 로그인 목록 응답이 줄마다 설명(`guide`)을 주고, 연결 화면은 줄을 펼칠 때마다 목록을 다시 받아 "할 수 있는 일", "알아 둘 점", "안전하게 지키는 방법" 의 차례로 그린다.

연결 화면은 [플러그인 연결](../connector/README.md) 과 [대화로 하는 서비스 연결](../chat-service-connection/README.md) 이, 도구의 판정과 승인은 [플러그인 도구 정책과 승인](../connector-policy/README.md) 이 갖는다.
