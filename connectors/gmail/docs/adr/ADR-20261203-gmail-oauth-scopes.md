## ADR-20261203 / gmail-oauth-scopes: Gmail OAuth 는 메일과 필터에 필요한 권한만 요청한다

- **Date**: 2026-12-03
- **status**: `accepted`
- **decision-type**: `domain-policy`
- 이전 기록: [ADR-066](archive/ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md), [ADR-084](archive/ADR-084-gmail-typescript-filters.md)

### 결정

메일과 라벨은 `gmail.modify`, 필터는 `gmail.settings.basic` 권한으로 다룬다. 단추 연결과 직접 연결용 토큰 발급 모두 두 권한을 요청한다. 전달 주소와 계정 밖 공유 설정을 다루는 권한과 전체 메일 권한은 요청하지 않는다. 필터에서 자동 전달을 설정하려는 요청도 서버가 거절한다.

### 이유와 결과

보관과 읽음 처리에는 메일 변경 권한이 필요하고, 자동 분류에는 필터 설정 권한이 따로 필요하다. 더 넓은 권한을 받으면 플러그인이 제공하지 않는 삭제나 공유 설정까지 토큰에 열리므로 기각했다. 예전 메일 권한으로 연결한 사용자는 메일 도구를 계속 쓸 수 있다. 필터 API 가 403 을 돌려주면 서버가 다시 연결할 수 있도록 별도 오류를 알린다.

현재 원본은 [OAuth 선언](../../assistant.json), [토큰 발급 도구](../../scripts/get_refresh_token.ts), [필터 도구](../../src/filter-tools.ts) 에 있다.
