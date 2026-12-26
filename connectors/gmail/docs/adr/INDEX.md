# Gmail 플러그인 ADR 목록

Gmail 플러그인 하나의 코드가 지키는 결정이다.
무엇을 ADR 로 두는지와 문서의 모양, 둘 곳은 [`docs/adr/INDEX.md`](../../../../docs/adr/INDEX.md) 가 갖는다.

<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->

## 결정 목록

| 식별자 | 제목 | 결론 | 상태 |
| --- | --- | --- | --- |
| [ADR-20261203 / gmail-mcp-server](ADR-20261203-gmail-mcp-server.md) | Gmail 도구 서버는 남의 것을 쓰지 않고 직접 만든다 | Gmail 플러그인의 도구와 인자, Gmail API 호출을 이 저장소가 직접 구현한다. | Accepted |
| [ADR-20261203 / gmail-oauth-scopes](ADR-20261203-gmail-oauth-scopes.md) | Gmail 연결은 메일과 필터에 필요한 권한 둘만 요청한다 | `gmail.modify` 와 `gmail.settings.basic` 만 요청한다. | Accepted |

<!-- adr-list end -->
