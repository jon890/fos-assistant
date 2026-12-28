# MCP 와 토큰

상태: 구현됨

Hermes 가 Control Plane MCP 를 부를 때 토큰으로 profile 을 증명하고 요청자를 정하는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/mcp/`, `hermes/plugins/fos-ctx/`

Control Plane 이 Hermes 에 여는 도구는 MCP 서버 하나에 모인다. 관리자가 profile 에 묶어 발급한 토큰은 어느 profile 의 요청인지만 증명하고, 사용자는 fos-ctx plugin 이 서명한 `_fos_ctx` 로 찾은 origin 실행에서 정한다.
토큰과 서명, 요청자 판정, 하위 에이전트 등록, 도구 목록과 도구마다의 계약은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 요청자 판정: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCallerResolver.java`
- MCP 서버와 도구 목록: `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/server/presentation/McpSdkServer.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java`
- Hermes 쪽 서명과 session 등록: [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md)
- 결정: [ADR-032](../../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md), [ADR-037](../../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)
