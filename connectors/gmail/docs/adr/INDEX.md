# Gmail 플러그인 ADR 목록

Gmail 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-066](ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md) | Gmail 커넥터는 직접 만든 MCP 서버와 `gmail.modify` scope 하나로 돌고 휴지통은 서버가 막는다 | Accepted. 서버와 scope 는 ADR-084 로 부분 대체했다 |
| [ADR-084](ADR-084-gmail-typescript-filters.md) | Gmail 커넥터는 TypeScript 묶음 파일로 실행하고 필터 권한을 따로 받는다 | Accepted. ADR-066 의 서버와 단일 scope 를 대체한다. 실행 파일 커밋과 대조 검사는 [ADR-20261011 / connector-source-build](../../../../hermes/docs/adr/ADR-20261011-connector-source-build.md) 가 대체한다 |
