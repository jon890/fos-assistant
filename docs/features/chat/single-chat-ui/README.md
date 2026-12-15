# 기본 대화 하나와 아래 탭 바

상태: 구현됨

PC 와 휴대폰 모두 기본 대화 하나로 일을 맡기고, 휴대폰은 아래 탭 바(대화, 할 일, 맡길 일, 연결, 설정)로 오가는 기능이다. 합의한 변경과 단계는 [스펙](spec.md)과 [설계](design.md)가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `web/src/components/shell/places.tsx`, `web/src/components/shell/place-of.ts`, `web/src/components/shell/mobile-top-bar.tsx`, `web/src/components/shell/chat-chrome.tsx`, `web/src/components/shell/use-keyboard-viewport.ts`, `web/src/components/shell/settings-account.tsx`, `web/src/components/use-cases/use-case-list.tsx`, `web/src/components/use-cases/use-case-look.tsx`, `web/src/lib/use-cases.ts`, `web/src/lib/todo.ts`

## 요구

- 대화는 기본 대화(대화방) 하나다. 대화 목록, "새 대화", 대화 검색, 새 대화 단축키가 없다. `/now` 는 `/` 로 넘기고 `/` 가 기본 대화를 연다. `/new` 와 `/notifications` 넘기기는 2026-12-15 에 지웠다(사용자 결정). 서버 판정은 [대화와 대기열](../chat/flow.md) 의 "이어 쓸 수 없는 대화" 가 갖는다
- 휴대폰(`md` 미만)은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대에 같은 다섯 곳을 같은 순서로 둔다. 둘째 곳 "할 일" 은 [할 일 화면](../todo-screen/README.md) 이다. 화면 틀의 규칙은 [`web/docs/code-architecture.md`](../../../../web/docs/code-architecture.md) 의 "화면 틀" 이 갖는다
- 설정에 "대화" 묶음(작업 기록, 예약 작업, 기억)과 "계정" 묶음(화면 밝기, `ADMIN` 만 관리자 화면, 로그아웃)이 있다. 옛 지난 대화 주소는 [지난 대화 정리](../history-removal/README.md)가 다룬다
- 맡긴 일의 진행 중과 확인 필요는 휴대폰 위 막대(넓은 화면은 대화 머리 줄)의 이름 아래 한 줄로 센다. 확인할 카드는 모두 대화 흐름에 있다([확인할 카드는 대화 흐름에 두기](../chat-flow-only/README.md)). 챙기는 할 일과 끝난 일은 메인 내비게이션의 [할 일 화면](../todo-screen/README.md) 이 보이고 대화 옆 할 일 패널과 "할 일" 단추는 없다. 휴대폰의 기본 대화에는 머리 줄이 없다. 아래 "위 막대 한 줄"
- 맡길 일 탭(옛 사용 사례 탭)은 지금 맡길 수 있는 사례를 위에, 연결하면 맡길 수 있는 사례를 아래에 둔다. 기본 비서에만 붙은 연결의 사례도 위에 있다. 아래 "맡길 일 탭"
- 「지금 볼 것」 화면과 알림 목록은 없다. 할 일과 알림의 자리는 [지금 화면과 알림, 할 일](../../proactive/attention/README.md) 이 갖는다

가계부 월 목표가 있는 사용자의 아침 브리핑에는 달 중간에 목표의 80% 를 넘은 항목이 한 줄로 들어간다. 판정과 문장은 가계부 플러그인이 갖고, 사용자가 "아침 브리핑" 화면에서 가계부를 켜 둔 동안 그 줄로 답과 푸시가 생긴다([월말 지출 리뷰](../../proactive/spending-review/README.md), [브리핑 줄](../../proactive/briefing-lines/README.md)).

## 위 막대 한 줄

| 보이는 글 | 언제 | 누르면 |
| --- | --- | --- |
| "확인할 일 N건" | 확인 필요인 맡긴 일 카드와, 카드에 딸리지 않은 묻는 카드, 넘기기, 승인, 다른 대화에서 기다리는 승인과 넘기기가 하나 이상이다. 큰 작업 카드는 확인 필요인 하위 작업마다 한 건이다([큰 작업 카드 스펙](../../agent/multi-task-card/spec.md) REQ9) | 센 것이 모두 이 대화의 한 맡긴 일 카드면(확인 필요 줄이 여럿인 큰 작업 카드 포함) 그 카드 자리로 간다. 그 밖에는 대화 흐름의 맨 위 카드로 간다([확인할 카드는 대화 흐름에 두기](../chat-flow-only/README.md), 사용자 2026-12-03) |
| "맡긴 일 N건 진행 중" | 확인 필요가 없고 진행 중인 카드가 하나 이상이다 | 1건이면 그 카드 자리, 2건 이상이면 대화 흐름의 맨 위 카드 |
| 없음 | 둘 다 없다 | |

셈은 `lib/todo.ts` 의 `progressLine` 이 한다. 할 일과 제안은 세지 않는다(spec DECISION45). 열린 할 일이 있으면 메인 내비게이션의 "할 일" 곳에 점이 붙는다([할 일 화면](../todo-screen/README.md)).
같은 줄과 단추를 휴대폰 위 막대와 넓은 화면 머리 줄에 함께 그리고 CSS 가 한쪽을 숨긴다. 위 막대 자리는 화면 틀이 갖고 대화 화면이 그 자리에 그린다(`chat-chrome.tsx`).

휴대폰 위 막대 가운데와 넓은 화면의 대화 머리 줄에는 기본 비서의 이름표와 이름이 없다. 휴대폰은 살구빛 비서 얼굴과 앱 이름(사용자가 비서 이름을 지었으면 그 이름)이, 상태 줄이 있으면 상태 줄이 그 자리에 보이고, 맡긴 일 한 줄은 그대로다. 얼굴은 기본 대화에만 두고 보관함 대화와 다른 곳에는 두지 않는다([따뜻한 동반자](../warm-companion/README.md), [비서 이름과 얼굴 스펙](../agent-avatar/spec.md) DECISION6, DECISION24). 상태 줄은 [대화로 하는 서비스 연결](../../connectors/chat-service-connection/README.md) 이 갖는다.

바뀔 예정: 사용 사례 탭 아래 카드는 대화 탭에서 「○○ 연결해 줘」 로 간다([대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) REQ4, REQ10, REQ13, DECISION16, DECISION44, DECISION48, 사용자 2026-12-01). 아직 구현하지 않았다.

## 맡길 일 탭

곳 이름과 화면 머리는 "맡길 일" 이고 주소는 `/use-cases` 그대로다([맡길 일 목록](../../agent/task-catalog/README.md)).

`/use-cases` 는 Control Plane 의 사용 사례 묶음 API 가 주는 두 묶음(`available`, `connectable`)을 카드로 보인다. 카드는 범주 색의 사례 아이콘, 제목, 한 줄 설명, 플러그인 이름이고, 아래 묶음은 플러그인 이름 대신 "<플러그인> 연결 필요" 를 보인다. 묶음 머리에 카드 수가 있다. Control Plane 에 이 API 가 아직 없으면(404) 두 묶음을 비우고 빈 상태를 보인다. 묶음 판정과 사례 선언은 [설계](design.md) 의 "사용 사례(PR1, PR2)" 가 갖는다.

- 카드를 누르면 아래에서 상세 창이 올라와 아이콘, 제목, 한 줄 설명, 보내는 목표 글, "이렇게 할게요" 번호 단계를 보인다. 넓은 화면은 가운데 폭만 쓴다. 닫으면 목록은 보던 자리 그대로다
- 위 카드 상세 창의 "시작하기" 는 목표 글 아래 "이렇게 해 줘" 와 번호 단계를 붙인 글(`startText`)을 탭 사이 저장소에 두고 `/` 로 옮긴다. 단계가 없는 사례는 목표 글만이다. 기본 대화가 이력을 다 읽은 뒤 그 글을 꺼내 지우고 보낸다. 답이 도는 중이면 대기열에 들어간다. 주소에는 글을 넣지 않는다
- 아래 카드 상세 창은 "시작하기" 대신 "연결하기" 를 보인다. 누르면 "시작하기" 와 같은 길로 `/` 로 옮겨 "○○ 연결해 줘" 를 보낸다([대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) DECISION16)
- 맨 위 가로 범주 칩("전체" 와 카드가 있는 범주)을 누르면 두 묶음에 그 범주의 카드만 남는다. 처음은 "전체" 다. 범주와 아이콘은 사례 선언의 `category`, `icon` 에서 오고, 범주 목록과 아이콘 이름은 `lib/use-cases.ts` 가 갖는다. 모르는 범주는 "그 밖", 모르는 아이콘은 기본 아이콘이다([설계](design.md) 의 "범주 칩과 아이콘")
