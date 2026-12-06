# 사용자 비밀값 보관

상태: 구현됨

사용자가 연결한 외부 서비스의 비밀값을 Control Plane 데이터베이스에 그 사용자의 데이터 key 로 암호화해 모으고, 다른 사용자의 값을 Hermes 쪽 파일에서 읽지 못하게 하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `hermes/plugins/dashboard-profile-api/connector_vault.py`, `hermes/plugins/dashboard-profile-api/connector_launcher_relay.py`, `hermes/plugins/dashboard-profile-api/connector_secrets.py`, `backend/core/src/main/java/com/bifos/assistant/connector/secret/`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorSecretStore.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/infra/ConnectorRelayTokens.java`, `backend/core/src/main/java/com/bifos/assistant/connector/connection/domain/ConnectionSecrets.java`

## 요구

로컬 플러그인의 칸 값(설계의 PR1a, PR1b)과 단추 연결의 refresh token(PR2), 원격 플러그인의 Control Plane 중계(PR3a, PR3b), 사본으로 붙은 원격 연결의 중계 옮기기(PR3b2), 대시보드의 보관 파일과 OAuth 파일 읽기와 보관 key 코드 지우기(PR3c)가 들어갔다. Hermes 쪽에는 연결 값을 푸는 key 도 코드도 없다.

- 등록과 단추 연결은 칸 값을 `connector_connection` 의 암호문 칸에 주인의 데이터 key 로 감싸 쓰고 보관 파일을 쓰지 않는다. KEK 나 데이터 key 를 쓸 수 없으면 `SECRET_STORE_UNAVAILABLE` 로 거절하고 연결 화면이 "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요." 를 보인다. 대화 안 연결 카드도 같은 문구를 보인다. 해제는 두 칸을 비운다. 사용자 정리는 그 사용자의 연결 줄을 바인딩과 함께 지운다
- 로컬 바인딩은 값 받기 주소로 설치해 값 없는 중계 정의로 뜬다. 도구 판정이 허용할 때 일회용 값 표식(`credential`)을 주고, fos-ctx 가 그 표식을 넣으며, 실행기가 `POST /internal/connector-values` 에서 주인의 실행이 지금 돌 때만 그 연결의 값을 받는다
- 단추 연결의 refresh token 과 받은 scope 는 같은 암호문의 `oauth` 칸에 있다. 교환과 갱신, 취소는 Control Plane 이 refresh token 을 요청 본문으로 넘기고 대시보드는 파일 없이 제공자를 부른다. 갱신으로 바뀐 refresh token 은 Control Plane 이 그 연결의 갱신 잠금과 주인 행 잠금 안에서 다시 쓴다
- 토큰 통로의 `k` 표식은 값 받기가 그 연결의 값을 내준 뒤 2분 안에만 access token 을 준다. 실행 밖 호출은 요청마다 5분짜리 `d` 표식 주소를 넣는다
- 실행 밖 호출(확인, 선택지, 브리핑 줄, 사건 감지, 원고 스냅샷, 승인 실행, 금융 준비)은 Control Plane 이 요청 본문에 그 연결의 값을 넣는다
- Control Plane 이 뜬 뒤와 10분마다 보관 파일과 옛 사본의 값을 옮기고 대조한 뒤 대시보드에 지우기와 정의 바꾸기를 시킨다. 옮기지 못한 연결은 "다시 연결 필요" 로 둔다. 단추 연결은 OAuth 파일의 refresh token 도 옮기고 그 파일을 지우게 한다. 주기마다 수만 담은 로그 한 줄을 남기고, 기동 때는 대상이 없어도 남긴다. 카탈로그에서 빠진 플러그인의 연결은 옮기지 않고 "카탈로그 없음" 으로 따로 센다
- 칸 있는 원격 플러그인은 등록과 연결 확인 때 Control Plane 이 값을 넣어 원격 서버의 `initialize` 와 `tools/list` 결과를 받아 `relay_tools` 에 둔다. 받지 못하면 등록과 확인이 실패한다. 바인딩은 그 바인딩의 중계 주소 `/internal/connector-relay/r<바인딩 번호>.<서명>` 으로 설치해 `.env` 사본이 없다. 중계는 목록 요청을 값 없이 넘기고, 주인의 실행이 받은 값 표식이 있는 도구 호출에만 헤더 값을 넣는다. 원격 서버가 값 없는 목록 요청을 거절하면 `relay_tools` 로 답한다
- `relay_tools` 가 없는 옛 원격 연결(사본으로 붙은 것)은 옮기기가 다시 뽑아 원격 서버의 목록을 `relay_tools` 에 쓰고, 원격 purge 로 바인딩을 중계 정의로 바꾸며 사본을 지운다. 바꾼 바인딩은 gateway 재시작까지 재시작 대기다. 목록을 받지 못하면 바꾸지 않고 다음 주기에 다시 한다. 옮기기 전의 그 연결의 새 바인딩은 아직 사본으로 설치한다. 칸 없는 원격 플러그인은 중계하지 않는다
- 암호문이 없는 연결은 보관 파일로 확인하거나 실행 밖에서 부르지 않는다. 확인은 다시 등록하라고 답한다
- 대시보드는 보관 파일과 OAuth 파일을 쓰지도 읽지도 않는다. 기동 때 옛 보관 파일 디렉터리에 남은 파일을 세어 하나라도 있으면 경고 한 줄을 남기고 지우지 않는다. 옮기기의 purge 가 그 연결의 남은 파일을 이름으로 지운다. 단추 연결의 교환, 갱신, 취소는 본문의 refresh token 으로만 받는다

계약은 [`dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 와 [설계](design.md) 의 "값 표식", "값 받기 경로", "배포 때 옮기기", "PR3 원격 중계", "PR3b 구현 개정", "PR3b2 구현 개정", "PR3c 구현 개정" 이 갖는다.
지금 연결 값을 두는 곳은 [`code-architecture.md`](../../../code-architecture.md) 의 "플러그인 비밀값을 두는 곳" 이, 남은 구멍은 같은 문서의 "경계 없음" 이 갖는다.
