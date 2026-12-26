# Gmail 플러그인 ADR 목록

Gmail 플러그인 하나의 코드가 지키는 결정이다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

결론이 `-` 인 문서는 아직 [새 모양](../../../../docs/adr/INDEX.md#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 `scripts/docs/adr-old-form.json` 의 설명을 본다.

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-20261203 / gmail-filter-approval](ADR-20261203-gmail-filter-approval.md) | Gmail 필터와 기존 메일 일괄 변경은 승인 카드 없이 실행하고 작업 기록에 남긴다 | - | Accepted |
| [ADR-20261203 / gmail-mcp-server](ADR-20261203-gmail-mcp-server.md) | Gmail 플러그인은 자체 TypeScript MCP 서버를 쓴다 | - | Accepted |
| [ADR-20261203 / gmail-oauth-scopes](ADR-20261203-gmail-oauth-scopes.md) | Gmail OAuth 는 메일과 필터에 필요한 권한만 요청한다 | - | Accepted |
| [ADR-20261214 / gmail-trash-approval](ADR-20261214-gmail-trash-approval.md) | Gmail 메일은 승인 카드 없이 휴지통으로 옮기고 영구 삭제와 스팸 처리는 막는다 | - | Accepted |

## 보관

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-066](archive/ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md) | Gmail 커넥터는 직접 만든 MCP 서버와 `gmail.modify` scope 하나로 돌고 휴지통은 서버가 막는다 | - | Superseded |
| [ADR-084](archive/ADR-084-gmail-typescript-filters.md) | Gmail 커넥터는 TypeScript 묶음 파일로 실행하고 필터 권한을 따로 받는다 | - | Superseded |
| [ADR-20261203 / gmail-mail-deletion](archive/ADR-20261203-gmail-mail-deletion.md) | Gmail 서버는 휴지통과 영구 삭제를 막는다 | - | Superseded |

<!-- adr-list end -->
