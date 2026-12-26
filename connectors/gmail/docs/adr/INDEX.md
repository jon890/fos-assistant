# Gmail 플러그인 ADR 목록

Gmail 플러그인 하나의 코드가 지키는 결정이다.
여러 모듈과 플러그인에 걸친 결정과 둘 곳, 작성 규칙은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

## 결정 목록

| 식별자 | 제목 | 상태 |
| --- | --- | --- |
| [ADR-20261203 / gmail-filter-approval](ADR-20261203-gmail-filter-approval.md) | Gmail 필터와 기존 메일 일괄 변경은 승인 카드 없이 실행하고 작업 기록에 남긴다 | Accepted |
| [ADR-20261203 / gmail-mcp-server](ADR-20261203-gmail-mcp-server.md) | Gmail 플러그인은 자체 TypeScript MCP 서버를 쓴다 | Accepted |
| [ADR-20261203 / gmail-oauth-scopes](ADR-20261203-gmail-oauth-scopes.md) | Gmail OAuth 는 메일과 필터에 필요한 권한만 요청한다 | Accepted |
| [ADR-20261214 / gmail-trash-approval](ADR-20261214-gmail-trash-approval.md) | Gmail 메일은 승인 카드 없이 휴지통으로 옮기고 영구 삭제와 스팸 처리는 막는다 | Accepted |
