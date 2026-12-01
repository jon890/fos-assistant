# 대화로 하는 서비스 연결과 브라우저 카드 기술 설계

스펙은 [spec.md](spec.md)(사용자 확인 2026-12-01, 같은 날 간편인증 결정을 더함)다. 이 문서는 PR1 부터 PR8 까지의 경계와 상세를 갖는다.
본문의 「설계 DECISION」 은 이 문서의 결정 표, 「스펙 DECISION」 은 스펙의 결정 표다.
로그인 카드, 연결 칸 카드, 저장한 로그인은 [대화 안 로그인 설계](../in-chat-login/design.md)(아래 「로그인 설계」)가 만든 것을 그대로 쓴다. 이 문서는 그 위에 더하는 것만 적는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | PR2. 모델은 새 Control Plane 도구 `service_connect` 에 플러그인 번호나 사이트 주소만 넘긴다. Control Plane 이 플러그인 카탈로그와 맡는 사이트로 판정해 로그인 설계 PR5 의 연결 칸 카드(`need: connection`)나 PR1 의 로그인 카드(`need: login`)를 그 실행의 답 아래에 낸다(「PR2 연결 도구」). 카드의 이름은 카탈로그 제목이나 로그인 설계의 이름표(`LoginSites`)다 |
| REQ2 | PR2. 연결 동작 줄이 「이어 할 일」 표시를 갖고, 카드가 `done` 으로 닫힐 때 표시가 없으면 정해 둔 글 대신 알림 줄 「연결됐어요」 를 남긴다(「PR2 연결 끝과 이어 가기」). `READY` 면 카드 없이 알림 줄, 로그인 화면이 아니면 모델이 그 탭을 읽고 답한다. 확인 도구가 로그인 때문에 실패한 칸 없는 플러그인은 로그인 카드로 이어진다(스펙 DECISION76) |
| REQ3 | PR2. 플러그인 선언의 새 칸 `owned_sites` 를 카탈로그가 내고, `mcp` 의 브라우저 도구가 열기·읽기·사진·조작 전에 포트 `ConnectorSiteOwners` 로 맡는 사이트인지 본다(「PR2 맡는 사이트」) |
| REQ4 | PR3. 「외부 서비스 연결」 화면이 연결 목록과 로그인 설계 PR2 의 저장한 로그인 목록 API 를 함께 읽는다. 저장한 로그인의 「끊기」 는 새 API 로 값과 쿠키를 함께 지운다(「PR3 연결 관리 화면」) |
| REQ5 | PR4. [플러그인 계정 연결 단추 설계](../connector-oauth/design.md) 의 PR2(REQ10) 그대로다. 이 문서는 카드가 그 단추를 보이는 것만 확인한다 |
| REQ6 | PR1. 에이전트 사용 스위치를 `app_user` 의 새 컬럼으로 옮겨 브라우저를 지워도 남게 하고, 브라우저 도구와 연결 도구, 로그인 카드가 `UserBrowserService.ensureRunning` 으로 만들고 켠다. 먼저 살펴보기와 매일 깨우기 트리는 켜지 않는다(「PR1 브라우저 준비」) |
| REQ7 | PR6. `BlockedSites` 목록과 관리자 목록을 지우고, 새 Control Plane 동작 `browser_caution` 의 주의 카드와 탭별 주의 승인 기억(`BrowserCautionGrants`)을 더한다. 쓰기 카드(`browser_page_act`)는 주의 칸을 받는다(「PR6 사이트 목록 지우기」, 「PR6 주의 카드」) |
| REQ8 | PR6. 로그인 설계의 막는 사이트 판정을 지워 어느 사이트든 로그인 카드로 하고, 비서가 민감하다고 표시한 사이트는 로그인 끝에 「저장할까요?」 를 묻는다. 아이디만 받는 화면은 비서가 새 도구 `browser_login_request` 로 카드를 요청한다(「PR6 민감한 사이트의 로그인」, 「PR6 비서가 요청하는 로그인 카드」) |
| REQ9 | PR5. 실행이 다룬 마지막 탭을 Control Plane 메모리(`BrowserRunTabs`)에 두고, 웹이 그 답 안에 카드를 그린다. 그림은 카드가 보일 때만 새 그림 API 로 받고 저장하지 않는다(「PR5 브라우저 카드」) |
| REQ10 | PR5. 웹이 마지막 답의 활동 상태와 그 답의 열린 카드로 상태 줄을 정한다. 서버 변경은 없다(「PR5 상태 줄」) |
| REQ11 | PR5. 웹의 새 카드 틀 하나를 로그인 카드, 넘기기 카드, 연결 칸 카드, 브라우저 카드가 함께 쓴다(「PR5 카드 틀과 이름」) |
| REQ12 | PR2 부터. 연결 도구의 인자에는 값이 없고 카드 값은 로그인 설계의 길로만 간다. 그림 API 는 저장하지 않는 응답이다(「검증 전략」 의 합성 값 검사) |
| REQ13 | PR5. 웹만 바꾼다. 대화 머리 줄, 휴대폰 위 막대, 답의 이름표, 맡김 줄의 앞 이름을 기본 비서일 때 그리지 않는다(「PR5 카드 틀과 이름」) |
| REQ14 | PR7. 사람 몫 요소 하나만 담은 화면 조작 카드는 승인하면 누른다. 글자 넣기 칸(`secret`)은 그대로 거절한다. 네이버 쇼핑은 결제 넘기기 대신 결제 카드를 내고, 선언한 결제 화면에서 범용 도구의 사람 몫 단추를 거절한다(「PR7 사람 몫 단추」, 「PR7 네이버 쇼핑 결제 카드」, 「PR7 플러그인 결제 화면」) |
| REQ15 | PR6(주의 글과 그림), PR7(네이버 쇼핑 결제 카드). 주의 칸은 표시 하나와 비서의 글이고, 화면이 「주의!」 머리를 그린다. 카드의 그림은 PR5 의 그림 API 를 승인 줄 기준으로 부른다 |
| REQ16 | PR8. 비서가 새 도구 `browser_simple_auth_request` 로 칸과 단추를 화면 요소로 적어 카드를 요청하고, 로그인 설계의 잠금과 운전기 길로 Control Plane 이 넣고 누른다(「PR8 간편인증 카드」) |
| REQ17 | PR8. 본인 정보는 `browser_saved_login` 의 새 종류 줄 하나에 암호문으로 두고, 저장한 로그인과 같은 기록, 스위치, 목록, 끊기를 쓴다(「PR8 본인 정보 저장」) |

## 책임과 경계

| 모듈 | 갖는 것 |
| --- | --- |
| `browser` | 브라우저 만들기와 켜기(`UserBrowserService.ensureRunning`), 에이전트 사용 스위치 판정(`BrowserAgentControl`), 실행이 다룬 마지막 탭(`BrowserRunTabs`, PR5), 탭 그림(PR5), 주의 승인 기억(`BrowserCautionGrants`, PR6). 로그인 설계의 `browser.login`(운전기, 저장한 로그인)은 PR6 의 저장 물음과 PR8 의 간편인증 단계를 더한다 |
| `hermes` | 카탈로그 해석(`ConnectorCatalogDecoder`, `ConnectorManifest`)이 `owned_sites`(PR2)와 `checkout_pages`(PR7)를 읽는다 |
| `mcp` | 새 도구 `service_connect`(PR2), `browser_login_request`(PR6), `browser_caution_request`(PR6), `browser_simple_auth_request`(PR8). 브라우저 도구가 맡는 사이트(PR2)와 결제 화면(PR7)을 보고 거절한다. 위로 부르는 일은 포트(`ConnectorSiteOwners`, `ServiceConnectRequests`, `BrowserCautionRequests`)로 하고 `connector` 가 구현한다 |
| `connector` | 연결 동작 줄과 카드 고르기(`connector.connection` 의 새 `ServiceConnects`, PR2), 연결 끝의 알림 줄(`connector.handoff`, PR2), 주의 동작 줄과 실행기(`connector.action`, PR6), 결제 카드(`connector.approval`, PR7), 저장한 로그인의 「끊기」(PR3) |
| `chat`, `notification` | 지금 부품(`ConversationNotices`, `PendingMessageService`)을 `connector` 가 부른다. 새 알림 종류는 없다 |
| 웹 | 카드 틀(PR5), 브라우저 카드와 상태 줄(PR5), 이름 없애기(PR5), 연결 관리 화면(PR3), 주의 칸(PR6), 사람 몫 단추 카드(PR7), 간편인증 카드(PR8) |
| 플러그인 | Gmail, 토스증권 선언의 `owned_sites`(PR2). 네이버 쇼핑의 결제 도구와 `checkout_pages`(PR7). 대시보드 plugin 이 두 칸을 검사해 카탈로그에 낸다 |
| 공통 실행 지침과 도구 설명 | 언제 연결 도구를 부를지, 어느 사이트를 민감하게 볼지, 주의 글을 어떻게 쓸지, 아이디만 받는 화면과 간편인증 화면을 어떻게 알아볼지(스펙 DECISION66, DECISION68, DECISION74, DECISION79, DECISION91) |

사용자 원칙(2026-12-01)은 「Control Plane 은 에이전트를 쓰고 관리하는 추상 영역, 구체 기능은 플러그인」 이다.
그래서 Control Plane 과 범용 브라우저 코드에는 사이트 이름과 서비스 전용 지식을 두지 않는다.
맡는 사이트와 결제 화면은 플러그인 선언이 갖고, 민감한 사이트와 간편인증 화면의 판단은 비서 지침이 갖는다.
지금 남은 예외인 `BlockedSites` 목록은 PR6 이 지운다. 로그인 설계의 이름표(`LoginSites`)는 사이트 이름이 Control Plane 에 남는 하나뿐인 자리다. 스펙 DECISION40 이 이름을, DECISION64 가 「끊기」 의 쿠키 범위(서비스 도메인)를 이 표 한곳에 두기로 정했다. 막거나 허용하는 판정에는 쓰지 않는다. rule-65 의 예외 목록에 이 표가 들었는지 PR3 이 확인하고 없으면 더한다.

층 순서(`TopLevelPackageOrder`)는 `hermes` < `browser` < `chat` < `mcp` < `connector` 다.
`mcp` 는 카탈로그(`hermes`)를 바로 읽지만, 관리자 정책과 연결 상태, 승인 줄은 `connector` 가 가져 포트로 부른다. 지금 `BrowserTabRequests` 와 같은 모양이다.

## 인터페이스와 데이터

### PR1 브라우저 준비

**스위치를 사용자 줄로 옮긴다(설계 DECISION1).** 새 컬럼 `app_user.browser_agent_off_at`(`DATETIME(6) NULL`) 이 사용자 스위치다. 비어 있으면 켜짐, 값이 있으면 사용자가 끈 시각이다.
브라우저를 지워도 사용자 줄은 남으므로 끈 값을 기억한다(스펙 DECISION36). 새 컬럼은 모두 비어 있게 더하므로 배포 때 모든 사용자가 켜진 상태가 된다(스펙 DECISION51).
`user_browser.agent_control_at` 은 PR1 에서 읽지 않게 바꾸고 컬럼은 남긴다. 배포를 확인한 뒤 따로 낸 마이그레이션이 지운다. 직전 이미지로 되돌려도 옛 코드가 읽을 컬럼이 있게 하려는 것이다(`data-schema.md` 의 이관 관례). 값을 옮기는 DML 은 없다. 지금 값은 「한 번도 켜지 않음」 과 「끔」 을 구분하지 못해 옮길 것이 없기 때문이다.

- `BrowserAgentControl.status` 와 `userEnabled` 는 새 컬럼을 읽는다. 브라우저가 없어도 스위치 값은 있다. 「꺼짐」 상태는 지금처럼 `USER_OFF` 다
- `setUser` 는 새 컬럼만 고친다. `/browser` 의 스위치 화면은 그대로다
- 관리자 전체 끄기(`adminAllowed`)는 그대로다(스펙 DECISION18)

**저절로 만들고 켜는 때(스펙 DECISION20, DECISION37, DECISION61).** 아래 자리가 지금 「켜진 브라우저만 쓴다」 대신 `ensureRunning` 을 부른다. `ensureRunning` 은 지금 플러그인 중계가 쓰는 길로, 줄이 없으면 만들고 꺼져 있으면 켜며 동시 수를 지킨다.

| 자리 | 바뀐 동작 |
| --- | --- |
| `McpBrowserTabTools` 의 모든 도구(탭 목록 포함) | 스위치가 켜져 있고 트리가 켜도 되는 실행이면 켜고 쓴다 |
| `service_connect` 의 사이트 연결(PR2) | 같다 |
| 로그인 설계의 카드 API 가 로그인 탭을 열 때 | 같다. 사람이 카드에서 누른 것이라 트리를 보지 않는다 |

켜도 되는 실행은 먼저 살펴보기 트리(`ProactiveCheckGuard.checkOf` 가 있음)와 매일 깨우기 트리가 아닌 실행이다. 예약 작업은 켠다(스펙 DECISION61).
켜지 않는 트리에서는 지금처럼 탭 목록이 빈 목록과 `browser_stopped` 를 준다. 원티드·LinkedIn 설계의 두 번째 PR 이 탭 열기에서 같은 판정을 이미 쓰므로, 판정 함수 하나(`BrowserStartPolicy`)를 두 도구가 함께 쓴다.

**안내 줄(스펙 DECISION62).** 사이트 연결이나 브라우저 도구가 아래로 끝나면 실행의 종류와 상관없이 `mcp` 가 결과를 모델에 주고, `connector` 의 포트 구현이 정해 둔 알림 줄을 남긴다. 한 실행에서 같은 까닭의 줄은 한 번만 남긴다. 실행 번호와 까닭을 열쇠로 하는 메모리 표로 지킨다.

| 까닭 | 알림 줄 |
| --- | --- |
| 사용자 스위치 꺼짐 | 「비서가 내 브라우저를 쓰지 않게 꺼 두셨어요」 와 `/browser` 링크 |
| 관리자 전체 끄기 | 「관리자가 비서의 브라우저 사용을 꺼 두었어요」 |
| 동시 수가 참(`BROWSER_CAPACITY`) | 「브라우저를 켤 수 없어요. 잠시 뒤 다시 부탁해 주세요」 |

플러그인의 브라우저 중계와 연결 칸 카드는 스위치를 보지 않는 지금 그대로다(스펙 DECISION60).

### PR2 맡는 사이트

**선언.** `assistant.json` 에 새 칸 `owned_sites` 를 둔다. 소문자 호스트 이름의 목록이고, 적은 호스트와 그 아래 호스트를 맡는다(스펙 DECISION11). Gmail 은 `["mail.google.com"]`, 토스증권은 `["tossinvest.com"]` 이다.
대시보드 plugin 은 호스트 모양(지금 `BlockedSites.SITE` 와 같은 식)을 검사하고 틀린 항목이 있으면 그 칸만 버리고 경고 로그를 남긴다. `owner_browser_env` 를 선언한 플러그인은 이 칸을 받지 않는다(스펙 DECISION10). 두 플러그인이 같은 호스트를 맡으면 둘 다 그 항목을 버린다.
카탈로그 응답과 `ConnectorManifest` 에 `ownedSites` 가 생긴다. 옛 대시보드 plugin 은 칸을 내지 않아 맡는 사이트가 없는 지금 동작이다(rule-66).

**판정.** `mcp` 의 브라우저 도구는 열기 주소와 다루는 탭의 지금 주소를 포트 `ConnectorSiteOwners.owner(user, url)` 에 넘긴다. `connector` 의 구현은 카탈로그에서 그 호스트를 맡는 플러그인을 찾고 그 사용자의 연결 상태와 관리자 정책(`ConnectorSummary.available`)을 붙여 돌려준다.

| 맡는 플러그인 | 도구 결과 |
| --- | --- |
| 없음 | 지금 동작 |
| 있고 관리자가 쓰지 않게 함 | 열거나 읽지 않고 `plugin_disabled` 와 「관리자가 이 서비스를 쓰지 않게 해 두었어요」. 알림 줄로도 남긴다(스펙 DECISION12) |
| 있고 연결이 `READY` | 열거나 읽지 않고 `plugin_site` 와 「이 사이트는 ○○ 플러그인으로 한다」. 플러그인 번호를 함께 준다 |
| 있고 연결이 없거나 쓸 수 없음 | 열거나 읽지 않는다. 포트 `ServiceConnectRequests` 로 Control Plane 이 그 플러그인의 연결 카드를 `then` 참으로 직접 적고, 모델에는 플러그인 넘기기의 `HUMAN_ACTION_REQUIRED` 와 같은 뜻의 결과를 준다(스펙 REQ3 의 「메일 확인해 줘」). 일을 하다 막혀 뜬 카드는 늘 잇는다는 스펙 DECISION31 을 모델 판단에 맡기지 않는다 |

원티드·LinkedIn 설계의 승인 없는 누르기(`browser_page_click`)는 링크의 `href` 로 탭을 옮기므로, 옮기기 전에 그 `href` 도 같은 판정에 넣는다.
탭 목록은 맡는 사이트의 탭도 보이되 각 탭에 `plugin` 칸을 붙인다. 목록을 비우면 사람이 연 탭이 사라진 것처럼 보이기 때문이다.
도구 줄과 실행 기록에는 지금처럼 사이트 이름만 남는다.

### PR2 연결 도구

새 MCP 도구 `service_connect` 다. 기존 `connector_list` 의 설명은 「연결을 부탁하면 `service_connect` 를 부른다」 로 바꾸고 링크 안내를 지운다([서비스 개념 설계](../service-concepts/design.md) 의 「개념 목록 지침」 도 함께 고친다).

| 인자 | 뜻 |
| --- | --- |
| `connector_id` 나 `url` 중 하나 | 플러그인 번호(사용자가 플러그인 이름을 댔을 때, 스펙 DECISION33)나 그 사이트의 주소. 모델이 아는 로그인 화면 주소를 줘도 된다 |
| `then` | 참이면 연결이 끝난 뒤 이어 할 일이 있다(스펙 DECISION31). 거짓이면 「연결됐어요」 만 남긴다 |

`connector` 의 `ServiceConnects` 가 아래 차례로 정한다. 모델이 쓴 이름이나 글은 카드에 쓰지 않는다(스펙 DECISION30).

1. `connector_id` 면 그 플러그인, `url` 이면 `ConnectorSiteOwners.owner` 의 플러그인을 고른다. 없으면 사이트 연결이다
2. 플러그인이 관리자 정책으로 쓸 수 없으면 `plugin_disabled` 와 알림 줄로 끝낸다
3. 플러그인 연결이 `READY` 면 알림 줄 「○○ 은 이미 연결돼 있어요」 를 남기고 `already_connected` 로 끝낸다(스펙 DECISION14). 확인을 기다리거나 「다시 연결 필요」 면 카드를 띄운다(스펙 DECISION34)
4. 플러그인 연결 카드는 Control Plane 동작 줄(`connector_id` 가 `fos-assistant`, 동작 `service_connect`)에 넘기기 `need: connection` 을 적는다. 대상 플러그인 번호는 그 줄의 `args_json` 에 둔다. 로그인 설계 PR5 의 연결 칸 카드 API 와 저장 경로, 「맡긴 일」 에서 빼는 판정은 플러그인 줄이면 `connector_id` 를, `service_connect` 줄이면 이 인자를 읽도록 바뀐다. 카드에 보일 칸과 단추, 저장 검사는 그대로다
5. PR6 전에는 사이트 연결이 여기서 지금 막는 사이트 판정(`BrowserSiteBlocks.forUser`)을 본다. 로그인 설계의 「계정 로그인 화면」 묶음은 빼고, 나머지 막는 사이트면 알림 줄 「이 사이트는 비서가 쓰지 않아요」 를 남기고 `blocked_site` 로 끝낸다(스펙 「범위」). PR6 이 이 단계를 지운다
6. 사이트 연결은 PR1 의 판정으로 브라우저를 켜고, 그 실행의 탭으로 주소를 연다(`BrowserTabControl.open`). 새 탭은 그 실행의 마지막 탭(PR5)이 되어 브라우저 카드가 그 화면을 보인다
7. 연 탭을 로그인 설계의 판정 식(`login-form.js`)으로 본다. `CREDENTIALS` 나 `USERNAME` 이면 같은 동작 줄에 `need: login` 과 그 탭을 적어 로그인 카드를 낸다. 아니면 `not_login_page` 와 탭 번호를 돌려준다. 모델은 그 탭을 읽고, 로그인 링크가 있으면 눌러 옮긴 뒤 `browser_login_request`(PR6, 그 전에는 다시 `service_connect`)를 부르거나 「이미 로그인돼 있는 것 같아요」 라고 답한다(스펙 DECISION14)

같은 사용자와 대상(플러그인 번호나 등록 도메인)의 열린 `service_connect` 줄이 있으면 새 줄을 만들지 않고 그 카드를 돌려준다(스펙 DECISION15). 열린 줄은 `dedupe_key` 가 아니라 그 사용자의 열린 넘기기 줄을 조회해 찾는다. 열린 줄은 몇 개뿐이라 인자를 풀어 대상을 맞춘다.
`dedupe_key` 는 지금 Control Plane 동작 줄처럼 동작, 사용자, 실행, 대상의 SHA-256 이다. 실행이 들어가므로 끊은 뒤 다시 연결하거나 「다시 연결 필요」 에서 다시 부탁해도 유일 제약에 걸리지 않는다.
뒤의 부탁이 `then` 이 참이면 그 줄의 행 잠금 아래에서 인자의 `then` 을 참으로 바꾸고 `args_sha256` 을 같은 갱신에서 다시 계산한다. 이 줄은 승인 실행이 없어 해시를 실행 대조에 쓰지 않지만, 해시와 인자가 어긋난 줄을 남기지 않는다.
결과에는 그 넘기기 번호가 든다. Control Plane 은 넘기기 변경 사건(`ConnectorActionChanged`)을 다시 내고, 웹은 같은 번호의 카드가 이미 있으면 새로 그리지 않고 그 카드로 옮겨 펼친다. 지금 `?handoff=open` 의 옮기기 함수를 쓴다.
결과의 모델용 글은 「카드를 띄웠다. 사용자가 연결을 마치면 알림이 온다. 연결했다고 말하지 않는다」 는 뜻이고, 플러그인 넘기기의 `HUMAN_ACTION_REQUIRED` 와 같은 자리다.

**스위치가 꺼졌을 때.** 사이트 연결만 PR1 의 안내 줄로 끝난다. 플러그인 연결 카드는 스위치와 상관없다(스펙 DECISION19).

### PR2 연결 끝과 이어 가기

`then` 표시는 동작 줄의 `args_json`(암호문)에 둔다. 새 컬럼을 만들지 않는다(설계 DECISION2).
카드가 `done` 으로 닫힐 때 `ConnectorHandoffs.close` 가 그 줄이 `service_connect` 인지 본다.

| 줄 | 닫힐 때 |
| --- | --- |
| `service_connect` 이고 `then` 이 거짓 | 정해 둔 글을 보내지 않는다. 알림 줄 「연결됐어요. 이제 ○○ 일을 맡겨 주세요」 를 남긴다. 사이트 로그인이면 로그인 설계 PR2 의 저장 안내가 먼저이고 이 줄이 그 아래다 |
| `service_connect` 이고 `then` 이 참 | 지금 「다 했어요」 처럼 정해 둔 글을 다음 메시지로 보낸다 |
| 그 밖(일을 하다 뜬 카드) | 지금 그대로 잇는다 |

연결한 플러그인을 전문 에이전트에 붙이는 일은 [기본 대화 하나 스펙](../single-chat-ui/spec.md) PR2(#954)의 연결 뒤 붙이기가 그대로 한다.

**칸 없는 플러그인의 로그인(스펙 DECISION76).** 네이버 쇼핑처럼 칸이 없는 플러그인의 연결 카드는 「연결하기」 하나이고, 누르면 지금 등록의 확인 도구가 돈다.
확인 도구가 로그인 화면에서 멈추면 플러그인은 지금 도구처럼 `HUMAN_ACTION_REQUIRED` 와 `handoff.need: login`, 그 탭을 낸다. 연결 등록 API 는 이 결과를 실패 문구로 바꾸지 않고 `login_required` 와 탭으로 돌려준다.
카드 API 는 같은 동작 줄에 `need: login` 과 그 탭을 다시 적어 로그인 카드로 바꾸고, 로그인이 `done` 이면 확인 도구를 한 번 더 부른 뒤 위 표대로 닫는다.
지금 대시보드가 확인 도구 결과의 `handoff` 를 연결 등록 응답에 내는지는 PR2 가 시작할 때 가짜 플러그인으로 확인한다. 내지 않으면 대시보드 plugin 의 등록 응답에 그 칸을 더한다.

### PR3 연결 관리 화면

`/connections` 의 한 목록은 웹이 두 API 를 합쳐 그린다. 연결 목록(`GET /api/v1/connectors`)은 지금처럼 연결한 플러그인과 연결할 수 있는 플러그인을, 저장한 로그인 목록(로그인 설계 PR2 의 `GET /api/v1/browser/saved-logins`)은 `items` 만 쓴다. 서비스 이름 순으로 섞는다.
「지운 로그인의 기록」 은 같은 응답의 `deleted` 로 목록 아래에 둔다.
필터(스펙 DECISION94, DECISION95)는 웹만 바꾼다. 연결 목록 응답에는 연결한 플러그인과 연결할 수 있는 플러그인이 이미 함께 있고(연결 상태 칸), 웹이 그 칸과 저장한 로그인 목록으로 나눈다. 필터 값은 주소의 `filter`(`connected`, `not_connected`, 없으면 전체)이고 모르는 값은 전체로 읽는다. `/browser` 의 「저장한 로그인」 부분은 지운다(스펙 DECISION17).
「연결하기」 와 사용 사례 탭 아래 카드는 대화 탭으로 옮기면서 「○○ 연결해 줘」 를 보낸 메시지로 보낸다. 지금 사용 사례의 「시작하기」 와 같은 함수를 쓴다(스펙 DECISION16).

**저장한 로그인의 「끊기」.** 로그인 설계의 `DELETE /api/v1/browser/saved-logins/{site}` 를 「끊기」 로 바꾼다. 「지우기」 단추는 없앤다(스펙 DECISION63).

1. 사람 잠금이거나 그 브라우저에서 그 사이트의 로그인 카드가 입력을 받는 중이면(`BrowserLogins` 의 진행 기록) `BROWSER_LOGIN_BUSY`(409)와 「지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요」. 아무것도 지우지 않는다
2. 값을 지운다(지금 지우기 그대로, 기록 `DELETED`)
3. 브라우저가 켜져 있으면 CDP `Storage.getCookies` 로 쿠키를 읽어 지울 도메인에 드는 것만 `Network.deleteCookies` 로 지운다. 비서가 쓰는 중이어도 지운다(스펙 DECISION64)
4. 꺼져 있으면 그 줄에 「켜질 때 지울 쿠키」 표시를 남기고, `UserBrowserService` 가 켠 직후 중계와 에이전트 도구에 넘기기 전에 표시된 도메인의 쿠키를 지우고 표시를 비운다(스펙 DECISION55). 브라우저가 없으면 표시를 남기지 않는다

지울 도메인은 그 줄의 사이트(등록 도메인)와 그 아래 호스트, 그리고 이름표에 묶인 서비스 도메인이다. 이름표 `LoginSites` 의 항목에 서비스 도메인 목록 칸을 더한다(원티드 `wanted.jobs` 에 `wanted.co.kr`).
「켜질 때 지울 쿠키」 표시는 `browser_saved_login` 의 새 컬럼 `cookie_clear_pending`(`BOOLEAN`)이다. 브라우저와 수명이 다른 값이라 `user_browser` 에 두지 않는다.

### PR4 Gmail 단추 연결

[플러그인 계정 연결 단추 설계](../connector-oauth/design.md) 의 PR2 를 그대로 구현한다. 이 기능에서 더하는 것은 없다.
PR2 의 연결 칸 카드는 카탈로그의 `oauth.ready` 로 단추를 고르므로, PR4 가 먼저 나가도 PR2 가 먼저 나가도 맞물린다.

### PR5 브라우저 카드

**실행이 다룬 마지막 탭.** `BrowserRunTabs` 가 루트 실행마다 `{browserId, tabId, site, kind, at}` 하나를 JVM 메모리에 둔다(설계 DECISION3).

- 에이전트 브라우저 도구와 `service_connect` 는 다룬 탭을 그 호출의 루트 실행으로 적는다. 맡긴 하위 실행은 루트로 올려 적는다(스펙 DECISION24)
- 플러그인은 중계로 탭을 쥘 때(`BrowserAgentTabs.hold`) 아래 포트로 그 루트를 찾아 적는다(스펙 DECISION38)
- 실행이 끝날 때 그 루트가 띄운 열린 사람 카드(로그인, 넘기기, 연결 칸, 승인)가 없으면 바로 지운다. 있으면 남기고, 마지막 카드가 닫힐 때 지운다. 실행 끝은 `chat` 의 실행 종료 사건이, 카드 닫힘은 `connector` 가 넘기기 닫기와 승인·거절·만료의 모든 길에서 부르는 `browser` 의 포트 구현 `BrowserRunTabs.release(rootExecutionId)` 가 알린다. 다시 뜨면 사라지고, 그 뒤 카드는 그림 없이 「끝났어요」 다
- 플러그인 탭의 루트 찾기는 `browser` 쪽 포트 `BrowserRunOrigins`(지금 `BrowserGrantOwners` 처럼 `browser/application/port/` 에 두고 `connector` 가 구현)로 한다. 그 사용자의 「내 브라우저」 를 쓰는 열린 플러그인 호출이 정확히 하나일 때만 그 루트로 적고, 둘 이상이면 적지 않는다. 틀린 답에 그림을 붙이지 않으려는 것이다

**카드가 생기는 조건과 상태.** 웹이 정한다. 그 답의 활동에 브라우저 도구나 「내 브라우저」 를 쓰는 플러그인 도구(지금 `agentUsesBrowser` 의 판정)가 한 번이라도 있으면 카드를 그린다.

| 상태 | 조건 |
| --- | --- |
| 일하는 중 | 그 답의 실행이 돈다 |
| 사람을 기다리는 중 | 실행이 끝났고, 그 루트 실행이 띄운 로그인·넘기기·연결 칸 카드나 승인 카드가 열려 있다(넘기기와 승인 응답의 origin 실행으로 맞춘다) |
| 끝났어요 | 그 밖. 다룬 사이트 이름만 보이고 누르지 못한다(스펙 DECISION39) |

한 줄 설명은 마지막 도구 줄의 사이트 이름(`BrowserToolSites`)이나 플러그인의 서비스 이름과, 도구 종류로 정한 정해 둔 동사(「화면을 읽고 있어요」, 「화면에 입력하고 있어요」)다(스펙 DECISION26).

**그림 API(설계 DECISION4).**

| 요청 | 하는 일 |
| --- | --- |
| `GET /api/v1/chat/conversations/{c}/executions/{e}/browser-card` | 같은 주인 확인 뒤 `{tabId, site, live}` 를 준다. `live` 는 항목이 있고 브라우저가 켜져 있는가다. 웹은 카드를 눌러 크게 볼 때 이 `tabId` 로 화면 부품을 연다 |
| `GET /api/v1/chat/conversations/{c}/executions/{e}/browser-frame` | 주인의 대화이고 그 실행이 그 대화의 답이며 `BrowserRunTabs` 에 항목이 있고 브라우저가 켜져 있을 때만, 그 탭의 보이는 영역을 CDP `Page.captureScreenshot`(JPEG, 폭 480, 품질 60)으로 찍어 돌려준다. `Cache-Control: no-store`. 저장하지 않고 로그에 남기지 않는다. 브라우저가 꺼져 있으면 켜지 않고 204 다 |

- 이 그림은 주인이 자기 브라우저를 보는 것이라 화면 사진 도구의 칸 규칙(비밀 칸이 보이면 찍지 않음)을 적용하지 않는다(스펙 DECISION41). 모델과 기록에는 가지 않는다
- 웹은 카드가 화면에 보이고(`IntersectionObserver`) 상태가 「끝났어요」 가 아닐 때만 2초마다 부른다. 끝나면 그림을 버린다(스펙 DECISION25)
- 카드를 누르면 지금 화면 부품(`browser-screen.tsx`)을 그 탭으로 카드 자리(1024px 보다 좁으면 전체 화면)에 연다. 보기 전용 띠와 「직접 할게요」 는 지금 함께 보기 그대로다. 크게 보기는 다시 로그인을 막지 않는다(스펙 DECISION43)
- 입력창 위 「에이전트 화면 보기」 단추와 그 판정(`agent-browser.ts`, `agent-browser.tsx`)은 지운다(스펙 DECISION27)

### PR5 상태 줄

웹만 바꾼다. 보고 있는 대화의 마지막 답만 본다(스펙 DECISION40).

| 상태 줄 | 조건 |
| --- | --- |
| 「로그인을 기다리는 중」 | 그 답의 로그인 카드나 간편인증 카드가 열려 있다 |
| 「승인을 기다리는 중」 | 그 답의 승인 카드가 열려 있다 |
| 「직접 해 주실 일을 기다리는 중」 | 그 밖의 넘기기 카드가 열려 있다 |
| 「화면에 입력하는 중」 | 승인한 화면 조작이 실행 중이다(지금 실행 중 승인 줄) |
| 「웹 둘러보는 중」 | 실행이 돌고 마지막 브라우저 도구가 읽기, 사진, 탭 열기·닫기, 승인 없는 누르기거나 브라우저를 쓰는 플러그인 도구다 |

위 행이 먼저다(사람을 기다리는 쪽 먼저). 실행이 도는 동안 도구 사이에는 앞 상태를 둔다. 누르면 그 답의 브라우저 카드로 옮긴다.
도구 종류의 나눔은 `tool-kind.ts` 에 둔다. 원티드·LinkedIn 설계의 `browser_page_click` 이 먼저 머지되면 이 PR 이 그 이름을 「웹 둘러보는 중」 에 넣는다.

### PR5 카드 틀과 이름

**카드 틀.** 새 부품 `chat-card-frame.tsx` 가 머리(사이트나 서비스 이름, 상태 한 줄), 내용 자리, 단추 자리를 갖는다. 로그인 카드(`login-card.tsx`), 넘기기 카드, 연결 칸 카드, 브라우저 카드가 이 틀을 쓴다. 원격 화면이 열리면 내용 자리가 커진다. 결제 넘기기 카드의 두 단추는 PR7 전까지 그대로다.

**이름 없애기(스펙 DECISION44 부터 DECISION48).**

| 자리 | 바뀐 것 |
| --- | --- |
| `conversation-header.tsx` | 기본 대화면 이름표와 에이전트 이름을 그리지 않고 그 자리에 상태 줄을 둔다. 보관함 대화는 그대로다 |
| `mobile-top-bar.tsx` | 기본 대화면 가운데에 앱 이름, 상태 줄이 있으면 상태 줄. 맡긴 일 한 줄은 그대로 |
| `assistant-row.tsx`, `message-bubble.tsx` | 답의 에이전트가 기본 비서면 이름표와 이름을 그리지 않는다. 전문 에이전트의 답과 보관함 대화는 그대로다 |
| `delegation-lines.tsx` | 맡긴 쪽이 기본 비서면 「○○ 담당에게 맡김」. 「나 →」 줄은 그대로다 |

기본 비서인지는 지금 대화 응답의 기본 에이전트 번호와 답의 에이전트 번호를 비교한다. 서버 변경은 없다.

### PR6 사이트 목록 지우기

| 지우는 것 | 남기는 것 |
| --- | --- |
| `BlockedSites.DEFAULTS`, `blocked`, `site`, `SITE` 와 `BrowserSiteBlocks`, 관리자 「에이전트가 보지 않는 사이트」 화면과 API, 오류 코드 `BROWSER_BLOCKED_SITE_INVALID` | 주소 파서 `host()` 는 새 클래스 `WebHosts` 로 옮긴다. 내부 주소 판정(`BrowserTabControl.requireWebAddress`)과 도구 줄의 사이트 이름이 쓴다(스펙 DECISION80) |
| 그룹 설정 `BROWSER_BLOCKED_SITES` 의 줄. DML 마이그레이션 하나가 지운다 | 링크 요소의 `blocked` 판정은 내부 주소만 본다 |
| 로그인 설계의 묶음과 `loginBlocked`, 저장한 로그인의 `blocked` 칸과 「막힌 사이트」 상태, 기록 까닭 `site_blocked`, 판정 식의 「계정 로그인 화면 묶음에서만 `USERNAME`」 조건 | 비밀번호 칸 둘과 새 비밀번호 표시를 넣지도 저장하지도 않는 것 |
| 탭 목록, 읽기, 사진, 조작, 닫기의 막는 사이트 거절과 결과 `blocked_site` | 그 자리의 내부 주소 거절. 결과 글은 「공개 웹이 아닌 주소라 열지 않았어요」 |

그룹 설정을 읽지 못하면 모든 사이트를 막던 동작도 함께 없어진다.
`test/repo/connector-neutral.test.ts` 의 예외와 [rule-65](../../code-rules/rule-65.md) 의 사이트 목록 예외를 지운다.

**끼워진 화면의 사진(스펙 DECISION22).** 지금은 주소 목록으로 다른 출처의 끼워진 화면을 막는다. 사진 도구는 찍기 전에 그 탭의 모든 프레임에서 판정 식의 비밀 칸 검사를 돌린다.
같은 출처 프레임은 지금처럼 격리된 공간에서, 다른 출처 프레임은 `Target.setAutoAttach`(`flatten`)로 붙은 프레임 대상에서 같은 식을 돌린다. 값이 든 `secret` 칸이 하나라도 있거나, 붙지 못한 다른 출처 프레임이 하나라도 있으면 찍지 않고 `secret_visible` 이다. 붙지 못한 프레임은 칸을 볼 수 없으므로 입력 칸이 있는 것으로 본다.

### PR6 주의 카드

**새 도구 `browser_caution_request`.** 비서가 승인 없이 되는 동작(탭 열기, 읽기, 사진)을 하기 전에 주의 카드를 띄운다.

| 인자 | 뜻 |
| --- | --- |
| `url` 이나 `tab_id` 중 하나 | 열 주소, 또는 읽을 탭 |
| `caution` | 비서가 쓰는 주의 글. 1~300자. 「주의!」 는 화면이 그린다(스펙 DECISION74) |

`connector` 가 Control Plane 동작 줄(동작 `browser_caution`)을 승인 대기로 적는다. 인자에는 주소나 탭 번호와 그 탭의 주소 지문, 서버가 정한 사이트, 주의 글이 든다. 카드는 승인 카드 목록에 지금 Control Plane 동작처럼 보이고, 웹은 이 동작을 주의 칸 모양으로 그린다.

- 요청한 뒤 승인 전에는 그 탭의 읽기와 사진, 그 등록 도메인의 탭 열기를 `caution_pending` 으로 거절한다(스펙 DECISION70). 판정은 메모리가 아니라 DB 의 `PENDING` 인 `browser_caution` 줄로 한다. 포트 `BrowserCautionRequests.blocking(user, rootExecution, url)` 를 `connector` 가 구현하고, 그 사용자의 열린 주의 줄(몇 개뿐)의 인자를 풀어 맞춘다. Control Plane 이 다시 떠도 막기가 남는다
- 사람이 거절한 주의 줄은 그 루트 실행 트리 안에서 같은 등록 도메인의 열기, 읽기, 사진을 `caution_rejected` 로 계속 거절한다. 같은 포트가 그 트리의 `REJECTED` 줄도 본다. 거절한 읽기를 카드 없이 바로 하는 길을 막는다. 다음 사람 메시지의 새 실행에서는 다시 물을 수 있다. 만료는 거절과 같다
- 승인하면 실행기가 열기면 탭을 열고, 읽기면 아무것도 하지 않는다. 그다음 `{browserId, tabId, 등록 도메인, 주의 글, 승인할 때의 탐색 기록 번호}` 를 `BrowserCautionGrants` 에 둔다
- 승인이 남는지는 그 탭의 다음 도구 호출 때 CDP `Page.getNavigationHistory` 로 본다. 승인한 기록 번호부터 지금까지의 모든 항목이 같은 등록 도메인이면 남고, 하나라도 다르면 지운다. 다른 사이트로 갔다가 돌아온 것도 이렇게 알아챈다. 브라우저가 꺼지거나 Control Plane 이 다시 뜨면 메모리와 함께 사라지고 다시 묻는다(설계 DECISION5)
- 비서가 카드 없이 바로 읽는 것은 막지 않는다(스펙 DECISION70)
- 사람이 없는 실행이 남긴 카드는 지금 승인 줄처럼 할 일로 남는다. 나중에 승인하면 탭만 열고 승인을 기억하며 그 실행을 잇지 않는다(스펙 DECISION75). 원티드·LinkedIn 설계의 「승인한 카드로 이어 가기」 는 도구 집합 `BROWSER_APPROVAL_TOOLS` 에 이 동작을 더해 사람이 연 대화의 카드만 잇고, 사람이 없는 트리는 그 판정의 트리 조건으로 빠진다

**쓰기 카드의 주의 칸.** `browser_page_act` 에 선택 인자 `caution`(글)을 더한다. 있으면 그 카드의 주의가 켜진다. 승인 줄 인자에 `caution` 과 `caution_from_grant` 를 둔다.
그 탭에 남은 주의 승인이 있으면 비서가 쓰지 않아도 승인 때의 글로 주의를 켠다(스펙 DECISION77). 주의 표시는 화면을 그리는 데만 쓰고 실행과 판정에는 쓰지 않는다(스펙 DECISION69).

**카드의 그림.** 승인 카드는 PR5 의 그림 API 와 같은 일을 하는 `GET /api/v1/approvals/{id}/browser-frame` 으로 그 줄의 탭을 찍어 보인다. 주인의 줄이고 `PENDING` 일 때만 된다. 브라우저가 꺼져 있으면 204 이고 웹이 「화면을 보려면 브라우저를 켜요」 와 켜기 단추(지금 `/browser` 의 켜기 API)를 보인다.

### PR6 민감한 사이트의 로그인

로그인 설계 PR2 의 `SavedLogins.save` 앞에 「민감한 사이트인가」 를 둔다(스펙 DECISION82, DECISION85).
민감 여부는 `connector` 가 `LOGIN` 넘기기 줄을 적을 때 정해 그 줄의 인자에 `sensitive` 로 둔다. 같은 루트 실행 트리에서 그 등록 도메인에 주의 카드를 요청했거나, 비서가 `browser_login_request` 의 `sensitive: true` 로 요청했으면 참이다. `browser.login` 은 넘기기 줄에서 받은 값만 보고 `connector` 의 줄을 찾지 않는다(층 순서). 새 시간 값을 두지 않는다. 표시는 코드 목록이 아니라 비서가 남긴 요청에서만 온다.

- 민감한 사이트면 저장하지 않고 카드 응답의 `notice` 를 `ask_save` 로 둔다. 카드는 「이 사이트의 로그인 정보를 저장할까요?」 와 「저장」, 「저장 안 함」 을 보인다. 맡긴 일은 지금처럼 바로 잇는다
- `ask_save` 로 끝난 로그인은 넘기기를 `done` 으로 닫아 일을 잇되, 진행 기록(`BrowserLogins`)의 값은 넘기기와 따로 「저장 답 대기」 로 남긴다. 사람의 답이나 끝난 때부터 10분 가운데 먼저 오는 때 지운다. 웹은 닫힌 카드 자리에 저장 물음을 남긴다. 「저장」 은 새 요청 `POST .../handoffs/{h}/login/save` 이고 그 값으로 `save` 를 부른다. 10분이 지나 값이 없으면 「다음 로그인 때 다시 물을게요」 를 보인다
- 「저장 안 함」 은 그 사이트 줄을 값 없이 만들거나 찾아 `enabled` 를 끈다. 「지운 로그인의 기록」 에서 다시 켠다
- 답하지 않고 물음을 닫거나 10분이 지나면 값을 지우고 아무것도 남기지 않는다. 다음 로그인에 다시 묻는다

**은행 화면의 인증번호와 키패드.** 로그인 설계의 `CODE` 단계는 막는 사이트에서 없던 조건만 지운다(스펙 DECISION42). 보안 키패드 비밀번호 칸은 판정 식이 「글자를 직접 받지 않는 비밀번호 칸」(`readonly` 이거나 `inputmode="none"` 이거나 포커스 때 가상 키패드 요소가 뜨는 칸)을 `UNKNOWN` 으로 보아 원격 화면으로 간다(스펙 DECISION59). 아이디·비밀번호 칸이 처음부터 없던 원격 화면 로그인은 「한 번 더 넣어 주세요」 를 띄우지 않는다(스펙 DECISION58).

### PR6 비서가 요청하는 로그인 카드

새 도구 `browser_login_request(tab_id, sensitive)` 다. 판정 식이 `CREDENTIALS` 나 `USERNAME` 이면 로그인 설계의 `LOGIN` 넘기기 줄을 그대로 적는다. 아니면 `not_login_page` 다.
자동 로그인 신호는 `CREDENTIALS` 에서만 낸다. 아이디만 받는 화면은 이 도구로만 카드가 된다(스펙 DECISION79).
PR2 의 사이트 연결에서 첫 화면이 로그인이 아니면 모델이 로그인 링크를 누른 뒤 이 도구를 부른다.

### PR7 사람 몫 단추

`browser_page_act` 의 단계가 사람 몫 요소 하나뿐이고 그 요소의 까닭이 `secret` 이 아니면, 그 단계를 마지막 단계에서 멈추지 않고 카드로 받는다(스펙 DECISION56).
사람 몫 요소가 다른 단계와 함께 오면 지금처럼 그 앞에서 멈추지 않고 거절하며, 모델용 글은 「사람 몫 단추는 그 단추만 담아 다시 부른다」 다. 넘기기 `HUMAN_STEP` 은 새로 적지 않는다.

- 실행은 판정 식의 명령 `op: click` 에 `allow_human: true` 를 준다. 판정 식은 그 표시가 있을 때만 `human_only` 요소를 누른다. `secret` 칸에는 표시가 있어도 넣지 않는다(스펙 DECISION68 의 3)
- 직전에 화면을 다시 읽어 종류와 이름이 승인 때와 같을 때만 누르는 것은 지금 그대로다
- 그 탭의 지금 주소가 어느 플러그인의 `checkout_pages` 에 들면 카드를 띄우지 않고 `plugin_checkout` 과 「이 결제는 ○○ 플러그인으로 해요」(스펙 DECISION84). 아래 「PR7 플러그인 결제 화면」 이다
- 결제를 누른 뒤 결제 비밀번호나 인증이 뜨면 비서가 넘기기 카드를 낸다. 범용 도구가 넘기기를 내는 길은 로그인 설계 PR4 의 넘기기 카드다. PR4 가 아직이면 지금 `HUMAN_STEP` 넘기기를 같은 자리에 적는다(스펙 DECISION71)
- 주의 글은 비서 지침이 갖고 코드는 붙이지 않는다(스펙 DECISION83)

### PR7 네이버 쇼핑 결제 카드

지금은 주문서 채우기(`PURCHASE` 승인)가 금액 비교를 통과하면 결제 넘기기(`PAYMENT`)를 적는다. 이를 결제 카드로 바꾼다(스펙 DECISION73).

1. 플러그인의 주문서 채우기 결과는 지금 그대로 `PAYMENT_HANDOFF` 와 최종 금액, 예상 합계를 낸다
2. `connector.approval` 의 결과 판정(`ConnectorCheckoutOutcome`)은 넘기기 대신 같은 플러그인의 새 도구 `confirm_payment` 의 승인 줄을 Control Plane 이 적는다. 인자는 탭과 최종 금액이고, 예상 합계는 모델이 아니라 서버가 그 `PURCHASE` 승인 줄에서 가져와 넣는다. 위험도는 `PURCHASE` 이고 상시 허락과 대화 허락이 닫혀 있다
   - 이 도구는 모델이 부르지 못한다. 선언의 도구 정책에 새 값 `control_plane_only` 를 두고, 판정(hook 의 질의)은 그 도구의 모델 호출을 승인 줄 없이 거절한다. Control Plane 은 지금 승인 실행 길(대시보드의 도구 호출)로만 부른다. 예상 합계를 모델이 넣어 금액 비교를 건너뛰는 길을 막는다
3. 카드는 서버가 정한 「결제예요. 승인하면 ○○원을 결제해요」 를 주의로 보이고 두 금액을 보인다(스펙 DECISION78)
4. 승인하면 `confirm_payment` 가 그 탭의 최종 금액을 다시 읽어 승인한 값과 같을 때만 결제 단추를 누르고, 결제 뒤 화면을 기다린다. 결제 비밀번호나 인증 화면이면 `need: payment_auth` 넘기기를 낸다. 결제 완료 화면이면 주문 확인 도구(지금 `payment_context` 를 쓰는 도구)를 부른 결과를 돌려준다
5. 결제 인증 넘기기가 「다 했어요」 로 닫히면 지금 이어 가기처럼 비서가 주문 확인 도구를 부른다

`payment_context` 의 맥락은 결제 넘기기 줄 대신 `confirm_payment` 의 승인 줄에서 찾도록 `ConnectorPaymentContexts` 가 바뀐다. 금액이 크면 결제 카드를 띄우지 않고 멈추는 지금 금액 경계와 사람이 연 대화만 시작하는 것은 그대로다.

### PR7 플러그인 결제 화면

`assistant.json` 의 새 칸 `checkout_pages` 는 `https://` 로 시작하는 주소 앞부분의 목록이다. 네이버 쇼핑은 자기 결제 화면의 주소 앞부분을 적는다. 대시보드 plugin 은 모양만 검사한다.
판정은 PR2 의 `ConnectorSiteOwners` 와 같은 포트의 `checkout(user, url)` 이고, PR7 의 사람 몫 단추와 비서의 결제 카드 요청 앞에서만 본다. 읽기와 다른 쓰기는 막지 않는다.

### PR8 간편인증 카드

새 넘기기 단계 `SIMPLE_AUTH` 와 새 도구 `browser_simple_auth_request` 다(설계 DECISION6).

| 인자 | 뜻 |
| --- | --- |
| `tab_id` | 간편인증 화면이 열린 탭 |
| `apps` | 인증 앱 선택지 요소의 `ref` 목록 |
| `fields` | 본인 정보 칸의 `{ref, kind}` 목록. `kind` 는 `name`, `birth`, `gender_digit`, `rrn_back`(주민등록번호 뒷자리), `phone`, `carrier` 다 |
| `submit` | 인증 요청 단추의 `ref` |
| `entry` | 선택. 간편인증 화면을 여는 단추나 탭의 `ref`. 새 문서에서 그 화면을 다시 만들 때 누른다 |

- Control Plane 은 그 탭을 읽어 각 `ref` 가 그 화면의 요소이고 종류가 맞는지(칸은 `input` 이나 `select`, 앱과 단추는 누를 수 있는 요소) 보고, 요소의 이름(화면 글)을 카드에 쓴다. 모델이 쓴 이름은 쓰지 않는다
- 화면에 `fields` 에 없는 보이는 글자 칸이 있으면 카드 대신 원격 화면의 넘기기를 낸다. 화면이 묻는 칸은 모두 카드로 받는다(스펙 DECISION87). 비밀 칸(`type=password` 나 판정 식의 `secret`)은 `rrn_back` 으로만 받는다. 모델이 다른 종류로 적은 비밀 칸은 원격 화면으로 간다
- 값을 넣는 최소 경계는 로그인과 같다. 그 탭이 `https` 최상위 문서이고, 내부 주소가 아니며, 칸과 단추가 다른 출처의 끼워진 화면 안에 있지 않아야 한다. 넣기 직전에 주소를 다시 읽어 판정 때와 같은 호스트일 때만 넣는다
- 넘기기 줄은 로그인 설계의 `LOGIN` 과 같은 Control Plane 동작 줄 모양이고, `ref` 목록과 판정한 로그인 호스트를 인자에 둔다

**카드 API.** 로그인 설계의 카드 API 옆에 `GET`, `POST .../handoffs/{h}/simple-auth` 를 둔다. `POST` 는 `{app, name, birth, gender_digit, rrn_back, phone, carrier}` 를 받아 로그인 설계의 잠금 아래에서 앱을 누르고 칸에 넣은 뒤 요청 단추를 누른다. 본문 읽기와 값의 수명, 로그와 오류 응답에서 값을 빼는 것은 로그인 카드 API 와 같다. 카드의 `rrn_back` 칸은 비밀번호 칸처럼 가리고 응답을 받으면 비운다.
**값은 로그인처럼 잠금 아래 새로 연 문서에만 넣는다(설계 DECISION11).** 멈춘 탭에 남은 페이지 스크립트는 중계 연결을 닫아도 그 문서 안에서 돌아 넣은 값을 읽을 수 있기 때문이다.

1. 잠금을 잡고 그 브라우저의 중계 연결을 모두 닫는다(로그인 설계의 「PR1 로그인 탭과 잠금」 1). 연결이 닫히면 플러그인이 그 연결로 걸어 둔 새 문서용 스크립트도 함께 사라진다
2. 멈춘 탭의 지금 주소로 새 탭(인증 탭)을 연다. 간편인증 화면은 로그인 화면 안의 탭 전환 상태인 일이 많아, 비서가 카드 요청에 적은 `entry`(간편인증 화면을 여는 단추나 탭의 `ref`, 없을 수 있다)를 인증 탭에서 같은 차례와 종류, 이름의 요소로 찾아 누른 뒤 다시 판정한다
3. 인증 탭에서 카드 요청의 앱, 칸, 요청 단추가 모두 같은 차례와 종류, 이름으로 다시 잡히고 최소 경계(`https` 최상위, 내부 주소 아님, 다른 출처 끼워진 화면 아님, 같은 호스트)를 지날 때만 넣고 누른다
4. 하나라도 다시 잡히지 않으면 값을 넣지 않고 인증 탭을 닫은 뒤 멈춘 탭의 원격 화면으로 넘긴다. 새 문서에서 같은 화면을 만들 수 없는 사이트는 비밀번호와 같은 격리를 보장할 수 없어 카드로 받지 않는다

**값이 남아 있는 동안.** 인증 탭은 진행 기록이 있는 동안 에이전트가 쥔 탭이자 지킬 탭이다. 에이전트 도구의 목록, 읽기, 사진, 조작과 그림 API(PR5)에 나오지 않는다. 휴대폰 승인을 기다리는 동안 칸에는 값이 남아 있으므로 이 가림이 승인 기다림 내내 이어진다.

| 끝 | 칸 비우기와 탭 |
| --- | --- |
| 끝 판정(요청 단추와 칸이 사라지고 문서가 바뀜) | 칸이 이미 없다. 인증 탭을 멈춘 탭 대신 두고 넘기기를 닫으며 가림을 푼다 |
| 「그만할래요」, 카드 닫힘, 10분, 실패 판정, 원격 화면으로 넘김 | 고정 식으로 넣은 칸을 비운 뒤 인증 탭을 닫는다 |
| 사람이 「직접 할게요」 로 쥠 | 칸을 비우고 인증 탭을 닫은 뒤 넘긴다 |
| Control Plane 이 다시 뜸 | 로그인 설계의 기동 뒤 점검이 열린 `SIMPLE_AUTH` 넘기기의 브라우저에서 우리가 넣은 표시가 있는 탭을 찾아 칸을 비우고 닫는다 |

잠금은 넣고 누르는 동안만 잡고, 승인 기다림 동안에는 풀어 사람의 다른 일과 플러그인이 돈다. 그동안 인증 탭은 위 가림으로 지킨다.
실제 간편인증 화면(정부24 등)이 새 탭과 `entry` 로 다시 잡히는지는 PR8 이 시작할 때 사람 계정으로 화면을 한 번 확인한다. 잡히지 않는 사이트는 원격 화면으로 간다.
요청 뒤 카드는 「휴대폰의 ○○ 앱에서 승인해 주세요」 와 「로그인을 마쳤어요」 를 보이고 2초마다 그 탭을 본다. 요청 단추와 칸이 사라지고 문서가 바뀌면 끝이다(스펙 DECISION92). 끝나면 지금 `done` 닫기로 잇는다.

### PR8 본인 정보 저장

로그인 설계 PR2 의 `browser_saved_login` 에 컬럼 `kind`(`LOGIN`, `SIMPLE_AUTH`)와 `identity_sealed` 를 더한다(설계 DECISION7). 본인 정보는 사이트마다 한 줄이다(스펙 DECISION88). 같은 사이트에 로그인 줄과 간편인증 줄이 함께 있을 수 있어 유일 제약을 `(user_id, site)` 에서 `(user_id, kind, site)` 로 바꾼다. `site` 와 `login_host` 의 뜻은 로그인 줄과 같다.
`identity_sealed` 는 `{app, name, birth, gender_digit, rrn_back, phone, carrier}` 가운데 받은 칸만 담은 JSON 의 암호문이다. 아이디·비밀번호 칸은 비어 있다.

**보호 수준(스펙 DECISION87).** 주민등록번호 뒷자리는 새면 바꿀 수 없어, 로그인 비밀번호와 같은 장치에 아래를 더한다.

| 장치 | 로그인 비밀번호 | 본인 정보 |
| --- | --- | --- |
| 암호화 | 주인의 데이터 key 와 `TextCipher`, 줄과 칸을 묶은 AAD. 원문이 DB 에 한 번도 쓰이지 않는다 | 같다 |
| 넣는 곳 | 저장할 때의 `login_host` 의 `https` 최상위 화면만 | 같다. 다른 사이트에는 넣지 않는다 |
| 넣는 문서와 그 뒤 | 잠금 아래 새로 연 로그인 탭. 값이 있는 동안 에이전트 도구에서 가리고 성공 밖의 끝에서 칸을 비운다 | 같다(「PR8 간편인증 카드」 의 인증 탭과 끝 표). 새 문서로 화면을 만들지 못하면 넣지 않는다 |
| 꺼낼 때 | 「PR3 꺼내기 전 확인」 과 기록, 막은 꺼내기의 알림, 1시간 3번 상한 | 같다. 5번은 「그 탭이 이 넘기기 줄의 탭이고 최상위 호스트가 `login_host` 이며 판정한 칸이 그대로 있다」 다 |
| 응답과 화면 | 아이디만 목록 응답에서 푼다 | 이름, 휴대폰 뒤 네 자리, 앱 이름만 목록 응답에서 푼다. 주민등록번호 뒷자리, 생년월일, 성별 숫자는 어느 응답에도 없다 |
| 푸는 자리 | 넣기 직전과 목록 | 넣기 직전과 목록(위 세 칸만). 넣기 직전에는 화면이 묻는 칸만 꺼내고 나머지는 풀어도 쓰지 않고 지운다 |

이 표가 비밀번호와 같은 수준 이상이다. 더 막는 것은 주민등록번호 뒷자리를 주인에게도 다시 보이지 않는 것이다(로그인 스펙 DECISION8 의 「비밀번호를 다시 보이는 단추」 가 없는 것과 같다).

| 때 | 동작 |
| --- | --- |
| 간편인증을 마침 | 로그인 저장과 같다. PR6 의 민감 표시가 있으면 `ask_save` 로 묻고, 없으면 묻지 않고 저장한다. 스위치가 꺼진 사이트는 저장하지 않는다. 기록 `SAVED` 나 `REPLACED`(스펙 DECISION88) |
| 「저장 안 함」 | 그 사이트 줄을 값 없이 두고 `enabled` 를 끈다. 다음부터 묻지 않는다 |
| 같은 사이트의 다음 간편인증, 사람이 연 대화 | 도구가 카드를 내기 전에 저장값을 꺼내 위 인증 탭 길로 앱과 칸을 채우고 요청까지 누른다. 알림 줄 「저장한 본인 정보로 ○○ 간편인증을 요청했어요」, 기록 `USED`. 카드는 승인 기다림 단계로 뜬다(스펙 DECISION89) |
| 같은 사이트, 사람이 없는 트리 | 저장값을 꺼내지 않는다. 카드가 할 일로 남고 사람이 「인증 요청」 을 누르면 저장값으로 채워 요청한다 |
| 다른 사이트 | 저장값을 쓰지 않는다. 빈 카드가 뜬다 |
| 화면이 저장에 없는 칸을 묻거나 저장한 앱 이름의 선택지가 없음 | 카드가 그 칸이나 선택지만 보이고 나머지는 채워 둔다. 넣은 값으로 저장값을 바꾸고 기록 `REPLACED` 다(스펙 DECISION93) |

목록 API 는 이 줄을 「○○ 간편인증」 으로 낸다. 같은 사이트에 로그인 줄과 간편인증 줄이 함께 있을 수 있으므로, 목록의 `items` 와 `deleted` 항목마다 `kind`(`login`, `simple_auth`)를 더하고, 로그인 설계의 `PATCH`, `DELETE /api/v1/browser/saved-logins/{site}` 는 질의 `kind` 를 받는다. 없으면 `login` 으로 읽어 PR2 와 PR3 의 웹이 그대로 돈다. 서버는 `(user_id, kind, site)` 로 그 줄 하나만 찾아 고친다. 「끊기」 의 쿠키 지우기는 그 사이트의 쿠키라 어느 줄을 끊어도 같지만, 값과 스위치는 고른 줄만 바꾼다. 「끊기」 는 값을 지우고 그 사이트의 쿠키를 PR3 의 「끊기」 와 같은 범위로 지운다. 값 없이 스위치만 꺼진 줄은 「지운 로그인의 기록」(`deleted`)에 보이고 그 자리에서 다시 켠다.

## 다른 기능과의 순서

| 기능 | 경계와 순서 |
| --- | --- |
| 대화 안 로그인 PR1(다른 worker 가 구현 중) | 로그인 카드, `LOGIN` 넘기기, 판정 식, 잠금을 만든다. 이 기능의 PR2 는 그 PR1 과 PR5(연결 칸 카드)가 머지된 뒤다. PR5 의 카드 틀은 그 PR1 의 `login-card.tsx` 를 옮겨 쓴다 |
| 원티드·LinkedIn 설계의 두 번째 PR(`jon890/linkedin-design`) | 쓰기 판정, 승인 없는 누르기와 탭 열기·닫기, 승인한 카드로 이어 가기를 만든다. 그 설계의 「다른 기능과의 순서」 표와 같다. 이 기능의 PR6, PR7 은 그 PR 뒤다. PR6 의 주의 동작을 `BROWSER_APPROVAL_TOOLS` 에 더하고, PR7 의 거절 글이 「사람 몫 단추는 그 단추만 담아 다시 부른다」 는 뜻이라 그 설계의 LinkedIn 지침을 고치지 않는다. 두 스펙의 결정이 부딪치는 곳은 찾지 못했다 |
| 플러그인 폴더 옮기기 PR #1001(`jon890/connectors-move`) | `hermes/connectors/` 를 루트 `connectors/` 로 옮긴다. 이 문서는 플러그인 파일을 경로 대신 플러그인 이름으로 가리킨다. PR2, PR7 은 그때의 경로를 쓴다 |
| 연결 화면 안내 지우기 PR #1000 | 연결 카드의 사이트 로그인 안내를 지웠다. 이미 머지됐고 PR3 은 그 위에서 같은 화면을 고친다 |
| 대화 안 로그인 PR4(나머지 넘기기를 대화 카드로) | 나중에 머지되는 쪽이 넘기기 카드를 PR5 의 카드 틀에 넣는다. PR5 가 먼저면 PR4 가 그 틀로 카드를 그리고, PR4 가 먼저면 PR5 가 그 카드를 틀로 옮긴다 |
| 기본 대화 하나 PR1(#953), PR2(#954) | 대화 하나와 탭 바, 연결 뒤 붙이기. 이미 머지됐다. PR5 가 그 머리 줄을 고친다 |

PR 차례는 스펙 「범위」 그대로다. PR1, PR4 는 다른 PR 을 기다리지 않는다. PR2 는 대화 안 로그인 PR1, PR5 뒤다. PR3 은 PR2 와 대화 안 로그인 PR2 뒤다. PR6, PR7 은 원티드·LinkedIn 두 번째 PR 뒤이고 PR7 은 PR6 뒤다. PR8 은 PR6 과 대화 안 로그인 PR3(꺼내기 전 확인) 뒤다. 스펙의 선행 조건은 대화 안 로그인 PR2 이지만, 저장값을 꺼내기 전 확인을 PR3 이 만들어 하나 늘렸다.

**PR 크기 어림.** 운영 코드 상한은 1500줄이다(`scripts/pr/pr-size.mjs`).

| PR | 어림 | 넘칠 때 나누는 자리 |
| --- | --- | --- |
| PR1 | 300줄 | |
| PR2 | 900줄 | 맡는 사이트(선언, 카탈로그, 도구 거절)와 연결 도구 |
| PR3 | 600줄 | |
| PR4 | 400줄(그 설계의 어림) | |
| PR5 | 1400줄 | 카드 틀과 이름 없애기(웹만), 브라우저 카드와 상태 줄 |
| PR6 | 1300줄(지우는 파일 제외) | 사이트 목록 지우기와 로그인 저장 물음, 주의 카드 |
| PR7 | 1000줄 | 범용 사람 몫 단추, 네이버 쇼핑 결제 카드 |
| PR8 | 1100줄 | 간편인증 카드, 본인 정보 저장 |

## 함께 고칠 문서

각 PR 이 구현과 함께 고친다([rule-53](../../code-rules/rule-53.md)). 스펙의 「다른 스펙의 결정 변경」 표가 바꿀 곳을 갖고, 아래는 지금 동작 문서의 자리다.

- PR1: [에이전트의 내 브라우저 조작](../agent-browser.md) 의 「켜기 스위치」, [사용자 브라우저](../user-browser.md) 의 「요구」, [`backend/docs/data-schema.md`](../../../backend/docs/data-schema.md) 의 `app_user`, `user_browser`
- PR2: [플러그인 연결](../connector.md) 의 「화면」, 플러그인 README 의 「assistant.json」, [서비스 개념 설계](../service-concepts/design.md) 의 「개념 목록 지침」
- PR3: [플러그인 연결](../connector.md) 의 「화면」, [대화 안 로그인](../in-chat-login.md)
- PR5: [대화와 대기열](../chat.md), [함께 보기](../browser-cowork.md), [기본 대화 하나](../single-chat-ui.md)
- PR6: [에이전트의 내 브라우저 조작](../agent-browser.md) 의 「도구」, [rule-65](../../code-rules/rule-65.md), `data-schema.md` 의 그룹 설정 줄, 관리자 화면 문서
- PR7: [네이버 쇼핑](../naver-shopping.md), [플러그인 정책](../connector-policy.md) 의 `PURCHASE` 줄과 `payment_context`
- PR8: [대화 안 로그인](../in-chat-login.md), `data-schema.md` 의 `browser_saved_login`, [`docs/code-architecture.md`](../../code-architecture.md) 의 「비밀값을 두는 곳」

## 실패와 일관성

- **메모리 상태가 사라질 때.** `BrowserRunTabs` 와 `BrowserCautionGrants`(승인 기억)는 Control Plane 이 다시 뜨면 사라진다. 카드는 그림 없이 「끝났어요」 나 기다림 상태로만 보이고, 주의 승인은 다시 묻는다. 둘 다 더 닫히는 쪽이다. 승인 전 막기와 거절 뒤 막기는 DB 줄로 판정하므로 사라지지 않는다
- **탐색 기록의 한계.** 주의 승인 유지는 탐색 기록 항목의 주소로 본다. 사이트가 `location.replace` 로 항목을 바꾸면 다른 사이트를 다녀온 것을 놓칠 수 있다. 측정해 보지 않았고, 놓쳐도 주의 승인을 받은 사이트로 돌아온 경우라 읽기 범위는 같다
- **주의 대기와 승인 사이의 경합.** 주의 카드를 요청한 뒤 비서가 같은 탭을 읽으면 `caution_pending` 이다. 판정은 메모리 표 하나의 잠금 안에서 한다
- **쿠키 지우기 표시.** 「켜질 때 지울 쿠키」 는 켠 뒤 중계를 열기 전에 지운다. 지우기가 실패하면 표시를 남기고 그 브라우저의 중계와 에이전트 도구를 열지 않은 채 브라우저를 끈다. 지우지 못한 로그인을 비서가 쓰게 두지 않는다
- **연결 동작 줄의 `then` 표시.** 같은 줄을 두 실행이 거듭 고쳐도 참으로만 바뀐다. 갱신은 그 줄의 행 잠금 아래에서 한다
- **결제 카드.** `confirm_payment` 는 승인 줄 하나에 한 번만 돈다(지금 승인 실행 규칙). 금액을 다시 읽어 다르면 누르지 않고 `amount_changed` 로 끝난다. 누른 뒤 결과를 모르면 지금 `UNKNOWN` 처리와 같다
- **배포 순서.** PR1 은 마이그레이션(컬럼 더하기) 뒤 코드, 그 뒤 옛 컬럼 지우기다. PR2 와 PR7 은 대시보드 plugin 이 먼저다. 옛 plugin 은 새 칸을 내지 않아 지금 동작이다. PR6 은 그룹 설정 줄을 지우므로 되돌리면 관리자 목록이 비어 있다. 되돌릴 때 기본 목록은 코드와 함께 돌아온다
- **되돌리기.** PR7 의 결제 카드는 운영 끄기 값을 두지 않는다. 문제가 나면 관리자가 네이버 쇼핑 플러그인을 끄거나 PR 을 되돌린다. PR8 의 저장은 로그인 설계의 운영 끄기 값(`assistant.browser.saved-login-enabled`)이 함께 끈다

## 검증 전략

| ID | 경계와 환경 | 무엇을 보는가 |
| --- | --- | --- |
| REQ1 | `ServiceConnectsTest`(새로 만든다), `McpServiceConnectToolTest`, `web/test/browser/service-connect.spec.ts`(넓은 화면과 360px) | 플러그인 번호, 맡는 사이트의 주소, 맡지 않는 사이트, 계정 제공자 주소가 각각 연결 칸 카드, 연결 칸 카드, 로그인 카드, 로그인 카드가 된다. 카드 이름은 카탈로그와 이름표에서 온다. 같은 대상의 거듭 부탁은 줄 하나이고 웹이 그 카드로 옮긴다. 끊은 뒤 다른 실행에서 다시 부탁하면 새 줄이 생긴다. `then` 을 바꾸면 해시도 바뀐다. PR6 전 막는 사이트는 알림 줄로 끝난다. 답에 `/connections` 링크가 없다 |
| REQ2 | `ConnectorHandoffsTest`, `ServiceConnectsTest`, 가짜 Hermes 통합 테스트 | `then` 거짓은 알림 줄만, 참은 정해 둔 글로 잇는다. `READY` 는 카드 없이 「이미 연결돼 있어요」. 칸 없는 플러그인의 확인이 로그인으로 실패하면 로그인 카드가 이어 뜨고, 로그인 뒤 확인을 다시 불러 「연결됐어요」 가 남는다(스펙 DECISION76) |
| REQ3 | `ConnectorCatalogDecoderTest`, 대시보드 plugin 테스트, `McpBrowserTabToolsTest` | 선언의 검사와 버리기, 맡는 사이트와 그 아래 호스트의 거절 세 가지(쓰지 않게 함, 연결됨, 연결 안 됨), 연결 안 됨에서 Control Plane 이 `then` 참인 카드를 직접 적음, 승인 없는 누르기의 `href` 판정, 탭 목록의 `plugin` 칸 |
| REQ4 | `SavedLoginControllerTest`, `web/test/browser/connections.spec.ts` | 한 목록, 세 필터가 나누는 줄(저장한 로그인과 「다시 연결 필요」 는 「연결함」, 지운 기록은 「전체」 만)과 주소의 필터 값, 「끊기」 의 409 와 지우는 쿠키의 범위(등록 도메인, 아래 호스트, 서비스 도메인, 다른 사이트는 남음), 꺼진 브라우저의 지울 표시가 켠 직후 중계보다 먼저 처리된다 |
| REQ5 | 그 설계의 검증 그대로 | |
| REQ6 | `BrowserAgentControlTest`, `UserBrowserServiceTest`, `McpBrowserTabToolsTest` | 새 컬럼 판정, 지웠다 다시 만들어도 끈 값 유지, 켜는 트리와 켜지 않는 트리, 세 안내 줄이 한 실행에 한 번 |
| REQ7 | `BrowserCautionGrantsTest`(새로 만든다), `ControlPlaneApprovalsTest`, `McpBrowserTabToolsTest`, `web/test/browser/approval-card.spec.ts` | 목록 없이 은행 모양 합성 사이트가 열리고 읽힌다. 주의 요청 뒤 승인 전 읽기와 같은 도메인 열기는 `caution_pending` 이고 Control Plane 을 다시 띄워도 그대로다. 거절 뒤에는 그 트리에서 `caution_rejected` 다. 승인 뒤 같은 사이트는 읽히고 다른 사이트로 갔다 오면 다시 묻는다. 주의 승인 탭의 쓰기 카드에 주의가 저절로 켜진다. 사람이 없는 실행이 남긴 열기 주의 카드는 나중에 승인해도 탭만 열고 자동 turn 을 열지 않는다(스펙 DECISION75) |
| REQ8 | `BrowserLoginDriverTest`, `SavedLoginsTest`, `web/test/browser/login-card.spec.ts` | 민감 표시가 있는 사이트는 `ask_save` 와 두 단추이고 일을 이어 간 뒤에 「저장」 을 눌러도 저장된다, 「저장 안 함」 은 스위치를 끄고 다음에 묻지 않으며, 답 없이 닫으면 남는 값이 없다. 보안 키패드 칸은 `UNKNOWN`. 아이디만 받는 합성 화면은 자동 신호를 내지 않고 `browser_login_request` 로만 카드가 된다(스펙 DECISION79) |
| REQ9 | `BrowserRunTabsTest`(새로 만든다), `BrowserFrameControllerTest`, `web/test/browser/browser-card.spec.ts` | 루트와 하위 실행이 같은 카드, 상태 세 가지, 끝난 카드에 그림이 없다. 그림 API 는 남의 대화, 끝난 항목, 꺼진 브라우저에서 그림을 주지 않고 `no-store` 다. 카드가 화면 밖이면 그림을 부르지 않는다 |
| REQ10 | `web/test/node/status-line.test.ts`, `web/test/browser/browser-card.spec.ts` | 상태 표의 우선순위, 도구 사이에 앞 상태 유지, 앞 답의 카드는 보이지 않음, 360px 에서 앱 이름과 바뀜 |
| REQ11 | `web/test/browser/` 의 카드 스냅샷 | 네 카드가 같은 틀이다 |
| REQ12 | 위 테스트의 합성 비밀값 검사 | 연결 칸과 로그인 값이 가짜 Hermes 요청, 도구 인자와 결과, 실행 기록, 알림 줄, 로그에 없다. 그림 응답이 저장되지 않는다 |
| REQ13 | `web/test/browser/conversation-header.spec.ts` | 기본 대화와 보관함 대화, 기본 비서의 답과 전문 에이전트의 답, 맡김 줄 |
| REQ14 | `BrowserPageActsTest`, `page-read` 브라우저 테스트, `McpBrowserTabToolsTest` | 사람 몫 요소 하나의 카드는 승인하면 누르고, 다른 단계와 묶이면 거절된다. `secret` 칸은 표시가 있어도 넣지 않는다. 선언한 결제 화면에서는 `plugin_checkout` |
| REQ15 | `ConnectorCheckoutOutcomeTest`, 네이버 쇼핑 플러그인 테스트, `web/test/browser/approval-card.spec.ts` | 결제 카드의 두 금액과 서버 문구, 예상 합계가 `PURCHASE` 줄에서 옴, 모델의 `confirm_payment` 호출은 거절, 승인 뒤 금액이 다르면 누르지 않음, 결제 인증 넘기기. 주의 칸의 노란 바탕과 「주의!」 머리, 비서의 글이 따로 보임 |
| REQ16 | `BrowserSimpleAuthTest`(새로 만든다), `web/test/browser/simple-auth-card.spec.ts` | 합성 간편인증 화면에서 `ref` 검사, 목록 밖 글자 칸이나 `rrn_back` 밖으로 적은 비밀 칸이면 원격 화면, 주민등록번호 뒷자리 칸을 받아 넣음, `http`·끼워진 다른 출처·내부 주소에는 넣지 않음, 잠금 아래 새 인증 탭에서 `entry` 를 눌러 같은 요소를 다시 찾아 넣고 누름, 다시 잡히지 않으면 넣지 않고 원격 화면, 멈춘 탭에 심은 합성 스크립트가 값을 받지 못함, 값이 있는 동안 인증 탭이 목록·읽기·사진·그림에 나오지 않음, 끝 표의 모든 경로에서 칸이 비고 탭이 닫힘, 끝 알아채기와 「로그인을 마쳤어요」. 본인 정보가 기록과 로그에 없다 |
| REQ17 | `SavedLoginsTest`, `SavedLoginControllerTest` | 같은 사이트의 로그인 줄과 간편인증 줄을 `kind` 로 따로 끄고 끊음, 민감 표시가 있을 때만 묻는 저장, 사이트마다 따로인 줄, 같은 사이트만 저절로 요청하고 다른 사이트는 빈 카드, 알림 줄, 주민등록번호 뒷자리가 목록과 어느 응답에도 없음, 사람이 없는 트리는 꺼내지 않음, 바뀐 칸의 바꾸기, 목록의 가린 값, DB 에 원문 없음 |

배포 뒤에는 품질 묶음으로 확인할 수 없는 것만 사람 계정으로 한 번 왕복한다(루트 `AGENTS.md`). 실제 사이트 로그인과 쿠키 지우기(PR2, PR3), 실제 Google 단추(PR4), 실제 네이버 결제(PR7, 소액), 실제 간편인증(PR8)이다. 「연결해 줘」 의 카드 고르기와 「연결됐어요」 는 서비스 연결 묶음 문항으로 둔다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 에이전트 사용 스위치의 자리 | `app_user.browser_agent_off_at` 새 컬럼. `user_browser.agent_control_at` 은 지운다 | 작성자 | 스펙 DECISION36 은 브라우저를 지워도 끈 값을 기억해야 한다. 사용자당 하나인 값이라 「테이블을 추가하는 기준」 대로 사용자 본체 컬럼에 둔다. 비어 있음을 켜짐으로 두면 스펙 DECISION51 의 「배포 때 모두 켬」 이 DML 없이 된다 |
| DECISION2 | 「이어 할 일」 표시를 두는 곳 | 연결 동작 줄의 `args_json` | 작성자 | 그 줄이 카드의 수명과 같고 이미 암호문 인자 칸이 있다. 새 컬럼을 늘리지 않는다 |
| DECISION3 | 브라우저 카드가 보일 탭을 아는 방법 | 루트 실행마다 마지막 탭 하나를 JVM 메모리에 둔다 | 작성자 | 스펙 DECISION25 로 그림을 저장하지 않는다. 탭 번호를 DB 에 두면 끝난 뒤에도 남는다. 다시 뜨면 그림 없는 카드가 되어 닫히는 쪽이다 |
| DECISION4 | 그림을 주는 방식 | 카드가 보일 때 2초마다 부르는 JPEG 응답. 화면 흐름(지금 원격 화면의 WebSocket)을 쓰지 않는다 | 작성자 | 카드가 여럿이어도 보이는 것만 부른다. 원격 화면 흐름은 사람 입력과 잠금이 붙어 있어 작은 그림에 무겁다 |
| DECISION5 | 주의 승인을 기억하는 곳과 끝 | `BrowserCautionGrants`(JVM 메모리). 탐색 기록에 다른 등록 도메인이 하나라도 끼면 끝 | 작성자 | 스펙 DECISION70 의 「그 탭이 다른 사이트로 갔다 오거나 브라우저가 꺼지면 끝」 을 시간 값 없이 지킨다. 도구 호출 사이에 갔다 온 것도 탐색 기록으로 알아챈다. 다시 뜨면 다시 묻는 쪽으로 틀린다 |
| DECISION6 | 간편인증의 넘기기 | 새 단계 `SIMPLE_AUTH` 와 새 카드 API. 로그인 설계의 잠금과 새 로그인 탭을 그대로 쓴다 | 작성자 | 칸 종류와 앱 고르기가 아이디·비밀번호 카드와 달라 `LOGIN` 단계에 섞으면 카드 응답이 두 모양이 된다. 값을 Control Plane 만 새 탭에 넣는 경계는 로그인과 같아야 한다 |
| DECISION7 | 본인 정보를 두는 곳 | `browser_saved_login` 에 `kind` 와 `identity_sealed` 를 더하고 사이트마다 `SIMPLE_AUTH` 줄 하나. 유일 제약은 `(user_id, kind, site)` | 작성자 | 스펙 DECISION88 이 사이트마다 저장하고, REQ17 이 기록, 스위치, 목록, 끊기, 사용자 정리를 저장한 로그인과 같게 정했다. 같은 표에 두면 그 장치를 그대로 쓴다. 새 테이블은 만들지 않는다 |
| DECISION8 | 맡는 사이트 판정의 자리 | `mcp` 의 브라우저 도구 앞, `connector` 가 구현하는 포트 | 작성자 | 연결 상태와 관리자 정책은 `connector` 가 갖는다. `browser` 에 두면 위 층을 불러야 한다 |
| DECISION9 | 결제 카드의 실행 | 플러그인의 새 도구 `confirm_payment` 를 Control Plane 이 승인 줄로 적고, 승인하면 금액을 다시 읽어 같을 때만 누른다 | 작성자 | 스펙 DECISION73 의 「금액 비교는 플러그인 코드의 안전 경계」 를 지킨다. 지금 승인 실행 길(한 번만, 승인한 인자로)을 그대로 쓴다 |
| DECISION11 | 간편인증 값을 넣는 문서 | 로그인처럼 잠금 아래 새로 연 인증 탭에만 넣는다. 탭 전환 상태는 비서가 적은 `entry` 를 다시 눌러 만들고, 다시 잡히지 않으면 원격 화면으로 넘긴다. 값이 있는 동안 인증 탭을 에이전트 도구와 그림에서 가리고, 모든 끝에서 칸을 비운다 | 작성자 | 스펙 DECISION87 이 비밀번호와 같은 수준 이상의 보호를 요구한다. 멈춘 탭에 넣으면 중계를 닫아도 그 문서에 남은 스크립트가 주민등록번호 뒷자리를 읽는다(독립 verify P1). 그 탭에 넣는 편이 더 많은 사이트를 카드로 받지만, 격리를 보장하지 못하는 화면은 사람이 원격 화면에서 직접 넣는 쪽으로 틀리게 한다 |
| DECISION12 | 모델이 부르지 못하는 플러그인 도구 | 도구 정책의 새 값 `control_plane_only`. 판정이 모델 호출을 거절하고 Control Plane 의 승인 실행만 부른다 | 작성자 | 결제 도구의 예상 합계를 모델이 정하면 금액 비교(스펙 DECISION73)를 건너뛴다. 도구를 Hermes 목록에서 숨기는 것은 대시보드의 도구 정의 반영을 바꿔야 해 판정에서 막는 쪽이 작다 |
| DECISION10 | 끼워진 화면의 사진 판정 | 모든 프레임에 붙어 비밀 칸을 보고, 붙지 못한 다른 출처 프레임이 있으면 찍지 않는다 | 작성자 | 스펙의 「다른 스펙의 결정 변경」 이 방법을 설계에 넘겼다. 칸을 볼 수 없는 프레임을 입력 칸이 있는 것으로 보면 목록 없이 닫히는 쪽으로 틀린다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION3, DECISION10, DECISION11, DECISION12, 설계 DECISION8 | architecture | PR2 에서 루트 `docs/adr/` 에 새 ADR 을 쓴다. 플러그인이 맡는 사이트로는 브라우저 도구가 가지 않고 Control Plane 이 플러그인으로 보낸다. [ADR-20261129 / plugin-safety-boundary](../../adr/ADR-20261129-plugin-safety-boundary.md) 와 링크한다 | 플러그인 README 의 「assistant.json」, 이 문서의 「PR2 맡는 사이트」 |
| 스펙 DECISION5, DECISION36, 설계 DECISION1 | security-policy | PR1 에서 [ADR-20261128 / agent-browser](../../adr/ADR-20261128-agent-browser.md) 에 개정 줄을 단다. 두 스위치가 모두 켜진 동안만 쓰는 결정은 그대로이고 사용자 스위치의 처음 값과 자리만 바뀐다 | 이 문서의 「PR1 브라우저 준비」 |
| 스펙 DECISION65, DECISION66, DECISION68, DECISION69, DECISION70, DECISION77, DECISION79, DECISION80, DECISION82, DECISION85, DECISION21, DECISION22, DECISION23, DECISION42, DECISION49, 설계 DECISION5, DECISION10 | security-policy | PR6 에서 루트 `docs/adr/` 에 새 ADR 을 쓴다. 사이트 목록 대신 비서가 판단한 주의 카드와 사람의 승인, 코드의 최소 경계다. [ADR-20261128 / agent-browser](../../adr/ADR-20261128-agent-browser.md) 와 원티드·LinkedIn 두 번째 PR 의 ADR 에 대체된 부분을 적는다 | 이 문서의 「PR6」 절, 공통 실행 지침 |
| 스펙 DECISION67, DECISION56, DECISION57, DECISION71, DECISION72, DECISION73, DECISION78, DECISION83, DECISION84, 설계 DECISION9, DECISION12 | security-policy | PR7 에서 루트 `docs/adr/` 에 새 ADR 을 쓴다. [ADR-20261113 / purchase-checkout](../../adr/ADR-20261113-purchase-checkout.md), [ADR-20261129 / plugin-safety-boundary](../../adr/ADR-20261129-plugin-safety-boundary.md) 에 대체된 부분을 적는다 | 이 문서의 「PR7」 절, [플러그인 정책](../connector-policy.md) |
| 스펙 DECISION86 부터 DECISION93, 설계 DECISION6, DECISION7, DECISION11 | architecture | PR8 에서 대화 안 로그인 PR2 가 쓴 로그인 정보 보관 ADR 에 개정 줄을 달거나, 그 ADR 에 링크한 새 ADR 을 쓴다 | 이 문서의 「PR8」 절 |
| 설계 DECISION2, DECISION3, DECISION4 | architecture | 필요 없음. 지금 모듈과 넘기기 계약 안의 배치와 값이다 | 이 문서의 각 절 |
| 스펙 DECISION9, DECISION27, DECISION44 | 필요 없음 | 화면 배치라 스펙과 바뀐 기능 문서가 갖는다 | 스펙 REQ9 부터 REQ11, REQ13 |
