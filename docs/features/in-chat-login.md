# 로그인 정보 보관과 대화 안 로그인

「내 브라우저」 를 쓰는 일이 로그인 화면에서 멈추면 저장한 아이디와 비밀번호로 Control Plane 이 다시 로그인하고, 안 되면 대화의 로그인 카드에 사람이 아이디와 비밀번호를 넣어 로그인하는 기능이다. 합의한 변경과 단계는 [스펙](in-chat-login/spec.md), 구조는 [설계](in-chat-login/design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `docs/features/in-chat-login/spec.md`, `docs/features/in-chat-login/design.md`

## 요구

플러그인이 브라우저로 일하다 로그인에서 멈추면 해당 답 아래에 로그인 카드가 뜬다. 「화면 보기」를 누르면 카드 자리에서 원격 화면을 연다. 화면이 좁으면 전체 화면으로 연다. 로그인 화면에서 직접 로그인한 뒤 「다 했어요」를 누르면 맡긴 일을 이어 간다. 읽기 전용 대화의 로그인은 기본 대화 옆 패널의 「다른 대화에서 기다리는 것」에서 마칠 수 있다.

「내 브라우저」(`/browser`)의 「저장한 로그인」 에서 사이트마다 이름, 사이트, 아이디, 저장한 때, 마지막으로 쓴 때, 상태(쓸 수 있음, 다시 확인 필요, 막힌 사이트), 「저장과 자동 다시 로그인」 스위치, 최근 기록을 보고 지운다. 비밀번호는 어디에도 보이지 않는다. 지운 사이트는 목록 아래 「지운 로그인의 기록」 에 스위치와 기록만 남고, 그 자리에서 스위치를 다시 켤 수 있다. 브라우저가 없거나 기능이 꺼져도 목록과 스위치, 지우기는 되고, 저장할 수 없는 동안은 「지금은 저장한 로그인을 쓰지 않아요」 가 보인다.

아이디·비밀번호·인증번호를 카드에 직접 넣는 기능과 그 값의 저장, 원격 화면 제출 감지, 자동 다시 로그인과 막은 꺼내기의 알림은 이후 단계다. 지금은 저장하는 길이 없어 목록은 비어 있다.

## 저장과 기록

Control Plane 의 `SavedLogins` 가 갖는다. 판정의 원본은 [설계](in-chat-login/design.md) 의 「PR2 저장」 과 「PR2 사용 기록」 이고, 표는 [`backend/docs/data-schema.md`](../../backend/docs/data-schema.md) 의 `browser_saved_login` 이 갖는다.

- 저장은 설정 값 `assistant.browser.saved-login-enabled` 가 켜져 있고 KEK 를 쓸 수 있을 때만 한다. 데이터 key 를 쓰지 못하면 줄을 만들지 않는다.
- 로그인 호스트가 사이트 아래가 아니거나 로그인을 막는 사이트면 저장하지 않는다. 막는 사이트는 에이전트 도구의 기본 목록에서 계정 로그인 화면 묶음(`nid.naver.com`, `accounts.google.com`, `accounts.kakao.com`, `appleid.apple.com`)만 뺀 것과 관리자가 더한 목록이다(`BlockedSites.loginBlocked`).
- 스위치가 꺼진 사이트는 바꾸지 않고, 아이디를 모르면 저장하지 않는다. 같은 사이트는 값과 로그인 호스트를 바꾸고 쓸 수 있음으로 둔다.
- 아이디와 비밀번호는 바이트로만 받고, 저장한 뒤 받은 바이트를 지운다.
- 기록은 날과 종류, 까닭으로 묶어 90일 동안 남기고, 값을 지워도 남는다. 주기 정리는 브라우저 점검과 같은 간격(`assistant.browser.sweep-interval`)으로 돈다.

## API(저장한 로그인)

모두 웹의 서버 라우트(`/api/browser/saved-logins` 아래)를 거치고 요청자는 토큰의 사용자다. 바꾸는 라우트는 출처를 본다.

| 요청 | 하는 일 |
| --- | --- |
| `GET /api/v1/browser/saved-logins` | `{available, items, deleted}`. 비밀번호 칸은 없다 |
| `PATCH /api/v1/browser/saved-logins/{site}` | 본문 `{enabled}` 로 스위치를 바꾸고 바뀐 목록을 돌려준다 |
| `DELETE /api/v1/browser/saved-logins/{site}` | 아이디와 비밀번호를 지우고 바뀐 목록을 돌려준다 |

남의 사이트는 관리자라도 없는 것과 같은 404 `SAVED_LOGIN_NOT_FOUND` 다. 응답 칸은 `SavedLoginDtos` 가 갖는다.
