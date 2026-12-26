## ADR-20261120 / connector-oauth: 단추 연결의 로그인 주소는 우리가 아는 제공자 표에서만 가져온다

**플러그인은 OAuth 제공자의 이름만 적는다. 로그인과 토큰 주소는 대시보드 plugin 의 제공자 표가 갖고, 로컬 플러그인은 지금 유효한 access token 만 Control Plane 에서 받는다.**

## 왜

「GitHub 으로 연결」 단추는 토큰을 받고 갱신할 때 OAuth 앱의 client secret 을 토큰 주소로 보낸다.
그 주소를 플러그인이 정하면 플러그인을 쓴 쪽이 우리 비밀이 갈 곳을 정하게 된다. Google 앱은 여러 플러그인이 나눠 쓰므로 하나가 잘못되면 모두 영향을 받는다.

또 access token 은 몇 시간이면 끝난다. 토큰을 플러그인의 시작 값으로 주면 바뀔 때마다 서버를 다시 띄워야 한다.
그래서 플러그인이 필요할 때 지금 토큰을 물어보는 통로를 두었다.

## 정한 것

- **제공자 표**: 대시보드 plugin 이 아는 이름만 받는다. 모르는 이름이면 플러그인은 두고 단추만 뺀다.
- **제공자 호출**: 교환, 갱신, 취소는 대시보드 plugin 이 한다. 비밀은 요청마다 받아 쓰고 저장하지 않는다.
- **client secret**: Control Plane 의 서버 비밀값에 둔다. 플러그인 프로세스에는 보내지 않는다.
- **refresh token**: Control Plane 데이터베이스의 연결 줄에 암호문으로 둔다.
- **access token**: Control Plane 메모리, 토큰 통로의 응답, 원격 플러그인에 보내는 헤더에만 있다. 데이터베이스나 파일에 쓰지 않는다.
- **원격 플러그인**: 중계가 도구 호출의 헤더에 토큰을 넣는다. 플러그인은 제공자와 권한만 적는다. 연결 확인 때만 대시보드 plugin 이 통로에서 토큰을 받아 같은 헤더로 보낸다.
- **토큰 통로**: 연결마다 다른 표식으로 그 연결의 토큰만 준다. 최근에 도구 호출이 허용돼 값을 받은 연결에만 잠깐 열린다.

## 고르지 않은 방법

- **플러그인이 직접 갱신한다**: client secret 이 모든 플러그인 프로세스에 들어간다.
- **플러그인 선언이 주소를 적는다**: 한 플러그인이 공용 비밀의 목적지를 바꿀 수 있다.
- **관리자가 주소를 넣는다**: 표준과 다른 제공자는 어차피 코드가 필요하고 관리자가 주소를 알아야 한다.
- **Control Plane 이 제공자를 부른다**: 제공자마다의 주소와 응답 모양을 Control Plane 이 알게 된다.
- **대시보드 plugin 이 토큰 통로를 연다**: 플러그인에서 대시보드로 가는 인증된 길을 새로 만들어야 한다.

## 감수하는 점

- 표에 없는 서비스는 단추로 연결할 수 없고 토큰을 붙여 넣어야 한다. 새 제공자는 이 저장소의 PR 로 더한다.
- 저장소 밖 로컬 플러그인이 단추를 쓰려면 토큰 통로를 부르는 코드를 더해야 한다. 원격 플러그인은 선언만 더한다.
- access token 이 Control Plane 메모리를 지난다. 로그와 오류에 남지 않는지 검사로 지킨다.
- 제공자 표에는 서비스 이름이 들어간다. 범용 plugin 에 서비스 이름을 두지 않는 [rule-65](../../../docs/code-rules/rule-65.md) 의 예외다.

## 기록

- **날짜**: 2026-11-20. refresh token 의 자리는 2026-12-02 에 바꿨고, 원격 플러그인은 2026-12-26 에 더했다
- **status**: `accepted`
- **정한 사람**: 단추로 연결하는 것과 Google 앱을 나눠 쓰는 것은 사용자가 정했다. 나머지는 원문에 없음
- **관련 코드**: [`connector_oauth_providers.py`](../../../hermes/plugins/dashboard-profile-api/connector_oauth_providers.py), [`ConnectorTokenController`](../../../backend/core/src/main/java/com/bifos/assistant/connector/oauth/presentation/ConnectorTokenController.java)
- **스펙**: [플러그인 계정 연결 단추](../../../docs/features/connectors/connector-oauth/README.md)
