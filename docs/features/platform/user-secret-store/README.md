# 사용자 비밀값 보관

상태: 설계까지

사용자가 연결한 외부 서비스의 비밀값을 Control Plane 데이터베이스에 그 사용자의 데이터 key 로 암호화해 모으고, 다른 사용자의 값을 Hermes 쪽 파일에서 읽지 못하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `hermes/plugins/dashboard-profile-api/connector_vault.py`, `hermes/plugins/dashboard-profile-api/connector_vault_key.py`

## 요구

아직 구현하지 않았다. 지금 연결 값을 두는 곳은 [`code-architecture.md`](../../../code-architecture.md) 의 "플러그인 비밀값을 두는 곳" 이, 남은 구멍은 같은 문서의 "경계 없음" 이 갖는다.
