# 사용자 비밀값 보관

상태: 일부 구현

사용자가 연결한 외부 서비스의 비밀값을 Control Plane 데이터베이스에 그 사용자의 데이터 key 로 암호화해 모으고, 다른 사용자의 값을 Hermes 쪽 파일에서 읽지 못하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `hermes/plugins/dashboard-profile-api/connector_vault.py`, `hermes/plugins/dashboard-profile-api/connector_vault_key.py`, `hermes/plugins/dashboard-profile-api/connector_launcher_relay.py`, `hermes/plugins/dashboard-profile-api/connector_secrets.py`

## 요구

Hermes 묶음 쪽(설계의 PR1a)만 들어갔다. 연결 값은 아직 Hermes 쪽 보관 파일에 있고, Control Plane 이 값을 데이터베이스로 옮기는 쪽(PR1b)은 아직 없다.
지금 Hermes 묶음은 옛 Control Plane 요청에 지금처럼 답하면서 아래를 받을 수 있다. 계약은 [`dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 가 갖는다.

- 바인딩 설치의 `bind.values_url` 로 값 없는 중계 정의를 쓰고, 실행기가 도구 호출의 값 표식으로 값을 받아 자식을 다시 띄운다
- fos-ctx 1.23.0 이 판정 허용 답의 `credential` 을 중계 정의 서버의 호출 인자 `_fos_credential` 로 넣는다
- 직접 실행 경로가 본문 `values` 와 `oauth_token_url` 로 플러그인을 부른다
- 옮기기의 `POST /api/connector-secrets/export` 와 `purge`

지금 연결 값을 두는 곳은 [`code-architecture.md`](../../../code-architecture.md) 의 "플러그인 비밀값을 두는 곳" 이, 남은 구멍은 같은 문서의 "경계 없음" 이 갖는다.
