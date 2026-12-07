# 사용자 비밀값 보관

상태: 구현됨

사용자가 연결한 외부 서비스의 비밀값을 Control Plane 데이터베이스에 그 사용자의 데이터 key 로 암호화해 모으고, 다른 사용자의 값을 Hermes 쪽 파일에서 읽지 못하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖는다.

covers: `hermes/plugins/dashboard-profile-api/connector_vault.py`, `hermes/plugins/dashboard-profile-api/connector_launcher_relay.py`, `hermes/plugins/dashboard-profile-api/connector_secrets.py`, `backend/core/src/main/java/com/bifos/assistant/connector/secret/`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStore.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorRelayTokens.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectionSecrets.java`

연결 값은 연결 줄의 암호문 칸에 주인의 데이터 key 로 감싸 두고, Hermes 의 바인딩은 값 없는 정의로 뜬다. 실행 안의 도구 호출은 주인의 실행이 도는 동안만 일회용 표식으로 값을 받고, 원격 플러그인은 Control Plane 중계가 값을 넣으며, 실행 밖 호출은 Control Plane 이 요청 본문에 값을 넣는다.
저장과 거절, 값 받기, 원격 중계, 실행 밖 호출, 옛 값 옮기기는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 값 받기 경로: `backend/core/src/main/java/com/bifos/assistant/connector/secret/presentation/ConnectorValuesController.java`
- 원격 중계: `backend/core/src/main/java/com/bifos/assistant/connector/secret/application/ConnectorRelay.java`
- 암호문 저장: `backend/core/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStore.java`

계약은 [`dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 와 [설계](design.md) 의 "값 표식", "값 받기 경로", "배포 때 옮기기", "PR3 원격 중계", "PR3b 구현 개정", "PR3b2 구현 개정", "PR3c 구현 개정" 이 갖는다.
지금 연결 값을 두는 곳은 [`code-architecture.md`](../../../code-architecture.md) 의 "플러그인 비밀값을 두는 곳" 이, 남은 구멍은 같은 문서의 "경계 없음" 이 갖는다.
