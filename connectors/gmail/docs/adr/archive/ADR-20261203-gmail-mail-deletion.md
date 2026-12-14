## ADR-20261203 / gmail-mail-deletion: Gmail 서버는 휴지통과 영구 삭제를 막는다

- **Date**: 2026-12-03
- **status**: `superseded`
- **decision-type**: `domain-policy`

**전체 대체** (2026-12-14). 휴지통 이동과 되살리기를 매번 승인으로 연 현행 결정은 [ADR-20261214 / gmail-trash-approval](../ADR-20261214-gmail-trash-approval.md) 가 갖는다.

- 이전 기록: [ADR-066](ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md), [ADR-084](ADR-084-gmail-typescript-filters.md)

### 결정

Gmail MCP 서버는 메일의 휴지통 이동, 복원, 영구 삭제 도구를 제공하지 않는다. 메일 한 통의 라벨 변경, 필터, 기존 메일 일괄 변경에서도 `TRASH` 와 `SPAM` 을 붙이거나 떼려는 요청을 거절한다. 입력값과 라벨 이름을 실제 ID 로 바꾼 결과를 모두 검사한다.

### 이유와 결과

보관과 읽음 처리에 필요한 `gmail.modify` 로 휴지통 이동도 할 수 있다. 읽기와 초안만 허용하는 권한으로 좁히면 보관과 읽음 처리도 막힌다. 따라서 승인으로 열 수 있는 동작의 범위를 MCP 서버가 제한한다. 기본 OAuth 연결에는 영구 삭제에 필요한 전체 메일 권한도 요청하지 않는다. 서버 밖에서 토큰으로 Gmail API 를 직접 호출하면 토큰에 부여된 권한이 적용된다.

현재 원본은 [라벨 검사](../../../src/label-tools.ts), [필터와 일괄 변경](../../../src/filter-tools.ts), [Gmail API 클라이언트](../../../src/gmail-client.ts) 에 있다. [메일 도구 테스트](../../../tests/gmail.test.ts) 와 [필터 테스트](../../../tests/filters.test.ts) 는 막힌 라벨로 메일이 바뀌지 않는지 확인한다.
