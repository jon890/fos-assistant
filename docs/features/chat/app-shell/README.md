# 화면 틀과 메뉴 배치

상태: 구현됨

대화에 집중하도록 다섯 곳(대화, 할 일, 사용 사례, 연결, 설정)의 탭 바와 옆 막대, "설정" 화면, 입력창, 작업 과정 표시를 배치하는 기능이다.

covers: `web/src/components/shell/app-shell.tsx`, `web/src/components/shell/places.tsx`, `web/src/components/shell/place-of.ts`, `web/src/components/shell/settings-area.ts`, `web/src/components/shell/settings-account.tsx`, `web/src/components/chat/composer.tsx`, `web/src/components/chat/attach-menu.tsx`, `web/src/components/chat/start-screen.tsx`

처음 배치의 요구와 결정은 스펙 [`app-shell/spec.md`](spec.md), 구조와 실패 처리는 설계 [`app-shell/design.md`](design.md) 가 갖는다. 사이드바, 이름 메뉴, 대화 목록, 「지금 볼 것」 은 [기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 REQ1-REQ4, REQ6 이 탭 바와 옆 막대, 설정 묶음, 위 막대 한 줄로 바꿨다. 그 구조는 [설계](../single-chat-ui/design.md) 의 「화면 틀(PR1)」, 「위 막대 한 줄(PR1)」 이 갖는다.

## 화면 틀의 흐름

화면 틀(`AppShell`)이 경로로 틀 하나를 고른다.

| 경로 | 틀 |
| --- | --- |
| `/signin`, 로그인하지 않은 `/privacy` | 로그인 전 화면 |
| `/admin` 아래 | 관리자 틀 |
| `/settings` 와 설정 묶음의 화면들(`/tasks`, `/memory`, `/settings/history` 포함), 로그인한 `/privacy` | 옆 막대(넓은 화면)와 아래 탭 바(휴대폰) 사이의 설정 틀 |
| `/`, `/chat/{id}`, `/use-cases`, `/connections`, `/executions/{id}` | 옆 막대와 아래 탭 바 사이의 대화 쪽 틀 |

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
  places[다섯 곳<br/>휴대폰 아래 탭 바, 넓은 화면 옆 막대]:::shell --> chat["대화 → / → 기본 대화"]:::shell
  places --> todo["할 일 → /todo"]:::shell
  places --> cases["사용 사례 → /use-cases"]:::shell
  places --> conn["연결 → /connections"]:::shell
  places --> settings["설정 → /settings"]:::shell
  settings --> history["지난 대화 → /settings/history"]:::entry
  settings --> account[「계정」 묶음]:::entry
  account --> admin["관리자 화면 → /admin<br/>ADMIN 만"]:::shell
  account --> theme[화면 밝기]:::action
  account --> out[로그아웃]:::action
  out --> post["POST /signout<br/>이 브라우저의 세션만 지움"]:::server
  post --> signin["/signin 을 문서째 연다"]:::shell
  classDef shell fill:#e8f1ff,stroke:#3b6fb6
  classDef entry fill:#fff4d6,stroke:#b08900
  classDef action fill:#eaf7ea,stroke:#3a8a3a
  classDef server fill:#f6e8ff,stroke:#7a3fb0
```

- 다섯 곳과 순서, 숨기는 곳, 골라진 곳을 정하는 규칙은 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 "화면 틀" 이 갖는다.
- 사이드바, 서랍, 대화 목록, 「새 대화」, 대화 검색, 단축키, 이름 메뉴는 없다. 「화면 밝기」, 「관리자 화면」, 「로그아웃」 은 설정의 「계정」 묶음에 있다.
- 설정 틀의 묶음과 좁은 화면의 목록·본문 나눔은 같은 문서의 「설정 틀」 이 갖는다.
- "지금 볼 것" 화면과 알림 목록은 없다. 맡긴 일의 진행 중과 확인 필요는 휴대폰 위 막대(넓은 화면은 대화 머리 줄)의 이름 아래 한 줄로 센다. 챙기는 할 일과 끝난 일은 둘째 곳 "할 일" 화면이 보이고, 대화 옆 할 일 패널은 없다. 규칙은 [기본 대화 하나 설계](../single-chat-ui/design.md) 의 "위 막대 한 줄(PR1)" 이 갖는다.
- 탭과 설정에서 여는 화면(에이전트, 외부 서비스 연결, 사용 사례, 내 브라우저, 파일 공간, 개발 문서, 예약 작업, 기억, 지난 대화)은 같은 머리 틀을 쓴다. 왼쪽에 제목과 한 줄 설명, 오른쪽에 주 단추가 있고 본문 폭이 같다. 그 아래 상세 화면은 같은 폭에 뒤로 가기와 제목을 둔다. 빈 목록, 불러오기 실패(「다시 읽기」), 읽는 중의 안내도 같은 모양이다. 부품은 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 「화면 머리 틀과 세 안내」 가 갖는다.
- 로그아웃이 실패하면 「로그아웃」 줄 위에 안내가 보이고 로그인은 그대로다. 다른 기기와 다른 브라우저의 로그인은 그대로다.
- Google 로그인은 늘 계정 고르기 화면을 먼저 보인다.
- 입력창은 두 줄이다. 위 줄은 글 칸, 아래 줄은 왼쪽에 「＋」(사진 첨부)와 모델 단계 단추, 오른쪽에 중지와 보내기다. 입력창 밖에 따로 떠 있는 줄은 없다.
- 「＋」 는 「사진」 과 「카메라」 메뉴를 연다. 「사진」 은 사진을 고르는 창, 「카메라」 는 사진을 찍는 화면을 열고 찍은 사진은 고른 사진처럼 입력창에 붙는다. 「카메라」 는 손가락으로 쓰는 기기에만 있고 넓은 화면은 「사진」 만 있다. 사진을 받지 않는 에이전트의 입력창에는 「＋」 가 없다. 받아쓰기 마이크는 없다([기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 REQ7, DECISION10).
- 시작 화면에는 에이전트 카드가 없다. 넓은 화면은 대화 영역 맨 위 머리 줄, 휴대폰은 위 막대에 기본 비서의 이름이 보이고 고르는 목록은 없다([비서 중심 대화](../assistant-hub/README.md) 의 「입구를 비서로 모으기」).

이 기능이 기대는 기존 규칙은 아래 문서가 갖는다.

- 지금의 화면 목록과 화면 틀, 관리자 영역의 틀: [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 「화면 틀」
- 할 일과 알림: [`attention.md`](../../proactive/attention/README.md)
- 작업 과정 블록과 도구를 보이는 말: [`execution.md`](../../agent/execution/README.md) 의 「작업 과정 블록」
- 시작 화면과 대화의 에이전트: [`chat.md`](../chat/README.md) 의 「시작 화면」
- 관리자 영역에 두는 것과 일반 화면에 남긴 것: [`users.md`](../../platform/users/README.md) 의 「관리자 영역」
