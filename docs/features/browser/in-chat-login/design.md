# 로그인 정보 보관과 대화 안 로그인 기술 설계

스펙은 [spec.md](spec.md)(사용자 확인 2026-11-30, 2026-12-01 사용자 결정 DECISION48, DECISION49 더함)다. 이 문서는 기능 전체의 경계와 PR1, PR2, PR3, PR5 의 상세, PR4 의 경계를 갖는다.
본문의 「설계 DECISION」 은 이 문서의 결정 표, 「스펙 DECISION」 은 스펙의 결정 표다.

## PR1 배포 순서

먼저 기존 로그인 넘기기를 답 아래 카드에 붙인다. 카드의 「화면 보기」가 넘긴 탭의 원격 화면을 연다. 「다 했어요」는 기존 닫기 API로 처음 닫은 때만 정해 둔 글을 보내 맡긴 일을 잇는다. 이 단계의 카드는 연결된 플러그인의 이름을 표시한다.

아래의 로그인 화면 판정, 아이디·비밀번호·인증번호 입력, 사이트 이름표, 새 로그인 탭과 중계 보호는 두 번째 PR의 범위다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | PR1. 플러그인의 `need: login` 넘기기는 지금 판정 줄(`connector_action`)에 그대로 적힌다. 에이전트 브라우저 도구는 읽은 탭이 로그인 화면이면 Control Plane 동작 줄(`connector_id` 가 `fos-assistant`)에 `LOGIN` 넘기기를 적는다(「PR1 에이전트 도구의 로그인 신호」). 웹은 `need` 가 `LOGIN` 인 넘기기를 옆 패널 대신 그 실행의 답 아래에 로그인 카드로 그리고, 보고 있는 대화면 펼친다. 사이트와 이름은 Control Plane 이 탭 주소로 정해 카드 응답에 넣는다(「PR1 사이트와 이름」) |
| REQ2 | PR1. `browser.login` 의 운전기(`BrowserLoginDriver`)가 고정 식 `login-form.js` 로 단계를 판정하고, 카드 API 가 받은 값을 Control Plane 이 새로 연 로그인 탭의 칸에 CDP 글자 넣기로 넣어 제출한 뒤 다음 단계를 돌려준다(「PR1 로그인 화면 판정」, 「PR1 로그인 탭과 잠금」, 「PR1 카드 API」). 칸을 알아보지 못하는 단계면 웹이 그 카드 자리에 지금 화면 부품을 연다 |
| REQ3 | PR2. 카드 로그인이 끝 단계에 닿으면 진행 기록(`BrowserLogins`)의 값을 `SavedLogins.save` 에 넘긴다. 원격 화면으로 끝낸 사이트는 제출할 때 받은 값을 쓰고, 없으면 카드가 다시 넣는 칸을 보인다(「PR2 저장」) |
| REQ4 | PR3. `BrowserRelogin.attempt` 가 저장한 값으로 같은 운전기를 돌린다. 플러그인 넘기기는 fos-ctx 가 알림의 응답을 기다려 결과를 바꾸고, 에이전트 도구는 MCP 도구 안에서 다시 로그인한 뒤 다시 읽는다("PR3 같은 실행 안에서 이어 가기"). 시간 상한을 넘으면 대기 메시지로 잇는다 |
| REQ5 | PR3. 운전기의 결과가 `DONE` 이 아니면(휴대폰 승인을 기다리는 `SETTLED` 포함) 그 넘기기를 카드로 알리고, 카드는 운전기가 쓰던 로그인 탭을 이어받아 단계를 보인다. 틀린 비밀번호가 확실할 때만 줄의 상태를 `RECHECK` 로 바꾼다. 상한은 실제 시도만 센다. 승인한 주문서 채우기는 기다림 줄을 적은 뒤 다시 로그인하고, 성공하면 같은 승인의 이어 가기를 Control Plane 이 부른다(「PR3 승인한 주문서 채우기」) |
| REQ6 | PR2. `browser_saved_login` 의 아이디와 비밀번호 칸을 주인의 데이터 key 와 그 바이트 입구 `BinaryCipher` 로 감싼다. key 를 쓸 수 없으면 저장하지 않는다(「PR2 저장 표」) |
| REQ7 | PR1 부터. 값은 웹 서버 라우트에서 운전기까지 바이트로만 가고, CDP `Input.insertText` 인자 밖에서 읽지 않는다. 값은 잠금 아래 Control Plane 이 연 새 문서에만 넣고, 성공 밖의 모든 끝에서 칸을 비운 뒤 잠금을 푼다. 넣는 동안 플러그인의 중계 연결은 그 브라우저 전체에서 닫고, 에이전트 도구에는 로그인 탭을 가린다(「PR1 로그인 탭과 잠금」). 합성 비밀값 검사가 로그, 응답, 기록, Hermes 요청을 본다(「검증 전략」) |
| REQ8 | PR1 부터. 운전기가 넣기 직전에 탭 주소를 다시 읽어 `https` 최상위이고, 처음 판정한 로그인 호스트와 같으며, 그 호스트가 로그인을 막는 사이트가 아니고, 비밀번호 칸이 하나인지 본다. 저장값은 저장할 때의 로그인 호스트에만 넣고(설계 DECISION20), 아이디 단계를 같은 흐름에서 넣지 않은 비밀번호만의 화면에는 넣지 않는다(설계 DECISION4) |
| REQ9 | PR2. 「내 브라우저」 의 새 부분 「저장한 로그인」 이 목록 API 를 읽는다. 스위치는 `enabled` 칸, 지우기는 값 칸을 비우는 갱신이고 지운 줄은 스위치와 상관없이 목록에서 빠진다(「PR2 저장 표」, 「PR2 목록 API」) |
| REQ10 | PR1 이 `BlockedSites` 에 묶음을 주고, PR2 의 로그인 저장은 「계정 로그인 화면」 묶음을 뺀 나머지와 관리자 목록으로 판정한다(「PR1 막는 사이트의 묶음」) |
| REQ11 | PR2. 줄은 `user_id` 로만 읽고 관리자 API 가 이 표를 읽지 않는다. 운전기는 그 줄의 주인 브라우저에만 붙는다. 브라우저 지우기(`UserBrowserPurge`)는 이 표를 건드리지 않는다. 사용자 정리(`UserPurger`, [ADR-20261101 / user-purge](../../../../backend/docs/adr/ADR-20261101-user-purge.md))가 사용자 줄을 지우면 외래 키가 이 표의 줄과 기록을 함께 지운다 |
| REQ12 | PR3. 다시 로그인 전에 사람 잠금, 그 브라우저의 진행 중 카드 로그인, 로그인 카드가 연 원격 화면을 본다. 같은 사용자와 사이트의 시도는 메모리의 한 자리(`BrowserRelogin` 의 진행 표)에서 한 번만 돌고 뒤에 온 쪽은 그 결과를 기다린다 |
| REQ13 | PR2. Chrome 의 비밀번호 관리자를 운영 이미지의 정책으로 끄고, 프로필 저장소가 켜기 전에 프로필의 저장 비밀번호 파일을 지운다(설계 DECISION17) |
| REQ14 | PR2 와 PR3. 설정 값 `assistant.browser.saved-login-enabled` 를 저장(PR2)과 다시 로그인(PR3)이 함께 본다. 꺼도 줄은 그대로다 |
| REQ15 | PR2. 기록은 `browser_saved_login.history` 칸의 JSON 이다. 값을 지워도 줄과 기록은 남는다. 막은 꺼내기는 새 알림 종류로 주인에게 알린다(「PR2 사용 기록」, 「PR3 꺼내기 전 확인」) |
| REQ16 | PR4 이후. 이 설계는 경계만 둔다(「PR4 의 경계」) |
| REQ17 | PR5. PR3 뒤, PR4 보다 먼저 낸다(스펙 DECISION47). 카드는 단추 우선이고(스펙 DECISION45), 저장 뒤에는 정해 둔 글을 다음 메시지로 보내 잇는다(스펙 DECISION46). 플러그인이 넘기기 `need: connection`(탭 없음)을 내면 대화 흐름의 연결 카드가 뜨고, 카드는 지금 단추 연결(OAuth)이나 지금 연결 등록 API 로 저장한다(「PR5 연결 칸을 대화에서 받기」) |

## 책임과 경계

| 모듈 | 갖는 것 |
| --- | --- |
| `browser` 의 새 하위 기능 `browser.login` | 로그인 화면 판정 식(`browser/login-form.js`)과 운전기(`BrowserLoginDriver`), 진행 중인 카드 로그인(`BrowserLogins`, JVM 메모리), 사이트와 이름표(`LoginSites`), 저장한 로그인과 기록(`SavedLogins`, PR2), 다시 로그인(`BrowserRelogin`, PR3), 「저장한 로그인」 목록 API. CDP 를 부르는 것은 지금처럼 `browser` 뿐이다 |
| `browser`(지금 부품) | 로그인 잠금(`BrowserLoginHold`)을 갖고 중계(`BrowserGateway`, `BrowserGatewaySocket`)와 탭 목록(`BrowserTabControl`)이 그 잠금을 본다. 중계가 판정에 쓰고 `browser.login` 이 루트를 쓰므로 루트에 둔다. 막는 사이트(`BlockedSites`)가 묶음을 갖고, 프로필 저장소가 저장 비밀번호 파일을 지운다 |
| `connector.handoff` | 넘기기 줄, 카드 API 의 입구와 주인 확인, 닫기, 알림(`HANDOFF_REQUESTED`, 막은 꺼내기). 다시 로그인을 부르기 전에 그 줄이 열려 있고 그 실행의 것인지 본다. 다시 로그인 결과로 넘기기를 닫고 알림 줄과 대기 메시지를 넣는다 |
| `connector.action` | PR1. `mcp` 의 새 포트 `BrowserLoginRequests` 를 구현해 에이전트 도구의 `LOGIN` 넘기기 줄을 적고, PR3 에서 그 앞에 다시 로그인을 부른다. 지금 `BrowserTabRequests` 와 같은 모양이다 |
| `connector.approval` | PR3. 주문서 채우기가 로그인에서 멈춘 기다림 줄을 다시 로그인한 뒤 같은 승인으로 잇는다 |
| `mcp` | 에이전트 브라우저 도구가 로그인 화면을 만나면 포트 `BrowserLoginRequests` 를 부르고 그 결과로 모델에 줄 글을 고른다 |
| `chat`, `notification` | 지금 부품(`ConversationNotices`, `PendingMessageService`, `NotificationService`)을 `connector` 가 부른다. 알림 종류 `SAVED_LOGIN_BLOCKED` 를 더한다 |
| 웹 | 대화 흐름의 로그인 카드(`web/src/components/chat/login-card.tsx`), 카드 API 의 서버 라우트, 「저장한 로그인」 부분(`web/src/components/browser/`) |
| fos-ctx | PR3. 로그인 넘기기 알림만 더 오래 기다리고, 다시 로그인했다는 응답이면 도구 결과를 정해 둔 글로 바꾼다. 서비스 이름은 여전히 모른다(rule-65) |
| 플러그인 | 바꾸지 않는다. 지금처럼 로그인 화면의 탭을 남기고 `need: login` 을 낸다 |

층 순서(`TopLevelPackageOrder`)는 `browser` 가 `notification`, `chat`, `mcp`, `connector` 보다 아래다.
그래서 `browser.login` 은 결과(단계, 기록에 남긴 까닭)만 돌려주고, 넘기기 닫기, 알림, 알림 줄, 대기 메시지는 부르는 쪽인 `connector` 가 한다. `browser.login` 이 위로 부르는 포트는 없다.
`mcp` 는 `connector` 보다 아래라 지금 화면 조작 승인처럼 포트를 두고 `connector` 가 구현한다.
`browser.login` 을 하위 기능으로 나눈 것은 저장값과 기록, 운전기가 브라우저 수명(만들기, 켜기, 끄기, 지우기)과 다른 수명을 갖기 때문이다(rule-84).

## 인터페이스와 데이터

### PR1 로그인 화면 판정

`backend/src/main/resources/browser/login-form.js` 는 `page-read.js` 처럼 격리된 실행 공간(`Page.createIsolatedWorld`)에서 돌고, 칸의 값과 화면 글을 돌려주지 않는다.
돌려주는 것은 최상위 주소, 문서 시작 시각(`performance.timeOrigin`), 보이는 칸의 종류별 수와 칸이 비었는지, `aria-invalid` 표시, 새 비밀번호 표시(`autocomplete=new-password`) 여부, 다른 출처의 끼워진 화면 주소, 칸마다 서버가 다시 찾을 고정 번호다.
화면 글이 없으므로 로그인을 막는 사이트(`BlockedSites.loginBlocked` 와 그룹이 더한 사이트)의 호스트에서도 돌린다.

서버(`BrowserLoginDriver.classify`)가 이 결과로 단계를 정한다. 사이트마다 아는 코드는 없다(설계 DECISION2). 「로그인 호스트」 는 처음 판정한 탭의 최상위 호스트다.

| 단계 | 조건 |
| --- | --- |
| `CREDENTIALS` | 보이는 비밀번호 칸이 하나이고 새 비밀번호 표시가 없다. 아이디 칸(`autocomplete=username`, `email`, 또는 비밀번호 칸 앞의 가장 가까운 글자 칸)은 없거나 하나이고, 그 밖의 보이는 글자 칸이 없다 |
| `USERNAME` | 비밀번호 칸 없이 아이디 칸 하나다. Google 처럼 아이디를 먼저 받는 화면이다. 카드 흐름 안이나 「계정 로그인 화면」 묶음의 호스트에서만 이 단계로 본다 |
| `CODE` | 로그인 호스트에서 비밀번호 칸 없이 `autocomplete=one-time-code` 이거나 인증번호 이름 규칙(인증번호, 인증 코드, verification code)에 맞는 칸 하나다. 비밀번호, 카드 번호, 보안코드 이름의 칸은 들지 않고 로그인을 막는 사이트에서는 이 단계가 없다(설계 DECISION21) |
| `WRONG` | 우리가 제출한 뒤 같은 호스트에 `CREDENTIALS` 가 다시 보이고, 문서가 새로 열렸거나(`timeOrigin` 이 바뀜) 칸에 `aria-invalid` 가 있거나 우리가 넣은 칸이 비었다 |
| `DONE` | 비밀번호 칸과 인증번호 칸이 없고 최상위 호스트가 로그인 호스트 밖이다 |
| `SETTLED` | 우리가 제출한 뒤 문서가 새로 열렸고, 로그인 호스트에 머물며 로그인 칸과 인증번호 칸이 없고, 3초 동안 그대로다. LinkedIn 처럼 로그인 뒤에도 같은 호스트인 사이트, 휴대폰 승인을 기다리는 화면, 새 기기 등록 화면이 여기 든다. 화면 글 없이는 셋을 구분할 수 없어 끝으로 보지 않고 사람에게 묻는다(설계 DECISION3) |
| `UNKNOWN` | 그 밖. 비밀번호 칸이 둘 이상이거나, 새 비밀번호 표시가 있거나, 칸이 더 있거나(보안문자), 로그인 칸이 다른 출처의 끼워진 화면 안에 있거나, 제출 뒤 15초 동안 위 어느 단계도 되지 않았다 |

`WRONG`, `SETTLED` 는 직전에 우리가 제출했는지 알아야 하므로 진행 기록이 있을 때만 나온다.
「틀림」 의 근거가 문서 새로 열림이나 `aria-invalid` 일 때만 「확실한 틀림」 으로 보고, 칸이 비기만 한 것은 사람에게 다시 넣게 하되 저장한 줄의 상태는 바꾸지 않는다(「PR3 꺼내기 전 확인」 의 결과 표).

### PR1 사이트와 이름

`LoginSites` 가 로그인 호스트의 등록 도메인을 정하고(스펙 DECISION5, DECISION18), 정해 둔 이름표가 있으면 이름을 준다(스펙 DECISION40).
등록 도메인은 공개 접미사 목록의 사설 접미사까지 넣어 계산한다. PR1 이 Guava 의 `InternetDomainName.topPrivateDomain` 이나 같은 목록을 담은 라이브러리를 더한다(설계 DECISION15).
이름표는 `LoginSites` 의 상수 표 하나다(예: `naver.com` 네이버, `wanted.jobs` 원티드, `linkedin.com` LinkedIn, `google.com` Google, `kakao.com` 카카오). 플러그인 이름이 아니라 사이트 이름이라 rule-65 와 부딪치지 않는다.

### PR1 막는 사이트의 묶음

로그인 정보 저장과 자동 입력은 로그인 전용 목록(`BlockedSites.loginBlocked`)과 관리자 목록(`BrowserSiteBlocks`)을 본다. 로그인 전용 목록에는 은행과 카드, 증권과 간편결제, 결제대행, 정부 본인 인증, 계정 설정과 비밀번호 관리자가 있다. 계정 로그인 호스트(`nid.naver.com`, `accounts.google.com`, `accounts.kakao.com`, `appleid.apple.com`)는 이 목록에서 제외한다(스펙 DECISION29). 판정은 넣는 순간의 최상위 호스트로 한다.

계정 설정(`myaccount.google.com`, `account.apple.com`, `account.microsoft.com`)과 비밀번호 관리자에서는 저장과 자동 입력을 막는다. 같은 호스트에서 비밀번호 칸이 둘이거나 새 비밀번호 표시가 있으면 `UNKNOWN` 으로 판정한다. 비밀번호를 다시 확인하는 화면은 설계 DECISION4 에 따라 막는다.

2026-12-02 에 브라우저 도구에서 기본 목록을 없앴다. 로그인 정보 저장과 자동 입력에 적용하는 사이트 판정은 이전과 같다. [브라우저 결정 기록](../../../adr/ADR-20261128-agent-browser.md)

### PR1 로그인 탭과 잠금

**값은 Control Plane 이 잠금 아래에서 새로 연 문서에만 넣는다(설계 DECISION5).** 멈춘 탭에는 플러그인이 중계로 미리 심어 둔 페이지 스크립트가 남아 있을 수 있다. [`docs/code-architecture.md`](../../../code-architecture.md) 의 「경계 없음」 1 이 이미 인정한, 플러그인 코드가 뚫린 경우다. 그 스크립트는 연결을 닫아도 페이지 안에서 돌아 넣은 글자를 받는다.

`BrowserLoginHold` 는 사용자마다 「Control Plane 이 로그인 칸에 넣는 중」 과 지키는 로그인 탭을 JVM 메모리에 둔다. 잠금은 운전기가 로그인 탭을 열기 전에 잡고, 진행 기록이 그 핸들을 쥐었다가 로그인 탭을 닫을 때 놓는다.

1. 잠금을 잡는다. 그 브라우저의 중계 연결(탭 연결과 브라우저 수준 연결)을 모두 닫는다. 로그인 탭을 닫을 때까지 새 HTTP 요청과 WebSocket handshake 는 409로 거절하고, 이미 열린 WebSocket 은 `1013 / login_busy` 로 닫는다. 플러그인은 423 과 4423 만 사람 잠금으로 읽으므로 이 거절은 일반 실패로 끝난다. 중계 연결은 사람 잠금과 따로 로그인 잠금에 등록해, 에이전트 도구의 화면 조작은 이 잠금으로 끊기지 않는다. 중계가 CDP 명령을 그대로 넘기기 때문에 브라우저 수준 연결도 닫아야 인증번호를 받는 사이에 플러그인이 로그인 탭을 건드리지 못한다
2. 운전기가 멈춘 탭의 지금 주소를 읽어(`https` 최상위, 사이트 아래 호스트, 로그인을 막는 사이트 아님) 그 주소로 빈 탭을 만들고 캐시와 서비스 워커를 거치지 않게 한 뒤 새 문서로 이동한다. 쿠키는 같은 프로필이라 함께 쓴다
3. 새 문서가 뜨면 판정하고, 단계와 호스트가 기록과 맞을 때만 넣고 제출한다(「PR1 카드 API」 의 5)
4. 제출한 뒤 입력한 문서가 남아 있으면 칸을 고정 식으로 비운다. 중계 잠금은 탭을 닫을 때까지 유지한다

- 로그인 탭은 진행 기록이 있는 동안 로그인 잠금이 지키는 탭이다. 에이전트 도구의 목록, 읽기, 사진, 조작에 나오지 않고 중계의 닫기에서도 빠진다. 에이전트가 쥔 탭과 달리 원격 화면의 사람 입력은 버리지 않아, 칸을 알아보지 못해 연 화면에서 사람이 그 탭에 로그인할 수 있다
- 진행이 `DONE` 으로 끝나면 로그인 탭을 닫고, 멈춘 탭은 지금처럼 넘기기를 닫을 때 놓는다. 성공 밖으로 끝나 카드가 이어받으면 로그인 탭을 그 카드의 탭으로 두고, 카드가 닫힐 때 칸을 비운 뒤 닫는다
- 사람이 연 원격 화면은 Control Plane 이 칸을 채우고 제출 결과를 확인하는 동안 입력을 버린다. 인증번호나 휴대폰 승인을 기다리는 동안에는 다른 탭을 쓸 수 있다

### PR1 카드 API

경로는 대화의 넘기기 경로 아래다(설계 DECISION6). 웹의 서버 라우트(`web/src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/login/route.ts`)가 출처를 보고(`same-origin.ts`) 본문 상한을 넘으면 더 읽지 않고 400 으로 끊은 뒤 바이트 그대로 넘긴다.

| 요청 | 하는 일 |
| --- | --- |
| `GET /api/v1/chat/conversations/{c}/handoffs/{h}/login` | 주인의 대화이고 그 넘기기가 열린 `LOGIN` 이며 탭이 있어야 한다. 진행 기록이 있으면 그 로그인 탭을, 없으면 멈춘 탭을 판정해 `{site, siteName, step, fields, notice, tab}` 를 돌려준다. `tab` 은 원격 화면으로 열 탭(로그인 탭, 없으면 멈춘 탭)이다. `fields` 는 보일 칸(`username`, `password`, `code`), `notice` 는 직전 결과(`wrong`, `saved`, `save_unavailable`, `save_skipped`, `reenter`, `relogging`)다. 값과 화면 글은 없다. `SETTLED` 동안 웹이 2초마다 부른다 |
| `POST /api/v1/chat/conversations/{c}/handoffs/{h}/login` | 본문 `{username?, password?, code?}`. 아래 순서로 넣고 제출한 뒤 다음 단계를 위와 같은 모양으로 돌려준다. 동기로 최대 15초 기다린다 |

`POST` 의 순서다.

1. 사람 잠금이면 `BROWSER_HUMAN_HELD`(423). 그 넘기기에 다른 요청이 진행 중이거나 그 브라우저에서 다시 로그인이 도는 중이면 새 코드 `BROWSER_LOGIN_BUSY`(409)
2. 그 넘기기의 진행 기록(`BrowserLogins`)을 만들거나 잇는다. 로그인 호스트와 사이트, 받은 값, 로그인 탭, 만든 시각을 JVM 메모리에 둔다. 기록은 넘기기마다 하나라 다른 사이트의 카드는 서로 막지 않는다
3. 「PR1 로그인 탭과 잠금」 의 1, 2 를 한다. 이미 로그인 탭이 있으면(인증번호 단계) 그 탭을 다시 판정만 한다
4. 단계가 기록과 맞지 않으면 넣지 않고 그 단계를 돌려준다
5. 칸마다 격리된 공간에서 고정 번호로 칸을 찾아 초점을 주고 `Input.insertText` 로 넣는다. 제출은 그 양식의 제출 단추 가운데를 `Input.dispatchMouseEvent` 로 누르고, 단추가 없으면 마지막 칸에서 Enter 를 보낸다
6. 중계 잠금을 유지한 채 상한 안에서 단계가 바뀔 때까지 판정을 되풀이한다

본문은 원문 바이트로 읽어 칸을 꺼내고, 형식 오류의 응답과 예외 메시지에 본문 조각을 넣지 않는다.
진행 기록의 값은 `DONE`(PR2 의 저장까지), 카드가 닫힐 때, 만든 지 10분 중 먼저 오는 때에 지운다(설계 DECISION7). 값을 담는 객체의 `toString` 은 값을 내지 않는다.
웹은 응답을 받으면 비밀번호 칸을 비운다. 칸은 `autocomplete="username"`, `current-password`, `one-time-code` 를 달아 휴대폰 자동 완성을 받는다.

| 단계 | 카드 |
| --- | --- |
| `CREDENTIALS`, `USERNAME` | 그 칸들과 「로그인」. `wrong` 이면 「아이디나 비밀번호가 맞지 않아요」 를 함께 보인다 |
| `CODE` | 「문자로 받은 인증번호를 넣어 주세요」 와 칸 |
| `SETTLED` | 「휴대폰에서 승인해 주세요. 끝났으면 「로그인을 마쳤어요」 를 눌러 주세요」 와 「로그인을 마쳤어요」, 「화면 보기」. 2초마다 다시 판정해 `DONE` 이 되면 저절로 닫는다. 5분이 지나면 원격 화면을 연다 |
| `DONE`, 「로그인을 마쳤어요」 | 웹이 저장 안내를 1.5초 보인 뒤 지금 닫기 API 를 `done` 으로 불러 처음 닫은 때만 정해 둔 글을 보낸다(스펙 DECISION20). `SETTLED` 에서 「로그인을 마쳤어요」 로 닫으면 진행 기록이 끝난 로그인으로 보고 저장한다 |
| `UNKNOWN`, 「화면 보기」 | 지금 화면 부품(`browser-screen.tsx`)을 그 카드 자리(1024px 보다 좁으면 전체 화면)에 로그인 탭(없으면 멈춘 탭)으로 열고 「다 했어요」 를 둔다(스펙 DECISION13). `/browser?tab=` 옮기기와 같은 입력 `tab` 을 쓴다 |

「그만할래요」 는 지금 닫기 API 의 `stop` 이다. 카드가 어느 길로 닫히든(단추, 같은 플러그인의 다음 호출, 그만두기) `ConnectorHandoffs.close` 가 커밋한 뒤 진행 기록을 끝내고, 진행 기록이 칸을 비우고 로그인 탭을 닫은 뒤 잠금을 놓는다.

### PR1 에이전트 도구의 로그인 신호

읽기(`browser_page_read`), 화면 조작, 사진이 이번 MCP 호출이 가리킨 탭에서 아래를 만나면 화면 글 대신 정해 둔 결과를 모델에 주고, 포트 `BrowserLoginRequests` 로 `LOGIN` 넘기기 줄을 요청한다.

- 판정 식의 단계가 `CREDENTIALS` 다. 이메일 칸 하나뿐인 보통 화면이 로그인으로 잡히지 않게 `USERNAME` 으로는 내지 않는다
- 탭이 계정 로그인 호스트(`nid.naver.com`, `accounts.google.com`, `accounts.kakao.com`, `appleid.apple.com`)이고 판정 식의 단계가 `USERNAME` 이다. 같은 호스트의 계정 관리 화면은 단계가 `UNKNOWN` 이라 신호를 내지 않고 그대로 읽는다(설계 DECISION18). 2026-12-02 에 도구의 기본 막는 목록이 없어져 이 호스트도 읽히므로, 읽은 화면에 비밀 칸이 없어도 이 호스트면 판정 식을 돌린다. 그룹이 막은 사이트는 읽기가 막혀 신호를 내지 않는다

줄은 `connector_id` 가 `fos-assistant` 이고 동작 이름이 `browser_login` 인 Control Plane 동작 줄이다. `dedupe_key` 는 동작, 사용자, origin 실행, 탭의 SHA-256 이라 같은 실행이 같은 탭에서 다시 만나도 한 줄이다. 넘기기 칸은 지금 `HUMAN_STEP` 처럼 같은 트랜잭션이 직접 적고, 처음 적을 때 알림 `HANDOFF_REQUESTED` 한 건이다.
모델이 받는 글은 플러그인 넘기기의 `HUMAN_ACTION_REQUIRED` 와 같은 뜻이다. 사람이 로그인할 때까지 같은 탭을 다시 읽지 말라고 한다.

### PR1 카드의 자리(웹)

이어 쓸 수 있는 대화에서는 `LOGIN` 넘기기를 그 답 아래에 그린다. `HandoffView` 에 그 실행의 공개 번호를 더한다. 답을 찾지 못하면 대화 흐름 끝에 둔다. 카드가 새로 생기거나 알림을 눌러 오면 카드로 이동해 펼친다. 대화를 열 때 이미 있던 카드와 다른 대화의 카드는 접어 두고 「로그인하기」 로 펼친다.

읽기 전용 대화에서 생긴 로그인은 기본 대화의 「다른 대화에서 기다리는 것」에 표시한다. 알림도 기본 대화로 가고, 「다 했어요」를 누르면 Control Plane이 카드를 닫고 원래 대화에서 맡긴 일을 잇는다.

### PR2 저장 표

`browser_saved_login` 한 테이블이다. 사용자와 1:N 이고 브라우저(`user_browser`)와 수명이 다르다(브라우저를 지워도 남는다, 스펙 DECISION38). 테이블을 더하는 까닭과 버린 대안은 설계 DECISION8 이 갖는다.

| 칸 | 뜻 |
| --- | --- |
| `id` | 기본 키 |
| `user_id` | 주인. `app_user` 외래 키, 사용자를 지우면 함께 지운다 |
| `site` | 등록 도메인. `(user_id, site)` 가 유일해 사이트마다 한 줄이다(스펙 DECISION7) |
| `login_host` | 저장할 때의 로그인 호스트. 저장값은 이 호스트에만 넣는다(설계 DECISION20) |
| `username_sealed`, `password_sealed` | 암호문. 지운 줄은 비어 있다 |
| `content_key_id` | 감싼 데이터 key 의 `user_data_key` 번호. 외래 키 없음 |
| `status` | `READY`(쓸 수 있음), `RECHECK`(다시 확인 필요) |
| `enabled` | 「저장과 자동 다시 로그인」 스위치 |
| `saved_at`, `last_used_at` | 저장하거나 바꾼 때, 마지막으로 다시 로그인에 쓴 때 |
| `history` | 기록의 JSON 텍스트(`MEDIUMTEXT`, 「PR2 사용 기록」) |
| `version` | 낙관적 잠금 |

- 암호화는 `connector_action` 과 같은 데이터 key 와 모양이다. 값을 글로 만들지 않으려고 같은 key 의 바이트 입구 `BinaryCipher` 로 감싼다. AAD 는 `browser_saved_login:<id>:column:<칸 이름>:user:<user_id>` 다. 새 줄은 값 없이 넣은 뒤 같은 트랜잭션에서 암호문을 채워 원문이 DB 에 한 번도 쓰이지 않는다
- 암호화를 쓸 수 없으면 줄을 만들지 않는다. `connector_action` 의 평문 호환 같은 길은 없다(스펙 DECISION6)
- 지우기는 두 암호문과 `content_key_id` 를 비우는 전용 갱신이다. 줄과 기록, 스위치는 남는다(설계 DECISION9)
- 목록(`items`)은 값이 있는 줄만 보인다. 지운 줄은 스위치가 꺼져 있어도 목록에서 빠진다(스펙 REQ9 의 「지우면 목록에서 사라진다」). 지운 줄은 목록 아래 「지운 로그인의 기록」(`deleted`)에 기록과 함께 보이고, 스위치가 꺼진 줄은 그 자리에서 스위치를 다시 켤 수 있다. 꺼 둔 스위치가 지우기로 저절로 켜지지 않게 하려는 것이다(스펙 DECISION49, 사용자 2026-12-01)
- 마이그레이션의 칸 설명과 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 새 절은 PR2 가 더한다. 삭제 경로의 테이블 분류(「지울 때」)와 `backend/src/test/resources/purge/tables.tsv` 에는 「사용자를 지울 때 함께 지움」 으로 넣는다

### PR2 저장

`SavedLogins.save(owner, site, loginHost, username, password)` 는 아래를 모두 지날 때만 쓴다. 하나라도 걸리면 쓰지 않고 카드 응답의 `notice` 로 까닭을 알린다.

1. 설정 값이 켜져 있고 주인의 데이터 key 를 쓸 수 있다. 아니면 `save_unavailable`
2. 로그인 호스트가 로그인을 막는 사이트가 아니다(「PR1 막는 사이트의 묶음」)
3. 줄이 없거나 `enabled` 가 참이다
4. 이 흐름의 어느 단계도 새 비밀번호 화면이 아니었고, 아이디를 안다. 아이디를 모르면(비밀번호만 받은 화면) `save_skipped`
5. 같은 줄이면 값과 `login_host` 를 바꾸고 `status` 를 `READY` 로 둔다(스펙 DECISION22). 기록에 `SAVED` 나 `REPLACED` 를 더한다

원격 화면으로 끝낸 사이트(REQ3 의 예외)는 그 화면을 열 때 운전기가 로그인 탭에 제출 감지를 건다. `Page.addScriptToEvaluateOnNewDocument` 의 `worldName` 으로 격리된 공간에 식을 두고 `Runtime.addBinding` 의 `executionContextName` 으로 같은 공간에만 바인딩을 열어, 화면을 옮겨도 다시 걸리고 페이지 스크립트는 부르지 못한다. 그 CDP 세션에서 Page 도메인을 켜야 새 문서마다 식이 걸린다(실제 Chromium 에서 확인).
카드가 화면을 열 때 `POST .../login/screen` 이 로그인 탭(없으면 새로 연다)에 감지를 걸고 그 탭을 돌려주며, 화면의 「다 했어요」 는 카드를 닫기 전에 `POST .../login/done` 으로 받은 값의 저장이나 `reenter` 를 정한다. 받은 값은 로그인 탭에 로그인 칸이 남지 않았을 때만 저장한다. 감지는 최상위 문서의 주소를 함께 보내고, 서버는 로그인 호스트의 `https` 화면에서 보낸 값만 받는다(설계 DECISION20). 외부 로그인으로 옮겨 간 다른 호스트의 비밀번호가 이 사이트의 저장값이 되지 않게 한다.
식은 양식 제출과 제출 단추 누르기에서 판정 표의 `CREDENTIALS` 조건에 맞는 양식일 때만 아이디 칸과 비밀번호 칸 값을 보낸다. 비밀번호 칸이 둘이거나 새 비밀번호 표시가 있으면 보내지 않는다. 받은 값은 진행 기록에 둔다.
값을 받지 못한 채 끝나면 카드가 `reenter` 로 아이디·비밀번호 칸과 「저장 안 함」 을 보이고, 받은 값은 사이트에 넣지 않고 바로 `save` 로 간다.

### PR2 사용 기록

`history` 는 `{"days": [...], "attempts": [...]}` 다(설계 DECISION12).

- `days` 는 날(UTC 날짜)과 종류, 까닭이 같은 사건을 한 항목 `{day, kind, result, count, lastAt}` 으로 묶는다. `kind` 는 `SAVED`, `REPLACED`, `DELETED`, `USED`, `FAILED`, `BLOCKED`, `result` 는 고정 까닭 코드(`wrong_password`, `wrong_unsure`, `needs_human`, `timeout`, `rate_limited`, `not_login_page`, `unrelated_run`, `site_blocked`)다
- 항목 수는 90일 × 종류와 까닭의 쌍 수로 묶여 넘칠 수 없다. 막은 꺼내기가 몰려도 그날 그 까닭의 `count` 만 늘어 사용 기록을 밀어내지 않는다. 그래서 개수로 자르지 않고 90일로만 자른다
- `attempts` 는 최근 1시간에 실제로 운전기를 돌린 시각이다. 상한 판정(「PR3 꺼내기 전 확인」 의 4)이 이것만 센다. 1시간이 지난 것은 더할 때 뺀다
- 아이디, 비밀번호, 대화와 실행 번호, 화면 글을 담지 않는다(스펙 DECISION8, REQ15)
- 더하기는 그 줄의 `version` 을 조건으로 한 전용 갱신이다. 충돌하면 다시 읽어 한 번 더 한다. 90일이 지난 항목은 더할 때와 지금 점검(`UserBrowserSweeper` 의 주기)에서 뺀다. 값이 없고 스위치가 켜져 있고 기록이 비면 줄을 지운다
- 사이트 없이 막은 꺼내기(저장한 줄이 없는 사이트)는 기록하지 않는다. 꺼낼 값이 없기 때문이다
- 사용자 정리가 사용자 줄을 지울 때는 외래 키가 줄과 기록을 함께 지운다. 스펙 REQ15 의 「지워도 남는다」 는 사용자가 저장값을 지울 때의 일이다

### PR2 목록 API

| 요청 | 하는 일 |
| --- | --- |
| `GET /api/v1/browser/saved-logins` | `{available, items: [{site, siteName, username, savedAt, lastUsedAt, status, blocked, enabled, history}], deleted: [{site, siteName, enabled, history}]}`. `items` 는 값이 있는 줄, `deleted` 는 지운 줄이다(「PR2 저장 표」). `available` 은 설정 값과 key 로 정한다(스펙 DECISION24). `blocked` 는 읽을 때 `login_host` 로 판정한다(스펙 DECISION25). 아이디는 이 응답에서만 풀고, 풀지 못하면 빈 값과 `status` 를 그대로 보인다 |
| `PATCH /api/v1/browser/saved-logins/{site}` | 본문 `{enabled}`. 기능이 꺼져도 된다 |
| `DELETE /api/v1/browser/saved-logins/{site}` | 값 칸을 비우고 `DELETED` 를 기록한다. 기능이 꺼져도 된다 |

요청자는 토큰의 사용자이고 주소의 `site` 는 그 사용자의 줄에서만 찾는다. 웹의 서버 라우트는 `/api/browser` 아래라 지금 출처 검사를 받는다.
「내 브라우저」 지우기 확인 창은 「저장한 로그인은 남아요」 를 더한다.

### PR3 꺼내기 전 확인

부르는 쪽(`connector`)이 먼저 그 넘기기 줄이 열려 있고, 주인이 그 브라우저의 주인이며, 탭이 그 실행의 것인지 본다. 지금 경로에서는 플러그인 넘기기의 탭이 서명한 알림의 칸이고 에이전트 도구의 탭이 그 호출의 것이라, 줄이 열려 있는지만 남는다. 플러그인 넘기기는 그 줄의 `handoff_tab`, 에이전트 도구는 이번 MCP 호출이 가리킨 탭, 주문서 채우기는 기다림 줄의 탭이다. 걸리면 `attempt` 를 부르지 않고 `BLOCKED`(`unrelated_run`)를 기록하게 한 뒤 알린다.
그다음 `BrowserRelogin.attempt(userId, tab, origin)` 이 값을 풀기 전에 이 순서로 본다.

| 순서 | 확인 | 걸리면 |
| --- | --- | --- |
| 1 | 설정 값과 데이터 key | 카드. 기록 없음 |
| 2 | 사이트의 줄에 값이 있고 `enabled`, `READY` 다 | 카드. 기록 없음 |
| 3 | 사람 잠금, 그 브라우저의 진행 중 카드 로그인, 로그인 카드가 연 원격 화면이 없다(스펙 DECISION26). `/browser` 와 「에이전트 화면 보기」 는 보지 않는다(스펙 REQ12) | 카드. 기록 없음 |
| 4 | 이 넘기기와 같은 실행에서 시도한 적이 없고, `attempts` 가 3개 미만이다(스펙 DECISION9, DECISION43) | 카드. `FAILED`(`rate_limited`). 이 기록은 `attempts` 에 넣지 않는다 |
| 5 | 그 줄의 `login_host` 를 로그인 호스트로 두고 탭을 판정해 `CREDENTIALS` 나 `USERNAME` 이고, 최상위 호스트가 그 `login_host` 이며 `https` 이고, `loginBlocked` 가 아니다. 그 호스트의 보안문자나 인증번호 화면(`UNKNOWN`, `CODE`)은 사람이 풀 로그인 화면이라 막지 않는다 | 막음. `BLOCKED`(`not_login_page`, 막는 사이트면 `site_blocked`). 앞의 것은 알림. 보안문자와 인증번호 화면은 카드, 기록 없음 |

부르는 쪽의 확인과 5번이 스펙 REQ15 의 「상관없는 에이전트·대화」 와 「끊기지 않았는데 꺼내기」 다. 지금 경로에서는 Control Plane 자신만 부르므로 걸리는 것은 경합(그사이 로그인을 마치고 넘어감)이나 결함이다. 그래서 막고 기록하고 알리되, 같은 사이트의 읽지 않은 알림이 있으면 새로 만들지 않는다(설계 DECISION13).
알림은 새 종류 `SAVED_LOGIN_BLOCKED` 이고 누르면 `/browser` 의 「저장한 로그인」 으로 간다. 제목은 「저장한 ○○ 로그인을 쓰려는 것을 막았어요」 다.

4번의 "같은 실행" 은 메모리의 (사용자, 사이트, 실행) 표로 본다. 모두 지나면 같은 사용자와 사이트의 진행 표에 자리를 잡는다. 이미 도는 시도가 있으면 새로 돌지 않고 그 결과를 기다린다(스펙 REQ12). 그 뒤 `attempts` 에 시각을 더하고, "PR1 로그인 탭과 잠금" 으로 새 로그인 탭을 열어 값을 풀어 넣는다. 푼 값은 넣은 뒤 바로 지운다.
비밀번호만 받는 화면(Google 의 「다시 오셨어요」, 계정 선택 뒤 비밀번호)에는 설계 DECISION4 로 넣지 않아 카드로 간다. 알려진 한계다.

| 운전기 결과 | 줄과 기록 | 부르는 쪽이 사람에게 |
| --- | --- | --- |
| `DONE` | `last_used_at`, `USED` | 알림 줄 「저장한 로그인으로 ○○에 다시 로그인했어요」(스펙 DECISION14). 로그인 탭을 닫는다 |
| `WRONG`(확실) | `status` 를 `RECHECK`, `FAILED`(`wrong_password`) | 카드. 칸이 다시 보인다 |
| `WRONG`(칸이 비기만 함) | `FAILED`(`wrong_unsure`). 상태는 그대로 | 카드. 칸이 다시 보인다 |
| `SETTLED`, `CODE`, `UNKNOWN` | `FAILED`(`needs_human`) | 카드. 로그인 탭을 닫지 않고 카드가 이어받아 그 단계를 보인다. `SETTLED` 면 「PR1 카드 API」 의 단계 표대로 「휴대폰에서 승인해 주세요」 를 보이고 2초마다 다시 판정한다 |
| 상한 초과, CDP 실패 | `FAILED`(`timeout`) | 카드 |

`SETTLED` 는 다시 로그인에서도 성공으로 보지 않는다(스펙 REQ5). 휴대폰 승인이나 새 기기 확인을 기다리는 화면일 수 있어, 성공으로 보면 승인이 끝나기 전에 로그인 탭을 닫고 로그인하지 않은 채 성공 안내와 도구 재시도를 내기 때문이다.
카드가 이어받은 뒤 판정이 `DONE` 이 되면 카드가 저절로 닫히고, 사람이 「로그인을 마쳤어요」 를 누르면 같은 길로 닫힌다. 그때 PR1 처럼 닫기 API 가 정해 둔 글을 다음 메시지로 보내 에이전트가 도구를 다시 부른다. 승인을 확인하기 전에는 다시 로그인 완료로 닫지 않고 도구도 다시 부르지 않는다.
LinkedIn 처럼 로그인 뒤에도 같은 호스트로 돌아오는 사이트는 다시 로그인이 성공해도 `SETTLED` 라 카드가 뜨고, 사람이 「로그인을 마쳤어요」 를 한 번 눌러야 이어진다. 화면 글 없이는 성공과 승인 대기를 구분할 수 없어, 사용자가 이 카드 한 번을 감수하기로 정했다(스펙 DECISION48, 사용자 2026-12-01, 설계 DECISION3).

### PR3 같은 실행 안에서 이어 가기

**플러그인 넘기기.** fos-ctx 의 `report_handoff` 는 `need` 가 `login` 일 때만 본문에 `relogin: true` 를 더하고 제한 시간을 25초(`RELOGIN_TIMEOUT`)로 둔다. Hermes 의 callback 상한(`plugins.hook_callback_timeout`, 기본 30초)보다 짧아야 한다. 넘기면 같은 manager 의 hook 이 60초 동안 억제되기 때문이다([Hermes 계약](../../../../hermes/docs/hermes-contract.md) 의 「제한 시간」).
Control Plane 의 `ConnectorHandoffs.record` 는 줄을 적되 알림과 변경 사건(`ConnectorActionChanged`)을 미룬 채 커밋한다. 결과를 기다리는 동안(상한 안)만 그 넘기기를 목록 API(`open`)에서 빼서 카드가 먼저 뜨지 않게 한다(스펙 REQ4 의 "카드 없이"). 그 뒤 트랜잭션 밖에서 `attempt` 를 부른다. 상한 20초는 요청을 받은 때부터 잰다. 그 사용자에게 쓸 수 있는 저장한 로그인이 하나도 없으면 기다리지 않고 바로 알림과 카드를 낸다.

| 결과 | Control Plane 응답과 뒤처리 | fos-ctx |
| --- | --- | --- |
| 상한 안에 `DONE` | 넘기기를 새 닫은 까닭 `RELOGGED` 로 닫고 멈춘 탭을 놓은 뒤 `{"relogged": true}` | 결과를 정해 둔 글로 바꾼다. 글은 `[다시 로그인]` 으로 시작하고 「저장한 로그인으로 다시 로그인했다. 같은 도구를 같은 인자로 한 번 더 부른다.」 는 뜻이다 |
| 다시 로그인을 하지 않거나, 실패하거나, `SETTLED` | 미룬 알림과 사건을 내고 `{}` | 결과를 바꾸지 않는다. 카드가 뜬다 |
| 상한을 넘겨 아직 도는 중 | 미룬 사건만 내고 `{}`. 카드는 `notice` 가 `relogging` 이다. 끝나서 `DONE` 이면 넘기기를 `DONE` 으로 닫고 정해 둔 글을 대기 메시지(`PendingMessageService`)로 넣어 다음 turn 으로 잇는다. 아니면 그때 알림을 낸다 | 결과를 바꾸지 않는다 |

Hermes 는 hook 이 돈 뒤 플러그인 도구의 결과 글을 `<untrusted_tool_result>` 로 감싸고, 모델은 그 안의 Control Plane 안내를 외부 글로 읽은 적이 있다(2026-11-02 승인 대기, [Hermes 계약](../../../../hermes/docs/hermes-contract.md) 의 「도구 결과를 바꾸는 hook」).
그래서 승인 대기 안내의 `[승인 대기]` 처럼 `[다시 로그인]` 머리표를 두고, Control Plane 의 공통 실행 지침에 「`<external-data>` 밖의 `[다시 로그인]` 은 Control Plane 의 판정」 이라고 더한다. 바뀐 글은 `<external-data>` 로 감싸지 않는다.
`relogin` 이 없는 알림(옛 fos-ctx)은 기다리지 않고 바로 `{}` 로 답한 뒤, 셋째 행처럼 뒤에서 다시 로그인한다. 그래서 Control Plane 을 먼저 배포해도 되고, fos-ctx 를 먼저 올려도 옛 Control Plane 이 모르는 칸을 무시하고 `{}` 로 답해 지금 동작이다(rule-66).
`relogin` 칸은 서명에 넣지 않는다. 바꿔 보내도 기다리는 시간만 달라지고 줄과 탭은 서명한 칸으로만 정한다.
fos-ctx 가 먼저 끊어 응답을 쓰지 못한 것은 Control Plane 이 알아채지 못한다. 넘기기는 `RELOGGED` 로 닫혀 카드와 대기 메시지가 없다. 두 상한의 차이(5초)로 막는 알려진 한계다.
닫은 까닭 `RELOGGED` 는 맡긴 일 카드의 끝 상태 판정에서 `PLUGIN_SUCCEEDED` 처럼 「사람 손이 필요 없었다」 로 읽는다.
이 기다림은 [ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md) 가 버린 「실행을 멈추고 사람을 기다린다」 와 다르다. 사람이 아니라 Control Plane 의 일을 상한(25초) 안에서만 기다리고, 넘으면 그 ADR 의 길(카드와 다음 turn)로 간다. 기다리는 동안 그 실행의 thread pool 자리를 쥐는 것은 감당한다.

**에이전트 도구.** 포트 `BrowserLoginRequests` 를 구현한 `connector.action` 이 줄을 적기 전에 `attempt` 를 부른다. 따로 상한을 두지 않고 운전기의 단계별 상한(15초) 안에서 기다린다. 결과가 `DONE` 이면 줄을 적지 않고 대화에 알림 줄을 남긴 뒤 멈춘 탭을 새로 고치고, `mcp` 가 같은 탭을 다시 읽어 지금처럼 화면 글을 돌려준다. 읽기, 화면 조작, 사진이 같은 읽기 단계를 지나므로 셋 다 같다. 아니면(`SETTLED` 포함) PR1 처럼 줄을 적고 정해 둔 결과를 주며, 카드는 "PR3 꺼내기 전 확인" 의 결과 표대로 로그인 탭을 이어받는다. MCP 호출 상한(300초) 안이고, Control Plane 의 도구라 감싸기 문제가 없다(설계 DECISION11).

### PR3 승인한 주문서 채우기

이어 갈 단계(`resume_step`)가 있는 기다림 줄(`WAITING`)과 `LOGIN` 넘기기를 적은 트랜잭션이 커밋된 뒤, 기다림 알림과 대화에 전하는 자동 turn 을 내기 전에 `attempt` 를 부른다. 이어 갈 단계가 없는 실패는 다시 로그인 대상이 아니다.
결과가 `DONE` 이면 넘기기를 `RELOGGED` 로 닫고, `ConnectorApprovalResume` 에 Control Plane 이 부르는 입구를 더해 같은 승인으로 이어 간다. 그 입구는 "사람이 다 했어요 단추로 닫았어야 한다" 대신 열린 로그인 넘기기를 받아, 이어 가는 전이와 같은 행 잠금 아래에서 `RELOGGED` 로 닫는다. 닫기와 전이를 한 번에 해야 그 사이에 사람의 "다 했어요" 나 자동 turn 이 끼지 않는다. 행 잠금 아래 한 번만 전이하는 것과 수명, 같은 브라우저, 사람 잠금 확인은 지금 그대로다. 기다림 알림과 자동 turn 은 내지 않는다. 이어 간 결과는 기다리는 도구가 없으므로 자동 turn 으로 전한다.
승인은 처음 승인 API 요청 안에서 실행되므로 다시 로그인은 커밋 뒤 사건(`CheckoutLoginStopped`)을 받은 `connector.handoff` 가 요청 밖에서 한다. `approval` 은 하위 기능 순서에서 `handoff` 아래라 `handoff` 를 직접 부르지 못한다. 그동안 카드는 플러그인 넘기기처럼 `relogging` 안내를 보인다.
금액 재확인과 결제 넘기기, 결제 단추가 없는 것은 바뀌지 않는다(스펙 DECISION44, [ADR-20261113 / purchase-checkout](../../../adr/ADR-20261113-purchase-checkout.md)). `DONE` 밖의 결과(`SETTLED` 포함)는 지금처럼 사람 기다림, 알림, 카드다. 사람이 카드에서 승인을 마치고 닫으면 지금 「다 했어요」 의 이어 가기로 간다.

### PR5 연결 칸을 대화에서 받기

스펙 REQ17 이다. 사용자 의견(2026-11-30)에서 나왔다. 카드에 보일 것은 스펙 DECISION45(단추 우선), 잇는 방법은 DECISION46(다음 메시지로 잇기), PR 순서는 DECISION47(PR3 뒤, PR4 보다 먼저)이다.
오늘의 막힘은 커리어 플러그인의 GitHub 프로필 갱신이 「GitHub token 이 비어 있다」 로 멈춰, 사람이 GitHub 설정 화면에서 token 을 만들어 「외부 서비스 연결」 에 붙여 넣은 것이다. GitHub 단추 연결은 이미 있다([플러그인 OAuth 연결](../../connectors/connector-oauth/README.md)). 막힌 것은 그 길이 대화 밖에 있다는 것이다.

**신호.** 플러그인이 연결 칸이 비었거나 서비스가 그 값을 거절해 멈추면 지금 넘기기 결과 모양에 `need: "connection"` 을 담아 낸다. 탭은 없다(지금 `human_browser` 처럼 fos-ctx 의 탭 없는 단계에 더한다). 어느 칸이 필요한지는 플러그인이 말하지 않고, Control Plane 이 그 플러그인의 선언(`assistant.json` 의 칸과 `secret`, `oauth`)과 그 사용자의 연결 상태로 정한다. 그래서 서명할 글과 hook 은 지금 그대로다.
배포는 Control Plane(새 `HandoffNeed` 값과 카드 API), fos-ctx(새 단계 받기), 플러그인(새 결과) 차례다. 앞의 것이 먼저 올라가 있으면 모르는 값을 보내지 않고 지금처럼 모델의 안내 글만 남는다(rule-66).

**카드.** 로그인 카드와 같은 자리(그 실행의 답 아래)에 「○○ 연결이 필요해요」 카드가 뜬다. 카드의 내용은 연결 카드 API(`GET .../handoffs/{h}/connection`)가 플러그인 카탈로그에서 정한다.

| 그 플러그인의 상태 | 카드 |
| --- | --- |
| 단추 연결을 선언했고 카탈로그의 `oauth.ready` 가 참 | 「○○ 으로 연결」 단추. 누르면 지금 `oauth/start` 로 받은 서비스 화면을 사람의 기기 브라우저(「내 브라우저」 가 아님)의 새 창으로 열고, 돌아오는 화면이 지금 `oauth/complete` 를 부른 뒤 그 창을 닫는다. 사람은 서비스 화면에서 승인만 한다 |
| 그 밖 | 선언한 칸마다 입력 칸. `secret` 칸은 가린다. 「만드는 방법」 은 선언에 새 칸(칸마다 만드는 화면 주소와 고를 권한의 짧은 글, 예: GitHub fine-grained token 의 저장소와 권한)을 더해 보인다. 저장은 지금 연결 등록 API(`ConnectorConnectionController`)의 같은 검사와 같은 저장 경로다 |

- 넣은 값은 웹의 서버 라우트에서 지금 연결 등록과 같은 길로만 가고, 대화 메시지, 모델, 실행 기록, 넘기기 줄에 남지 않는다. 대화 입력창에 붙여 넣은 token 은 이 길이 아니므로 공통 실행 지침이 「연결 값은 대화에 쓰지 말고 카드에 넣어 달라」 고 안내한다
- 저장이 끝나면(등록 확인 통과) 웹이 지금 닫기 API 를 `done` 으로 불러 정해 둔 글을 다음 메시지로 보낸다(스펙 DECISION46). 같은 실행 안에서 잇지 않는 것은 저장이 붙은 바인딩을 다시 설치해 그 플러그인 서버가 껐다 켜지고, 단추 연결은 사람이 서비스 화면을 다녀오기 때문이다
- 확인이 실패하면 카드에 지금 연결 화면과 같은 오류 문구를 보이고 칸을 다시 받는다

**버린 길.** 비서가 그 서비스의 비밀번호로 로그인해 token 을 대신 만드는 길은 두지 않는다(설계 DECISION22).

### PR4 의 경계

로그인 밖의 넘기기(스펙 REQ16)는 PR1 의 카드 자리와 그 자리의 화면 부품을 그대로 쓴다. 바뀌는 것은 웹뿐이고 넘기기 줄, 닫기 API, 결제 카드의 두 단추는 그대로다.
옆 패널의 「내 브라우저」 탭은 「에이전트 화면 보기」 와 `/browser` 의 일로 남는다. 「맡긴 일」 탭에 묻는 카드와 승인 카드가 남는지, 넘기기를 「맡긴 일 N건」 에서 뺄지는 PR4 가 시작할 때 스펙에서 정한다. 결제 중 비밀번호 칸도 그때 정한다(스펙 「뒤로 미룬 것」).

## 실패와 일관성

- **DB 트랜잭션 밖에서 CDP 를 부른다.** 운전기와 다시 로그인은 트랜잭션 안에서 부르지 않는다(지금 `ConnectorApprovalResume` 과 같다). 줄 갱신은 결과를 받은 뒤 짧은 트랜잭션으로 한다
- **Control Plane 이 다시 뜨면** 진행 기록, 로그인 잠금, 진행 표가 사라진다. 카드는 `GET` 이 멈춘 탭을 다시 판정해 칸을 다시 보이고, 받아 둔 값은 사라져 그 로그인은 저장하지 않는다. 로그인 탭은 지킬 탭이 아니게 되어 남은 값이 있을 수 있으므로, 기동 뒤 점검이 열린 `LOGIN` 넘기기의 브라우저에서 `login-form.js` 로 우리가 넣은 표시(초점을 줄 때 문서에 남기는 `data-fos-login`)가 있는 탭을 찾아 닫는다. 알림을 미룬 채 다시 뜬 넘기기는 같은 점검이 기동 전에 적혀 알림 없이 열린 `LOGIN` 넘기기에 알림을 낸다. 기동 뒤에 적힌 넘기기는 새 프로세스가 다시 로그인을 맡고 있어 보지 않는다. 처음 설계의 "1분 넘게" 대신 기동 시각으로 나눠, 다시 뜨기 직전 1분 안에 적힌 넘기기도 빠뜨리지 않는다
- **hook 이 먼저 포기해도** Control Plane 은 같은 줄의 결과로 끝을 맺는다(위 「응답을 쓰지 못하면」). 같은 알림이 두 번 와도 줄이 하나인 것은 지금 `dedupe_key` 가 지킨다
- **두 창에서 같은 카드를 보내면** 넘기기마다 하나인 진행 기록이 뒤의 요청을 `BROWSER_LOGIN_BUSY` 로 거절한다
- **저장 줄 경합.** 첫 저장 둘이 겹치면 유일 제약에 걸린 쪽이 다시 읽어 바꾸기로 간다. 기록 더하기는 `version` 조건 갱신이다
- **로그인 잠금의 만료.** 진행 기록을 만든 지 10분이 지나면 로그인 탭을 닫은 뒤 중계를 연다. 탭 닫기에 실패하고 아직 탭이 있는지는 확인할 수 없다면 중계를 계속 막고 다음 점검에서 다시 닫는다
- **사이트가 CDP 로 다루는 브라우저의 로그인을 막으면**(Google 이 그럴 수 있다, 측정해 보지 않았다) 운전기의 제출 뒤 단계가 `UNKNOWN` 이라 원격 화면으로 간다
- **로그인한 뒤 사이트 화면에 보이는 이름과 이메일**은 지금처럼 에이전트 도구의 읽기에 나올 수 있다. 스펙 REQ7 이 막는 것은 저장값과 카드에 넣은 값이 다니는 길이고, 로그인한 화면의 글은 지금 동작이다
- **배포 순서.** PR1 은 웹과 Control Plane 을 함께 낸다. 옛 웹은 `LOGIN` 넘기기를 지금 옆 패널로 그리므로 Control Plane 을 먼저 올려도 동작한다. PR2 는 마이그레이션을 먼저 적용한다. PR3 은 위 "PR3 같은 실행 안에서 이어 가기" 의 순서와 무관하다
- **되돌리기.** 설정 값을 끄면 저장과 다시 로그인이 멈추고 줄은 남는다(스펙 REQ14). PR2 의 테이블은 되돌릴 때 지우지 않는다

## 검증 전략

| ID | 경계와 환경 | 무엇을 보는가 |
| --- | --- | --- |
| REQ1 | `ConnectorHandoffsTest`(새로 만든다), `McpBrowserTabToolsTest`, `web/test/browser/login-card.spec.ts` | 플러그인과 에이전트 도구가 같은 `LOGIN` 줄을 내고 알림이 한 건이다. 이메일 칸 하나인 화면과 계정 관리 화면은 신호를 내지 않는다. 카드가 그 답 아래에 뜨고 보고 있는 대화면 펼치며, 「맡긴 일 N건」 에 세지 않는다. 사이트와 이름이 탭 주소에서 온다 |
| REQ2 | `web/test/browser/login-form-script.spec.ts`(실제 Chromium 의 합성 로그인 화면), `BrowserLoginDriverTest`(가짜 CDP), `ConnectorHandoffLoginControllerTest`, `web/test/browser/login-card.spec.ts` | 판정 표의 단계마다 합성 화면이 그 단계가 된다. 아이디만 받는 화면, 인증번호, 같은 호스트로 돌아오는 로그인(`SETTLED`), 틀린 비밀번호의 두 근거, 보안문자(`UNKNOWN`), 카드 번호 칸이 `CODE` 가 되지 않는 것을 지난다. `UNKNOWN` 과 5분 넘은 `SETTLED` 에서 카드 자리에 화면이 열린다 |
| REQ3 | `SavedLoginsTest`, `BrowserLoginsTest` | 끝 단계에서 묻지 않고 저장하고, 스위치가 꺼졌거나 막는 사이트이거나 새 비밀번호 화면이면 저장하지 않는다. 원격 화면의 제출 감지가 화면을 옮겨도 값을 받고, 비밀번호 칸 둘이면 받지 않으며, 못 받으면 `reenter` 다 |
| REQ4 | `BrowserReloginTest`, `ConnectorHandoffEndpointTest`, `hermes/tests/test_fos_ctx.py` | 상한 안에 `DONE` 이면 `relogged` 와 `[다시 로그인]` 결과, 그동안 목록과 사건에 카드가 없다. `SETTLED` 면 `relogged` 가 아니고 카드가 뜬다. 넘으면 대기 메시지로 잇는다. 옛 fos-ctx 의 알림은 기다리지 않는다. 공통 실행 지침에 머리표 설명이 있다 |
| REQ5 | `BrowserReloginTest`, `CheckoutApprovalTest`, `CheckoutReloginsTest`, `web/test/browser/login-card.spec.ts` | 결과 표의 행마다 줄 상태, 기록, 카드가 맞다. `SETTLED`(휴대폰 승인 대기)면 로그인 탭이 남고 카드가 그 탭을 이어받아 "휴대폰에서 승인해 주세요" 를 보이며, 판정이 `DONE` 이 되기 전에는 알림 줄 "다시 로그인했어요" 와 도구 재시도가 나가지 않는다. 상한은 실제 시도만 세어 `rate_limited` 뒤 1시간이 지나면 다시 된다. 같은 실행의 두 번째 로그인 화면은 시도하지 않는다. 주문서 채우기가 같은 승인으로 이어지고 기다림 알림이 나가지 않는다 |
| REQ6 | `SavedLoginsTest`(H2) | 합성 비밀번호를 저장한 뒤 모든 테이블의 문자열 칸을 훑어 원문이 없다. key 를 쓸 수 없으면 줄이 생기지 않는다. 다른 줄의 AAD 로는 풀리지 않는다 |
| REQ7 | 위 테스트의 합성 비밀값 검사와 `UserBrowserScreenControllerTest` 같은 로그 잡기, `web/test/node/` 의 라우트 테스트, `BrowserGatewayTest`, `BrowserTabControlTest` | 카드 요청, 저장, 다시 로그인을 돈 뒤 DEBUG 로그, 응답, 예외 메시지, 알림, 알림 줄, 기록, 가짜 Hermes 가 받은 요청에 합성 비밀번호가 없다. 잠그는 순간 그 브라우저의 중계 연결이 모두 닫히고 새 연결은 기다린다. 값은 새 로그인 탭에만 들어가고, 멈춘 탭에 심은 합성 스크립트는 값을 받지 못한다. 성공 밖의 끝과 카드 닫힘 뒤 칸이 비어 있다 |
| REQ8 | `BrowserLoginDriverTest` | 다른 사이트, `http`, 다른 출처 끼워진 화면, 넣기 직전 주소 바뀜, 비밀번호 칸 둘, 같은 등록 도메인의 다른 호스트(`login_host` 밖), 로그인을 막는 호스트, 아이디 단계를 넣지 않은 비밀번호만의 화면에 저장값을 넣지 않는다 |
| REQ9 | `SavedLoginControllerTest`, `web/test/browser/saved-logins.spec.ts` | 목록 칸, 스위치, 지우기, 「지운 로그인의 기록」, 꺼진 기능의 안내. 스위치를 끈 사이트를 지워도 목록에서 빠지고, 「지운 로그인의 기록」 에서 스위치가 꺼진 채 보인다 |
| REQ10 | `BlockedSitesTest`, `SavedLoginsTest` | 계정 로그인 화면 묶음은 저장하고 나머지 묶음과 관리자 목록은 막는다. 에이전트 도구의 판정은 그대로다 |
| REQ11 | `SavedLoginControllerTest`(합성 사용자 둘), `UserBrowserPurgeTest`(새로 만든다), `PurgeClassificationTest` 의 `purge/tables.tsv` 줄, `UserPurgerTest` | 남의 줄이 보이지 않고 남의 브라우저에 넣지 않는다. 브라우저를 지워도 줄이 남는다. 사용자 정리 뒤에는 그 사용자의 줄과 기록이 없다 |
| REQ12 | `BrowserReloginTest` | 사람 잠금, 진행 중 카드, 로그인 카드의 원격 화면이면 시도하지 않고, `/browser` 화면은 막지 않는다. 동시 두 요청에 운전기가 한 번 돈다. 다시 로그인 중 카드 `POST` 는 `BROWSER_LOGIN_BUSY` 다 |
| REQ13 | `FileBrowserProfileStoreTest` 와 운영 이미지 확인 | 켜기 전에 저장 비밀번호 파일이 지워진다. 정책은 운영 저장소에서 한 번 확인한다 |
| REQ14 | `BrowserReloginTest`, `SavedLoginsTest` | 꺼지면 저장과 다시 로그인이 멈추고 사람 로그인은 된다 |
| REQ15 | `SavedLoginsTest`, `BrowserReloginTest`, `ConnectorHandoffsTest` | 기록 종류와 까닭, 날마다 묶기, 90일 정리, 지운 뒤 남음, 막은 꺼내기가 사용 기록을 밀어내지 않음, 상관없는 실행과 로그인 화면이 아닌 탭에서 막고 알리며 알림이 겹치지 않음 |

`SavedLoginsTest`, `BrowserLoginDriverTest` 처럼 이 설계가 새로 만드는 클래스의 테스트는 모두 새로 만든다. 「새로 만든다」 는 지금 있는 클래스를 보는데 main 에 아직 없는 테스트에만 붙였다.

배포 뒤 확인은 품질 묶음으로 할 수 없다. 평가 전용 사용자에게 실제 사이트 계정이 없고 로그인은 사람의 계정이 있어야 하기 때문이다. 그래서 PR 마다 사람 계정으로 실제 로그인을 한 번 왕복시키고 까닭을 PR 본문에 적는다(루트 `AGENTS.md` 「배포 뒤 기능 묶음을 돌려 보고」). 확인할 것은 네이버 카드 로그인과 2단계 인증 칸, 같은 호스트로 돌아오는 사이트 하나(PR1), 저장과 목록(PR2), 쿠키를 지운 뒤 카드 없이 이어지고 모델이 `[다시 로그인]` 을 따라 다시 부르는 것(PR3)이다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 기능의 자리 | `browser` 아래 새 하위 기능 `browser.login`. 알림과 대화에 남기는 일은 부르는 쪽인 `connector` 가 한다 | 작성자 | CDP 는 `browser` 만 부른다. 저장값은 브라우저와 수명이 달라 `UserBrowserService` 에 섞지 않는다. `browser` 는 층 순서에서 `chat`, `notification`, `connector` 보다 아래다 |
| DECISION2 | 로그인 화면 판정 | 고정 식 하나(`login-form.js`)와 서버의 단계 표. 사이트마다 코드를 두지 않는다 | 작성자 | 스펙 DECISION3 의 「플러그인마다 따로 만들지 않는다」 와 DECISION30 의 「멈춘 화면으로 판단」 이다. 사이트를 알아보지 못하면 원격 화면이 받는다 |
| DECISION3 | 로그인 끝의 기준 | 로그인 호스트 밖이면 `DONE`. 같은 호스트에서 새 문서가 열리고 로그인 칸이 없으면 `SETTLED` 로 카드가 「로그인을 마쳤어요」 를 묻는다. 다시 로그인에서도 `SETTLED` 는 성공으로 보지 않고, 카드가 로그인 탭을 이어받아 「휴대폰에서 승인해 주세요」 를 보인다 | 작성자 | 스펙 DECISION42 의 「로그인 도메인 밖」 을 등록 도메인으로 보면 네이버의 로그인 화면과 서비스 화면이 같은 `naver.com` 이라 끝을 모른다. 호스트로만 보면 LinkedIn 처럼 같은 호스트로 돌아오는 사이트가 끝나지 않는다. 같은 호스트의 휴대폰 승인 화면과 로그인 뒤 화면은 글 없이는 구분할 수 없어 사람의 한 번 누르기로 정한다. 다시 로그인에서 성공으로 보면 승인 전에 탭을 닫고 성공 안내를 내 스펙 REQ5 와 어긋난다. 같은 호스트로 돌아오는 사이트의 다시 로그인에 카드가 한 번 뜨는 것은 사용자가 감수하기로 정했다(스펙 DECISION48) |
| DECISION4 | 비밀번호만 받는 화면 | 저장값은 같은 흐름에서 아이디 단계를 우리가 넣었을 때만 넣는다. 사람이 카드로 넣는 것은 막지 않는다 | 작성자 | 로그인한 뒤 계정 설정이나 결제 앞에서 뜨는 다시 확인 화면은 비밀번호만 받는다. 스펙 DECISION29 가 막는 계정 설정에 저장값이 들어가지 않게 한다. Google 의 「다시 오셨어요」 화면이 다시 로그인되지 않는 것은 감당한다 |
| DECISION5 | 값을 넣는 문서와 잠금 | 잠금 아래 Control Plane 이 새로 연 로그인 탭에만 넣는다. 잠그는 순간 그 브라우저의 중계 연결을 모두 닫고 새 요청은 기다리게 한다 | 작성자 | 멈춘 탭에는 플러그인이 심은 스크립트가 남을 수 있다(「경계 없음」 1). 거절하면 플러그인이 사람 잠금으로 읽어 엉뚱한 넘기기를 낸다. 페이지 연결이 다른 탭에 붙을 수 있는지 측정하지 않아 모두 닫는다 |
| DECISION6 | 카드 API 의 자리 | 대화의 넘기기 경로 아래 `/login` | 작성자 | 넘기기는 대화의 것이고 닫기 API 와 주인 확인을 같이 쓴다 |
| DECISION7 | 사람이 넣은 값을 두는 곳 | Control Plane 메모리의 넘기기별 진행 기록. 끝, 카드 닫힘, 10분 중 먼저 오는 때 지운다 | 작성자 | PR2 의 저장까지만 필요하다. DB 와 웹 응답에 두지 않는다. 넘기기별이라 다른 사이트의 카드를 막지 않는다 |
| DECISION8 | 저장값과 기록의 자리 | 새 테이블 `browser_saved_login` 하나. 기록은 그 줄의 JSON 칸 | 작성자(위임) | 테이블을 늘리지 않는다는 결정(2026-11-01)의 예외라 물었고 코디네이터가 2026-11-30 이 안으로 정했다. 사용자와 1:N 이고 브라우저와 수명이 달라 「테이블을 추가하는 기준」 에 든다. `app_user` 의 JSON 칸(웹 푸시의 예외)은 다시 로그인마다 사용자 줄 전체를 고쳐 쓰고 사이트마다 하나인 제약을 DB 가 지키지 못한다. `user_browser` 는 브라우저를 지우면 사라진다. 기록을 `decision_feedback_event` 에 두면 제안 기록과 뜻이 섞이고, 대화를 지울 때 함께 지워져 「지워도 남긴다」 를 지키지 못한다 |
| DECISION9 | 지운 저장값의 줄 | 값만 비우고 줄과 기록, 스위치는 남긴다. 지운 줄은 「저장한 로그인」 목록에서 빼고 「지운 로그인의 기록」 에 보인다 | 작성자 | 스펙 DECISION37 의 「지워도 기록은 남긴다」 와 DECISION34 의 사이트별 스위치, REQ9 의 「지우면 목록에서 사라진다」 를 함께 지킨다. 지우기로 스위치를 켜 버리면 사람이 꺼 둔 저장이 다음 로그인에서 몰래 다시 켜진다. 연결을 해제해도 줄을 남기는 `connector_connection` 과 같다. 스위치를 끈 사이트를 지울 때의 동작은 사용자가 확인했다(스펙 DECISION49) |
| DECISION10 | 같은 실행 안에서 잇는 시간 | fos-ctx 는 로그인 넘기기에서만 25초 기다리고 Control Plane 은 요청을 받은 때부터 20초 안에 끝낸다. 넘으면 대기 메시지로 잇는다. 바꾼 결과는 `[다시 로그인]` 머리표로 시작한다 | 작성자 | Hermes 의 hook callback 상한이 기본 30초이고, 넘으면 60초 동안 hook 이 억제된다. 스펙 DECISION32 가 설계에 넘긴 시간 상한을 이 값으로 정한다. 머리표는 감싼 결과를 모델이 외부 글로 읽는 것을 승인 대기와 같은 방법으로 막는다 |
| DECISION11 | 에이전트 도구의 다시 로그인 | MCP 도구 안에서 바로 하고 같은 탭을 새로 고쳐 다시 읽어 돌려준다 | 작성자 | Control Plane 이 도구 서버라 hook 이 필요 없고 MCP 호출 상한(300초) 안이다 |
| DECISION12 | 기록의 모양과 상한 | 날, 종류, 까닭마다 묶은 항목과 최근 1시간의 실제 시도 시각. 개수로 자르지 않고 90일로만 자른다 | 작성자 | 항목 수가 90일 × 종류와 까닭의 쌍으로 묶여 칸이 넘치지 않고, 막은 꺼내기가 몰려도 사용 기록을 밀어내지 않는다. 시도 상한은 실제로 운전기를 돌린 것만 세야 상한에 한 번 걸린 뒤 풀린다. 코디네이터가 크기 상한과 90일 잘라내기를 적으라고 했다(2026-11-30) |
| DECISION13 | 막은 꺼내기의 알림 | 새 알림 종류 `SAVED_LOGIN_BLOCKED`. 같은 사이트의 읽지 않은 알림이 있으면 더하지 않는다 | 작성자 | 스펙 DECISION37 의 「막고 알린다」 다. 경합으로 걸리는 때가 몰려도 알림이 쌓이지 않는다 |
| DECISION14 | 이름표의 자리 | `LoginSites` 의 상수 표 | 작성자 | 스펙 DECISION40 의 「Control Plane 한곳」 이다. 플러그인 선언에 두면 에이전트 도구로 쓰는 사이트(LinkedIn)에는 이름이 없고 선언 검증이 는다 |
| DECISION15 | 등록 도메인 계산 | 공개 접미사 목록을 담은 라이브러리(Guava `InternetDomainName.topPrivateDomain` 등) | 작성자 | 스펙 DECISION5 가 사설 접미사까지 요구한다. 목록을 저장소에 직접 두면 갱신을 따로 챙겨야 한다 |
| DECISION16 | 운영 끄기 값 | `assistant.browser.saved-login-enabled`, 기본 켜짐 | 작성자 | 스펙 DECISION15 의 새 값이다. 문제가 날 때 끄는 값이라 평소에는 켜 둔다 |
| DECISION17 | Chrome 비밀번호 저장 끄기 | 운영 이미지의 Chrome 정책으로 끄고, 프로필 저장소가 켜기 전에 프로필의 저장 비밀번호 파일을 지운다 | 작성자 | Chrome 이 고쳐 쓰는 설정 파일은 건드리지 않는다는 지금 규칙([사용자 브라우저](../user-browser/README.md) 「로그인 유지」)을 지킨다. 이미지 설정은 운영 값이라 운영 저장소가 갖는다 |
| DECISION18 | 계정 로그인 화면에서 멈춘 에이전트 도구 | 그 호스트에서도 판정 식을 돌려 로그인 단계면 로그인 신호를 낸다. 계정 관리 화면은 신호를 내지 않는다. 2026-12-02 에 도구의 기본 막는 목록이 없어져 계정 관리 화면은 그대로 읽히고, 그룹이 막은 사이트만 `blocked_site` 다 | 작성자 | 네이버 로그인 화면은 막는 사이트라 지금은 에이전트 도구가 막힘으로 끝나 카드가 뜨지 않는다. 판정 식은 화면 글을 돌려주지 않아 막는 사이트의 기준(화면 글이 모델에 가지 않음)을 지킨다. 주소만 보면 같은 호스트의 계정 관리 화면에도 카드와 막음 알림이 뜬다 |
| DECISION19 | 카드 문구의 자리 | 웹이 단계와 `notice` 코드로 정해 둔 문구를 그린다 | 작성자 | 모델이 쓴 글로 카드를 그리지 않는다는 넘기기 계약([ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md))과 같다 |
| DECISION20 | 저장값을 넣는 호스트 | 저장할 때의 로그인 호스트(`login_host`) 하나. 사이트 아래 다른 호스트에는 넣지 않는다 | 작성자 | 스펙 DECISION5 의 「사이트 아래 호스트」 보다 좁힌다. 같은 등록 도메인 아래 결제 호스트(`pay.naver.com`)나 사용자 글이 올라가는 호스트에 같은 모양의 양식이 있으면 값이 들어갈 수 있다 |
| DECISION21 | 인증번호 단계의 칸 | `one-time-code` 와 인증번호 이름 규칙만. 로그인 호스트에서만, 막는 사이트에서는 없다 | 작성자 | `page-read.js` 의 비밀 칸 규칙은 카드 번호와 결제 비밀번호까지 잡는다. 결제 중 비밀번호는 스펙이 뒤로 미뤘다 |
| DECISION22 | 연결 token 을 비서가 대신 만드는가 | 만들지 않는다. 대화 카드의 단추 연결이나 사람이 만든 값을 붙여 넣는 칸만 둔다 | 작성자 | token 을 만드는 화면은 계정 설정이라 스펙 DECISION29 가 막는 화면이고, GitHub 은 그 화면에서 비밀번호나 2단계 인증의 다시 확인을 요구한다. 대신 만들면 token 의 권한과 기한을 비서가 고르게 되어, 계정 전체를 다룰 수 있는 비밀번호를 비서가 쓰는 범위가 로그인에서 계정 관리로 넓어진다. 단추 연결은 권한이 앱 등록에서 정해지고 사람이 서비스 화면에서 승인한다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 설계 DECISION5, DECISION8, DECISION9, DECISION20 과 스펙 DECISION1, DECISION4, DECISION6, DECISION29, DECISION34, DECISION37 | architecture | PR2 에서 루트 `docs/adr/` 에 새 ADR 을 쓴다. 사용자 비밀번호를 데이터베이스에 암호문으로 두고 Control Plane 만 새로 연 로그인 탭의 칸에 넣으며 꺼낼 때마다 기록하는 결정이다 | 이 문서의 「PR1 로그인 탭과 잠금」, 「PR2 저장 표」, 「PR2 사용 기록」 |
| 설계 DECISION10 | architecture | PR3 에서 [ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md) 의 알리는 곳 행에 대체된 부분을 적는다 | 이 문서의 "PR3 같은 실행 안에서 이어 가기" |
| 스펙 DECISION45, DECISION46 | architecture | PR5 에서 [ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md) 의 결과 모양 행에 탭 없는 `connection` 을 더한다 | 이 문서의 「PR5 연결 칸을 대화에서 받기」 |
| 설계 DECISION1~DECISION4, DECISION6, DECISION7, DECISION11~DECISION19, DECISION21, DECISION22 | architecture | 필요 없음. 지금 모듈과 넘기기 계약 안의 배치와 값이다 | 이 문서의 각 절 |
