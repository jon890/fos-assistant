# phase 2: 판단 답 v2 와 판단 열쇠

## 판단 답에 더하는 칸

| 칸 | 뜻 | 받는 쪽 |
| --- | --- | --- |
| `moving` | 화면이 아직 넘어가는 중(빈 화면, 돌아가는 표시, 리디렉션)인가 | 고리가 1초 뒤 다시 본다 |
| `service` | `site`(원래 사이트) 또는 `provider`(간편 로그인 제공자). 간편 로그인 중이 아니면 `site` | 고리가 돌아온 탭과 계정 탭을 정한다 |
| `done` | 원래 사이트에 로그인됐는가 | 끝 |
| `title` | 무엇이 떴는지인 화면 글 덩어리 번호 | 카드 제목(`humanTitle`) |
| `message` | 끝이 아니면 사용자에게 물을 한 줄. 화면에 있는 것만 근거 | 카드 본문 |
| `buttons` | 모든 단계에서 사용자가 고를 화면 단추 `{n, use}` | 카드 단추 |
| `auto` | 사용자가 정할 선택이 아닌 뻔한 이어 가기 단추 번호 하나 | 고리가 스스로 누른다 |

- 아이디, 비밀번호, 인증번호, 답, 그림 칸 번호와 `stage` 는 값을 받는 칸의 모양으로 그대로 둔다(flow.md 로그인 고리 "값을 받는 칸의 모양만 stage 로 정한다").
- `ButtonUse` 에 `CONTINUE` 와 금지 쓰임 `PAYMENT`, `WITHDRAW`, `CONSENT`, `SECRET` 을 더한다. 금지 쓰임은 카드에 올리지 않고 누르지 않는다.
- `title` 과 `auto` 는 보이거나 누르는 칸이라 번호가 틀리면 판단을 버리지 않고 그 칸만 비운다. `auto` 는 `buttons` 안의 금지 아닌 쓰임 단추여야 한다.

## 상태

- `LoginJudgment.statusOf`: `moving` 이면 새 상태 `MOVING`. `done` 이면 이 흐름에서 무언가 했으면 `DONE`, 아니면 `NOT_LOGIN`. 로그인 화면이 아니라는 답(`login: false`)을 끝으로 읽던 서버 규칙은 없앤다. `done` 이 거짓인데 로그인 화면이 아니면 `NOT_LOGIN`(큰 화면 열기)이다.

## 판단 열쇠

- `JudgeKeys` 에 물음 종류를 더한다. 같은 지문이라도 물음(처음, 제출 뒤, 돌아온 화면)이 다르면 다시 판단한다(점검 서버 1, P1).

## 지시문

- `login-judge.txt` 에 위 칸을 더한다. 사이트 이름과 낱말 목록을 넣지 않는다(`LoginJudgeNoSiteRulesTest`).

## 확인

- `LoginJudgeTest`, `LoginJudgmentReader` 테스트, `LoginJudgeNoSiteRulesTest`, `EvalLoginJudgeTest`
