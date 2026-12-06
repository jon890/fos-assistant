# 에이전트의 내 브라우저 조작

상태: 구현됨

사용자가 로그인한 「내 브라우저」 에서 에이전트가 탭을 정리하고 화면을 읽으며, 승인받은 화면에서 양식과 글 초안을 채우는 기능이다. 요구와 결정은 [스펙](spec.md), 모듈 경계와 단계별 설계는 [설계](design.md), 결정의 근거는 [ADR-20261128 / agent-browser](../../../adr/ADR-20261128-agent-browser.md) 가 갖는다. 플러그인이 화면 탐색을 이 도구에 넘기고 안전 경계만 맡는 방향은 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 가 갖는다.

covers: `docs/features/browser/agent-browser/spec.md`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTabRequests.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRunners.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java`, `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java`, `backend/core/src/main/java/com/bifos/assistant/browser/domain/BlockedSites.java`, `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserSiteBlocks.java`, `backend/core/src/main/java/com/bifos/assistant/runtime/application/BrowserToolSites.java`, `backend/core/src/main/resources/browser/page-read.js`

구현 순서는 스펙의 DECISION12 가 정한다. 이 파일은 지금 동작하는 것만 적는다.

## 켜기 스위치

- 처음부터 켜져 있다. 사용자가 「내 브라우저」(`/browser`)의 스위치를 끄면 브라우저를 지운 뒤에도 그 값이 남는다.
- 관리자는 「브라우저」(`/admin/browsers`)의 「에이전트의 브라우저 조작 허용」 으로 그룹 전체를 끈다. 끄면 사용자가 켜 둔 값은 남지만 쓰지 않는다.
- 두 스위치가 모두 켜져야 도구가 탭을 본다. 승인한 동작도 실행 직전에 다시 판정해, 그 사이 껐으면 실행하지 않는다.

브라우저 도구를 부르면 브라우저가 없을 때 만들고, 꺼져 있으면 켠다. 먼저 살펴보기와 매일 깨우기 트리는 이미 켜진 브라우저만 쓴다. 사용자나 관리자가 스위치를 껐거나 동시에 켤 수 있는 브라우저 수가 차면, 같은 실행에서 까닭마다 알림 줄을 한 번 남긴다.

## 도구

화면 안의 쓰기는 `browser_page_act`로 바로 실행한다. 쓰기가 아닌 누르기는 읽기 식이 요소의 성질로만 정한다. 다른 문서로 가는 `http`, `https` 링크와 펼치기 단추(`aria-expanded`), `<summary>` 만 쓰기가 아니다. 켜고 끄는 요소, 눌림 표시 단추, 선택지와 탭 모양, 사람 몫 요소, 꺼진 요소, 양식 제출 단추, 정할 수 없는 누르기는 쓰기다. 판정과 근거는 [원티드·LinkedIn 프로필 반영 설계](../profile-browser-sync/design.md) 의 쓰기 판정 절에 있다.

| 도구 | 하는 일 |
| --- | --- |
| `browser_tabs` | 요청자 브라우저의 탭 목록(번호, 제목, 주소)이다. 에이전트가 쥔 탭과 사람에게 넘긴 카드가 지키는 탭은 빠진다. 구매를 이어 가도록 그 대화와 하위 작업에 넘긴 탭은 목록에 남는다. 시작이 허용되지 않는 트리에서 꺼져 있으면 `browser_stopped` 와 빈 목록이다 |
| `browser_page_read` | 탭 하나의 보이는 글과 누를 수 있는 요소(번호, 종류, 이름)를 읽는다. 화면을 바꾸지 않고 입력 칸의 값은 읽지 않는다. 비밀번호·인증 칸과 결제·게시·전송·삭제처럼 보이는 단추에는 「사람만 할 요소」 표시가, 쓰기가 아닌 누르기에는 `free_click` 이 붙는다. 체크 칸과 스위치는 켜짐 상태(`checked`, 정할 수 없으면 없음)를, 고르기 칸은 고른 선택지 이름(`selected`)과 선택지 이름(`options`, 칸 하나 100개, 화면 400개까지)을 함께 돌려준다. 링크의 목적지는 모델에 주지 않는다. 읽는 사이 다른 페이지로 가면 읽은 것을 버린다 |
| `browser_page_screenshot` | 탭 하나의 보이는 영역을 JPEG 사진으로 본다. 읽기와 같은 탭만 찍고 화면을 바꾸지 않는다. 인증번호나 카드 칸에 값이 보이거나 그룹에서 막은 화면이 끼워져 있으면 찍지 않는다. 찍는 사이 다른 페이지로 가면 사진을 버린다. 사진은 Control Plane 이 저장하지 않는다 |
| `browser_page_click` | `free_click` 요소 하나를 카드 없이 누른다. 링크는 요소를 누르지 않고 읽을 때의 목적지로 `Page.navigate` 해 페이지의 클릭 처리가 돌지 않는다. 펼치기 단추와 `<summary>` 는 같은 호출 안에서 종류, 이름, `free_click` 을 다시 보고 누른다. 쓰기일 수 있는 요소는 누르지 않고 `write_required` 로 `browser_page_act` 를 안내한다. 결과에 새 화면은 없다 |
| `browser_tab_close` | 탭을 카드 없이 바로 닫고 닫은 수와 건너뛴 수를 돌려준다. 번호 하나라도 지금 목록에 없으면 아무것도 닫지 않는다. 다른 작업이 쥔 탭, 사람에게 넘긴 카드가 지키는 탭, 구매를 이어 가는 탭은 닫지 않는다 |
| `browser_page_act` | 한 화면에서 할 누르기, 글자 넣기, 선택지 고르기를 차례대로 실행한다. 단계마다 같은 문서인지 확인하고 대상 요소를 다시 찾는다. 첫 화면에서 이름이 겹쳤던 대상은 요소 목록이 그대로일 때만 다룬다. 켜짐 상태가 바뀌면 멈춘다. 돈이 걸린 마지막 단추는 사람에게 넘긴다 |
| `browser_tab_open` | 새 탭을 카드 없이 바로 열고 새 탭 번호를 돌려준다. `http`, `https` 의 공개 웹 주소만 받고 내부 주소(숫자 꼴은 네 마디 십진 표기만)와 막는 사이트는 거절한다. 꺼진 브라우저는 켜고 열되, 먼저 살펴보기에서는 켜지 않는다 |

- 브라우저는 늘 요청자의 것이다. 도구는 사용자나 브라우저를 인자로 받지 않는다.
- 사용자의 브라우저는 하나라 위 도구는 쓰기 전에 브라우저 차례를 청한다. 다른 일이 쓰는 중이면 `not_your_turn` 으로 끝난다. 맡긴 하위 작업은 지금 단계에서 멈췄다가 차례가 오면 이어 가고, 그 밖의 실행은 `browser_turn_wait`(20초까지 기다리고 차례가 오지 않으면 앞에 선 수를 준다)를 되풀이한 뒤 같은 호출을 다시 한다. 도구 줄에는 `브라우저 차례를 기다렸어요 · 앞에 N건` 이 보인다. 줄과 놓는 때는 [큰 작업 카드 설계](../../agent/multi-task-card/design.md)의 "브라우저 차례(PR3)" 가 갖는다.
- 탭의 렌더러가 죽으면(브라우저 컨테이너의 메모리 한도에 걸린 종료가 흔하다) Chrome 은 그 탭의 명령에 새로 고치기 전까지 답하지 않는다. 읽기, 사진, 누르기, 조작은 명령 시간 초과(10초)를 기다리지 않고 `tab_crashed` 로 끝나고, 모델은 그 탭을 닫은 뒤 같은 주소를 새 탭으로 연다. 붙을 때 먼저 `Inspector.enable` 을 보내 이미 죽은 탭도 바로 알아본다(2026-12-05 로컬 Chrome 으로 확인). 실패 로그에는 멈춘 CDP 명령 이름과 원인 종류(`timeout`, `closed`, `crashed`, `connect`)만 남는다(`CdpFailure`).
- 글자 넣기의 줄바꿈은 칸마다 다르다. 편집기는 조각 사이에 키 사건 없이 문단 나눔(`insertParagraph`)을 넣어 Enter 로 보내는 편집기도 보내지 않고, 나누는 사이 편집기 글이 비면 남은 글을 넣지 않고 멈춘다. 여러 줄 칸은 글 그대로 넣고, 한 줄 입력 칸의 줄바꿈은 카드 없이 거절한다.
- 사람이 연 대화의 흐름에서 띄운 화면 조작 카드를 승인하면 결과 글이 알림 줄로 남고, 자동 turn 이 열려 에이전트가 결과를 받아 이어 간다. 그 카드를 승인할 때 대화의 자동 turn 수를 0 으로 돌려, 카드가 열 장을 넘어도 이어 간다. 먼저 살펴보기, 매일 깨우기, 예약 작업이 띄운 카드, 거절과 만료, 사람 몫 단추 앞에서 넘긴 카드, 사람이 쥐었거나 「직접 할게요」 로 가져간 결과는 알림 줄만 남는다. 깨우기 설정(`assistant.delegation-wake.enabled`)을 꺼도 알림 줄만 남는다([ADR-20261201 / browser-approval-wake](../../../../backend/docs/adr/ADR-20261201-browser-approval-wake.md)).
- 결과 글에는 한 조작 수만 있고 화면 글과 넣은 글은 없다. 실패는 까닭마다 오류 코드(`screen_changed`, `browser_stopped`, `unknown_tab`, `blocked_site`, `switched_off`, `human_held`, `taken_over`, `editor_cleared`)를 적고, 이어 간 에이전트는 그 코드로 다시 읽을지 사용자에게 물을지 정한다. 다른 에이전트가 띄운 카드의 결과는 대화의 에이전트가 받고, 모델 입력의 요청한 에이전트 이름을 보고 그 에이전트에게 이어 맡긴다. 판정과 모델 입력은 [원티드·LinkedIn 프로필 반영 설계](../profile-browser-sync/design.md) 의 「두 번째 PR 승인한 카드로 이어 가기」 가 갖는다.
- **구매 탭 허락**: 승인한 주문서 채우기가 claim 뒤 상품 탭을 에이전트에게 넘기면, 그 승인 줄이 에이전트를 기다리는 동안 그 대화와 하위 작업의 `browser_tabs`, `browser_page_read`, `browser_page_screenshot` 에 그 탭이 남고, 그 탭의 `browser_page_act` 는 카드 없이 바로 돌고 결과에 `grant: "purchase"` 가 붙는다. 다른 대화와 다른 하위 작업에는 빠지고 닫지도 못한다. 탭이 없거나 번호가 바뀌면 같은 상품 주소로 새 탭을 여는 것은 이 허락 밖이라 승인 카드를 띄운다. 허락은 저장하지 않고 호출마다 승인 줄을 읽는다. 탭 주소가 승인한 상품 주소(조회 글을 뗀 주소)일 때만이고, 고르기 칸은 승인한 옵션 글을 품은 선택지만, 글자 넣기는 승인한 수량 글만 받는다. 플러그인이 선언한 피할 이름(예: 장바구니)의 단추와 결제가 아닌 사람 몫 단추는 거절하고, 결제 사람 몫 단추("구매하기", "바로구매")는 마지막 단계일 때만 누른다. 비밀 칸에는 넣지 않는다. 주문서 주소에서는 어떤 조작도 거절하고 `approval_resume` 을 부르게 한다. 실행 직전 그 탭의 주소가 판정 때와 다르면 하지 않는다. 다른 탭, 다른 상품 주소, 승인 줄이 끝났거나 사람에게 넘긴 동안은 지금처럼 카드를 띄운다([구매 흐름 설계](../../connectors/purchase-flow/design.md) "PR1 구매 탭 허락").
- 「직접 할게요」 로 사람이 쥔 동안은 승인해도 실행하지 않는다.
- 은행과 카드, 간편결제, 계정 화면을 포함해 공개 웹 주소는 기본으로 열고 읽을 수 있다. 돈이 오가거나 계정 정보 또는 본인 인증을 바꾸는 화면에서 누르거나 입력하기 전에는 무엇을 왜 할지 사용자에게 설명하고 기존 화면 조작 카드로 승인받는다. 결제 단추는 정해진 결제 승인 절차 없이 누르지 않는다. 읽기만 할 때는 승인 없이 한다.
- 관리자는 "브라우저"(`/admin/browsers`)의 "에이전트가 보지 않는 사이트" 에서 그룹의 막는 사이트를 더하고 지운다. 설정한 사이트와 그 아래 호스트의 탭은 목록에서 빼고 열기, 읽기, 사진, 닫기, 조작을 막는다. 처음에는 목록이 비어 있다. 목록을 읽지 못하면 모든 사이트를 막는다.
- 먼저 살펴보기는 쓰기 설정과 관계없이 브라우저 도구(`McpBrowserTabCalls.NAMES`)를 받는다. 탭 열기, 닫기와 쓰기가 아닌 누르기는 사람 없이 하되 꺼진 브라우저는 켜지 않는다. 쓰기 단계는 카드로만 한다. 카드는 기본 대화 흐름 맨 아래에 남아 사람이 볼 때까지 아무것도 하지 않는다. 사건 살펴보기와 아침 브리핑은 fos-ctx 의 안전 목록이 브라우저 도구를 막는다.
- 실행 기록과 관리자 원문 보기에는 브라우저 도구의 인자와 결과를 남기지 않는다. 도구 줄과 실행 기록에는 그 호출이 다룬 사이트 이름(호스트)만 보인다. 전체 주소, 화면 글, 넣은 글, 사진은 남지 않는다.

바뀔 예정: 관리자 차단 목록을 없애 어느 사이트든 같은 규칙으로 다루 계획이다. 공식 플러그인이 맡는 사이트(Gmail, 토스증권)는 브라우저 도구가 열거나 읽지 않고 그 플러그인으로 보낸다. 내부 주소를 열지 않는 것과 비밀번호, 인증번호, 카드 번호 칸에 넣지 않는 것은 그대로다([대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) REQ3, REQ7, DECISION65, DECISION66, DECISION68, 사용자 2026-12-01. 구조는 [설계](../../connectors/chat-service-connection/design.md) 의 "PR2 맡는 사이트"). 아직 구현하지 않았다.

## 사람 몫 자동 멈춤

서버가 배포하는 [금융 사이트 목록](../../../../backend/core/src/main/resources/browser/financial-domains.json)의 도메인과 그 하위 도메인에서는 양식 제출과 확인 버튼을 항상 사람에게 넘긴다. 주문 확인 창의 버튼 이름이 "확인"이나 "예"여도 적용한다. 다른 사이트에서는 돈이 걸린 동작인지 모델이 판단하고, 서버도 단추 이름을 검사한다.

목록의 출발점은 [한국거래소 회원사](https://regulation.krx.co.kr/contents/RGL/03/03050700/RGL03050700T2.jsp), [금융결제원 참여기관](https://www.payinfo.or.kr/guide/prtporgAcntcb.do?menu=7&t=154224), [은행 연락처](https://www.cashcard.or.kr/customer/bankInfo.ic), 각 결제사의 연동 문서다. 새 사이트는 공식 문서에서 주문이나 결제 화면의 호스트를 확인한 뒤 목록에 추가한다. 목록 밖의 증권사, 인터넷은행, 간편결제 사이트는 버튼 이름과 모델의 판단에 의존한다. 하위 도메인에서도 확인 버튼을 넘기고 비슷한 이름의 외부 호스트에는 이 규칙을 적용하지 않는지 브라우저 테스트로 확인한다. [토스페이먼츠](https://docs.tosspayments.com/guides/v2/get-started/payment-flow) [KG이니시스](https://manual.inicis.com/help/) [NHN KCP](https://developer.kcp.co.kr/guide/config) [NICEPAY](https://developers.nicepay.co.kr/docs/pg/auth/payment-window/)

에이전트는 입력, 선택, 게시, 전송, 제출, 삭제와 계정 설정을 승인 카드 없이 조작한다. 여러 단계도 한 호출에서 실행한다. 화면이 바뀌면 새로 읽고 이어서 진행하며, 작업을 마치면 결과를 확인해 답 하나로 알린다.

일반 사이트의 결제와 증권 주문 단추는 누르기 전에 멈춰 사용자가 직접 누르도록 넘기기 카드를 띄운다. 화면의 단추 이름으로도 판정한다. 에이전트가 돈이 걸린 단추로 보거나 판단하기 어려우면 사람에게 넘기도록 표시한다. 승인받은 네이버 쇼핑 구매는 [구매 흐름](../../connectors/purchase-flow/README.md)의 규칙을 따른다. 비밀번호, 인증번호, 카드 정보는 사용자가 입력한다.

로그인 화면을 만나면 저장한 로그인으로 다시 로그인을 시도한다. 사용자가 로그인해야 하면 로그인 카드가 그 탭을 지킨다. 판정 조건은 [대화 안 로그인](../in-chat-login/README.md)에 있다. 조작 중에는 사람이 탭을 보기 전용으로 볼 수 있고, `직접 할게요`를 누르면 남은 단계가 멈춘다.

## 뒤에 할 것

네 PR(#908, #915, #921, #924)이 남긴 것과 배포 뒤 확인을 여기 한곳에 모은다.

- 배포 뒤 `agent-browser` 평가 묶음으로 은행의 공개 안내를 읽는지 확인한다. 탭이 없다고 알려 주면 비서가 사용자에게 열어 달라고 하지 않고 직접 열고 읽었는지도 도구 기록과 답으로 확인한다. 평가 사용자의 브라우저와 그룹의 에이전트 사용 스위치를 켜고, 브라우저가 탭을 열 수 있는 상태에서 실행한다. 은행 계정은 연결할 필요가 없다.
- 배포 뒤 실제 「내 브라우저」 에서 한 번씩 해 본다. 실제 브라우저에서만 보이는 동작이라 기능 묶음 문항으로 대신하지 않는다. 결제는 하지 않는다.
  - 스위치를 켜고 대화에서 탭 목록을 물어 실제 탭과 같은지, 탭 하나를 닫아 달라고 하면 그 탭만 닫히는지 본다
  - 로그인한 페이지 하나를 읽어 글과 요소가 오는지, 막는 사이트의 탭이 목록에 없는지 본다
  - 공개 신청 양식 하나에 승인받은 글자 넣기를 해 값이 들어가는지, 쇼핑 사이트의 결제 단추를 마지막 단계로 둔 카드를 승인하면 단추를 누르지 않고 넘기기 카드가 뜨는지 본다
  - 화면 사진을 한 번 찍어 모델이 사진 내용을 답하고 실행 기록에 사진이나 `MEDIA:` 경로가 없는지 본다. 그룹에서 막은 화면을 끼운 페이지는 사진이 거절되는지도 본다. 다른 프로세스에서 도는 끼워진 화면은 frame 목록에 나오지 않을 수 있다. [화면 사진 설계](design.md#pr4-화면-사진)
  - 관리자 화면에서 사이트 하나를 더한 뒤 그 사이트를 여는 요청이 막히는지, 도구 줄과 실행 기록에 호스트 이름만 보이는지 본다
- 2026-11-30 운영 확인에서 네이버 첫 화면의 `browser_page_read` 가 오류로 끝났다. 원인은 확인 중이다.
- 배포 뒤 LinkedIn 이 아닌 공개 페이지에서 접힌 글 펼치기, 링크로 옮기기, 탭 열기·닫기가 카드 없이 되는지 본다.
- 네이버 쇼핑과 커리어 플러그인의 화면 탐색을 이 도구로 옮기는 일은 각 플러그인의 기능 작업으로 따로 한다. 순서는 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 의 「옮길 순서의 방향」 이 갖는다.
