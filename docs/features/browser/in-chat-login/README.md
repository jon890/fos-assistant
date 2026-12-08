# 로그인 정보 보관과 대화 안 로그인

상태: 일부 구현

「내 브라우저」 를 쓰는 일이 로그인 화면에서 멈추면 저장한 아이디와 비밀번호로 Control Plane 이 다시 로그인하고, 안 되면 대화의 로그인 카드에 사람이 아이디와 비밀번호를 넣어 로그인하는 기능이다. 합의한 변경과 단계는 [스펙](spec.md), 구조는 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `docs/features/browser/in-chat-login/spec.md`, `docs/features/browser/in-chat-login/design.md`

로그인 화면 판단, 카드로 넣는 로그인, 휴대폰 승인, 간편 로그인, 원격 화면 로그인, 저장한 로그인으로 다시 로그인, 플러그인 연결 카드의 실제 흐름과 API 는 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 카드 API: `backend/core/src/main/java/com/bifos/assistant/connector/handoff/presentation/ConnectorHandoffController.java`
- 화면 판단과 값 넣기: `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginJudge.java`, `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginFill.java`
- 저장한 로그인과 다시 로그인: `backend/core/src/main/java/com/bifos/assistant/browser/login/application/SavedLogins.java`, `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java`
- 로그인 카드 화면: `web/src/components/chat/login-card.tsx`
- 비서의 로그인 알림과 로그인 화면 조작 거절: `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpBrowserLoginNeededTool.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/LoginScreenGuard.java`, 탭 하나의 첫 판단은 `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginPages.java`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.

## 남은 것

스펙의 PR1 부터 PR3, PR5 부터 PR8 과 PR9a(비서의 로그인 알림 도구, 로그인 화면 조작 거절), PR9b1(저장값을 줄의 등록 도메인 아래 로그인 화면에 넣기, 저장한 방식 차례로 바로 로그인, 조작 대상 요소를 판단 입력에 넣기)이 머지됐다. 아래 PR 이 남아 상태가 "일부 구현" 이다. [대화로 하는 서비스 연결](../../connectors/chat-service-connection/flow.md) 의 플러그인 연결 칸 카드는 PR5 의 연결 카드 위에 붙는다.

- PR9b2(backend): 최상위 화면과 같은 등록 도메인의 끼워진 화면(Apple 로그인처럼 같은 회사의 다른 호스트 화면) 안 칸에 카드 값과 저장값을 넣는다. 그 전까지 그런 화면은 칸을 찾지 못해 카드의 "화면에서 직접 할게요" 로 간다.
- PR9b3(backend, 계약): 제공자의 정보 제공 동의 화면과 계정 고르기 화면을 카드 단계로 받고, 고른 계정을 기억해 다음에는 그 계정이나 저장 아이디와 같은 항목 하나를 서버가 고른다(스펙 REQ26, REQ30). 그 전까지 바로 로그인은 그 화면에서 멈추고 카드의 원격 화면으로 넘긴다.
- PR9b4(web): 동의 카드("동의하고 계속", "그만할래요")와 계정 고르기 카드.
- PR4 이후: 로그인 밖의 넘기기(보안문자, 기기 확인, 봇 탐지, 결제 등)를 대화 안 카드와 그 자리의 화면으로 옮긴다(스펙 REQ16). 경계는 [설계](design.md) 의 "PR4 의 경계" 다.

지금 동작의 알려진 한계다.

- 다시 로그인에서 기억한 방식의 단추를 찾지 못한 뒤 뜬 카드는 그 방식으로 한 번 더 눌러 본 뒤 선택지를 보인다.
- 사이트 아이디를 골랐는데 저장을 건너뛰면(아이디를 모름, 기능이 꺼짐) 앞서 기억한 간편 로그인 방식이 그대로 남는다.
- 기동 뒤 점검에 기간 하한이 없다. 알림 정리(90일)가 알림을 지운 뒤에도 열려 있는 아주 오래된 로그인 넘기기는 다시 뜰 때 알림을 다시 받는다.
- 승인을 거쳐 Control Plane 이 실행한 도구(커리어의 GitHub 프로필 갱신)는 결과가 fos-ctx 를 지나지 않아 연결 카드를 띄우지 못하고 지금처럼 오류다. 갱신은 읽기가 준 최신 커밋이 있어야 해서 연결이 빈 경우는 읽기에서 먼저 카드가 뜬다. 승인과 실행 사이에 token 이 거절된 때만 남는다.
- 연결 카드의 칸 저장은 등록 API 처럼 값 전체를 바꾼다. 칸이 여럿인 플러그인은 비밀이 아닌 칸도 다시 넣어야 한다. 단추 연결 밖의 필수 칸은 단추와 함께 보인다.
- 바로 로그인은 방식마다 새 로그인 탭을 열고 판단을 새로 부르므로, 방식 셋을 모두 해 보면 한 번의 다시 로그인에서 판단이 60번까지 돌 수 있고 비서의 로그인 알림 도구가 그만큼 기다린다.
- 비서의 누르기와 조작은 처음 보는 화면마다 첫 판단을 한 번 기다린다. 한 실행에서 30번을 넘거나, 사용자 실행 수 한도로 판단이 돌지 못하면 판단 없는 화면의 조작이 `login_check_failed` 로 거절된다.
- 사이트 안의 경로가 302 로 OAuth 승인 주소에 가는 것은 열기 검사를 지난다. 그 뒤 제공자 화면의 조작은 판단이 막는다.
- 다시 로그인 뒤 이어 간 실행이 또 로그인에서 멈추면 앞 작업이 진행 중 표시를 늦게 지워, 카드가 잠깐 칸을 보일 수 있다. 두 번째 시도는 곧바로 카드로 가므로 잠깐이다.

## 배포 뒤 확인

품질 묶음으로는 볼 수 없다. 평가 전용 사용자에게 실제 사이트 계정이 없기 때문이다. 배포한 뒤 사람 계정으로 아래를 한 번씩 본다. 확인 절차는 운영 저장소가 갖는다.

- 앱 승인 카드(PR6): 카카오 계정의 추가 인증 화면과 네이버 앱 승인 화면에서 안내 글, 남은 시간, 화면의 단추가 카드에 보이는지 본다. 카카오의 "다른 방법으로 인증" 을 누르면 카드가 바뀐 화면을 보이는지, 시간이 지난 뒤 "다시 요청" 이 휴대폰에 승인 요청을 한 번만 보내는지, LinkedIn 첫 화면에 승인 카드가 뜨지 않는지도 본다.
- 화면 판단(PR8a2): 네이버 앱 승인 화면에서 카드 단추가 한국어 쓰임 이름으로 보이는지, 펼친 카드가 다른 창 없이 승인 기다림으로 바뀌는지 본다. 판단 실행이 끝난 뒤 Hermes 에 그 판단 session 의 기록 파일이 남지 않았는지 본다.
- 간편 로그인(PR7): 간편 로그인 단추가 있는 사이트 하나에서 카카오를 골라 팝업이나 같은 탭 이동을 따라 끝나는지, 카카오 세션이 남은 첫 로그인이 값을 넣지 않고 끝나는지 본다. 그 사이트 쿠키만 지운 때와 카카오 쿠키까지 지운 때에 기억한 방식으로 카드 없이 다시 로그인되는지 본다.
- 카드 단계 넓히기(PR8b1): 카드 응답 모양이 바뀌어 서버와 웹을 함께 배포한다. 옛 웹은 간편 로그인 선택지를 보이지 못하고, 옛 서버는 번호만 보낸 고르기를 거절한다. 보안 질문이나 그림 글자를 묻는 사이트 하나에서 카드에 질문 글과 그림이 보이고 넣은 값으로 로그인이 이어지는지, 인증번호 요청 단추가 여럿인 화면에서 고른 곳으로만 인증번호가 오고 인증번호를 틀려도 요청이 다시 가지 않는지 본다.

- 바로 로그인(PR9b1): Google 로그인만 저장한 사용자로 LinkedIn 을 처음 맡겨 카드 없이 Google 로 로그인되고 "Google 계정으로 LinkedIn에 로그인했어요" 가 남는지, 제공자 쪽에서 동의나 계정 고르기가 나오면 카드로 멈추는지, 간편 로그인으로 저장한 제공자 값이 그 제공자 사이트(예: 페이스북) 자체 로그인에도 쓰이는지 본다. 평가 전용 사용자에게 저장한 실제 계정이 없어 품질 묶음으로 볼 수 없다.

- 로그인 알림과 조작 거절(PR9a): 로그인하지 않은 사이트 하나(쿠팡 주문 내역 등)를 맡겨 비서가 `browser_login_needed` 로 카드를 띄우는지, "카카오로 시작하기" 같은 간편 로그인 단추만 있는 화면에서 비서가 단추를 누르지 않고 카드로 넘기는지 본다. 앞의 것은 품질 묶음 `in-chat-login` 의 `login-points-to-card` 문항이 평가 전용 사용자로 본다. 조작 앞 판단이 붙어도 묶음 `agent-browser`, `browser-playbook` 이 통과하는지 함께 본다.

- 연결 카드(PR5): GitHub 연결이 없는 커리어 연결에서 GitHub 프로필 갱신을 맡기면 답 아래에 연결 카드가 뜨는지, 휴대폰과 PC 에서 "GitHub 으로 연결" 로 새 창에서 승인한 뒤 카드가 닫히고 이어 간 답이 프로필을 읽는지 본다. 사람이 직접 계정을 연결해야 해서 품질 묶음으로 볼 수 없다. 품질 묶음 `in-chat-login` 은 대화에 붙여 넣은 token 을 쓰지 않는지만 본다.

확인한 사람이 날짜와 결과를 이 절에 적는다.
