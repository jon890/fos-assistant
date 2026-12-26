# 대화로 하는 서비스 연결과 브라우저 카드

상태: 구현됨

covers: `docs/features/connectors/chat-service-connection/spec.md`

"○○ 연결해 줘" 한마디로 대화 안에서 서비스 연결을 끝내고, 비서가 "내 브라우저" 로 일하는 모습을 대화의 카드와 상태 줄로 보이는 기능이다.
연결 카드, 브라우저 카드, 상태 줄의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

스펙의 PR1 부터 PR8 까지 모두 머지됐다. 브라우저 준비와 답 안 브라우저 카드, 상태 줄, 대화의 사이트 연결, 플러그인 연결 칸 카드, 연결한 플러그인과 저장한 로그인을 한 목록에서 보고 끊는 연결 화면, 남은 사이트 목록 제거, 화면 조작의 바로 실행과 작업 기록, 간편인증 카드와 본인 정보 저장이 켜졌다. 범위는 흐름 문서의 [요구](flow.md#요구) 가 갖는다.

배포 뒤 사람 계정으로 확인할 것이 남았다. 실제 사이트 로그인과 저장(스펙 REQ1, REQ8), Gmail 의 실제 Google 단추 연결(REQ5), 저장한 로그인을 끊은 뒤 실제 쿠키가 지워지는지(REQ4), 실제 간편인증 사이트에서의 카드와 다시 쓰기(REQ16, REQ17)다.

처음 볼 곳은 이렇다.

- 연결 도구와 판정: `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpServiceConnectTool.java`, `ServiceConnects`, `CatalogSiteOwners`, `BrowserOwnedSites`
- 연결 칸 카드: `HandoffConnections`, `HandoffButtons`
- 간편인증 카드: `SimpleAuths`, `McpBrowserSimpleAuthRequestTool`, 화면은 `web/src/components/chat/simple-auth-card.tsx`
- 브라우저 카드의 탭과 그림: `BrowserRunTabs`, `BrowserRunFrames`, 화면은 `web/src/components/chat/request-card.tsx`
- 상태 줄 판정: `web/src/lib/status-line.ts`
- 지금의 연결 화면은 [플러그인 연결](../connector/flow.md), 대화 안 로그인은 [로그인 정보 보관과 대화 안 로그인](../../browser/in-chat-login/README.md), 에이전트의 브라우저 조작은 [에이전트의 내 브라우저 조작](../../browser/agent-browser/README.md) 이 갖는다.
- 여러 기능을 거치는 여정은 [API 나 플러그인으로 안 되는 일을 내 브라우저로 끝내기까지](../../../flows/browser-fallback.md) 와 [로그인과 인증이 이어지기까지](../../../flows/login-auth.md) 가 한 장으로 보인다.

## 정한 규칙

| 규칙 | 까닭 | 정한 날 |
| --- | --- | --- |
| 서비스 전체를 공식 길로 맡는 플러그인만 "맡는 사이트"(`owned_sites`)를 선언한다 | 일부 기능만 있는 플러그인이 사이트를 맡으면 나머지 화면을 브라우저로도 열 수 없다 | 2026-12-03 |
| 맡는 사이트를 연결할 때는 브라우저를 열지 않고 그 플러그인의 연결 화면으로 보낸다 | 같은 서비스에 로그인이 둘 생기지 않게 한다 | 2026-12-03 |
| 등록 도메인 전체가 아니라 적은 호스트와 그 아래만 맡는다 | Gmail 이 `google.com` 을 맡으면 플러그인이 없는 Google 서비스까지 막힌다 | 2026-12-03 |
| "내 브라우저" 를 쓰는 플러그인은 사이트를 맡지 않는다 | 비서의 브라우저 도구가 그 사이트를 못 쓰게 된다 | 2026-12-03 |
| 플러그인 목록을 읽지 못하면 사이트를 열지 않는다 | 어느 플러그인이 맡는지 알 수 없다 | 2026-12-03 |

선언의 모양과 겹쳤을 때의 처리는 [플러그인 만들기](../../../../connectors/README.md) 의 `owned_sites` 줄이 갖는다.
