# 사용자 비밀값 보관 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 스펙의 PR1 부터 PR3 까지 전체를 다룬다. 후속 PR 은 이 문서를 다시 쓰고, 영향받는 결정만 고친다.
장기 결정은 [ADR-20261202 / connector-secrets](../../../adr/ADR-20261202-connector-secrets.md) 가 갖는다.

코드 대조 기준은 2026-12-02 의 main(`4a26a5770`)과 Hermes v0.23.5 소스(`hermes/tests/hermes_contract.py` 의 `HERMES_VERSION`)다.

**PR1b 구현 개정(2026-12-02).** 구현하며 아래를 정했다. 해당 절에도 적었다.

- Control Plane 은 플러그인이 로컬인지 원격인지 알 길이 없어, 대시보드 카탈로그 항목에 `transport`(`stdio`, `http`) 칸을 더했다. 이 칸이 없는 옛 대시보드면 원격 여부를 모르는 것으로 보고 암호문 없이 지금처럼 보관 파일에만 쓰고 `bind.vault` 만 보내며 옮기기를 건너뛴다(코디네이터 결정). 옛 대시보드는 본문의 값을 모르기 때문이다. 대시보드를 올리면 옮기기가 그 값을 감싼다. 그래서 PR1b 는 대시보드(카탈로그 한 칸)를 Control Plane 보다 먼저 배포한다
- 원격 플러그인 연결은 purge 를 부르지 않는다(대시보드가 원격을 거절한다). 대조한 뒤 해제와 같은 `DELETE /api/connector-vault` 로 보관 파일만 지우고 `vault_stored` 를 거짓으로 둔다. 원격 사본은 PR3 이 다시 연다
- 암호문이 있으면 Control Plane 이 값을 본문에 넣고, 없으면 대시보드가 지금처럼 보관 파일을 읽는다(`ConnectorConnection.valuesInBody`). `vault_stored` 는 이 선택과 따로 "Hermes 쪽에 지울 값이 남았다" 만 뜻한다. 참으로 만드는 것은 보관 파일 쓰기이고, 거짓으로 바꾸는 것은 옮기기와 해제뿐이다. 칸 없는 플러그인도 빈 값을 감싸 두어 바인딩을 붙일 수 있는지를 한 규칙으로 본다
- "위임 제한 시간 설정" 은 내장 위임 기한(`NativeDelegationSweep.DEADLINE`, 1시간)으로 읽는다
- 옮기기는 암호문이 이미 있으면 그것을 원본으로 보고 받은 값과 비교하지 않은 채 지우기와 정의 바꾸기만 한다. 다르면 옮기기 전에 다시 등록해 Hermes 쪽 파일이 낡은 것이기 때문이다. 대조는 이번 주기에 감싸 쓴 값에만 한다
- 옮기기는 지우기와 정의 바꾸기를 마친 뒤 주인 잠금 안에서 바인딩을 다시 읽는다. 그 사이 붙은 로컬 바인딩이 있으면 그 profile 까지 넣어 정의 바꾸기를 다시 하고(세 번까지, 넘으면 다음 주기) 그 뒤에 `vault_stored` 를 거짓으로 둔다. 바인딩 붙이기도 같은 잠금을 쓰므로 완료 뒤 붙는 바인딩은 값 받기 방식으로 설치된다
- 옮기기는 암호문이 이번 주기 전에 이미 있었으면 purge 의 `restart_required` 를 믿지 않고 그 profile 의 바인딩을 모두 재시작 대기로 둔다. 앞 주기가 정의를 바꾼 뒤 응답만 잃었으면 재시도는 바꿀 것이 없다고 답하기 때문이다. 필요 없이 막을 수는 있어도 옛 프로세스로 호출이 나가지는 않는다
- 옮기기 전에 다시 등록한 연결은 값이 바로 암호문 칸에서 나가고, `vault_stored` 가 참으로 남아 다음 옮기기 주기가 암호문을 원본으로 보고 남은 옛 보관 파일과 사본을 지운다. 옮기기는 다시 연결 필요 표시를 남기기 전에도 같은 잠금 안에서 암호문이 아직 없는지 확인한다
- 값 표식, 값 받기, 실행 밖 호출의 값 찾기, 옮기기는 새 하위 기능 `connector.secret` 에 둔다. `connector.connection.application` 과 `connector.approval.application` 이 클래스 상한에 닿아 있었다([ADR-20261015 / package-layout](../../../../backend/docs/adr/ADR-20261015-package-layout.md)). 실행 밖 호출의 값은 대시보드 클라이언트가 `hermes.application.port.ConnectorRequestValuesSource` 로 바인딩마다 찾는다

**PR2 구현 개정(2026-12-03).** 구현하며 아래를 정했다. 해당 절에도 적었다.

- PR2 의 데이터 마이그레이션은 해제하지 않은 단추 연결만 다시 연다. 이미 옮긴 직접 입력 연결까지 열면 이번 주기에 쓸 것이 없어 그 바인딩이 모두 재시작 대기로 묶이고, PR2 에서 Hermes 쪽에 새로 지울 것은 OAuth 파일뿐이다
- export 답에 `oauth`(`{provider, refresh_token, granted_scopes}` 나 `unreadable`)를 더했다. 보관 파일이 없어도(`none`) OAuth 파일이 있으면 준다. 암호문에 `oauth` 가 없는 단추 연결은 값은 그대로 두고 `oauth` 만 더해 쓴 뒤 대조하며 이번 주기에 쓴 것이라 "옮김" 으로 센다. 둘 다 없으면 대조 실패로 "다시 연결 필요" 다. 이 표시는 사용자가 단추로 다시 연결해야 풀린다
- purge 는 처음에 `oauth_moved: true` 일 때만 OAuth 파일과 대기 OAuth 파일을 지웠다. 옛 Control Plane 이 refresh token 을 옮기지 않은 채 부르면 파일을 남기려는 것이었다. 지금은 표시와 상관없이 지우고(아래 purge 줄), Control Plane 은 2026-12-16 부터 표시를 보내지 않는다
- 단추 연결 하나의 옮기기(export 부터 끝까지)는 그 연결의 토큰 갱신 잠금 안에서 돈다. 파일 갈래 갱신이 그 사이 refresh token 을 바꾸면 암호문에 옛 값이 들어가고 새 값의 파일이 지워지기 때문이다
- 새 Control Plane 도 흐름을 버릴 때 discard 는 부른다. 대기 파일이 없으면 대시보드는 GitHub access token 취소만 한다. 같은 연결의 흐름이 둘 돌면 대시보드의 대기 파일 409 대신 Control Plane 메모리가 마지막에 시작한 흐름만 연결을 쓰게 한다
- 아직 암호문이 없는 단추 연결(PR1b 옮기기 전)의 실행 밖 호출과 다시 확인은 보관 파일 정의로 값을 읽어 값 받기를 거치지 않는다. 그 연결만 호출 직전에 `k` 를 연다. 칸 값만 옮긴 단추 연결은 `d` 를 쓰고 `d` 통로가 OAuth 파일로 갱신한다. 옮기기가 끝나면 생기지 않고 PR3 이 지운다
- 서명 비밀을 새로 만들 때 Hermes 쪽 OAuth 파일과 정의를 다시 쓰지 않는다. 통로 주소는 값 받기와 실행 밖 호출이 요청마다 새로 만든다

**PR3 구현 개정(2026-12-03).** 계획하며 아래를 정했다. 해당 절에도 적었다.

- PR3 한 벌이 운영 코드 상한을 넘어 배포 순서로 셋으로 나눈다. PR3a 는 대시보드가 원격 중계 정의를 받는 길, PR3b 는 Control Plane 중계와 원격 옮기기, PR3c 는 대시보드의 보관 파일과 OAuth 파일 읽기 지우기다. PR3c 는 PR3b 의 옮기기가 원격 사본까지 남은 대상 0 으로 끝난 뒤에 나간다. 옛 경로를 지운 뒤 옮기지 못한 연결이 끊긴 #1156 을 되풀이하지 않으려는 것이다
- 중계 주소는 http(s) 이고 경로의 끝이 `/internal/connector-relay/r<바인딩 번호>.<패딩 없는 base64url HMAC>` 이다. 그 앞 경로 조각은 8개까지 받는다. Control Plane 이 값 받기 주소처럼 `gateway-base-url` 에서 끝의 `/internal/browser-gateway` 만 떼어 만들기 때문이다. 대시보드는 이 모양으로 중계 정의를 알아본다. 소유 기록에 표시를 따로 두지 않는다
- 칸이 없는 원격 플러그인은 중계로 바꾸지 않는다. 지킬 값이 없고, 칸 없는 플러그인에는 값 표식을 주지 않는다("값 표식" 의 발급 조건). 그 정의는 보관 파일과 상관없어 PR3c 가 옛 경로를 지워도 끊기지 않는다. 대시보드는 그런 플러그인의 `relay_url` 설치와 원격 purge 를 400 으로 거절한다
- 카탈로그의 원격 항목은 `remote: {url, headers: [{name, prefix, field}]}` 를 낸다. `field` 는 칸 `key` 다. Control Plane 이 값을 칸 key 로 갖고 있어 env 이름을 거치지 않는다. 원격 주소와 헤더 틀을 받는 경계는 [ADR-20261204 / connector-generic-connection](../../../../backend/docs/adr/ADR-20261204-connector-generic-connection.md)가 정한다
- 원격 바인딩 설치는 `bind: {vault, relay_url}`, 원격 purge 는 `{vault, connector, relay_urls: {profile: 주소}, profiles}` 다. 중계 표식이 바인딩마다 달라 profile 마다 주소를 받는다. 원격 purge 도 옛 `oauth_moved` 가 든 본문은 400 이다
- PR3a 뒤 export 는 원격 사본 정의 바인딩의 `.env` 사본을 `env` 로 준다. 지금 운영 중인 PR2 Control Plane 도 같은 답을 받아, 보관 파일도 암호문도 없이 사본만 남은 원격 연결을 감싸 쓰고 `READY` 로 돌린다(스펙 DECISION19, DECISION20)
- 그렇게 옮겨진 원격 연결은 암호문이 생기고 `vault_stored` 가 거짓이라 옮기기 후보 조회(`ConnectorConnectionRepository.findMigrationCandidates`)에서 빠진다. 그래도 `.env` 사본은 남는다. PR3b 의 원격 옮기기 다시 열기는 해제하지 않은 원격 연결을 모두 다시 열어야 한다. 그래야 PR3c 앞의 "남은 대상 0" 이 원격 사본까지 센 값이 된다. 다시 여는 조건은 아래 "PR3b 구현 개정" 이 정한다

**PR3b 구현 개정(2026-12-03).** 구현하며 아래를 정했다. 해당 절에도 적었다.

- PR3b 를 크기 상한 때문에 둘로 나눈다. PR3b 는 중계 경로, 서명, `relay_tools`, 원격 설치와 등록, 확인, Control Plane 의 옛 갈래 지우기다. PR3b2 는 사본으로 붙은 원격 연결을 옮기기가 다시 뽑아 중계로 바꾸는 일과 기동 로그다. PR3c 는 PR3b2 배포 뒤 남은 대상 0 을 본 뒤에 나간다
- 원격 연결 다시 열기는 데이터 마이그레이션이 아니라 후보 조건으로 한다. SQL 은 플러그인이 원격인지 모른다. PR3b2 의 옮기기는 지금 후보(`vault_stored` 가 참이거나 암호문 없음)에 "해제하지 않았고 `relay_tools` 가 빈 연결" 을 더하고 카탈로그로 칸 있는 원격 플러그인만 고른다(코디네이터 동의). 카탈로그에 없는 연결은 앞 후보에서 온 것만 "카탈로그 없음" 으로 따로 센다
- 값이 있던 원격 연결에 `relay_tools` 를 처음 쓰면(등록, 확인, 옮기기) `vault_stored` 를 참으로 둔다. 확인이 옮기기보다 먼저 돌거나 원격 purge 가 실패해도 그 연결이 다시 뽑혀 남은 사본이 지워지게 하려는 것이다. 새 연결에는 두지 않는다
- PR3b 의 옮기기는 칸 있는 원격 연결의 보관 파일만 지우고 `vault_stored` 를 참으로 남긴다. 사본은 PR3b2 가 지운다. 로그에서는 그 연결이 건너뜀과 남음으로 세어진다
- `relay_tools` 가 없는 칸 있는 원격 연결의 바인딩은 지금처럼 값 사본으로 설치한다. 값 없는 목록 요청을 거절하는 원격 서버면 중계가 답할 목록이 없어 도구가 끊기기 때문이다. 등록은 바인딩 설치 전에 `relay_tools` 를 쓰므로 새 연결은 처음부터 중계로 붙는다
- 등록과 "연결 다시 확인" 은 Control Plane 이 원격 서버에 값을 넣어 직접 붙어 `initialize` 와 `tools/list` 를 받는다. 대시보드의 `tools` 는 `initialize` 결과를 주지 않는다. Control Plane 이 붙지 못하면 중계도 붙지 못하므로 등록과 확인을 실패로 둔다. `relay_tools` 는 65535 바이트(TEXT)까지다
- 중계가 `initialize` 를 마지막 목록으로 대신 답하면 `Mcp-Session-Id` 를 `fos-relay-<무작위>` 로 준다. 그 session 의 `tools/list`, `initialize` 는 마지막 목록, `ping` 은 빈 결과, 그 밖의 요청은 -32601, 알림은 202, `GET` 은 405, `DELETE` 는 200 이다. 대신 답하는 `initialize` 의 capabilities 는 `tools` 만 남긴다. 마지막 목록으로 답하는 `tools/list` 도 닫힌 스키마를 연다
- 원격 서버의 401, 403 을 넘길 때 `WWW-Authenticate` 는 넘기지 않는다. Hermes 가 OAuth 로그인을 시작하지 않게 하려는 것이다. 값을 넣은 도구 호출이 401, 403 이면 상태 대신 `credential_rejected` 오류 결과로 답한다. 3xx 는 502 다. JSON-RPC 묶음은 400 이다
- 값 표식은 중계 바인딩의 profile 과도 맞아야 한다(`connection_mismatch`)
- 지운 옛 갈래: 카탈로그가 방식을 모를 때 보관 파일에 쓰던 등록, 암호문 없는 연결의 보관 파일 확인과 실행 밖 호출, 그 호출과 확인 전에 `k` 를 열던 갈래. 암호문 없는 연결의 확인은 "다시 등록" 이고 실행 밖 호출은 값 없이 가거나 `unavailable` 이다. 바인딩 설치의 "암호문이 없으면 `bind.vault`" 와 단추 연결 시작의 방식 검사는 둔다. 다시 연결 필요 연결의 바인딩이 설치 실패 표시로 바뀌지 않게 하려는 것이다
- 판정의 값 표식은 이미 로컬과 원격을 가리지 않아 바꿀 것이 없다
- 중계 대상은 원격이고 칸이 있으며 카탈로그가 `remote` 를 낸 플러그인이다. `remote` 가 없거나 모양이 틀린 카탈로그면 중계가 붙을 곳을 몰라 지금처럼 값 사본으로 두고, 등록과 확인도 원격 서버에 붙지 않는다. 중계 경로는 원격 주소를 읽지 못하면 주소 없이 502 로 답한다

**PR3b2 구현 개정(2026-12-03).** 구현하며 아래를 정했다. 해당 절에도 적었다.

- 옮기기 후보는 두 조회를 합친다. 앞 조회는 지금 후보(`vault_stored` 가 참이거나 암호문 없음)이고, 뒤 조회(`ConnectorConnectionRepository.findRelayCandidates`)는 해제하지 않았고 `relay_tools` 가 빈 연결이다. 뒤 조회는 로컬 연결도 담으므로 카탈로그가 중계 대상(위 PR3b 의 마지막 줄)으로 내는 플러그인의 연결만 고른다. 그래서 주기마다 카탈로그를 읽는다
- 중계 대상 연결 하나는 export, 감싸기와 대조(지금 그대로) 뒤에 마지막 목록이 없으면 암호문의 값으로 원격 서버에 붙어 목록을 받고, 주인 행을 잠근 채 `relay_tools` 를 쓴다. 이때 `vault_stored` 도 참이 되어 원격 purge 가 실패해도 다시 뽑힌다. 그다음 원격 purge(`relay_urls`)를 부른다. profile 마다 그 profile 의 가장 작은 바인딩 번호로 중계 주소를 만든다. 목록을 받지 못하면 purge 하지 않고 건너뛰어 옛 정의와 사본으로 둔 채 다음 주기에 다시 한다. 목록이 이미 있으면(확인이 먼저 돌았거나 앞 주기의 purge 가 실패했으면) 다시 받지 않는다
- 원격 purge 뒤의 재시작 대기와 실패 표시 지우기, 완료 전에 그 사이 붙은 바인딩의 profile 을 다시 보는 것은 로컬과 같다. 목록을 쓰기 전에 붙은 원격 바인딩은 값 사본으로 설치됐기 때문이다
- 칸 없는 원격 연결과 `remote` 를 내지 않은 칸 있는 원격 연결은 지금처럼 보관 파일만 지우고 끝낸다. 뒤 조회로는 대상이 되지 않는다
- 카탈로그에 없는 연결은 앞 조회에서 온 것만 "카탈로그 없음" 으로 남음과 따로 센다. 뒤 조회에서만 온 연결은 원격인지 알 수 없어 세지 않는다. 카탈로그를 읽지 못한 주기는 앞 조회의 수를 남음으로, 후보 모두를 건너뜀으로 세고 줄 끝에 "카탈로그 못 읽음" 을 붙인다. 남음 0 으로 읽히지 않게 하려는 것이다
- 기동 때(`ApplicationReadyEvent`)는 대상이 없어도 수를 남긴다. 운영이 PR3c 앞의 남은 대상 0 을 이 줄로 본다. 예약 주기는 대상이나 카탈로그 없음이 있을 때만 남긴다

## PR3c 구현 개정

2026-12-04 에 구현하며 아래를 정했다. 해당 절에도 적었다.

- 대시보드 plugin 에서 보관 key 코드(`connector_vault_key.py`), 보관 파일과 OAuth 파일의 형식과 풀기(`connector_vault_format.py`), 기동 때 다시 암호화하던 이관(`connector_vault_migration.py`), OAuth 파일과 대기 파일(`connector_oauth_store.py`)을 지웠다. 보관 파일 `PUT`, `DELETE` 경로, `call` 과 `tools` 의 `vault` 본문과 `oauth` 모드, 바인딩 설치의 `bind.vault` 만의 요청, 옛 보관 파일 정의를 만들던 코드, OAuth 경로의 begin, commit, token-url, `stateless` 없는 교환, 본문에 `refresh_token` 이 없는 갱신과 취소도 지웠다. 그 요청은 400 이다
- 대시보드 기동은 옛 보관 파일 디렉터리에 남은 보관 파일, 대기 보관 파일, OAuth 파일, 대기 OAuth 파일, 임시 파일, 그 밖의 파일을 세어 한 줄로 남긴다. 하나라도 있으면 경고이고 지우지 않는다. 파일 이름과 경로, 값은 남기지 않는다. 남은 파일은 대시보드가 풀 key 가 없어 값을 내주는 데 쓰지 않는다(스펙 DECISION18)
- export 는 보관 파일과 OAuth 파일을 읽지 않고 `.env` 사본만 준다. 남은 파일이 있어도 `none` 이다. 그래서 암호문이 있는 연결은 purge 로 가고, 없는 연결은 "다시 연결 필요" 다. `unreadable` 로 답하지 않는 것은 암호문이 있는 연결까지 "다시 연결 필요" 로 떨어지지 않게 하려는 것이다
- purge 는 그 연결의 남은 보관 파일, 대기 보관 파일, OAuth 파일, 대기 OAuth 파일을 이름으로 지운다. 내용은 읽지 않는다. 옛 `oauth_moved` 표시는 Control Plane 이 2026-12-16 부터 보내지 않고, 대시보드도 그 표시가 든 본문을 400 으로 거절한다. 옮기기는 refresh token 이 암호문에 있는 단추 연결만 purge 하기 때문이다. 정의를 바꾼 뒤 멈춘 앞 주기를 알아보려고 보관 파일이 있는지는 지금처럼 본다
- Control Plane 은 해제, 사용자 정리, 옮기기의 비중계 원격 연결에서 보관 파일 `DELETE` 를 부르지 않는다. 쓰이지 않던 `putVault`, `callWithVault`, `listToolsWithVault` 와 OAuth 파일 갈래의 갱신과 취소도 지웠다. 암호문에 refresh token 이 없는 단추 연결의 갱신은 대시보드를 부르지 않고 `missing`, 취소는 대시보드를 부르지 않고 실패로 답한다. 옮기기의 비중계 원격 연결은 대시보드를 부르지 않고 끝내며 지운 파일 수에 세지 않는다
- 암호문이 없는 연결의 바인딩 설치는 지금처럼 `bind.vault` 만 보내고 대시보드가 400 으로 거절해 설치 실패로 남는다. 대시보드를 부르기 전에 실패로 끝내면 HTTP 한 번이 줄지만, 결과(설치 실패 기록)는 같고 그 길을 쓰는 Control Plane 테스트 대역 100여 건을 고쳐야 해 이번에는 두었다
- **배포는 Control Plane 을 먼저 올린다.** 지금 운영 중인 Control Plane(PR3b2)은 해제와 사용자 정리에서 보관 파일 `DELETE` 를 부르므로, 대시보드를 먼저 올리면 그 사이 해제가 실패해 연결이 `PENDING` 으로 남는다. 새 Control Plane 은 지금 대시보드가 받는 요청만 보내므로 먼저 올려도 끊기는 호출이 없다. 대시보드 plugin 은 한 배포 동안 옛 Control Plane 을 받는다는 [rule-66](../../../code-rules/rule-66.md) 의 까닭(호출이 끊기지 않게 한다)을 순서를 뒤집어 지킨다

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 연결 줄 `connector_connection` 에 암호문 칸 `secrets_sealed` 와 key 번호 칸 `secrets_key_id` 를 더하고, 칸 값 전체를 주인의 데이터 key 로 감싼 JSON 하나로 둔다. Control Plane 은 대시보드에 보관 파일을 쓰지 않고, 바인딩 정의에는 값 대신 값 받기 주소만 둔다. 아래 "값 보관", "실행기 정의" |
| REQ2 | 등록은 확인 도구를 부르기 전에 `OwnedTextCipher.enabled()` 를 보고, 암호화할 수 없으면 아무것도 쓰지 않고 `SECRET_STORE_UNAVAILABLE`(409)로 끝낸다. 연결 화면과 대화 안 연결 카드가 이 코드를 같은 문구로 보인다 |
| REQ3 | 도구 판정이 허용으로 답할 때 Control Plane 이 일회용 값 표식을 함께 주고, fos-ctx 가 그 표식을 도구 인자 `_fos_credential` 로 넣는다. 실행기는 MCP 중계가 되어 그 인자를 떼고, 표식으로 Control Plane 에서 값을 받아 플러그인 서버를 그 값으로 띄운 뒤 호출을 넘긴다. 값 받기 경로는 표식을 한 번만 받고, 판정과 같은 요청자 판정을 다시 해 주인의 실행이 지금 도는지 본다. 아래 "값 표식", "실행기" |
| REQ4 | Control Plane 이 실행 밖에서 대시보드를 부르는 경로(확인과 선택지 `call`, 표준 플러그인 확인 `tools`, 사건 감지 `events`, 원고 스냅샷, 승인한 쓰기 `execute`, 금융 준비 `prepare`)의 요청 본문에 그 연결의 값을 넣는다. 대시보드는 그 값으로 자식 env 를 만든다. 아래 "Control Plane 이 부르는 경로" |
| REQ5 | Control Plane 이 뜰 때 옮기기 작업이 돈다. 대시보드에서 보관 파일(PR2 는 OAuth 파일, PR3 은 원격 사본)의 값을 받아 감싸 저장하고, 다시 풀어 받은 값과 같은지 본 뒤에야 대시보드에 그 연결의 파일과 사본을 지우고 정의를 바꾸라고 한다. 옮기지 못한 연결은 "다시 연결 필요" 로 두고 파일은 남긴다. 아래 "배포 때 옮기기" |
| REQ6 | PR2. refresh token 을 같은 암호문 JSON 의 `oauth` 칸에 둔다. 갱신은 대시보드가 제공자를 부르는 그대로 하되, Control Plane 이 refresh token 을 요청에 넣고 바뀐 refresh token 을 응답으로 받아 저장한다. 대시보드는 OAuth 파일을 갖지 않는다. 아래 "PR2 단추 연결" |
| REQ7 | PR3. Control Plane 에 Streamable HTTP 중계 경로를 두고 원격 바인딩의 정의 주소를 그 경로로 바꾼다. 중계는 도구 호출에서만 값 표식을 확인해 헤더 값을 넣는다. 아래 "PR3 원격 중계" |
| REQ8 | 값은 Control Plane 메모리, 암호문 칸, 값 받기 응답, 대시보드 요청 본문, 플러그인 자식 env 에만 있다. 값 표식도 비밀로 다뤄 로그와 기록에 남기지 않는다. 아래 "값이 지나는 곳" |
| REQ9 | 해제는 같은 트랜잭션에서 두 칸을 비운다. 사용자 정리는 지금처럼 그 사용자의 데이터 key 를 지우므로(`UserPurgeWriter`) 남은 암호문도 풀리지 않는다 |
| REQ10 | 값을 바꾸면 다음 도구 호출에서 실행기가 받은 값의 지문이 달라진 것을 보고 플러그인 서버를 다시 띄운다. 로컬 바인딩은 정의가 바뀌지 않아 재설치와 재시작 대기가 없다. 원격 바인딩은 PR3 전까지 지금처럼 사본을 다시 쓴다 |
| REQ11 | PR3 이 원격 사본을 없애면 Hermes 쪽에서 값을 푸는 코드가 남지 않는다. 운영이 보관 key 를 빼고(아래 "운영 요청"), 같은 PR 이 [`code-architecture.md`](../../../code-architecture.md) 의 "경계 없음" 1번을 고쳐 적는다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| Control Plane `connector.connection` | 값의 원본(암호문 칸), 감싸기와 풀기, 등록과 해제, 실행 밖 호출에 값 넣기, 배포 때 옮기기 |
| Control Plane 새 값 받기(`connector.connection` 안의 `ConnectorCredentials`) | 값 표식 발급과 확인, 값 받기 경로 `POST /internal/connector-values`, 거절 기록 |
| Control Plane 도구 판정(`ConnectorPolicyController`) | 허용 답에 값 표식을 더한다. 판정 조건과 순서는 바뀌지 않는다 |
| Control Plane `connector.oauth` | PR2 부터 refresh token 을 암호문 칸에서 읽고 쓴다. 토큰 통로가 값을 내준 시각을 본다 |
| Control Plane 원격 중계 | PR3. 원격 바인딩의 MCP 요청을 원격 서버로 넘기고 도구 호출에만 값을 넣는다 |
| fos-ctx | 허용 답의 값 표식을 인자 `_fos_credential` 로 넣고, 표식이 없는데 모델이 그 인자를 보냈으면 `null` 로 덮는다 |
| 대시보드 plugin | 실행기 정의를 쓴다. Control Plane 이 넣은 값으로 자식을 띄운다. 옮기기 동안 보관 파일과 사본을 내주고 지운다. PR3 뒤에는 값을 푸는 코드가 없다 |
| 실행기(`connector_launcher.py`) | 새 정의에서는 플러그인 서버 앞의 stdio MCP 중계. 값 없이 자식을 띄우고, 도구 호출의 값 표식으로 값을 받아 자식을 그 값으로 다시 띄운다. 옛 정의에서는 PR2 전까지 지금 동작 |
| 웹 | 저장 거절 문구와 직접 입력 연결의 "다시 연결 필요" 표시 |

**Hermes core 는 바뀌지 않는다.** 쓰는 자리는 plugin hook(`pre_tool_call` 의 `modify`), MCP 서버 정의(command, args, env, url), 대시보드 plugin 경로뿐이다.
`modify` 로 넣은 인자가 MCP 서버까지 가는 것은 결제 맥락 `_fos_payment` 가 이미 쓰는 길이다([네이버 쇼핑 설계](../../connectors/naver-shopping/design.md) 의 "PR4 주문 확인").

**확인 방식은 Control Plane MCP 와 같다.** Control Plane MCP 는 profile 토큰과 루트 session 서명으로 실행을 찾는다([MCP 요청자](../mcp/flow.md#mcp-요청자)). 도구 판정도 같은 서명과 판정을 쓴다. 값 표식은 그 판정을 통과한 도구 호출 하나에만 나가므로, 값을 받는 조건이 Control Plane MCP 도구를 부르는 조건과 같다(스펙 DECISION1).

**플러그인 코드는 바꾸지 않는다.** 저장소의 로컬 플러그인은 모두 값 없이 도구를 등록하고 값은 도구를 부를 때 env 에서 읽는다(아래 "값 없이 도구 목록을 내지 못하는 플러그인"). 실행기가 값을 받은 뒤 자식을 다시 띄우므로 플러그인은 지금처럼 env 에서 읽는다.

새 테이블은 없다. 연결 값은 연결 하나에 한 벌이라 연결 줄의 칸으로 둔다(스펙 DECISION12).

## 인터페이스와 데이터

### 값 보관

`connector_connection` 에 두 칸을 더한다. 마이그레이션은 PR1 이 새 버전으로 만든다.

| 칸 | 타입 | 뜻 |
| --- | --- | --- |
| `secrets_sealed` | `TEXT NULL` | 칸 값 JSON 을 주인의 데이터 key 로 감싼 암호문. 칸이 없는 플러그인은 빈 값을 감싼다. 해제한 연결은 null 이다 |
| `secrets_key_id` | `BIGINT NULL` | 감쌀 때 쓴 데이터 key 번호. `browser_saved_login.content_key_id` 와 같은 뜻이다 |

풀면 이 모양이다.

```json
{"v": 1, "values": {"<칸 key>": "<값>"}, "oauth": {"provider": "google", "refresh_token": "...", "granted_scopes": ["..."]}}
```

- `values` 는 비밀 칸과 비밀 아닌 칸을 모두 담는다. 실행기와 대시보드가 받는 값은 이 하나다. 비밀 아닌 칸은 지금처럼 `fields.values` 에도 원문으로 남아 화면이 보인다
- `oauth` 는 PR2 가 채운다. PR1 의 단추 연결은 이 칸이 없다
- 감싸기는 `OwnedTextCipher.seal` 이고 AAD 는 `connector_connection.secrets:<연결 번호>:<사용자 번호>` 다. 다른 줄이나 다른 사용자로 옮긴 암호문은 풀리지 않는다
- 엔티티의 넣기와 고치기에서 빼고 전용 쿼리로만 읽고 쓴다. 쓰는 쪽은 지금 등록처럼 주인 행을 잠근 뒤 연결을 다시 읽는다
- 모르는 `v` 나 풀리지 않는 암호문은 오류로 올린다. 빈 값으로 보면 다음 등록이 그 연결의 남은 값을 덮는다
- `vault_stored` 는 "Hermes 쪽에 옮길 값이 남아 있을 수 있다" 로 뜻을 좁힌다. 옮기기가 지우기까지 마치면 거짓으로 바꾼다

### 값이 지나는 곳

| 자리 | 무엇 | 언제 사라지나 |
| --- | --- | --- |
| `secrets_sealed` | 원본 암호문 | 해제, 사용자 정리(데이터 key 삭제) |
| Control Plane 메모리 | 푼 값. 요청 하나 동안 | 요청이 끝날 때 |
| 값 받기 응답 | 그 연결의 값 | 실행기가 받은 뒤 |
| 대시보드 요청 본문 | 실행 밖 호출의 값, PR3 전 원격 바인딩 설치의 값 | 요청이 끝날 때. 대시보드는 파일에 쓰지 않는다(PR3 전 원격 사본 제외) |
| 플러그인 자식 프로세스 env | 실행기가 넣은 값 | 프로세스가 끝날 때. 스펙 "범위 밖" 이 받아들인 남는 구멍이다 |
| 실행기 메모리 | 값의 지문(SHA-256)만 | 실행기가 끝날 때 |

값과 값 표식은 로그, 오류 응답, 실행 기록, `connector_action`, fos-ctx 의 도구 기록에 넣지 않는다. 요청 record 의 `toString` 은 값을 가린다.
값 표식은 모델이 보는 글에 들어가지 않는다. `modify` 는 Hermes 가 도구를 부르기 직전에 인자를 바꾸고, 모델의 원래 호출 글은 바뀌지 않는다. Hermes 가 바꾼 인자를 기록에 남기더라도 표식은 한 번 쓰면 끝나고 5분 뒤 만료된다.

### 값 표식

| 항목 | 값 |
| --- | --- |
| 모양 | 무작위 32바이트의 base64url. Control Plane 메모리에 SHA-256 을 key 로 둔다 |
| 묶이는 것 | 판정 줄 번호(`connector_action`), 연결 번호, profile, 루트 session, session, `tool_call_id` |
| 수명 | 발급 뒤 5분, 한 번. 쓰거나 만료되면 지운다. 판정과 호출 사이는 보통 밀리초이고, 5분은 다른 hook 이나 Hermes 내장 승인이 끼어도 만료되지 않게 둔 여유다 |
| 발급 조건 | 판정이 `allow` 이고, 바인딩의 연결이 칸이나 OAuth 선언을 가진 플러그인의 것이고, 그 연결에 암호문이 있다. 칸 없는 플러그인(네이버 쇼핑)은 표식 없이 지금처럼 통과한다 |
| 다시 온 판정 | 같은 `dedupe_key` 로 다시 온 허용에도 새 표식을 준다. 앞 표식은 그대로 만료된다 |
| 저장 | 메모리만. 서버 한 대 전제다(단추 연결의 상태 값과 같다). Control Plane 이 그 사이 다시 뜨면 그 호출은 실패한다 |

판정 응답 `ConnectorPolicyResponse` 에 `credential` 칸을 더한다. 허용이고 발급 조건에 맞을 때만 있다. 지금 허용 답(`ConnectorPolicyAnswer`)은 판정 줄 번호와 연결 번호를 담지 않으므로 안쪽 답에 둘을 더해 표식에 묶는다. 응답의 `action_id` 는 지금처럼 허용에서 비운다.

**표식은 중계 정의로 바뀐 서버에만 넣는다.** 대시보드가 이름 대응 파일(`.fos-connector-tools.json`)의 서버마다 `credential: true` 를 쓴다. 새 실행기 정의로 설치하거나 옮기기가 정의를 바꿀 때만 쓰고, 옛 정의(보관 파일을 읽는 실행기, `${이름}` 정의)에는 쓰지 않는다. 옛 정의의 서버는 인자를 떼어 줄 중계가 없어, 닫힌 스키마면 Hermes 가 `_fos_credential` 을 보고 호출 전에 거절하기 때문이다.
fos-ctx 는 그 서버의 호출이고 `credential` 이 문자열이면 `{"action": "modify", "args": {"_fos_credential": <표식>}}` 를 돌려준다. `payment_context` 가 함께 있으면 두 인자를 한 `args` 에 넣는다. `credential` 이 없거나 `credential: true` 가 아닌 서버인데 모델 인자에 `_fos_credential` 이 있으면 `null` 로 덮는다. 옛 fos-ctx 는 이 칸을 몰라 넣지 않으므로 중계 정의 서버의 호출이 표식 없음으로 실패한다. Hermes 묶음을 먼저 올리므로 그 사이는 없다.

### 값 받기 경로

`POST /internal/connector-values`. JWT 없이 받는다(`SecurityConfig` 의 `permitAll`, `ControlPlaneJwtFilter` 의 건너뛰기, 토큰 통로와 같은 자리). 표식이 곧 권한이다.

요청 `{"ticket": "<표식>", "connection": "c<연결 번호>", "connector": "<플러그인 id>"}`, 응답 `{"values": {"<칸 key>": "<값>"}, "oauth_token_url": "<토큰 통로 주소>" | null}`.

확인 순서는 아래와 같고, 처음 걸린 것으로 거절한다.

| 순서 | 확인 | 거절 |
| --- | --- | --- |
| 1 | 표식이 있고 만료되지 않았다. 찾으면 바로 지운다(한 번) | 401 `ticket` |
| 2 | 표식의 연결 번호와 플러그인이 요청의 것과 같다 | 403 `connection_mismatch` |
| 3 | 표식의 session 으로 요청자 판정(`McpCallerResolver` 와 판정이 쓰는 같은 자료)을 다시 해 실행을 찾고, 그 사용자가 연결의 주인이다. 그리고 아래 "지금 도는 실행" 에 맞는다. 끝난 실행, 중지한 실행, 등록 없는 자식 session, 끝난 하위 에이전트가 여기서 걸린다 | 409 `run_inactive` |
| 4 | 판정 줄이 허용이고 연결과 바인딩이 `READY` 다 | 409 `not_ready` |
| 5 | 암호문이 있다. 옮기지 못했거나 "다시 연결 필요" 인 연결이 여기서 걸린다 | 409 `reconnect_required` |
| 6 | 풀린다 | 503 `key_unavailable` |

`oauth_token_url` 은 단추 연결이면 토큰 통로 주소(`k` 표식)를 Control Plane 이 만들어 넣는다. 지금 OAuth 파일에 쓰는 것과 같은 주소다(`ConnectorOAuthSigner`).
거절은 `connector-values rejected connection=<번호> reason=<까닭>` 경고 한 줄만 남긴다. 표식, 값, session 은 남기지 않는다(스펙 DECISION15). 연결 상태는 바꾸지 않는다.

**지금 도는 실행.** 요청자 판정은 등록된 하위 에이전트 session 이면 origin 실행이 끝났어도 그 사용자로 본다([요청자 판정이 갈리는 지점](../mcp/flow.md#요청자-판정이-갈리는-지점)). 값 받기는 여기에 조건을 하나 더한다. 스펙 REQ3 의 "아무 실행도 없을 때 거절" 을 지키려는 것이다.

| session | 지금 도는 것으로 보는 조건 |
| --- | --- |
| 루트 session | 그 session 으로 `RUNNING` 인 실행이 있다. 요청자 판정이 이미 이것만 받는다 |
| 등록된 하위 에이전트 session | 등록에 끝 소식(`stopped_at`)이 없고, 등록 뒤 위임 제한 시간 설정의 값이 지나지 않았다 |

지금 끝 소식은 깨울 자식(`wake_eligible`)의 등록에만 적는다(`HermesSessionBindingRepository`). PR1b 가 fos-ctx 가 보내는 모든 끝 소식을 등록에 적게 바꾼다. 깨우기 판정은 지금 그대로 `wake_eligible` 을 본다. 끝 소식이 오지 않은 하위 에이전트도 제한 시간이 지나면 거절된다.

### 실행기

실행기는 지금처럼 Hermes 의 python 이 `-I` 로 여는 독립 스크립트다.
**동작은 정의 모양으로 나뉜다.** 정의 env 에 `FOS_ASSISTANT_CONNECTOR_VALUES_URL` 이 있으면 아래 중계로 돈다. 없으면(옛 보관 파일 정의) 지금처럼 보관 파일을 풀어 `execve` 로 실제 서버가 된다. 옛 동작은 옮기기가 정의를 모두 바꾼 뒤 PR2 가 지운다. 중계 동작은 보관 파일과 key 를 읽지 않고 표준 라이브러리만 쓴다.
**중계 동작의 실행기는 자식이 되지 않고 자식 앞의 stdio MCP 중계로 남는다.** MCP stdio 는 줄마다 JSON-RPC 메시지 하나다.

| 받은 것 | 하는 일 |
| --- | --- |
| 기동 | 칸 env 를 빈 값으로 둔 env 로 자식을 띄운다. `FOS_ASSISTANT_CONNECTOR_` 로 시작하는 이름은 자식 env 에서 뺀다 |
| Hermes 의 `initialize` | 그 요청을 기억하고 자식에 넘긴다 |
| 자식의 `tools/list` 응답 | 도구마다 `inputSchema` 의 루트 `additionalProperties: false` 를 지우고 넘긴다. Hermes 가 닫힌 스키마에서 선언하지 않은 인자를 막기 때문이다(아래 "Hermes 에 기대는 것"). 속성은 더하지 않는다 |
| Hermes 의 `tools/call` | 인자에서 `_fos_credential` 을 뗀다. 표식이 없으면 자식에 넘기지 않고 오류 결과를 답한다. 있으면 값 받기 경로를 부른다. 받은 값의 지문이 자식을 띄운 값의 지문과 다르면 자식을 다시 띄운다. 그 뒤 호출을 넘긴다 |
| 그 밖의 요청과 알림, 자식의 응답과 요청 | 그대로 넘긴다 |

- **칸 없는 플러그인**: 정의에 칸 인자도 `@oauth` 도 없으면 값을 받지 않는다. `_fos_credential` 만 떼고 넘긴다
- **다시 띄우기**: 새 `tools/call` 을 줄에 세우고, 자식에 넘긴 요청이 모두 답을 받을 때까지 최대 30초 기다린다. 넘으면 줄에 세운 호출에 "잠시 뒤 다시"(`busy`) 오류 결과를 답하고 자식은 그대로 둔다. 기다린 뒤 자식을 일부러 끝낸다고 표시하고, 자식의 표준 입력을 닫고 5초 뒤 process group 에 `SIGTERM`, 다시 5초 뒤 `SIGKILL` 을 보낸다. 자식은 새 session(`start_new_session`)으로 띄워 group 하나다. Gmail, 토스증권, 네이버 블로그처럼 프록시 env 가 있으면 자기를 다시 띄우는 서버의 손자 프로세스도 함께 끝난다. 새 env 로 띄워 기억한 `initialize` 를 실행기 몫의 번호(`fos-launcher-<n>`)로 보내고 그 답은 Hermes 에 넘기지 않는다. `notifications/initialized` 를 보낸 뒤 줄에 세운 호출을 차례로 넘긴다. 줄에 선 호출에 `notifications/cancelled` 가 오면 그 호출을 줄에서 빼고 넘기지 않는다
- **값 받기 실패**: 값과 경로 없이 까닭 낱말 하나를 담은 오류 결과(`isError: true`)를 답한다. 글은 "연결 값을 받지 못했다(<까닭>). 다음 방법: 사용자에게 연결 화면에서 연결을 확인해 달라고 알린다." 다. `reconnect_required` 는 "다시 연결해 주세요" 로 바꾼다. 자식은 그대로 둔다
- **자식이 스스로 끝나면**: 일부러 끝낸 표시가 없을 때만 실행기도 같은 종료 코드로 끝난다. Hermes 가 다시 띄운다
- **자식이 Hermes 에 보낸 요청**(sampling 등): 그대로 넘기고 답도 그대로 돌려준다. 다시 띄우기 중에는 옛 자식의 요청에 온 답을 버린다
- **값 받기 주소**: 정의 env `FOS_ASSISTANT_CONNECTOR_VALUES_URL`. 제한 시간 5초, 다시 부르지 않는다. redirect 를 따라가지 않는다
- 실패를 stderr 에 쓸 때는 지금처럼 까닭 낱말만 쓰고 traceback 을 쓰지 않는다

값 받기 실패는 도구 오류라 Hermes 의 연속 실패 정지 수에 든다([MCP 서버 일시 정지](../../../../hermes/docs/contract/tool-hooks.md#mcp-서버-일시-정지)). 정상 흐름에서는 거절이 생기지 않으므로 받아들인다.

### 실행기 정의

```yaml
command: <대시보드 프로세스의 python>
args: ["-I", <plugin 의 connector_launcher.py>, "c<연결 번호>", <플러그인 id>, "<칸 key>=<env 이름>", ..., ["@oauth=<token_env>"], "--", <실제 command>, <실제 args>...]
env:
  <운영자 env>: <운영 목록의 값>
  <주인 env>: <그 바인딩의 값이나 빈 값>
  <칸 env>: ""
  <oauth.token_env>: ""
  FOS_ASSISTANT_CONNECTOR_VALUES_URL: <Control Plane 이 설치 요청에 넣은 주소>
enabled: true
```

- 지금 정의에서 `FOS_ASSISTANT_CONNECTOR_VAULT_DIR`, `FOS_ASSISTANT_CONNECTOR_VAULT_KEY_FILE`, `FOS_ASSISTANT_CONNECTOR_VAULT_REVISION` 을 빼고 값 받기 주소를 더한다. 세 번째 인자는 지금도 `c<연결 번호>` 인 보관 파일 id 와 같은 글이다
- 값 받기 주소는 Control Plane 이 바인딩 설치 요청에 넣는다. 호스트는 토큰 통로와 같이 `assistant.browser.gateway-base-url` 의 호스트이고 경로만 다르다. 비어 있으면 칸이나 OAuth 를 가진 로컬 플러그인의 설치를 거절한다
- 리비전이 정의에 없어 값을 바꿔도 정의가 그대로다. 재설치도 재시작 대기도 없다(REQ10)
- `_server_matches` 와 `_launcher_parts` 는 새 정의를 알아보고, 보관 파일 정의와 옛 `${이름}` 정의도 한 배포 동안 맞다고 본다. 옮기기가 연결마다 정의를 바꾸기 때문이다(아래 "배포 때 옮기기")
- 대시보드 기동 이관(`connector_binding_migration.py`)은 새 정의를 "이미 옮긴 것" 으로 두고 손대지 않는다. 지금 그 이관은 지금 값의 보관 파일 정의가 아니면 보관 파일 정의로 다시 쓰므로, 고치지 않으면 옮긴 정의를 되돌린다
- 옛 설치 profile(`isolated`)의 stdio 서버도 같은 정의를 쓰고 같은 옮기기를 받는다

### Control Plane 이 부르는 경로

| 경로 | 바뀌는 것 |
| --- | --- |
| `POST /api/connectors/{id}/call`(확인, 선택지, 브리핑 줄) | 지금 있는 `values` 를 늘 쓴다. `vault` 를 보내지 않는다. 단추 연결은 `oauth_token_url` 을 함께 보낸다 |
| `POST /api/connectors/{id}/tools`(표준 플러그인 확인) | 같다 |
| `POST /api/connectors/{id}/events` | 본문에 `values`, `oauth_token_url` 을 더한다 |
| 원고 스냅샷 | 같다 |
| `POST /api/connectors/{id}/execute`, `prepare` | 같다. 보관 파일을 다시 읽던 비교(`fresh_env`)는 값이 한 곳에서만 오므로 지운다. 받은 값의 scope 칸이 비지 않았는지는 지금처럼 보고, `execute` 의 `scope_arg` 비교(승인한 인자와 값)도 지금 그대로다 |
| 바인딩 설치 | 로컬은 `values_url` 을 보내고 값은 보내지 않는다. 원격은 PR3 전까지 `values` 를 보내 대시보드가 `.env` 사본을 쓴다 |
| 보관 파일 `PUT`, `DELETE` | 부르지 않는다. 한 배포 동안 경로만 남긴다 |

대시보드는 본문에 `values` 가 없으면 지금처럼 보관 파일을 읽는다. Control Plane 보다 대시보드를 먼저 올리기 때문이다([배포 순서](../../../../hermes/docs/code-architecture.md#디렉터리-배치와-배포-순서)).
Control Plane 도 아직 옮기지 못한 연결(암호문이 없고 `vault_stored` 가 참)에는 지금처럼 `vault` 를 보낸다. 옮기기가 일시 실패로 늦어지는 동안 확인과 사건 감지가 끊기지 않게 한다. 옮기기가 "다시 연결 필요" 로 둔 연결은 보내지 않는다.
보관 파일 읽기는 옮기기가 남은 대상 없이 돈 것을 운영이 확인한 뒤 PR3 이 지운다. PR2 동안은 옮기기의 export 가 아직 그 코드를 쓴다.

### 등록과 해제

| 흐름 | 바뀌는 것 |
| --- | --- |
| 등록 | 칸 값 검사 뒤, 확인 도구 전에 암호화할 수 있는지 본다. 확인 도구는 `call(values)` 로 부른다. 통과하면 주인 행 잠금 안에서 연결을 `READY` 로 바꾸며 같은 트랜잭션에서 암호문을 쓴다. 보관 파일을 쓰지 않는다 |
| 값 바꾸기 | 등록과 같다. 로컬 바인딩은 다시 설치하지 않는다. 원격 바인딩은 PR3 전까지 다시 설치해 사본을 바꾼다 |
| 단추 연결 시작과 돌아오기(PR1) | 단추 밖 칸 값을 대기 보관 파일 대신 Control Plane 메모리의 대기 칸(지금 상태 값과 함께 10분 두는 기억)에 둔다. commit 이 연결 커밋과 같은 트랜잭션에서 암호문을 쓴다. 새 Control Plane 은 begin 에 칸 값을 보내지 않고 `values_in_request: true` 를 보내며, 확인 도구(`call` 의 `oauth: pending`)에는 칸 값을 본문 `values` 로 넣는다. 대시보드는 그 표시가 있으면 OAuth 대기 파일만 다루고, commit 도 보관 파일을 쓰지 않는다. 표시가 없는 옛 Control Plane 의 begin, commit, `call` 은 지금처럼 대기 보관 파일과 본 보관 파일을 쓰고 읽는다(rule-66). 이 옛 갈래는 PR2 가 지운다 |
| 해제 | 바인딩을 모두 떼고 같은 트랜잭션에서 두 칸을 비운다. 남은 보관 파일이 있으면 지금처럼 `DELETE` 로 지운다 |
| 사용자 정리 | 바뀌지 않는다. 데이터 key 삭제가 남은 암호문을 풀리지 않게 한다 |

저장 거절은 `SECRET_STORE_UNAVAILABLE` 이다. `enabled()` 가 거짓일 때와, `seal` 이 데이터 key 를 풀지 못해 `IllegalStateException` 을 던질 때 모두 이 코드로 바꾼다. 웹의 연결 화면과 대화 안 연결 카드는 이 코드를 "지금은 연결 값을 저장할 수 없어요. 관리자에게 알려 주세요." 로 보인다(스펙 DECISION22).

### 배포 때 옮기기

Control Plane 의 `ConnectorSecretMigration` 이 기동 뒤 돌고, 남은 대상이 있으면 10분마다 다시 돈다(스펙 DECISION19 의 "기동할 때마다" 를 넓힌 것이다). 대상은 해제하지 않았고, 카탈로그에 있는 플러그인의 연결 가운데 `vault_stored` 가 참이거나 암호문이 없는 것이다. 칸 있는 원격 플러그인(중계 대상)은 `relay_tools` 가 빈 연결도 대상이다. 사본에서 옮겨져 암호문은 있고 `vault_stored` 가 거짓인 원격 연결을 다시 뽑으려는 것이다(위 "PR3b2 구현 개정").
칸도 OAuth 도 선언하지 않은 플러그인(네이버 쇼핑)도 대상이다. 1 의 export 없이 등록과 같이 빈 값을 감싸고 3 부터 같다. 처음에는 이 연결을 건너뛰어, PR1b 전에 등록한 그 연결이 보관 파일 정의로 남았다. PR2 실행기는 그 정의를 띄우지 않아 다시 설치할 때마다 probe 가 실패했다.
연결마다 주인 행을 잠그고 아래를 한다. 한 연결의 실패는 다음 연결을 막지 않는다.

1. 대시보드 `POST /api/connector-secrets/export` 에 `{vault, connector, profiles}` 를 보낸다. `profiles` 는 그 연결이 붙은 바인딩의 profile 이다. 대시보드는 보관 파일을 풀어 주고, 없으면 그 profile 들의 옛 `.env` 사본을 준다(스펙 DECISION20). 사본은 필수 칸이 모두 있어야 하고, profile 마다 값이 다르면 고르지 않고 `unreadable` 로 답한다. 답은 `{source: "vault" | "env" | "none" | "unreadable", values, oauth}` 다. `oauth` 는 단추 연결의 OAuth 파일에서 읽은 provider, refresh token, scope 이고, 파일이 없으면 빠지며 풀 수 없으면 `unreadable` 이다(PR2). 대시보드에 닿지 못하면 이 연결은 건너뛰고 다음 주기에 다시 한다
2. 이미 암호문이 있으면 풀어 받은 값과 비교만 한다. `none` 인데 암호문이 있으면 앞 주기가 파일을 지운 뒤 멈춘 것이라 3 으로 간다. 암호문이 없으면 감싸 쓰고, 같은 트랜잭션 안에서 다시 읽어 풀어 받은 값과 같은지 본다. 다르면 되돌린다
3. 커밋한 뒤 대시보드 `POST /api/connector-secrets/purge` 에 `{vault, connector, values_url, profiles}` 를 보낸다. 대시보드는 쓰기 전에 설정 백업을 남기고, 이 순서로 쓴다. 그 profile 들의 그 플러그인 stdio 바인딩을 새 실행기 정의로 바꾸고 이름 대응에 `credential: true` 를 쓴다. 그다음 `.env` 의 그 칸 줄을 지우고, 마지막에 보관 파일과 대기 파일을 지운다. 앞에서 멈추면 파일이 남고 다음 주기가 다시 한다. 칸 있는 원격 연결은 3 앞에서 마지막 목록을 쓰고 본문 `relay_urls` 의 원격 purge 로 원격 바인딩을 중계 정의로 바꾼다(아래 "PR3 원격 중계" 의 옮기기 줄). OAuth 파일과 대기 OAuth 파일도 이름으로 지운다. 본문에 옛 `oauth_moved` 가 있으면 400 이다. 답은 profile 마다 정의를 바꿨는지(`restart_required`)다
4. 정의를 바꾼 바인딩은 지금 재설치와 같이 재시작 대기로 둔다. 같은 이름의 정의를 바꾸면 gateway 재시작 전까지 옛 연결이 남기 때문이다([설정 저장과 gateway 연결 확인](../../../../hermes/docs/contract/mcp-connectors.md#설정-저장과-gateway-연결-확인)). 그동안 판정이 그 바인딩의 호출을 지금처럼 "관리자의 반영을 기다리라" 로 막아, 옛 프로세스에 표식이 가지 않는다. 바인딩 어긋남 맞추기(`ConnectorBindingApplier`)는 재시작 대기인 바인딩을 다시 설치하지 않는 지금 규칙 그대로다. 암호문이 이번 주기 전에 이미 있었으면 앞 주기의 purge 가 정의를 바꾼 뒤 응답만 잃었을 수 있어, 답과 상관없이 그 profile 들을 모두 재시작 대기로 둔다. 대기로 둘 때 진행 중인 설치 시도를 버려, 대기 전에 보낸 설치와 확인의 응답이 늦게 와도 `READY` 로 대기를 지우지 못하게 한다. 옛 정의에서 남은 자동 반영 실패 표시도 지우고 대기 시각을 지금부터 센다. 재시작 감지와 운영의 재시작 작업은 실패 표시가 있는 바인딩을 빼므로, 표시가 남으면 재시작 뒤에도 대기가 풀리지 않는다
5. purge 가 성공하면 주인 행을 잠근 채 바인딩을 다시 읽어, 1 뒤에 붙은 로컬 바인딩이 없을 때 `vault_stored` 를 거짓으로 바꾼다. 있으면 그 profile 까지 넣어 3 을 다시 한다. 실패하면 참으로 두어 다음 주기가 2 의 비교부터 다시 한다
6. `none`(암호문도 없음), `unreadable`, 2 의 대조 실패면 연결을 `PENDING` 과 "다시 연결 필요" 로 두고 파일은 지우지 않는다(스펙 DECISION18). 판정이 `READY` 가 아닌 연결의 호출을 막으므로 남은 파일과 옛 정의로 값이 나가지 않는다. 다음 주기에 옮겨지면 표시를 지우고 `READY` 로 돌린다(스펙 DECISION19)

주기마다 `연결 값 옮기기: 옮김 N, 이미 옮김 N, 대조 실패 N, 남음 N, 건너뜀 N, 카탈로그 없음 N, 지운 파일 N, 정의 바꿈 N` 한 줄을 남긴다. 플러그인 id 와 수만 쓴다. 기동 때는 대상이 없어도 남기고, 예약 주기는 대상이나 카탈로그 없음이 있을 때만 남긴다. 카탈로그를 읽지 못한 주기는 후보 모두를 건너뜀으로 세고 줄 끝에 "카탈로그 못 읽음" 을 붙인다. 카탈로그 없음은 카탈로그에서 빠진 플러그인이라 옮기지 못한 연결이고 남음에 넣지 않는다.
정의를 바꾼 것이 있으면 "gateway 재시작이 필요하다" 를 경고로 남긴다. 운영이 재시작하면 재시작 대기가 풀리고 새 정의로 뜬다.

"다시 연결 필요" 는 지금 단추 연결만 쓰는 `auth.reconnectRequired` 를 직접 입력 연결에도 쓴다. `ConnectionAuth` 의 "provider 가 없으면 표시도 없다" 검사를 풀고, 웹은 연결 방식과 상관없이 그 표시가 있으면 "다시 연결해 주세요" 를 보인다. 다시 등록하면 표시를 지운다.

옮기기와 등록이 겹치지 않는 것은 주인 행 잠금이 지킨다.

**단계마다 다시 옮기기.** PR1 에서 다 옮긴 연결은 `vault_stored` 가 거짓이라 PR2 의 OAuth 파일과 PR3 의 원격 사본이 남아도 다시 뽑히지 않는다. 그래서 PR2 와 PR3 은 각자 데이터만 바꾸는 마이그레이션을 하나 두어, 그 단계에 Hermes 쪽 값이 남을 수 있는 연결의 `vault_stored` 를 참으로 되돌린다. PR2 는 해제하지 않은 단추 연결만 연다. 이미 옮긴 직접 입력 연결까지 열면 2 에서 쓸 것이 없어 4 가 그 바인딩을 모두 재시작 대기로 두기 때문이다. 옮기기는 그 연결들을 한 번 더 돌며, 이미 옮긴 값은 2 에서 비교만 하고 3 에서 그 단계의 파일과 사본을 지운다. purge 가 성공해야 다시 거짓이 되므로, 그 단계의 Hermes 쪽 값이 남은 연결은 다음 주기에 다시 뽑힌다. 단추 연결은 PR2 부터 2 의 대조에 `oauth` 칸이 들어가, 암호문에 `oauth` 칸이 없으면 export 의 `oauth` 를 더해 감싸 쓰고 이번 주기에 쓴 것으로 센다. 둘 다 없으면 대조 실패다. 단추 연결 하나의 옮기기는 그 연결의 토큰 갱신 잠금 안에서 돈다.

### 값 없이 도구 목록을 내지 못하는 플러그인

2026-12-02 에 소스를 읽어 확인했다(스펙 DECISION23).

| 플러그인 | 방식 | 값 없이 도구 목록 | 고칠 것 |
| --- | --- | --- | --- |
| Gmail | 로컬 | 낸다. 도구 등록이 값을 읽지 않고, 토큰은 도구를 부를 때 env 에서 읽는다 | 없음 |
| 네이버 블로그 | 로컬 | 낸다. `createServer` 가 값과 상관없이 도구를 등록한다 | 없음 |
| 네이버 쇼핑 | 로컬 | 칸이 없다 | 없음 |
| 토스증권 | 로컬 | 낸다. 클라이언트가 호출 때 env 를 읽는다 | 없음 |
| 커리어(`connectors/career`) | 로컬 | 낸다. 운영자 env 만 기동에 필요하고 GitHub 값은 선택이다. 값 없이 뜬 자식은 GitHub 도구가 "연결 안 됨" 으로 답하지만, 실행기가 첫 호출에서 값으로 다시 띄운다 | 없음 |
| 가치투자 온톨로지(저장소 밖, 원격) | 원격 | 내지 못한다. 서버가 `/mcp` 의 모든 요청에 토큰을 요구해 401 로 답한다 | 서버는 고치지 않는다. 중계가 마지막 확인의 목록으로 답한다(DECISION11, 아래 "PR3 원격 중계") |

운영 목록에는 이 저장소가 모르는 플러그인이 더 있을 수 있다. PR1 배포 전에 코디네이터가 운영 목록의 로컬 플러그인마다 값 없이 `tools/list` 가 되는지 운영 저장소 절차로 본다. PR1 은 저장소 플러그인마다 빈 env 로 도구 목록을 받는 테스트를 더한다.

### PR2 단추 연결

| 자리 | 바뀌는 것 |
| --- | --- |
| 암호문 JSON | `oauth` 칸에 provider, refresh token, 받은 scope 를 둔다 |
| 교환(`exchange`) | 새 Control Plane 은 본문에 `stateless: true` 를 넣고, 대시보드는 그때 대기 OAuth 파일을 쓰지 않고 refresh token 과 받은 scope 를 응답에 담는다. Control Plane 은 그 값을 대기 칸 메모리에 `nonce` 와 함께 10분 둔다 |
| 확인 도구 | 대기 칸의 access token 을 주는 `p` 표식 주소를 `oauth_token_url` 로 넣는다. 지금과 같다 |
| commit | 대시보드를 부르지 않는다. 연결 커밋과 같은 트랜잭션에서 `oauth` 칸을 쓴다 |
| 갱신(`refresh`) | 본문에 `refresh_token` 을 더한다. 그 칸이 있으면 대시보드는 파일을 쓰지 않고, 그 값으로 제공자를 부르고, 바뀐 refresh token 을 응답에 담는다(바뀌지 않으면 받은 값). Control Plane 은 연결의 갱신 잠금과 주인 행 잠금 안에서 바뀐 값을 쓴다. 쓰기 전에 Control Plane 이 멈추면 GitHub 처럼 매번 바뀌는 제공자는 옛 refresh token 이 거절되어 "다시 연결 필요" 가 된다. 지금 대시보드가 파일 쓰기 전에 멈출 때와 같은 위험이고, 응답을 받은 즉시 쓰는 것으로 줄인다 |
| 취소(`revoke`) | 본문에 `refresh_token` 을 더한다 |
| begin, commit, token-url | 새 Control Plane 은 부르지 않는다. 옛 Control Plane 이 부르면(`values_in_request` 가 있는 begin 과 commit) 지금처럼 대기 파일과 OAuth 파일을 쓴다. 이 배포 동안 남기고 PR3 이 지운다 |
| discard | 새 Control Plane 도 흐름을 버릴 때 부른다. 대기 파일이 없으면 GitHub access token 취소만 한다. 같은 연결의 흐름이 둘 돌면 Control Plane 메모리가 마지막에 시작한 흐름만 연결을 쓰게 한다 |
| 토큰 통로 | `k` 표식의 access token 은 값 받기 경로가 그 연결의 표식을 받은 뒤 2분 안에만 준다. 없으면 409 다. 통로 주소는 값을 받은 자식 env 에 남지만, 플러그인은 도구를 부르는 동안 통로를 부르고 그 직전에 값 받기가 있다. 실행 밖 호출은 `k` 를 열지 않고, 요청마다 5분짜리 `d<연결 번호>.<만료 epoch 초>.<HMAC>` 표식 주소를 `oauth_token_url` 로 넣는다. 사건 감지처럼 주기로 도는 호출이 `k` 를 열어 두지 않게 하려는 것이다(스펙 DECISION1) |
| 옮기기 | export 가 OAuth 파일의 refresh token 과 scope 를 `oauth` 로 함께 주고, 2 의 대조가 `oauth` 칸까지 본다. purge 가 OAuth 파일과 대기 파일을 지운다(그때는 `oauth_moved: true` 를 받을 때만 지웠고, 지금은 표시 없이 늘 지운다). PR1 에서 이미 옮긴 단추 연결도 다시 뽑히도록 PR2 의 데이터 마이그레이션이 해제하지 않은 단추 연결을 다시 연다(위 "배포 때 옮기기" 의 "단계마다 다시 옮기기") |
| 옮기기 전 단추 연결 | 암호문에 `oauth` 가 없는 단추 연결은 이 배포 동안 지금처럼 OAuth 파일로 갱신한다. 암호문이 아예 없는 연결의 실행 밖 호출과 다시 확인은 값 받기를 거치지 않으므로 호출 직전에 `k` 를 연다. PR3 이 지운다 |
| 대시보드 | 새 요청(본문에 `refresh_token` 이 있는 갱신과 취소, 대기 파일 없이 답하라는 `stateless: true` 교환)은 파일을 읽지도 쓰지도 않는다. 그 칸이 없는 옛 Control Plane 의 요청은 지금처럼 OAuth 파일과 대기 파일을 읽고 쓴다. 바뀐 refresh token 을 파일에 쓰는 것도 이 갈래에서 지금 그대로다. 옛 갈래는 PR2 배포 동안만 남기고 PR3 이 지운다(rule-66). 실행기의 옛 보관 파일 동작은 PR2 가 지운다 |

제공자 표와 제공자 호출은 그대로 대시보드에 둔다([ADR-20261120 / connector-oauth](../../../adr/ADR-20261120-connector-oauth.md) 의 "Control Plane 은 서비스 주소를 모른다"). 바뀌는 것은 refresh token 의 자리뿐이다.

### PR3 원격 중계

| 자리 | 하는 일 |
| --- | --- |
| 중계 경로 | `/internal/connector-relay/{표식}`. Streamable HTTP 의 `POST`, `GET`, `DELETE` 를 받는다. JWT 없이 받고 표식이 바인딩을 정한다 |
| 표식 | `r<바인딩 번호>.<HMAC>`. 서명 비밀은 서버 비밀값의 새 줄 `connector_relay_signing` 이고 처음 쓸 때 만든다. 표식은 서버 정의에 있어 같은 계정이 읽는다(스펙 DECISION16) |
| 원격 주소와 헤더 틀 | 카탈로그가 원격 플러그인의 주소와 헤더 틀을 `remote: {url, headers: [{name, prefix, field}]}` 로 낸다(PR3a). 지금 대시보드가 설치에 쓰는 같은 값이고, `field` 는 칸 key 다 |
| `initialize`, `ping`, `tools/list`, 알림 | 헤더 값 없이 원격 서버에 넘긴다. `tools/list` 결과의 루트 `additionalProperties: false` 를 지운다. 원격 서버가 401 이나 403 으로 답하면 아래 "마지막 목록" 으로 답한다 |
| 마지막 목록 | 등록과 "연결 다시 확인"(실행 밖 호출이라 값을 넣는다)에서 받은 `initialize` 결과와 `tools/list` 결과를 연결 줄의 새 칸 `relay_tools`(`TEXT NULL`, 비밀 아님)에 둔다. 값 없는 요청이 거절되면 중계가 이 칸으로 `initialize`, `tools/list` 에 답하고 `ping` 에는 빈 결과로 답한다. 칸이 비었으면 원격 서버의 거절을 그대로 넘긴다. 해제하면 비운다 |
| `tools/call` | 인자의 `_fos_credential` 을 떼고 값 받기 경로와 같은 확인을 한다. 통과하면 헤더 틀에 값을 넣어 넘기고, 아니면 원격 서버에 보내지 않고 오류 결과를 답한다 |
| 응답 | SSE 를 그대로 흘려보낸다. `Mcp-Session-Id` 는 그대로 오간다. redirect 는 따라가지 않는다 |
| 마지막 목록으로 답한 연결의 session | 중계가 `initialize` 를 대신 답했으면 원격 서버에 session 이 없다. 그 연결의 `tools/call` 은 중계가 헤더 값을 넣은 `initialize` 와 `notifications/initialized` 를 먼저 보내 원격 session 을 따로 열고, 그 session 으로 호출을 보낸 뒤 `DELETE` 로 닫는다. 이 연결의 `GET`(서버 알림 스트림)에는 405 로 답한다 |
| 바인딩 설치 | Control Plane 이 `bind: {vault, relay_url}` 을 보내면 대시보드가 정의의 `url` 을 중계 주소로, 헤더를 비우고 `strict_redirect_headers` 를 참으로 두며 이름 대응에 `credential: true` 를 쓴다. `.env` 에 사본을 쓰지 않고 남은 사본 줄을 지운다. 칸이 없는 원격 플러그인은 중계하지 않는다 |
| 옮기기 | purge(`relay_urls` 본문)가 원격 바인딩을 중계 정의로 바꾸고 `.env` 사본을 지운다. 값은 PR1 옮기기가 보관 파일에서 이미 옮겼고, 없으면 export 가 사본에서 준다. 원격 연결은 purge 전에 중계가 값을 넣은 실행 밖 확인으로 원격 서버에 붙어 `initialize` 결과와 `tools/list` 결과를 `relay_tools` 에 먼저 쓴다. 이 확인이 실패하면 그 연결은 purge 하지 않고 옛 정의와 사본으로 둔 채 다음 주기에 다시 한다. 이미 연결된 가치투자 온톨로지 연결이 사용자의 "연결 다시 확인" 없이 이어지게 하려는 것이다 |

**토큰 없이 목록을 내지 못하는 원격 서버.** 가치투자 온톨로지 서버는 `initialize` 부터 401 로 답한다. Claude Code 와 Codex 가 그 401 로 OAuth 로그인을 시작하므로 서버는 고치지 않고 위 "마지막 목록" 으로 답한다(DECISION11).
원격 서버에 도구가 새로 생기거나 바뀌면 사용자가 연결 화면에서 "연결 다시 확인" 을 눌러야 에이전트에 보인다. 값은 주인의 도구 호출에만 나간다는 수준은 서버를 고치는 쪽과 같다.
`listed_tools` 를 넓히지 않고 새 칸을 두는 것은, 그 칸이 표준 플러그인의 상시 허락 판정이 읽는 모양이라 바꾸면 판정의 읽기도 바뀌기 때문이다. 연결 하나에 목록 한 벌이라 새 테이블은 필요 없다.

### Hermes 에 기대는 것

| 동작 | 근거 | 확인 |
| --- | --- | --- |
| `pre_tool_call` 의 `modify` 가 MCP 도구 인자에 얕게 합쳐진다. 중계 도구 `tool_call` 로 부를 때도 안쪽 인자에 합쳐진다 | [확장 지점](../../../../hermes/docs/contract/extension-points.md#확장-지점)과 [hook 이 받는 것](../../../../hermes/docs/contract/tool-hooks.md#hook-이-받는-것), `_fos_payment` 운영 | PR1a 가 계약 검사에 두 경로를 더한다 |
| 닫힌 스키마(`additionalProperties: false`)의 MCP 도구는 선언하지 않은 인자를 부르기 전에 거절한다 | v0.23.5 `tools/arg_validation.py` 의 `_closed_schema_refusal` | 실행기가 스키마를 열므로 거절되지 않는지 계약 검사로 본다 |
| stdio 자식 env 는 정의의 `env` 와 몇 이름뿐이다 | 같은 문서의 "MCP 프로세스의 환경 값" | 지금 그대로 |
| 대화가 없어도 MCP 서버를 띄우고, 원격은 180초마다 keepalive 를 보낸다 | 같은 문서의 "원격 MCP 연결의 keepalive 와 쉬기" | 지금 그대로 |

Hermes 를 올릴 때 첫 두 줄을 다시 본다. `modify` 가 MCP 인자까지 가지 않으면 모든 로컬 플러그인 도구가 `ticket` 으로 실패하고, 계약 검사가 먼저 잡는다.

## 실패와 일관성

- **값 받기와 판정 사이의 경합**: 판정 뒤 연결을 해제하거나 값을 바꾸면 값 받기의 4, 5 가 지금 상태로 다시 본다. 해제한 연결에 값이 나가지 않는다
- **두 profile 의 같은 연결**: 연결 하나를 에이전트 여럿에 붙이면 profile 마다 실행기가 따로 뜬다. 표식이 profile 과 session 에 묶여 서로의 호출로 받지 못한다
- **동시 호출**: 실행기는 다시 띄우는 동안 들어온 호출을 줄에 세운다. 같은 값이면 다시 띄우지 않고 바로 넘긴다
- **값 바꾸기와 도구 호출이 겹침**: 앞 호출은 옛 값으로 돌고 다음 호출이 새 값으로 다시 띄운다. 지금의 재시작 대기보다 빠르다
- **배포 순서(PR1)**: Hermes 묶음(PR1a)을 먼저 올린다. 새 대시보드는 `values` 가 없는 옛 Control Plane 요청에 보관 파일로 답하고, 새 정의는 아직 없다. Control Plane(PR1b)을 올리면 옮기기가 연결마다 값을 옮기고 정의를 바꾼다. 그 뒤 gateway 를 재시작한다
- **배포 순서(PR2, PR3)**: 같은 규칙이다. 대시보드가 새 본문 칸(`refresh_token`)과 새 정의를 먼저 받을 수 있게 하고 Control Plane 이 뒤따른다
- **되돌리기**: 옮긴 뒤 보관 파일은 지워진다(스펙 DECISION8). 이전 이미지로 되돌리면 그 연결들은 다시 등록한다. 추가한 두 칸은 이전 Control Plane 이 읽지 않아 남아도 된다. 대시보드만 되돌리면 이전 실행기가 새 정의를 몰라 그 서버가 뜨지 않으므로 함께 되돌린다
- **Control Plane 만 되돌림**: 이전 Control Plane 은 표식을 주지 않아 새 정의 서버의 호출이 모두 실패하고, 보관 파일이 없어 확인도 실패한다. 그 연결들은 다시 등록하면 이전 Control Plane 이 보관 파일과 옛 정의를 다시 쓴다
- **Control Plane 이 멈춤**: 판정이 이미 막으므로 값 받기도 멈추는 것은 지금과 같다. 떠 있는 자식은 받은 값을 쥐고 있지만 도구 호출은 판정에서 막힌다
- **값 받기 주소 설정이 비었다**: 칸이나 OAuth 를 가진 로컬 플러그인의 설치를 거절하고 옮기기는 정의를 바꾸지 않는다. 운영 설정은 이미 브라우저 중계와 토큰 통로가 쓴다

## 검증 전략

| REQ | 경계 | 확인 |
| --- | --- | --- |
| REQ1 | Control Plane 등록, 대시보드 설치 | 합성 사용자의 등록 뒤 암호문 칸이 있고 원문이 아니다. 대시보드 테스트가 설치 뒤 `config.yaml`, `.env`, 설정 백업, 보관 파일 디렉터리에 값이 없는지 본다 |
| REQ2 | Control Plane, 웹 | KEK 없는 설정에서 등록이 409 이고 연결 줄이 바뀌지 않는다. 웹 노드 테스트가 연결 화면과 연결 카드의 문구를 본다 |
| REQ3 | Control Plane 통합, 실행기, fos-ctx | 합성 사용자 A, B 와 실행 둘로 A 의 표식은 A 연결의 값을 받고, 같은 표식을 B 연결로 쓰면 403, 실행이 끝난 뒤 401 이나 409, 두 번째 사용은 401 이다. 등록된 하위 에이전트 session 의 표식은 끝 소식 전에는 받고, 끝 소식 뒤와 제한 시간 뒤에는 409 다. 거절 로그에 값과 표식이 없다. 실행기를 실제로 띄워 대역 서버(받은 env 를 파일로 내는 MCP 서버)로 값 없이 `tools/list` 가 되고, 표식이 있는 호출 뒤 자식 env 에 값이 있으며, 표식 없는 호출은 자식에 가지 않는지 본다. fos-ctx 테스트가 `credential: true` 인 서버에만 `_fos_credential` 을 넣고 그 밖에는 모델 인자를 `null` 로 덮는지 본다. 옛 보관 파일 정의의 실행기가 지금처럼 `execve` 로 도는지, 다시 띄울 때 손자 프로세스까지 끝나는지 본다 |
| REQ4 | Control Plane, 대시보드 | 확인, 선택지, 사건 감지, 스냅샷, 승인 실행, 금융 준비의 요청 본문에 값이 있고 대시보드 자식 env 가 그 값이다. 실행이 없을 때도 돈다 |
| REQ5 | 옮기기 작업, 대시보드 export, purge | 보관 파일, 옛 `.env` 사본만 있는 바인딩, 풀 수 없는 파일, 원격 바인딩을 둔 대역 대시보드로 옮긴 뒤 줄과 로그의 수, 남은 파일, "다시 연결 필요" 를 본다. 다시 돌리면 바뀌는 것이 없다. 대시보드에 닿지 못한 주기 뒤 다음 주기가 옮기는지, purge 가 파일 지우기 전에 멈춘 뒤 다시 하는지, 대시보드 기동 이관이 새 정의를 되돌리지 않는지, 정의를 바꾼 바인딩이 재시작 대기인지 본다. 운영의 수와 도구 왕복은 배포 뒤 코디네이터가 본다 |
| REQ6 | PR2. Control Plane, 대시보드 | 갱신이 바뀐 refresh token 을 저장하고 다음 갱신이 그 값을 보낸다. 최근 값 내줌이 없으면 토큰 통로가 409 다. Hermes 쪽에 OAuth 파일이 없다 |
| REQ7 | PR3. Control Plane 중계 | 대역 원격 서버로 `tools/list` 는 헤더 없이, 표식 있는 `tools/call` 은 헤더와 함께 가고, 표식 없는 호출은 원격에 닿지 않는다. 값 없는 요청에 401 로 답하는 대역 서버에서 중계가 마지막 목록으로 답하고, 칸이 비었으면 거절을 넘긴다. 설치 뒤 `.env` 에 사본이 없다 |
| REQ8 | 모든 PR | 위 테스트마다 합성 값과 표식이 응답, 로그 출력, 실행 기록, 판정 줄에 없는지 본다 |
| REQ9 | Control Plane | 해제 뒤 두 칸이 null 이다. 사용자 정리 테스트가 데이터 key 삭제 뒤 암호문이 풀리지 않는지 본다 |
| REQ10 | 실행기 | 값을 바꾼 뒤 다음 호출에서 대역 서버가 다시 떠 새 값을 받는다. 같은 값이면 다시 뜨지 않는다 |
| REQ11 | PR3. 운영 | 보관 key 를 뺀 채 띄운 뒤 로컬, 단추, 원격 도구 왕복. 운영 저장소 절차로 코디네이터가 본다. 문서는 리뷰가 본다 |

사람 계정으로 한 번 왕복시킬 것은 PR 마다 운영 배포 뒤 연결된 플러그인 도구 하나씩이다. 실제 계정 연결이 필요한 플러그인이라 품질 묶음으로 대신하지 못한다.

## 다른 기능의 규칙 변경

| 대상 | 고칠 것 | PR |
| --- | --- | --- |
| [ADR-20261103 / connector-vault-key](../../../../hermes/docs/adr/archive/ADR-20261103-connector-vault-key.md) | 대체된 부분 줄(이 PR). PR3 이 보관 key 를 없애면 `superseded` 로 바꿔 `archive/` 로 옮긴다 | 이 PR, PR3 |
| [ADR-20261120 / connector-oauth](../../../adr/ADR-20261120-connector-oauth.md) | refresh token 자리의 대체된 부분 줄(이 PR) | 이 PR |
| [`code-architecture.md`](../../../code-architecture.md) | "사용자별 실행 경계" 의 로컬과 원격 플러그인 줄, "비밀값을 두는 곳", "플러그인 비밀값을 두는 곳", "경계 없음" 1번 | PR1, PR2, PR3 이 각자 바뀐 것만 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `connector_connection` | 두 칸과 `vault_stored` 의 뜻(PR1), `relay_tools`(PR3) | PR1, PR3 |
| [스펙](spec.md) 의 DECISION23 | 원격 서버는 고치지 않고 마지막 목록으로 답한다는 개정(이 PR, 설계 DECISION11) | 이 PR |
| [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "도구 호출 판정" | 응답의 `credential` | PR1 |
| [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 의 "플러그인 도구 호출을 묻는다" | `_fos_credential` 넣기와 이름 대응의 `credential` 표시 | PR1 |
| [MCP 와 토큰](../mcp/flow.md) 의 "하위 에이전트 session 을 등록할 때" | 끝 소식을 모든 등록에 적는다는 것과 값 받기의 "지금 도는 실행" | PR1 |
| [`hermes/plugins/dashboard-profile-api/README.md`](../../../../hermes/plugins/dashboard-profile-api/README.md) 의 "실행기 정의와 옛 보관 파일"(옛 "보관 파일 암호화와 실행기 설계") | 실행기 정의와 실행기 절을 이 설계를 가리키게 줄이고, 보관 파일 절은 PR3 이 지운다 | PR1, PR3 |
| [`hermes/docs/contract/tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md) | 위 "Hermes 에 기대는 것" 의 첫 두 줄과 실행기 정의 | PR1 |
| [`connectors/README.md`](../../../../connectors/README.md) 의 "비밀값과 권한" | 값 없이 도구를 등록하고 값은 도구를 부를 때 env 에서 읽는다는 규칙 | PR1 |
| [플러그인 연결](../../connectors/connector/flow.md) 의 옛 "보관 파일" 과 등록 표 | 값의 자리와 "다시 연결 필요" | PR1 |
| [플러그인 OAuth 연결 설계](../../connectors/connector-oauth/design.md) | OAuth 파일, 대기 파일, 갱신과 취소 본문 | PR2 |
| [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 연결 칸 카드 | 저장 거절 문구(스펙 DECISION22). 카드가 먼저 나가면 PR1 이, PR1 이 먼저 나가면 카드 PR 이 더한다 | 나중에 머지되는 쪽 |
| [Claude 구독 설계](../../admin/claude-subscription/design.md) 의 "토큰 보관" | 없음. 이미 주인의 데이터 key 로 DB 에 두고 그 사용자의 profile 에만 사본을 쓴다(스펙 DECISION3) | |

## PR 나눔

| PR | 내용 | 배포 |
| --- | --- | --- |
| PR1a | Hermes 묶음. 실행기 중계(옛 정의는 지금 동작), 새 정의 알아보기와 옛 정의 호환, 이름 대응의 `credential` 표시, 기동 이관이 새 정의를 두게 고치기, fos-ctx 의 `_fos_credential`, 대시보드의 본문 `values` 받기(없으면 보관 파일), export 와 purge 경로, 계약 검사 | 먼저 |
| PR1b | Control Plane 과 웹. 두 칸과 마이그레이션, 감싸기, 등록과 해제, 값 표식과 값 받기 경로, 하위 에이전트 끝 소식을 모든 등록에 적기, 판정 응답, 실행 밖 호출의 값, 옮기기 작업, 저장 거절과 "다시 연결 필요" 표시 | PR1a 배포 뒤 |
| PR2 | 단추 연결의 refresh token, 토큰 통로의 `k` 열림과 `d` 표식, 대시보드 OAuth 경로의 새 갈래(옛 갈래는 남김), 옮기기 대상 다시 열기, 실행기의 옛 보관 파일 동작과 PR1 의 대기 보관 파일 갈래 지우기 | 대시보드 먼저 |
| PR3a | Hermes 묶음. 원격 바인딩의 중계 정의 설치(`bind.relay_url`), 원격 purge(`relay_urls`)와 원격 사본 export, 카탈로그의 `remote`. 옛 Control Plane 요청은 지금처럼 받는다 | 먼저 |
| PR3b | Control Plane. 원격 중계 경로와 서명 비밀, `relay_tools`, 원격 바인딩 설치에 `relay_url` 보내기, 등록과 확인의 마지막 목록, Control Plane 의 옛 갈래 지우기 | PR3a 배포 뒤 |
| PR3b2 | Control Plane. 사본으로 붙은 원격 연결의 옮기기 다시 열기(위 "PR3b 구현 개정" 의 후보 조건), 원격 purge, 기동 때마다 남은 대상과 카탈로그 없음 수를 남기는 로그 | PR3b 배포 뒤. 배포 뒤 gateway 재시작 |
| PR3c | 대시보드의 보관 파일과 OAuth 파일 읽기, OAuth 경로의 옛 갈래, 보관 key 코드 지우기와 Control Plane 의 짝 지우기. 기동 때 옮기지 못한 Hermes 쪽 값이 남았으면 세어 경고하고 지우지 않는다. 문서의 "경계 없음" 1번, ADR 대체 마무리 | PR3b2 배포와 옮기기 남은 대상 0 을 운영이 확인한 뒤. Control Plane 먼저. 배포 뒤 운영 요청 |

스펙의 PR1 을 배포 순서 때문에 둘로 나눈다. 값은 PR1b 배포 때 한 번에 옮겨진다. 스펙 DECISION7 의 "값 종류마다 PR 하나" 는 값이 옮겨지는 때를 기준으로 그대로다.
크기가 운영 코드 상한을 넘으면 plan 이 PR1b 를 옮기기 작업과 나머지로 더 나눌 수 있다. 옮기기 작업이 없는 PR1b 는 배포하지 않는다.

## 운영 요청

공개 저장소라 이름과 경로는 적지 않는다. 절차는 `fos-home-infra` 가 갖는다.

| 때 | 요청 |
| --- | --- |
| PR1a 배포 전 | 운영 목록의 로컬 플러그인마다 값 없이 도구 목록이 되는지 본다 |
| PR1b 배포 뒤 | 옮기기 로그의 수(남음 0, 대조 실패 0)를 보고 gateway 를 재시작한다. 연결된 로컬 플러그인마다 도구 한 번 왕복 |
| PR2 배포 전 | 대시보드를 올리기 전에 PR1b 옮기기 로그의 남음 0 을 본다. 남은 연결의 옛 보관 파일 정의는 PR2 실행기가 띄우지 않는다 |
| PR2 배포 뒤 | 옮기기 로그의 수(남음 0, 대조 실패 0)를 본다. 재시작 대기 바인딩이 남았으면 gateway 를 재시작한다. 단추 연결의 도구 한 번 왕복. Hermes 쪽에 OAuth 파일이 남지 않았는지 보고, 붙여 넣기로 바꾼 연결에 남은 OAuth 파일이 있으면 알린다 |
| PR3b 배포 전 | Control Plane 에서 원격 서버 주소로 나가는 연결이 되는지 본다. 등록, 확인, 중계가 모두 이 연결에 기댄다 |
| PR3b 배포 뒤 | 원격 플러그인을 새로 등록하거나 "연결 다시 확인" 한 연결의 도구 왕복. 옮기기 로그의 남음에는 사본으로 붙은 칸 있는 원격 연결이 PR3b2 까지 남는다 |
| PR3b2 배포 뒤 | 기동 로그의 옮기기 수(남음 0, 대조 실패 0, 카탈로그 없음 0)를 보고 gateway 를 재시작한다. 줄 끝에 "카탈로그 못 읽음" 이 있으면 대상을 세지 못한 것이라 대시보드를 살린 뒤 다음 주기의 줄을 본다. 남음이 1 이상이면 그 연결은 사용자의 "연결 다시 확인" 이 필요하다(원격 서버 목록을 받지 못했거나 다시 연결 필요다). 원격 도구 왕복 |
| PR3c 배포 전 | PR3b2 옮기기 로그의 남음 0 과 카탈로그 없음 0 을 본다 |
| PR3c 배포 | Control Plane 을 먼저 올리고 대시보드를 올린다(위 "PR3c 구현 개정") |
| PR3c 배포 뒤 | 대시보드 기동 로그의 "옛 보관 파일 디렉터리" 줄이 모두 0 인지 본다. 0 이 아니면 그 파일이 옮긴 연결의 것인지 확인한 뒤 지운다. 대시보드의 보관 key 환경 변수 셋과 key 파일 마운트를 빼고 다시 띄운다. 로컬, 단추, 원격 도구 왕복 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 값을 플러그인에 건네는 길 | 도구 판정의 허용 답에 일회용 값 표식을 주고 fos-ctx 가 인자로 넣는다. 실행기가 그 표식으로 Control Plane 에서 값을 받는다 | 작성자 | 판정이 이미 Control Plane MCP 와 같은 서명과 요청자 판정으로 실행과 주인을 확인한다. 값을 인자로 바로 넣으면 Hermes 의 인자 기록과 hook 을 거쳐 남을 수 있다. 연결마다 고정 표식으로 받게 하면 같은 계정의 다른 프로세스가 주인의 실행 중 아무 때나 받는다 |
| DECISION2 | 플러그인 코드를 고치지 않는다 | 실행기가 stdio MCP 중계로 남아 값 없이 자식을 띄우고, 값을 받으면 자식을 그 값으로 다시 띄운다 | 작성자 | 플러그인마다 호출 때 값을 받게 고치면 저장소 밖 플러그인까지 바꿔야 한다. 다시 띄우기는 지금의 재시작과 같은 동작이고 첫 호출이나 값이 바뀔 때만 일어난다 |
| DECISION3 | 값 표식의 수명과 자리 | 5분, 한 번, Control Plane 메모리. 판정 줄, 연결, session, `tool_call_id` 에 묶는다 | 작성자 | 판정과 실제 호출 사이는 보통 밀리초이고, 다른 hook 이나 내장 승인이 끼어도 만료되지 않을 여유를 둔다. 한 번 쓰면 끝나 길게 둬도 남는 것이 없다. 서버 한 대 전제는 단추 연결의 상태 값과 같다 |
| DECISION4 | "주인의 실행이 지금 돈다" 의 판정 | 값을 받을 때 판정과 같은 요청자 판정을 다시 하고, 하위 에이전트 session 은 끝 소식이 없고 위임 제한 시간 안일 때만 받는다 | 작성자 | 요청자 판정만 쓰면 하위 에이전트 등록이 남아 있는 한 실행이 모두 끝난 뒤에도 값이 나가 스펙 REQ3 과 어긋난다(독립 검토 2026-12-02). Control Plane MCP 도구의 규칙보다 좁히기만 하므로 스펙 DECISION1 의 확인 방식 안이다 |
| DECISION5 | 값을 두는 칸 | 연결 줄에 암호문 칸 하나와 key 번호 칸. 칸 값과 OAuth 를 한 JSON 으로 감싼다 | 작성자 | 연결 하나에 한 벌이라 칸이면 된다(스펙 DECISION12). 저장한 로그인과 같은 감싸기다 |
| DECISION6 | 저장 거절 오류 코드 | 새 코드 없이 `SECRET_STORE_UNAVAILABLE` 을 쓴다 | 작성자 | 서버 비밀값과 같은 원인(KEK 없음)이다. 화면마다 문구를 정한다 |
| DECISION7 | 옮기기의 주체 | Control Plane 기동 작업이 대시보드에서 값을 받아 감싸고, 대조한 뒤에 대시보드에 지우기와 정의 바꾸기를 시킨다 | 작성자 | 감쌀 key 는 Control Plane 에만 있다. 대조 전에 지우지 않으려면 지우라는 신호도 Control Plane 이 내야 한다. 옮기지 못한 연결은 "다시 연결 필요" 로 두어 판정이 막으므로, 남은 파일과 옛 정의로 값이 나가지 않는다(스펙 DECISION18) |
| DECISION8 | 직접 입력 연결의 "다시 연결 필요" | 단추 연결의 `auth.reconnectRequired` 를 모든 연결에 쓴다 | 작성자 | 화면과 알림이 이미 있는 표시다. 새 상태 값을 만들지 않는다 |
| DECISION9 | 단추 연결의 갱신 주체(스펙 DECISION17) | 제공자 호출은 대시보드에 두고, refresh token 원본은 Control Plane 이 갖고 요청마다 넘긴다 | 작성자 | 제공자 주소는 대시보드에서 관리한다([ADR-20261120 / connector-oauth](../../../adr/ADR-20261120-connector-oauth.md)). 대시보드가 파일 없이 돌면 Hermes 쪽에 남는 것이 없다 |
| DECISION10 | 토큰 통로의 확인 | `k` 는 값 받기 뒤 2분 안에만 열고, 실행 밖 호출은 요청마다 5분짜리 `d` 표식을 쓴다 | 작성자 | access token 도 값이다(스펙 DECISION1). 실행 밖 호출이 `k` 를 열게 하면 15분마다 도는 사건 감지 때문에 통로가 거의 늘 열려 있다(독립 검토 2026-12-02). 통로 주소를 호출마다 바꾸면 자식을 매번 다시 띄워야 한다 |
| DECISION11 | 토큰 없이 도구 목록을 내지 못하는 원격 서버(가치투자 온톨로지) | 서버는 고치지 않는다. 값 없는 목록 요청이 거절되면 중계가 마지막 확인에서 받은 목록으로 답한다. 목록은 연결 줄의 새 칸 `relay_tools` 에 둔다 | 사용자 2026-12-02 | 서버를 토큰 없이 답하게 고치면 Claude Code 와 Codex 가 401 로 OAuth 로그인을 시작하는 흐름이 바뀌고 다른 저장소 작업이 PR3 앞에 놓인다. 값을 내주는 수준은 두 쪽이 같다. 도구가 바뀌면 "연결 다시 확인" 이 필요한 비용은 받아들인다. 스펙 DECISION23 의 "고친다" 를 원격 서버에 한해 이 처리로 바꾼다 |
| DECISION12 | PR1 의 나눔 | Hermes 묶음(PR1a)과 Control Plane(PR1b) 둘로 나눠 앞의 것을 먼저 배포한다 | 작성자 | plugin 은 한 배포 동안 옛 Control Plane 을 받는다(rule-66). 값은 PR1b 배포 때 한 번에 옮겨진다 |
| DECISION13 | 값 바꾸기의 반영 | 실행기가 값의 지문을 비교해 다음 호출에서 다시 띄운다. 로컬 바인딩은 재설치와 재시작 대기가 없다 | 작성자 | 정의에 리비전을 둘 까닭이 없어진다. 스펙 REQ10 의 "다음 실행부터 새 값" 을 더 빨리 지킨다 |
| DECISION14 | 원격 중계의 서명 비밀 | 서버 비밀값의 새 줄 `connector_relay_signing` | 작성자 | 단추 연결의 서명 비밀을 새로 만들 때 원격 정의를 다시 쓰지 않게 나눈다 |
| DECISION15 | 표식을 넣을 서버 | 대시보드가 이름 대응 파일에서 중계 정의 서버에만 `credential: true` 를 쓰고 fos-ctx 는 그 서버에만 넣는다. 실행기는 정의 모양으로 옛 동작과 중계 동작을 나눈다 | 작성자 | 옛 정의 서버에 넣으면 닫힌 스키마에서 Hermes 가 호출 전에 거절한다. 실행기가 모든 정의를 중계로 돌리면 PR1a 와 PR1b 사이에 옛 Control Plane 이 표식을 주지 않아 모든 도구가 실패한다(독립 검토 2026-12-02) |
| DECISION16 | 옮기기가 정의를 바꾼 바인딩 | 지금 재설치와 같이 재시작 대기로 두고 운영이 gateway 를 재시작한다 | 작성자 | 재시작 전에는 옛 프로세스가 돌아 표식을 받을 중계가 없다. 판정이 재시작 대기 바인딩을 이미 막으므로 새 상태를 만들지 않는다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION1, DECISION2, DECISION8, DECISION12, DECISION13, 이 설계 DECISION1, DECISION2, DECISION4 | architecture(security) | [ADR-20261202 / connector-secrets](../../../adr/ADR-20261202-connector-secrets.md). [ADR-20261103 / connector-vault-key](../../../../hermes/docs/adr/archive/ADR-20261103-connector-vault-key.md) 에 대체된 부분 줄을 단다 | 이 설계의 "값 보관", "값 표식", "실행기", 구현 뒤 `code-architecture.md` |
| 스펙 DECISION17, 이 설계 DECISION9, DECISION10 | architecture | 같은 ADR. [ADR-20261120 / connector-oauth](../../../adr/ADR-20261120-connector-oauth.md) 에 대체된 부분 줄을 단다 | 이 설계의 "PR2 단추 연결" |
| 이 설계의 PR3 구현 개정(카탈로그의 원격 주소와 헤더 틀) | architecture | [ADR-20261204 / connector-generic-connection](../../../../backend/docs/adr/ADR-20261204-connector-generic-connection.md) 에 카탈로그의 책임을 기록한다 | 이 설계의 "PR3 원격 중계", 대시보드 plugin README 의 "카탈로그 응답" |
| 이 설계 DECISION3, DECISION5 부터 DECISION8, DECISION12 부터 DECISION14 | architecture | 필요 없음. 기존 관례(서버 한 대 메모리, 저장한 로그인의 감싸기, 배포 순서)를 따르는 내부 선택이다 | 이 설계 |
