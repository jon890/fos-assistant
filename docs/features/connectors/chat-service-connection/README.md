# 대화로 하는 서비스 연결과 브라우저 카드

상태: 일부 구현

covers: `docs/features/connectors/chat-service-connection/spec.md`

"○○ 연결해 줘" 한마디로 대화 안에서 서비스 연결을 끝내고, 비서가 "내 브라우저" 로 일하는 모습을 대화의 카드와 상태 줄로 보이는 기능이다.
연결 카드, 브라우저 카드, 상태 줄의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

지금은 브라우저 준비와 답 안 브라우저 카드, 상태 줄, 대화의 사이트 연결, 플러그인 연결 칸 카드, 저장한 로그인 꺼내기 기록, 연결한 플러그인과 저장한 로그인을 한 목록에서 보고 끊는 연결 화면이 켜졌다. 범위는 흐름 문서의 [요구](flow.md#요구) 가 갖는다.
간편인증 카드도 켜졌다. 대화의 간편인증 카드와 연결 화면의 "○○ 간편인증" 줄이 있다([설계](design.md) 의 "PR8 간편인증 카드"). 실제 간편인증 사이트에서의 동작은 배포 뒤 사람 계정으로 확인한다.

처음 볼 곳은 이렇다.

- 연결 도구와 판정: `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpServiceConnectTool.java`, `ServiceConnects`, `CatalogSiteOwners`, `BrowserOwnedSites`
- 연결 칸 카드: `HandoffConnections`, `HandoffButtons`
- 간편인증 카드: `SimpleAuths`, `McpBrowserSimpleAuthRequestTool`, 화면은 `web/src/components/chat/simple-auth-card.tsx`
- 브라우저 카드의 탭과 그림: `BrowserRunTabs`, `BrowserRunFrames`, 화면은 `web/src/components/chat/request-card.tsx`
- 상태 줄 판정: `web/src/lib/status-line.ts`
- 지금의 연결 화면은 [플러그인 연결](../connector/flow.md), 대화 안 로그인은 [로그인 정보 보관과 대화 안 로그인](../../browser/in-chat-login/README.md), 에이전트의 브라우저 조작은 [에이전트의 내 브라우저 조작](../../browser/agent-browser/README.md) 이 갖는다.
- 여러 기능을 거치는 여정은 [API 나 플러그인으로 안 되는 일을 내 브라우저로 끝내기까지](../../../flows/browser-fallback.md) 와 [로그인과 인증이 이어지기까지](../../../flows/login-auth.md) 가 한 장으로 보인다.
