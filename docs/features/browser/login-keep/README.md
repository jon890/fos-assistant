# 로그인 상태 오래 유지하기

상태: 일부 구현

covers: `docs/features/browser/login-keep/spec.md`

한 번 로그인한 사이트가 "내 브라우저" 에서 오래 로그인된 채로 남아, 다음 일에서 다시 로그인하거나 인증번호를 받지 않게 하는 기능이다. 요구와 결정은 [스펙](spec.md) 이, 유지 선택을 켜는 자리와 안내 기록, PR 나눔은 [설계](design.md) 가 갖는다.

로그인하는 길마다 유지 선택을 켜는 것, 로그인 뒤 유지 질문, 원격 화면의 유지 선택, 답 끝 유지 안내(스펙 REQ1 부터 REQ4, REQ6, REQ7)는 PR1 에서 구현했다. 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

로그인 카드와 저장한 로그인으로 다시 로그인하는 흐름은 [로그인 정보 보관과 대화 안 로그인](../in-chat-login/README.md) 이, 프로필과 쿠키가 브라우저를 끄고 켜도 남는 방식은 [사용자 브라우저 흐름](../user-browser/flow.md) 의 "로그인 유지" 가 갖는다.

처음 볼 곳은 이렇다.

- 유지 선택 누르기와 확인 창 다루기: `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java`
- 원격 화면과 "다 했어요": `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLogins.java`
- 답 끝 안내 줄: `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/AnswerSiteNotices.java`
- 사이트마다 한 번의 기록: `backend/core/src/main/java/com/bifos/assistant/user/application/SiteNotices.java`

## 남은 것

- PR2: 약관 안내(스펙 REQ5). 사이트 공용 playbook 의 `terms` 절로 비서가 그 사이트를 처음 열 때 약관 안내를 붙인다.

지금 동작의 알려진 한계다.

- 원격 화면을 한 번 열면 그 로그인이 끝날 때까지 서버가 승인 화면의 기기 기억과 유지 질문을 누르지 않는다. 그 뒤 카드로 이어 간 단계도 같다.
- 일을 나눠 맡긴 하위 작업 안에서 켠 유지는 켜지기만 하고 답 끝 안내 줄이 붙지 않는다. 안내하지 않은 사이트는 사이트마다 한 번의 기록에도 적지 않는다. 고칠 일은 [이슈 #1811](https://github.com/jon890/fos-assistant/issues/1811) 이 갖고, 까닭은 설계의 "답 끝 안내 줄" 개정 줄이 갖는다.
