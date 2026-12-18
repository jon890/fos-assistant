# phase 3: 고리

서버는 경로만 갖는다. 어느 경로를 탈지는 판단 답이 고른다.

## 간편 로그인

- `ProviderSteps` 의 끝 규칙을 없앤다: `End`(돌아온 새 문서가 칸 없이 3초), `accountRule`(계정 탭이 로그인 호스트를 떠나면 끝), 호스트로 보는 `accountEnded`, 같은 사이트 팝업 갈래(`sameSite`).
- 남기는 구조: 누른 뒤 로그인 탭이 연 팝업과 새 탭을 지킴에 넣는 것(`ProviderWatch`), 판단할 탭 고르기(로그인 탭이 연 살아 있는 가장 새 탭, 없으면 로그인 탭).
- 누르거나 넣은 뒤: 판단할 탭을 골라 판단한다. `moving` 이면 1초 뒤 다시, 15초 넘으면 알 수 없음. `service: provider` 면 그 탭을 계정 탭으로 둔다. `service: site` 를 처음 보면 그 탭을 돌아온 탭(`ProviderStage.returned`)으로 둔다. `done` 이면 끝이다.
- 다시 로그인(`ProviderRelogin`)도 같은 길이고 끝나면 작업 주소로 돌아간다(점검 서버 7).

## 직접 로그인과 카드

- 서버 판정을 없앤다: 글 없이 돌아옴(`LoginEntry.returned`, `RETURNED` 판정)과 한 번 다시 넣기(`refillOnce`), 승인 뒤 칸이 다시 보이면 시간 지남(`timedOutBack`, `expiredBack`). 시간 지남은 판단의 `expired` 만 쓴다.
- 120초 상한으로 펼친 카드(`stalled`)도 다음 읽기와 다 했어요에서 다시 판단한다(점검 서버 12).
- 다 했어요의 끝 아님은 늘 `BROWSER_LOGIN_NOT_DONE` 이다(점검 서버 7, 웹 3).
- 저장하지 않는 끝도 작업 주소로 돌아간다(점검 서버 10).

## 스스로 누르기

- 판단의 `auto` 단추를 서버가 누른다. 금지 쓰임이 아니고, 누르기 직전 같은 문서이고 맨 위 요소이며 로그인 잠금이 지키는 탭일 때만이다. 문서마다 한 번만 누르고 누르기 차례를 올린 뒤 다시 판단한다.
- 서버가 스스로 고르던 규칙을 이것으로 바꾼다: 로그인한 적 있는 계정 고르기(`AccountPicks` 의 자동 고르기), 인증번호 요청 단추 자동 누르기(`requestAllowed`), 유지 질문 단추 누르기. 유지 기록(`LoginKeepRecords`)은 누른 단추가 판단의 `keep` 이면 그대로 센다.

## 확인

- `ProviderLoginsTest`, `ProviderReloginTest`, `BrowserLoginsTest`, `LoginCardRepeatTest`, `BrowserLoginsLoopTest`, `LoginApprovals` 관련 테스트. 테스트 이름에 한국어 시나리오.
