# 화면 틀과 메뉴 배치 흐름

주소를 연 때부터 화면 틀이 경로로 틀 하나를 고르고, 네 곳과 설정 묶음을 거쳐 로그아웃할 때까지의 흐름이다.

대조: 2026-12-08 (main e2829eabd)

기능의 핵심과 문서 자리는 [README](README.md) 가, 처음 배치의 요구와 결정은 [스펙](spec.md), 구조와 실패 처리는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  open[주소를 연다]:::web
  shell{AppShell 이 경로로 틀을 고른다}:::web
  signin[로그인 전 화면]:::web
  admin[관리자 틀, ADMIN 만]:::web
  chat[대화 쪽 틀]:::web
  settings[설정 틀]:::web
  places[네 곳: 대화, 할 일, 보관함, 연결. 휴대폰은 아래, 넓은 화면은 위쪽 가운데의 떠 있는 메뉴]:::web
  name[오른쪽 위의 이름 단추]:::web
  account[설정의 계정 묶음: 관리자 화면, 로그아웃]:::web
  out[POST /signout 이 이 브라우저의 세션만 지운다]:::cp
  back["/signin 을 문서째 연다"]:::web

  open --> shell
  shell -- 로그인 전 --> signin
  shell -- /admin 아래 --> admin
  shell -- 대화, 할 일, 보관함, 연결, 실행 --> chat
  shell -- 설정 묶음 --> settings
  chat --> places
  settings --> places
  chat --> name --> settings
  settings --> account --> out --> back
  account -.-> admin

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane 이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 틀 고르기와 네 곳 | 화면 | [화면 틀의 흐름](#화면-틀의-흐름) |
| 설정 틀과 계정 묶음 | 화면, Control Plane | [화면 틀의 흐름](#화면-틀의-흐름), `web/docs/code-architecture.md` 의 "설정 틀" |

## 멈춤과 실패

- 로그아웃이 실패하면 "로그아웃" 줄 위에 안내가 보이고 로그인은 그대로다. 다른 기기와 다른 브라우저의 로그인은 그대로다.
- 화면 머리 틀의 빈 목록, 불러오기 실패("다시 읽기"), 읽는 중의 안내는 모든 화면이 같은 모양을 쓴다.

## 화면 틀의 흐름

화면 틀(`AppShell`)이 경로로 틀 하나를 고른다.

| 경로 | 틀 |
| --- | --- |
| `/signin`, 로그인하지 않은 `/privacy` | 로그인 전 화면 |
| `/admin` 아래 | 관리자 틀 |
| `/settings` 와 그 아래(`/settings/work-log` 제외), 로그인한 `/privacy` | 떠 있는 메뉴 뒤의 설정 틀 |
| `/`, `/chat/{id}`, `/notifications`, `/todo`, `/tasks`, `/settings/work-log`, `/files`, `/memory`, `/connections`, `/agents` 와 그 아래, `/executions/{id}` | 떠 있는 메뉴 뒤의 대화 쪽 틀 |

- 이름 단추는 관리자 틀과 로그인 전 화면을 뺀 모든 화면의 오른쪽 위에 있고 설정을 연다.
- 네 곳과 순서, 숨기는 곳, 골라진 곳을 정하는 규칙은 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 "화면 틀" 이 갖는다.
- 사이드바, 서랍, 대화 목록, 「새 대화」, 대화 검색, 단축키, 이름 메뉴는 없다. 「관리자 화면」, 「로그아웃」 은 설정의 「계정」 묶음에, 「화면 밝기」 는 설정의 [화면 모양](../../platform/ui-redesign/README.md) 화면에 있다.
- 설정 틀의 묶음과 좁은 화면의 목록·본문 나눔은 같은 문서의 「설정 틀」 이 갖는다.
- "지금 볼 것" 화면은 없다. 지난 알림은 기본 대화의 이름 옆 종 단추로 여는 [알림 화면](../notifications/README.md) 이 보인다. 맡긴 일의 진행 중과 확인 필요는 휴대폰 위 막대(넓은 화면은 대화 머리 줄)의 이름 아래 한 줄로 센다. 챙기는 할 일과 끝난 일은 둘째 곳 "할 일" 화면이 보이고, 대화 옆 할 일 패널은 없다. 규칙은 [기본 대화 하나 설계](../single-chat-ui/design.md) 의 "위 막대 한 줄(PR1)" 이 갖는다.
- 메뉴에서 여는 화면(에이전트, 외부 서비스 연결, 할 일, 파일 공간, 기억)과 그 안에서 여는 화면은 같은 머리 틀을 쓴다. 왼쪽에 제목과 한 줄 설명, 오른쪽에 주 단추가 있고 본문 폭이 같다. 그 아래 상세 화면은 같은 폭에 뒤로 가기와 제목을 둔다. 빈 목록, 불러오기 실패("다시 읽기"), 읽는 중의 안내도 같은 모양이다. 부품은 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 "화면 머리 틀과 세 안내" 가 갖는다.
- 로그아웃이 실패하면 「로그아웃」 줄 위에 안내가 보이고 로그인은 그대로다. 다른 기기와 다른 브라우저의 로그인은 그대로다.
- Google 로그인은 늘 계정 고르기 화면을 먼저 보인다.
- 입력창은 두 줄이다. 위 줄은 글 칸, 아래 줄은 왼쪽에 「＋」(더하기), 오른쪽에 중지와 보내기다. 모델과 사용량, 오류의 안내는 글 칸 위, 같은 상자 안에 보인다. 입력창 밖에 따로 떠 있는 줄은 없다.
- 「＋」 는 「사진」, 「카메라」, 「파일」, 「모델」 메뉴를 연다. 「모델」 줄에는 지금 고른 값이 보이고, 누르면 범주와 단계를 고르는 목록이 열린다. 답을 만드는 동안에도 메뉴는 열리고 사진과 카메라, 파일만 막힌다. 「사진」 은 사진을 고르는 창, 「카메라」 는 사진을 찍는 화면을 열고 찍은 사진은 고른 사진처럼 입력창에 붙는다. 「카메라」 는 손가락으로 쓰는 기기에만 있고 넓은 화면에는 없다. 사진을 받지 않는 에이전트의 메뉴에는 「모델」 만 있고, 고를 모델도 없으면 「＋」 가 없다. 받아쓰기 마이크는 없다([기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 REQ7, DECISION10).
- 시작 화면에는 에이전트 카드가 없다. 넓은 화면은 대화 영역 맨 위 머리 줄, 휴대폰은 위 막대에 기본 비서의 이름이 보이고 고르는 목록은 없다([비서 중심 대화](../assistant-hub/flow.md) 의 "입구를 비서로 모으기").

이 기능이 기대는 기존 규칙은 아래 문서가 갖는다.

- 지금의 화면 목록과 화면 틀, 관리자 영역의 틀: [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 「화면 틀」
- 할 일과 알림: [`attention.md`](../../proactive/attention/README.md)
- 작업 과정 블록과 도구를 보이는 말: [`execution.md`](../../agent/execution/flow.md) 의 "작업 과정 블록"
- 시작 화면과 대화의 에이전트: [`chat.md`](../chat/flow.md) 의 "시작 화면"
- 관리자 영역에 두는 것과 일반 화면에 남긴 것: [`users.md`](../../platform/users/flow.md) 의 "관리자 영역"
