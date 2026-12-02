# 대화로 하는 서비스 연결과 브라우저 카드

상태: 설계까지

「○○ 연결해 줘」 한마디로 대화 안에서 서비스 연결을 끝내고, 비서가 「내 브라우저」 로 일하는 모습을 대화의 카드와 상태 줄로 보이는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)이 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `docs/features/connectors/chat-service-connection/spec.md`

## 요구

브라우저 준비와 답 안 브라우저 카드, 상태 줄, 카드 틀과 이름 없애기(스펙 REQ9, REQ10, REQ11, REQ13)를 구현했다. 내 브라우저 설정에서 비서의 사용을 끌 수 있으며, 설정을 켜 둔 사용자의 브라우저는 허용된 실행에서 필요할 때 만들어 켠다. 서비스 연결 카드는 이후 단계다. 지금의 연결 화면은 [플러그인 연결](../connector/README.md) 의 「화면」, 대화 안 로그인은 [로그인 정보 보관과 대화 안 로그인](../../browser/in-chat-login/README.md), 에이전트의 브라우저 조작은 [에이전트의 내 브라우저 조작](../../browser/agent-browser/README.md) 이 갖는다.

## 브라우저 카드

비서가 「내 브라우저」 도구(`browser_tabs`, `browser_page_read`, `browser_page_screenshot`, `browser_tab_open`, `browser_tab_close`, `browser_page_act`, `browser_page_click`)나 브라우저를 쓰는 플러그인 도구(카탈로그 `ownerBrowser`)를 한 번이라도 쓴 답에는 답 안에 브라우저 카드가 낀다. 카드의 머리는 다룬 사이트나 서비스 이름과 상태 한 줄이다.

| 상태 | 조건 | 카드 |
| --- | --- | --- |
| 일하는 중 | 그 답의 실행이 돌거나, 그 답이 띄운 화면 조작(`browser_page_act`)이나 브라우저를 쓰는 플러그인 도구의 승인 줄이 실행 중이다 | 마지막 도구로 고른 한 줄(「화면을 읽고 있어요」, 「화면에 입력하고 있어요」, 「탭을 다루고 있어요」)과 그림 |
| 사람을 기다리는 중 | 실행이 끝났고 그 트리가 띄운 넘기기나 승인 대기 줄이 열려 있다 | 그림 |
| 끝났어요 | 그 밖 | 다룬 사이트나 서비스 이름만. 그림 자리와 누르기가 없다 |

- 끝난 카드의 사이트 이름은 답의 작업 과정 요약(`activity.uses[].site`)에서 읽는다. 「내 브라우저」 도구의 끝 사건이 적은 사이트다.
- 그림과 탭은 카드가 화면에 보이고 끝나지 않았을 때만 2초마다 받는다. 끝나면 버린다. 그림 자리의 높이는 그림이 있든 없든 같다.
- 카드를 누르면 그 탭을 카드 자리(1024px 보다 좁으면 전체 화면)에 원격 화면으로 연다. 보기 전용 띠와 「직접 할게요」 는 함께 보기 그대로다.
- 넘기기 응답의 `originExecutionId` 와 승인 응답의 `rootExecutionId` 는 그 카드를 띄운 실행 트리의 루트 번호다. 웹은 이 번호를 답의 실행 번호와 맞춘다.

**실행이 다룬 마지막 탭.** Control Plane 이 루트 실행마다 탭 하나를 JVM 메모리(`BrowserRunTabs`)에 둔다.

- 브라우저 도구의 읽기, 사진, 화면 조작, 탭 열기, 누르기가 다룬 탭을 그 호출의 루트 실행으로 적는다. 맡긴 하위 실행도 루트로 적는다.
- 플러그인이 중계로 탭에 붙으면 루트 후보를 모은다. 그 사용자의 도는 실행 가운데 마지막 도구가 브라우저를 쓰는 플러그인 도구나 다리 도구(`tool_call`)인 실행, 답이 끝난 뒤 승인해 실행 중인 브라우저 플러그인 승인 줄이 후보다. 루트가 하나일 때만 적고 둘 이상이면 적지 않는다.
- turn 이 닫히면 끝난 것으로 적고, 읽을 때 그 트리에 열린 사람 카드(승인 대기나 승인 뒤 실행 중인 줄, 닫히지 않은 넘기기)가 없으면 지운다. turn 을 닫는 스레드에서는 데이터베이스를 읽지 않는다. 열린 카드 때문에 남긴 끝난 루트는 새 탭으로 바꿀 수 있고, 지운 루트는 다시 적지 않는다. Control Plane 이 다시 뜨면 모두 사라지고 카드는 그림 없이 보인다.

**그림 API.** 둘 다 대화의 주인이고 그 실행이 그 대화의 것일 때만 답하고, 아니면 대화가 없는 것과 같은 404 다. `Cache-Control: no-store` 다.

| 요청 | 하는 일 |
| --- | --- |
| `GET /api/v1/chat/conversations/{c}/executions/{e}/browser-card` | `{tabId, site, live}`. 항목이 없으면 탭과 사이트가 비고 `live` 가 거짓이다 |
| `GET /api/v1/chat/conversations/{c}/executions/{e}/browser-frame` | 그 탭의 보이는 영역을 JPEG(폭 480, 품질 60)로 찍어 준다. 저장하지 않고 로그에 남기지 않는다. 항목이 없거나 브라우저가 꺼져 있으면 켜지 않고 204 다 |

이 그림은 주인이 자기 브라우저를 보는 것이라 화면 사진 도구의 칸 규칙을 적용하지 않는다. 모델과 실행 기록에는 가지 않는다.

## 상태 줄

기본 대화의 넓은 화면 머리 줄과 휴대폰 위 막대 가운데(앱 이름 대신)에 보이고, 브라우저 도구를 쓰지 않은 답에는 없다. 보고 있는 대화의 마지막 답만 본다. 위 행이 먼저다. 누르면 그 답의 브라우저 카드로 옮긴다.

| 상태 줄 | 조건 |
| --- | --- |
| 「로그인을 기다리는 중」 | 그 답의 로그인 넘기기가 열려 있다 |
| 「승인을 기다리는 중」 | 그 답의 승인 대기 줄이 있다 |
| 「직접 해 주실 일을 기다리는 중」 | 그 밖의 넘기기가 열려 있다 |
| 「화면에 입력하는 중」 | 그 답이 띄운 화면 조작(`browser_page_act`) 승인 줄이 실행 중이다 |
| 「웹 둘러보는 중」 | 실행이 돌고 그 답이 브라우저 도구를 썼다. 도구 사이에도 남는다 |

판정은 `web/src/lib/status-line.ts` 가 갖는다. `web/test/node/status-line.test.ts`, `web/test/browser/browser-card.spec.ts`, `web/test/browser/conversation-header.spec.ts`, `backend/src/test/java/com/bifos/assistant/browser/runcard/application/BrowserRunTabsTest.java`, `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/BrowserFrameControllerTest.java` 가 지킨다.
