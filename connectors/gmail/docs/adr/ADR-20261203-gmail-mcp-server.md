## ADR-20261203 / gmail-mcp-server: Gmail 플러그인은 자체 TypeScript MCP 서버를 쓴다

- **Date**: 2026-12-03
- **status**: `accepted`
- **decision-type**: `architecture`
- 이전 기록: [ADR-066](archive/ADR-066-gmail-커넥터는-직접-만든-mcp-서버와-gmail-modify-scope-하나로-돌고-휴지통은-서버가-막는다.md), [ADR-084](archive/ADR-084-gmail-typescript-filters.md)

### 결정

이 저장소가 Gmail MCP 서버의 도구와 인자, Gmail REST API 호출을 직접 구현한다. 서버 원본은 TypeScript 로 쓰고 Bun 에서 stdio 로 실행한다. JavaScript 실행 파일의 빌드와 배포는 [ADR-20261011 / connector-source-build](../../../../hermes/docs/adr/ADR-20261011-connector-source-build.md) 를 따른다.

### 이유와 결과

외부 서버에 도구 구성을 맡기면 보내기와 답장을 별도 도구로 승인받거나, 토큰을 플러그인 연결 계약대로 받는 방식을 맞춰야 한다. 초기 조사에서 검토한 서버들은 토큰 파일과 자체 로그인에 기대거나, 플러그인이 열지 않기로 한 삭제와 전달 설정 도구까지 제공했다.

자체 서버를 쓰면 받는 사람, 제목, 본문을 도구 인자로 받아 승인 카드에 보여 준 값을 실행에 쓸 수 있다. 대신 Gmail API 호환성과 도구 계약을 이 저장소가 유지하고 Gmail HTTP 대역으로 검증한다. 실행할 때 패키지를 내려받는 방식은 설치 환경과 네트워크에 따라 동작이 달라져 기각했다.

현재 원본은 [서버 진입점](../../src/server.ts), [공용 빌드 스크립트](../../../plugin-build.ts), [플러그인 선언](../../assistant.json) 에 있다.
