# 화면에서 잘 보이는 비서 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-04)다. 두 PR 이 이 설계를 함께 쓰고, 구현이 설계와 달라지면 그 PR 이 이 문서를 고친다.
PR1(큰 비서)은 웹만 바꾼다. PR2(원 배지 없애기)는 웹과, 관리자용 에이전트 응답의 칸 하나(`primary`)를 바꾼다(스펙 DECISION24). Hermes, 사건 형식, 저장 데이터는 바뀌지 않는다.
캐릭터 그림(`AgentJelly`), 에이전트 캐릭터(`AgentAvatar`), 상태 고르기(`lib/jelly-mood.ts`)는 [에이전트 아바타 설계](../agent-avatar/design.md)의 것을 그대로 쓰고, 이 설계는 놓는 자리와 크기, 이름 아래 한 줄, 원 배지 자리만 정한다.

개정(2026-12-26, [골라 쓰는 비서 모습 설계](../assistant-avatars/design.md)): 아래의 `AgentJelly` 자리는 사용자가 고른 아바타 팩을 그리는 `AvatarFigure` 다. 로그인 화면은 기본 팩이다. `lib/jelly-mood.ts` 는 `lib/avatar-look.ts`, `useJellyFace` 는 `useAssistantFace` 다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | PR1. 휴대폰 위 막대(`MobileTopBar`)가 기본 대화에서 가운데 묶음(새 부품 `AssistantPresence`)을 그린다. 60px 얼굴, 그 아래 제목(지은 이름이나 앱 이름), 그 아래 한 줄이고, 제목과 한 줄은 유리 면 하나를 함께 쓴다(2026-12-26 화면 개편, [화면 테마 설계](../../platform/ui-redesign/design.md)). 기본 대화는 위 막대가 흐름 밖으로 빠져 대화가 화면 맨 위까지 올라가고, 묶음은 위쪽 84px 의 바탕색 그러데이션 위에 떠 있다. 좌우를 같은 폭으로 비워 가로 가운데가 화면 가운데와 같다. 새 대화 화면에서는 묶음을 숨긴다(REQ5, 스펙 DECISION26) |
| REQ2 | PR1. 대화 화면이 이름 아래 한 줄을 하나만 고른다. 브라우저 상태 줄, 지금 하는 일 줄(새 `LiveLine`), 맡긴 일 한 줄 순서다. 지금 하는 일 줄의 글은 작업 과정 알약과 같은 순수 함수(새 `runningLine`)가 만든다. 한 줄 알약은 줄이 있을 때만 보이고(`empty:hidden`), 묶음이 흐름 밖에 떠 있어 줄이 생기고 사라져도 대화 자리가 같다 |
| REQ3 | PR1. 넓은 화면 머리 줄(`ConversationHeader`)의 기본 대화도 같은 `AssistantPresence` 를 왼쪽 위에 둔다(2026-12-26 화면 개편, [화면 테마 설계](../../platform/ui-redesign/design.md)). 머리 줄은 위 막대와 같이 흐름 밖의 위쪽 자리로 떠 있다(스펙 DECISION26). 왼쪽 얼굴은 없앤다. 이름을 짓기 전에는 제목 줄 없이 얼굴과 한 줄 자리만 둔다 |
| REQ4 | PR1. `faceLook` 에서 "답 자리가 보이는지" 를 뺀다. 답이 돌면 늘 `liveMood` 의 상태로 `loop` 이고, 돌지 않으면 지금 규칙 그대로다. 답 자리 보임을 재던 관찰(`useInScrollView`, 대화 끝 표지)을 지운다 |
| REQ5 | PR1. 새 대화 화면의 인사(`StartScreenHeader`) 위에 96px 비서 젤리와 지은 이름을 둔다. 기본 비서가 있고 목록을 읽었을 때만 그린다. 키보드가 올라온 동안과 세로가 낮은 화면에서는 CSS 가 숨긴다. 같은 동안 위 막대와 머리 줄의 가운데 묶음을 숨긴다 |
| REQ6 | PR2. 원 배지 부품 `AgentBadge` 를 지우고 그 자리마다 움직이지 않는 `AgentAvatar`(`idle`, `still`)를 둔다. `AgentAvatar` 는 이름 첫 글자 배지를 그리지 않는다. 대화 화면 밖에서 기본 비서를 알도록 `primary` 속성을 더한다. 로그인 화면의 첫 글자 원은 비서 젤리로 바꾼다 |
| REQ7 | PR2. 아이콘 고르기(`IntroductionPickers`)의 첫 칸을 "이모지 없음" 으로 바꾸고, 그 칸에 지금 고르는 중인 색의 배지 없는 젤리를 그린다. 비서 설정의 소개 절은 이 고르기를 그리지 않는다. 관리자 영역은 관리자용 에이전트 응답의 새 칸 `primary` 로 다른 사용자의 비서를 알아본다 |
| REQ8 | PR1, PR2. 새로 놓는 캐릭터는 모두 `AgentJelly` 를 거쳐 그려 움직임 줄이기와 `aria-hidden` 규칙을 그대로 받는다. 이름과 이름 아래 한 줄은 보이는 글이고 `aria-live` 를 달지 않는다 |

## 책임과 경계

### 큰 비서(PR1)

| 무엇 | 소유 | 바뀌는 것 |
| --- | --- | --- |
| 가운데 묶음 그림 | 새 부품 `components/shell/assistant-presence.tsx` 의 `AssistantPresence` | 60px 얼굴(`AssistantFace`)과 그 뒤 바탕색 원, 제목 줄, 한 줄 자리를 세로로 쌓는다. 위 막대와 머리 줄이 같은 부품과 위쪽 그러데이션(`PresenceVeil`), "할 일" 원(`GLASS_ACTION`)을 쓴다 |
| 얼굴 크기 | `AssistantFace` | 안의 젤리를 `size-full` 로 그리고 크기는 놓는 자리의 `className` 이 정한다. 기본 크기는 지금 28px 그대로 둔다 |
| 휴대폰 위 막대 | `MobileTopBar` | 기본 대화(대화 경로이고 대화 화면이 `floating` 을 알린 동안)는 막대가 흐름 밖의 84px 위쪽 자리가 되어 그러데이션, 가운데 묶음, 오른쪽 위 "할 일" 원만 띄운다(스펙 DECISION26). 그 밖의 화면은 예전 56px 제목 막대다. 상태 줄 자리(`status` slot)를 없애고 한 줄 자리(`subtitle` slot) 하나만 둔다 |
| 묶음을 보일지 | `ChatChrome` 문맥의 새 setter `setPresence` 와 훅 `useShellPresence(presence)` | 대화 화면이 이력을 읽는 중인지, 새 대화 화면인지, 대화인지 알린다. 위 막대 얼굴의 모습을 알리는 `useShellFace` 와 같은 꼴이다 |
| 넓은 화면 머리 줄 | `ConversationHeader` | 기본 대화이거나 목적을 아직 모르는 동안은 대화 화면 위 끝의 84px 흐름 밖 자리에 그러데이션, `AssistantPresence`, 오른쪽 위 "할 일" 원을 띄운다. 새 대화 화면이면 묶음을 그리지 않는다. 그 밖의 대화는 지금 그대로다 |
| 이름 아래 한 줄 고르기 | `ConversationSessionView` 가 부르는 `useRoomChrome`(`components/chat/live-line.tsx`) | `todo.status ?? liveLine ?? todo.progress` 로 하나를 골라 위 막대 한 줄 자리와 머리 줄에 같은 것을 넘긴다. 묶음을 보일지도 같은 훅이 알린다. 대화 화면 파일이 길이 상한(400줄)에 닿아 훅으로 뺐다 |
| 지금 하는 일 줄 | 새 부품 `components/chat/live-line.tsx` 의 `LiveLine` | 글은 `runningLine`, 누르면 도는 답 줄로 간다 |
| 지금 하는 일의 글 | 새 순수 함수 `runningLine(state)`(`components/chat/activity/activity-summary.ts`) | 지금 `ActivityBlock` 안에 있는 `latestLabel`, `latestTarget` 계산을 옮긴다. 알약과 `LiveLine` 이 같은 함수를 쓴다. 이 파일은 Node 테스트가 직접 읽으므로 `isReadableDetail` 을 상대 경로로 가져온다(rule-59) |
| 답 자리로 가기 | `LiveLine`, `MessageBubble` | 흐르는 답 줄에 `data-live-answer` 를 단다. 지금 하는 일 줄을 누르면 그 대화의 메시지 스크롤 상자(`data-conversation-id`)에서 도는 답 줄(첫 글 전의 `pending-assistant` 줄, 글이 흐르면 `data-live-answer` 줄)을 찾아 스크롤한다. 브라우저 상태 줄이 카드를 찾는 길과 같다 |
| 큰 얼굴의 모습 | `lib/jelly-mood.ts` 의 `faceLook`, `components/chat/use-jelly-face.ts` 의 `useJellyFace` | 인자에서 `answerVisible` 을 지운다. 기본 대화의 큰 얼굴과 지금 하는 일 줄은 대화 에이전트 행(`currentAgent`)이 없어도 `liveMood` 로 정한다 |
| 답 자리 보임 관찰 | `useLiveAvatar`, `use-in-scroll-view.ts` | 쓰는 곳이 없어지므로 `onVisible`, `tail` 표지, `useInScrollView` 를 지운다 |
| 새 대화 캐릭터 | `StartScreenHeader` | 인사 위에 96px 젤리와 지은 이름을 둔다. 지은 이름은 이미 받는 `agents` 에서 `assistantNameOf` 로 고른다 |

화면 틀은 지금처럼 위 막대 얼굴을 늘 그리고 모습과 보임만 받는다(에이전트 아바타 설계 DECISION6). 대화 화면이 얼굴과 이름을 포털로 넣으면 대화 화면을 읽는 동안 위 막대 가운데가 비어 흔들린다.
한 줄은 지금처럼 포털(`TopBarSlot`)로 넣는다. 한 줄은 답과 카드에 따라 바뀌는 대화 화면의 상태라 화면 틀이 고를 수 없다.

### 원 배지 없애기(PR2)

| 무엇 | 소유 | 바뀌는 것 |
| --- | --- | --- |
| 원 배지 | `components/agent/agent-badge.tsx` 의 `AgentBadge` | 함수를 지운다. 같은 파일의 `AgentIdentity`, `AnswerAgentProvider`, `useAnswerAgent` 는 그대로 둔다 |
| 에이전트 캐릭터 | `AgentAvatar` | 이모지가 없으면 배지를 그리지 않는다. 새 선택 속성 `primary` 가 있으면 문맥(`PrimaryAgentProvider`)보다 앞선다 |
| 이름 첫 글자 | `lib/agent-badge.ts` 의 `initialOf` | 쓰는 곳이 없어져 지운다. 앱 아이콘 그림(`lib/app-icon.tsx`)의 첫 글자는 따로 둔 함수라 이 PR 이 건드리지 않는다 |
| 아이콘 고르기 | `IntroductionPickers` | `initialLetter` 속성을 지운다. 첫 칸의 읽기 이름은 "이모지 없음", 내용은 `AgentAvatar`(`icon: null`, 지금 고른 `color`, `primary={false}`)다 |
| 비서 소개 절 | `AgentIntroductionSection` | `assistant` 면 `IntroductionPickers` 를 그리지 않는다. 저장 요청은 처음 읽은 `icon`, `color` 를 그대로 보낸다 |
| 관리자 화면의 비서 판정 | Control Plane `AgentAdminDtos.AdminAgentView`, `PrimaryAgents`, 포트 `ReservedProfileNames` | 응답에 `primary` 를 더한다. `PrimaryAgents` 에 에이전트가 주인의 기본 비서인지 보는 입구를 더하고 목록과 수정 응답이 채운다. 만들기 응답은 늘 거짓이다 |
| 비서 모습과 빈 이름 허용의 구분 | `agent-detail-loader.tsx`, `AgentIntroductionSection` | 지금 `primary`(요청자 자신의 기본 비서, 빈 이름 저장과 지우기 단추에 쓴다)는 그대로 두고, 모습용 새 속성 `assistant` 를 더한다. `assistant` 는 `primary` 이거나 관리자 응답의 `primary` 다 |
| 로그인 화면 | `app/signin/page.tsx` | 첫 글자 원을 48px `AgentJelly`(`idle`, `still`)로 바꾼다. 살구빛은 젤리 기본 토큰이 정한다 |

원 배지가 있던 자리와 바꿀 모양은 아래와 같다. 크기는 지금 원과 같다(`sm` 24px, `md` 32px).

| 자리 | 파일 | 캐릭터 | 기본 비서를 아는 길 |
| --- | --- | --- | --- |
| 맡김 줄, `@` 맡김 줄 | `chat/delegation-lines.tsx` | 24px 맡은 에이전트 | 대화 화면 문맥 |
| 승인 카드의 요청자 | `chat/delegation-lines.tsx` 의 요청자 줄 | 24px 요청한 에이전트 | 대화 화면 문맥 |
| 다른 에이전트가 쓴 답 옆(기본 대화의 `@` 맡김 답, 다른 에이전트 대화) | `chat/assistant-row.tsx` | 32px 답한 에이전트 | 대화 화면 문맥 |
| 다른 에이전트 대화의 머리 줄 | `chat/conversation-header.tsx` | 24px 대화 에이전트 | 대화 화면 문맥 |
| 에이전트 목록 | `app/agents/page.tsx` | 32px | `primary={agent.primary === true}` |
| 소개 절 미리보기 | `agent/agent-introduction-section.tsx` | 32px | `assistant` 속성 |
| 맡긴 일 카드, 결과 줄 | `chat/task-card.tsx`, `chat/delegation-lines.tsx` | 이미 `AgentAvatar` 다. 이모지가 없을 때의 첫 글자 배지만 빠진다 | 대화 화면 문맥 |

지난 대화 없애기 PR2(#1234)가 먼저 머지되면 다른 에이전트 대화는 열 수 없고 위 표의 머리 줄 자리는 화면에 없다. 그때 답 옆 자리는 기본 대화의 `@` 맡김 답에서 확인한다.

색 고르기의 칸(`size-5 rounded-full` 색 원)은 글자도 이모지도 없는 색 견본이라 그대로 둔다. 스펙 REQ6 이 없애는 것은 이름 첫 글자를 담은 원과 이모지를 담은 원이다.

## 인터페이스와 데이터

PR1 은 API, 사건, 저장 데이터를 바꾸지 않는다. 바뀌는 것은 웹 부품 사이의 속성과 문맥이다. PR2 는 아래 "관리자 응답의 비서 표시" 의 칸 하나를 더한다.

### 떠 있는 비서(PR1, 위 막대 없애기로 고침)

처음 구현은 위 막대를 88px, 머리 줄을 92px 세 칸 줄로 키워 묶음을 흐름 안에 넣었다. 배포 뒤 사용자가 묶음이 대화 영역을 밀어낸다고 해서 막대를 예전 높이로 되돌리고 묶음을 막대 위에 겹쳐 띄웠다(스펙 DECISION25).
그 뒤 사용자가 막대와 그 아래 그러데이션이 위쪽 약 145px 를 바탕색으로 통째로 가린다고 해서, 막대를 없애고 비서 둘레만 옅게 가리는 시안 A 로 바꿨다(스펙 DECISION26).

```text
360px 기본 대화(위 막대 없음, 대화는 화면 맨 위까지 스크롤된다)
┌───────────────────────────────────┐ 0   그러데이션 시작. 대화가 이 뒤로 지나간다
│              (60px)          (할일)│ 4   얼굴. 「할 일」 원은 위 8px, 오른쪽 12px
│               (토리)               │ 56  이름 알약(26px)이 얼굴 아래쪽에 8px 겹친다
│- - - - - - - - - - - - - - - - - - │ 84  그러데이션 끝
│      (검색하고 있어요 서울 날씨)   │ 87  한 줄 알약(24px, 줄이 있을 때만)
│ 대화 첫 줄(맨 위로 올렸을 때)       │ 119
```

`AssistantPresence({ look, title, line, lineRef, onOpen, className })` 는 세로 묶음이다. 놓는 쪽이 `className` 으로 `absolute` 자리를 준다.

| 줄 | 크기 | 내용 |
| --- | --- | --- |
| 얼굴 | 60px(`size-15`) | `AssistantFace`. 모습은 `look`. 뒤에 112px 바탕색 원(`.presence-halo`)을 깔아 얼굴과 이름이 뒤의 글에 묻히지 않는다 |
| 이름 알약 | 26px, 14px 굵은 글씨, 위로 8px 겹침(`-mt-2`) | `title`. 한 줄 말줄임. `title` 이 null 이면 그리지 않는다 |
| 한 줄 알약 | 24px(`h-6`), 12px 글씨, 이름 아래 5px | `line`. 위 막대는 포털 자리 `div`, 머리 줄은 고른 노드다. 비면 `empty:hidden` 으로 숨는다 |

두 알약은 유리 클래스(`.glass`)를 쓴다. 뒤가 비치는지와 흐림은 [테마 팩](../../platform/ui-redesign/design.md#유리와-투명도-줄이기)이 정해, 팩에 따라 흐림이 없을 수 있다. 기본인 물유리에서는 뒤가 흐리게 비치고, 살구와 큰 글자에서는 불투명한 카드색이고 흐림이 없다.
묶음 전체는 `pointer-events-none` 이고 얼굴과 이름(누르는 단추), 한 줄 알약만 `pointer-events-auto` 다. 묶음 자리의 빈 곳을 누르면 아래 대화가 받는다.
얼굴과 이름은 `onOpen` 이 있으면 한 단추(`presence-open`)다. 읽기 이름은 "<이름>, 할 일 보기" 이고 누르면 오른쪽 위 "할 일" 단추와 같은 `openTodo` 를 부른다.
스크롤해도 접지 않고 늘 펼친다. 처음 구현의 접기(맨 위에서 내려 본 동안 32px 얼굴)는 기본 대화가 맨 아래에서 열려 운영 화면에서 거의 늘 접힌 채 보였고, 사용자가 늘 펼치기로 정했다(스펙 DECISION26).

| 자리 | 위쪽 자리 | 묶음 위치 | "할 일" 원 | 대화 첫 줄 여백(`PRESENCE_INSET`) |
| --- | --- | --- | --- | --- |
| 휴대폰 | `MobileTopBar` 가 화면 틀 세로 칸(`relative`) 위 끝에 `absolute` 84px | `absolute inset-x-[64px] top-1`. 얼굴 4px, 알약 바닥 111px | 44px, `top-2 right-3` | 스크롤 상자 위 여백(12px)에 107px 를 더해 첫 줄이 119px |
| 넓은 화면 | `ConversationHeader` 가 대화 열(`relative`, 옆 패널을 뺀 칸) 위 끝에 `absolute` 84px | 휴대폰과 같다 | 44px, `top-2 right-0` | 휴대폰과 같다 |

위쪽 그러데이션(`.presence-veil`)은 위 끝의 바탕색에서 시작해 절반에서 80%, 아래 끝에서 투명해진다. 얼굴 뒤 원(`.presence-halo`)은 가운데의 바탕색 85% 에서 가장자리로 투명해진다. 다크에서는 바탕색이 어두우므로 어두운 그러데이션이 된다.
두 곳에는 흐림(`backdrop-filter`)과 마스크를 두지 않는다. 스크롤을 무겁게 해 사용자가 2026-12-24 에 빼기로 정했다.
좌우를 64px(`inset-x-[64px]`)씩 비워 묶음의 가로 가운데가 화면 가운데와 같고 긴 이름이 "할 일" 원까지 닿지 않는다. 브라우저의 글자를 키워도 이름이 들어갈 폭이 줄지 않게 px 로 적고, 알약의 높이와 대화 위 여백은 글자와 함께 커지게 rem 으로 적는다.

위 막대가 흐름 밖으로 빠지는 조건은 대화 화면이 알린 `floating` 이다(`useShellPresence(presence, float)` 의 `PresenceFloat`). 기본 대화이거나 이력을 읽어 목적을 아직 모르는 동안 참이다. 대화가 없는 화면은 첫 줄 여백이 없어 띄운 묶음이 안내 제목을 가리므로 거짓이다. 대화 화면이 알리기 전의 처음 값도 참이라, 대화 경로를 열 때 막대가 흐름에 들어왔다 빠지며 대화가 밀리는 일이 없다.
`floating` 이면 화면 틀이 본문(`main`)의 위 여백을 없애(`pt-0`) 대화 스크롤 상자가 위 끝에서 시작하고, 넓은 화면 대화 화면도 같은 동안 흐름 밖 머리 줄을 그린다(`useRoomChrome` 이 돌려준 `header` 속성). 기본 대화가 아닌 대화로 정해지면 지금처럼 흐름 안 머리 줄과 56px 제목 막대로 돌아간다.
첫 줄 여백은 한 줄 알약이 있을 때를 기준으로 고정한다. 한 줄이 생기고 사라져도 첫 줄이 튀지 않는다. 대화 화면(`section`)이 `useRoomChrome` 이 돌려준 CSS 변수 `--presence-inset` 를 두고 메시지 스크롤 상자가 위 여백에 더한다. `floating` 인 동안 둔다.
제목은 휴대폰이 화면 틀의 `title ?? appName`(지금 규칙, 스펙 DECISION9), 넓은 화면이 `assistantName`(짓기 전이면 null, 스펙 DECISION12)이다.
브라우저 상태 줄이 보여도 제목을 숨기지 않는다. 지금의 `group-has-[[data-status-line]]:hidden` 두 곳을 지운다(스펙 DECISION10).

### 묶음을 보일지(PR1)

`ChatChrome` 에 `setPresence?: Dispatch<SetStateAction<ShellPresence>>` 를 더하고 화면 틀이 그 상태를 갖는다. `ShellPresence` 는 세 값이다.

| 값 | 대화 화면이 알리는 때 | 휴대폰 위 막대 | 넓은 화면 머리 줄 |
| --- | --- | --- | --- |
| `pending` | 대화 화면을 그리기 전, 이력을 읽는 중(`settling`) | 그러데이션과 "할 일" 원만 | 그러데이션과 "할 일" 원만 |
| `shown` | 기본 대화이고 새 대화 화면이 아니다 | 그러데이션, 묶음, "할 일" 원 | 그러데이션, 묶음, "할 일" 원 |
| `start` | 새 대화 화면(`startScreen`) | "할 일" 원만 | "할 일" 원만 |

처음 값은 `pending` 이다. 이력을 다 읽기 전에는 새 대화 화면인지 모르므로 얼굴을 그리지 않는다. 그래서 빈 기본 대화를 열 때 60px 얼굴이 보였다가 사라지고 96px 캐릭터가 나타나는 일이 없다(스펙 DECISION21). 대화가 있는 기본 대화를 열면 이력을 읽은 뒤 묶음이 나타난다. 묶음은 흐름 밖이고 첫 줄 여백은 그 전부터 잡혀 있어 대화가 밀리지 않는다.
`useShellPresence(presence, float)` 는 `useLayoutEffect` 로 알려 값이 바뀐 그림이 그려지기 전에 위 막대가 따른다. 화면이 사라지면 `pending` 으로 되돌린다.
위쪽 자리는 흐름 밖이라 세 값에서 모두 대화 자리가 같다.
묶음을 띄울지는 화면 틀이 지금 정하는 `face` 조건(대화 경로이고 보관함 대화가 아님)이 정한다. 대화 줄을 읽기 전에 목적을 모르는 동안은 `face` 가 참이라, 보관함 대화를 열면 목적을 안 뒤 지금 한 줄로 바뀐다. 지난 대화 없애기 PR2(#1234)가 머지되면 보관함 대화가 없어 이 바뀜도 없다.

### 이름 아래 한 줄(PR1)

| 순서 | 조건 | 노드 | 누르면 |
| --- | --- | --- | --- |
| 1 | 브라우저 상태 줄이 있다(`todo.status`) | 지금 상태 줄 단추 | 지금처럼 그 브라우저 카드로 간다 |
| 2 | 답이 돈다(`liveMood` 가 null 이 아님) | `LiveLine` | 도는 답 줄로 간다 |
| 3 | 맡긴 일 한 줄이 있다(`todo.progress`) | 지금 맡긴 일 한 줄 단추 | 지금처럼 그 카드로 간다 |
| 4 | 셋 다 없다 | 없음. 한 줄 알약이 숨는다 | |

"답이 돈다" 는 큰 얼굴이 움직이는 조건과 같은 `liveMood` 값이다. 그래서 한 줄과 큰 얼굴이 같은 순간에 바뀐다.
지금 하는 일 줄은 기본 대화(`room`)에서만 만든다. 이 한 줄은 기본 대화의 위 막대와 머리 줄에만 보인다.
고른 노드 하나를 `TopBarSlot slot="subtitle"` 과 `ConversationHeader` 의 `line` 에 넘긴다. 휴대폰과 넓은 화면은 CSS 로 한쪽만 보인다.

`runningLine(state: ActivityState): { label: string; target: string | null }` 은 지금 `ActivityBlock` 의 계산을 옮긴 것이다. 도는 항목(`state` 가 `running`)이나 비서 안내 줄 가운데 마지막 것의 `activityLabel` 에 비서 안내면 "비서 안내: " 를 앞에 붙이고, 없으면 "준비하고 있어요" 다. 대상은 읽을 수 있는 도구(`isReadableDetail`)의 `detail` 이다(스펙 DECISION16).
`LiveLine` 은 `label` 과 `target` 을 한 칸 띄워 한 줄에 쓰고 말줄임이 된다. 걸린 시간은 쓰지 않는다. `aria-live` 를 달지 않는다. 알약 아래의 읽기 전용 알림 줄이 이미 바뀐 일을 알린다(스펙 DECISION15).
누르면 그 대화의 스크롤 상자 안에서 도는 답 줄을 찾아 `scrollIntoView({ block: "end" })` 로 보인다. 처음 설계는 `MessageList` 가 스크롤 함수를 ref 로 내보내는 길이었으나, 그리는 동안 ref 를 넘기는 것을 React lint 가 막아 브라우저 상태 줄과 같은 DOM 찾기로 바꿨다. 도는 답 줄 아래에는 대화 맨 아래 카드(승인, 넘기기, 맡긴 일), 오류 줄, 대기 말풍선이 더 올 수 있어 맨 아래로 가면 답 줄이 화면 밖에 남을 수 있다. 줄의 끝을 보이므로 길게 흐르는 답도 지금 써지는 곳이 보인다. 새 글 따라가기는 지금 스크롤 처리(`usePageAnchors` 의 `onScroll`)가 맨 아래에 가까운지로 다시 정한다(스펙 DECISION17).

### 큰 얼굴의 모습(PR1)

`faceLook({ live, needsAction })` 이다(스펙 DECISION6).

| 답 | 확인할 일 | 얼굴 |
| --- | --- | --- |
| 돈다 | 상관없음 | `liveMood` 의 상태, `loop` |
| 돌지 않는다 | 1건 이상 | `waiting`, `loop` |
| 돌지 않는다 | 없다 | `idle`, `still` |

답 자리 캐릭터는 지금처럼 `useLiveAvatar` 가 같은 `live` 로 그린다. 두 곳이 같은 값과 같은 움직임이라 함께 움직인다.
`blink` 움직임 값은 새 대화 캐릭터가 계속 쓴다.

### 새 대화 캐릭터(PR1)

`StartScreenHeader` 는 인사 `h1` 앞에 `div` 하나를 더한다. 그 안에 96px(`size-24`) `AgentJelly`(`idle`, `blink`)와 지은 이름(`assistantNameOf(agents)`, 없으면 그리지 않음)을 둔다. 젤리는 `aria-hidden` 이고 이름은 보이는 글이다.
그리는 조건은 목록을 읽었고(`!loading`), 읽기에 실패하지 않았고(`!agentsError`), 기본 비서가 있는 것(`primaryCode(agents) !== ""`)이다(스펙 DECISION19). 인사 아래의 지금 안내 분기와 같은 조건이다.
목록을 읽는 동안은 같은 높이의 빈 자리를 잡아 둔다. 목록이 늦게 와도 인사와 입력창이 밀리지 않는다(rule-61). 같은 파일의 추천 질문이 최소 높이를 잡는 것과 같은 까닭이다. 읽기에 실패하거나 기본 비서가 없으면 빈 자리를 지우고 지금 안내를 보인다. 그 경우는 지금도 안내가 나타나며 배치가 바뀐다.
숨기는 조건은 CSS 두 개다. `html[data-keyboard="open"]` 은 아이폰 Safari 에서 키보드가 올라온 동안이고(`useKeyboardViewport`), `@media (max-height: 30rem)` 는 창 자체가 줄어드는 안드로이드 Chrome 에서 키보드가 올라온 동안이다. 숨기면 `display: none` 이라 인사와 입력창 배치가 지금과 똑같다(스펙 DECISION18). 30rem 은 키보드 없는 360x640 휴대폰의 보이는 높이(약 560px)보다 낮게 고른 값이다. 키보드를 올려도 보이는 높이가 480px 를 넘는 큰 휴대폰과 접는 휴대폰의 안드로이드 Chrome 에서는 캐릭터가 남고, 가로로 눕힌 휴대폰에서는 키보드가 없어도 숨는다.
캐릭터는 인사 위 흐름 안에 둔다. 새 대화 화면은 캐릭터와 인사, 추천 질문을 세로 가운데에 모으고, 입력창은 대화가 있을 때와 같은 자리에 떠 있어 캐릭터가 밀지 않는다(2026-12-26 화면 개편, [화면 테마 설계](../../platform/ui-redesign/design.md)). 입력창 요소는 새로 만들어지지 않는다(rule-61).

### 아이콘 고르기의 "이모지 없음"(PR2)

```text
아이콘  [(젤리) 이모지 없음] [🛍️] [📚] ...      ← 첫 칸은 지금 고르는 중인 색의 배지 없는 젤리
색      [자동●] [보라●] [파랑●] ...
```

`IntroductionPickers({ code, icon, color, onIcon, onColor })` 의 첫 `Choice` 는 `label="이모지 없음"` 이고 내용은 `AgentAvatar agent={{ name: "", code, icon: null, color }} primary={false} mood="idle" motion="still" className="size-5"` 다. `color` 는 부모의 상태라 색 칸을 누르면 저장 전에도 바로 바뀐다(스펙 DECISION20).
비서 소개 절은 `assistant` 면 고르기를 그리지 않는다. 이미 저장된 `icon`, `color` 는 지우지 않고 저장할 때 그대로 다시 보낸다(스펙 DECISION14). 비서 캐릭터는 어디서나 기본 비서 판정으로 살구빛이라 그 값을 읽지 않는다.

### 관리자 응답의 비서 표시(PR2)

`GET /api/v1/admin/agents` 목록과 수정 응답의 `AdminAgentView` 에 `primary`(불린)를 더한다. 뜻은 "이 에이전트가 주인의 기본 비서다" 이고, 사용자 목록의 `primary`(요청자의 기본 비서다)와 달리 주인을 기준으로 한다.
판정은 `PrimaryAgents` 가 갖고 요청자 기준의 `PrimaryAgents.of` 와 같은 규칙이다. 주인이 있고, 에이전트의 profile 이 그 주인의 기본 profile(허용 목록의 `hermes_profile`)과 같으면 기본 비서다. profile 이름이 허용 목록의 누군가 것인지만 보면, 주인을 다른 사용자로 바꾼 옛 비서도 비서로 보이므로 주인의 profile 과 비교한다.
지금 기본 profile 은 메일 하나씩 허용 목록 테이블을 조회해 읽는다(`AllowedPersonProfileNames.profileOf`). 목록 응답은 에이전트마다 부르지 않는다. 포트 `ReservedProfileNames` 에 여러 사용자의 기본 profile 을 한 번에 돌려주는 입구(사용자 번호에서 기본 profile 로 가는 표)를 더해, 목록의 주인들을 한 번 읽은 표로 판정한다. 수정 응답은 에이전트 하나라 같은 입구에 주인 하나를 넘긴다.
웹 `AdminAgent` 타입에 `primary?: boolean` 을 더한다. 옛 응답에는 없을 수 있어 없으면 거짓이다. `agent-detail-loader.tsx` 는 `assistant = primary || adminAgent?.primary === true` 를 소개 절에 넘긴다.
관리자가 다른 사용자의 비서 이름을 비우는 것은 지금처럼 서버가 거절한다(에이전트 아바타 설계 DECISION1). 그래서 빈 이름 허용은 `primary` 그대로 두고 모습과 고르기 숨김만 `assistant` 를 쓴다.

## 실패와 일관성

- PR1 은 웹만 바꾼다. PR2 의 관리자 응답 칸은 더하기만 해서, 옛 웹은 새 칸을 무시하고 새 웹은 칸이 없으면 거짓으로 본다. 배포 순서가 없다.
- 묶음이 흐름 밖에 떠 있어 상태 줄, 지금 하는 일, 맡긴 일 줄이 바뀌거나 사라져도 대화 스크롤 상자 자리가 같다. 첫 줄 여백은 한 줄 알약이 있을 때를 기준으로 고정해 대화 첫 줄도 움직이지 않는다(스펙 REQ2, DECISION26).
- 기본 대화가 아닌 대화(작업 기록에서 연 대화 같은 것)는 이력을 읽어 목적을 안 뒤 `floating` 이 거짓이 되어 흐름 안 머리 줄과 제목 막대로 바뀐다. 그때 한 번 대화가 아래로 밀린다. 첫 줄 여백이 같은 때 빠지던 것과 같은 바뀜이다.
- 묶음의 얼굴, 이름, 한 줄 알약은 그 아래 대화의 누르기를 받는다. 첫 줄 여백 때문에 맨 위로 올린 대화는 묶음 아래에 있고, 스크롤한 대화가 묶음 아래를 지나는 동안만 그 작은 자리가 가려진다. 묶음의 빈 곳은 누르기를 통과시킨다.
- 한 줄 노드가 바뀌면 다른 단추로 바뀐다. 사용자가 맡긴 일 한 줄 단추에 초점을 둔 채 답이 시작되면 초점이 빠진다. 글 칸이 아닌 단추라 입력이 사라지지 않는다(rule-61 의 입력 수명은 지킨다).
- 에이전트 목록을 읽기 전에는 넓은 화면 머리 줄의 제목이 없고, 새 대화 캐릭터 자리는 빈 채로 높이만 잡는다. 목록이 오면 그 자리에 생긴다. 새 대화 화면의 입력창은 목록을 기다리지 않는다.
- 에이전트 목록을 읽지 못해도 기본 대화의 큰 얼굴과 지금 하는 일 줄은 움직인다. 지금 `useJellyFace` 는 대화 에이전트 행이 없으면 상태를 null 로 두는데, 그것은 답 자리 캐릭터의 색을 정하려는 것이라 큰 얼굴에는 쓰지 않는다.
- 새 대화 화면에서 첫 메시지를 보내면 `startScreen` 이 거짓이 되어 같은 그림에서 위 막대 묶음이 나타나고 큰 캐릭터는 시작 화면과 함께 사라진다(스펙 DECISION21).
- `useShellPresence` 의 정리가 `pending` 으로 되돌려 다른 화면으로 옮겨도 다음 대화 화면이 앞 화면의 값을 물려받지 않는다.
- PR2 에서 기본 비서 code 를 모르는 동안(대화 화면이 목록을 읽기 전)은 지금처럼 모든 캐릭터를 전문 에이전트로 그린다. 목록이 오면 같은 요소의 class 만 바뀐다(에이전트 아바타 설계의 "실패와 일관성").
- 모습용 `assistant` 는 사용자 목록의 `primary` 나 관리자 응답의 `primary` 에서 온다. 관리자 영역의 에이전트 목록 화면에는 원 배지가 없어 바꿀 것이 없다.

### 겹치는 작업

| 작업 | 겹치는 곳 | 순서 |
| --- | --- | --- |
| 지난 대화 없애기 PR2(#1234, 열림) | `app-shell.tsx`, `chat-chrome.tsx`, `mobile-top-bar.tsx`, `conversation-session-view.tsx`, `conversation-header.spec.ts`, `agent-introduction.spec.ts`, `agent-team-room.spec.ts`. 보관함 대화의 뒤로 가기 단추와 목적(`ChatPurpose`)을 지운다 | 먼저 머지된 쪽 위에 다른 쪽이 합친다. #1234 가 먼저면 PR1 의 `face` 조건은 "대화 경로" 하나이고, 스펙 범위 밖의 "보관함 대화의 위 막대" 는 남지 않는다. PR1 이 먼저면 #1234 가 묶음을 띄울지의 보관함 분기를 지운다 |
| [할 일 화면](../todo-screen/design.md) PR1(구현 중, 브랜치 `jon890/todo-screen-pr1`) | 서버 PR(완료한 일 API)은 이 기능과 겹치지 않는다. 뒤이을 화면 PR 은 곳 목록과 탭 바(`places.tsx`, `place-of.ts`)와 함께 `app-shell.tsx`(점 provider), `conversation-session-view.tsx`, `message-list.tsx`(대화에서 보기의 `at`, `card` 진입)를 고친다 | 먼저 머지된 쪽 위에 다른 쪽이 합친다. 이 기능의 PR1 은 `MessageList` 에 도는 답 줄 표지와 스크롤 입구만 더하므로 그 PR 의 진입 스크롤과 함께 둘 수 있다 |
| 할 일 화면 PR2(아직) | 위 막대와 머리 줄의 "할 일" 단추(`todo.entry`)를 지운다 | 의존 없음. 묶음은 좌우 64px 를 비운 `absolute` 자리라 단추를 지워도 가운데가 유지된다. "할 일" 원은 안이 비면 숨는다(`empty:hidden`) |
| 큰 작업 카드 PR1-5, PR2 | `task-card.tsx`, `delegation-lines.tsx` 의 카드와 결과 줄 | PR2 는 `AgentAvatar` 안만 바꾸므로 그 부품을 쓰는 새 줄도 함께 바뀐다 |

## 검증 전략

| 요구사항 | 경계 | 환경 |
| --- | --- | --- |
| REQ1 | 360px 에서 "토리" 사용자의 위쪽에 60px 얼굴과 제목이 있고, 묶음의 가로 가운데와 화면 가운데의 차이가 1px 안인지, 이름을 짓지 않은 사용자는 앱 이름인지, 긴 이름이 한 줄 말줄임인지, 위로 스크롤해도 위 막대가 보이는지 본다. 360px 와 1280px 에서 위쪽 자리가 84px 이고 대화 스크롤 상자가 그 위 끝에서 시작하는지, "할 일" 단추가 44px 원인지, 이름 알약이 얼굴에 8px 겹치는지, 묶음을 숨겨도 스크롤 상자와 입력창 자리가 같은지(rule-61), 맨 위로 올린 첫 줄이 묶음 아래에서 시작하는지, 묶음의 빈 곳은 누르기가 아래로 가고 얼굴은 받는지, 얼굴과 이름을 누르면 할 일 화면이 열리는지, 대화를 맨 아래로 내려도 이름이 보이고 얼굴이 60px 인지 본다 | 브라우저 테스트(360px, 1280px) |
| REQ2 | `runningLine` 의 글(도는 도구, 비서 안내, 첫 사건 전)을 단위 테스트로 본다. 가짜 Hermes 가 검색 도구를 부르는 동안 한 줄이 알약과 같은 문장과 대상이고 걸린 시간이 없는지, 도구가 바뀌면 글이 바뀌는지, 위로 스크롤한 뒤 누르면 도는 답 줄의 끝이 스크롤 상자 안에 보이는지(그 답 아래에 맨 아래 카드가 있는 경우도), 답이 끝나면 맡긴 일 한 줄이나 빈 자리로 돌아가는지, 브라우저 상태 줄이 생기면 이름이 남고 한 줄이 상태 줄인지, 대화 스크롤 상자 자리가 한 줄 유무와 상관없이 같은지 본다 | Node 테스트, 브라우저 테스트(360px, 1280px) |
| REQ3 | 1280px 대화 왼쪽 위에 얼굴과 "토리", 답이 도는 동안 지금 하는 일이 있고 위쪽 가운데의 메뉴와 겹치지 않는지, 이름을 짓지 않으면 제목 줄이 없는지 본다 | 브라우저 테스트 데스크톱 |
| REQ4 | `faceLook` 표를 단위 테스트로 본다. 답 자리가 보이는 채로 가짜 Hermes 가 브라우저 도구를 부르면 위 막대 얼굴과 답 자리 캐릭터가 모두 `browser`, `loop` 인지, 답이 끝나고 확인할 일이 있으면 `waiting`, 없으면 `still` 인지 본다 | Node 테스트, 브라우저 테스트 |
| REQ5 | 메시지 없는 "토리" 사용자의 360px, 1280px 새 대화 화면에 96px 캐릭터(`blink`)와 "토리" 가 있고 위 막대와 머리 줄 가운데가 비었는지, 이름을 짓지 않으면 캐릭터만 있는지, 첫 메시지 뒤 큰 캐릭터가 없고 위 막대 묶음이 있는지 본다. `html` 에 `data-keyboard="open"` 을 두거나 세로를 줄인 창에서 캐릭터가 숨고 입력창의 위치가 캐릭터 없는 화면과 같은지 본다. 기본 비서를 끈 사용자와 목록 읽기 실패에서 캐릭터가 없는지는 단위 테스트(`start-screen.test.ts`)로 본다. 360px 에서 입력창에 초점을 준 뒤 키보드 표지(`data-keyboard="open"`)와 보이는 높이를 줄인 상태에서 입력창 전체가 보이는 영역 안에 있는지 본다. 캐릭터가 숨으며 입력창이 약 60px 올라가도 화면 밖으로 밀리지 않아야 한다(rule-61) | Node 테스트, 브라우저 테스트(360px, 1280px) |
| REQ6 | 이모지 있는 전문 에이전트, 이모지 없는 전문 에이전트, 이름을 짓지 않은 비서가 있는 사용자로 스펙이 든 자리를 열어 `agent-badge` 가 하나도 없고 같은 자리에 젤리(`agent-avatar` class)가 있으며, 이모지 없는 에이전트의 젤리에 배지가 없는지 본다. 로그인 화면에 첫 글자가 없고 젤리가 있는지 본다 | 브라우저 테스트(360px, 1280px, 라이트와 다크) |
| REQ7 | 설정과 만들기 화면의 "이모지 없음" 칸이 읽기 이름 "이모지 없음" 이고 글자가 없으며, 색을 바꾸면 저장 전에 칸의 젤리 색 class 가 바뀌는지, 그 칸을 골라 저장하면 목록의 젤리에 배지가 없는지, 비서 설정에 아이콘과 색 고르기가 없고 전에 이모지를 고른 비서도 살구빛인지 본다. 관리자 영역에서 다른 사용자의 비서를 열면 살구빛이고 고르기가 없는지 본다. Control Plane 통합 테스트로 관리자 목록의 `primary` 가 기본 비서에만 참이고 전문 에이전트, 주인 없는 에이전트, 주인을 다른 사용자로 바꾼 옛 비서는 거짓인지, 목록이 허용 목록을 한 번만 읽는지 본다 | 브라우저 테스트, H2 통합 테스트 |
| REQ8 | 움직임 줄이기를 켠 브라우저에서 큰 얼굴과 새 대화 캐릭터 안 모든 요소의 `animation-name` 이 `none` 인지, 캐릭터가 `aria-hidden` 이고 제목과 한 줄이 접근성 트리의 글로 있는지, 한 줄 조상에 `aria-live` 가 없는지 본다. PR2 는 이름표 자리 젤리가 `still` 이고 `aria-hidden` 인지 본다 | 브라우저 테스트 |

화면 사진은 PR 마다 라이트와 다크의 360px, 1280px 를 남겨 작성자와 verify 가 눈으로 본다. `PRESENCE_SHOTS=1` 을 주고 `assistant-presence.spec.ts` 를 돌리면 테스트 결과 폴더에 찍힌다.
지금 브라우저 테스트 가운데 새 규칙과 어긋나는 단언은 그 PR 이 고친다.

| PR | 파일 | 고칠 단언 |
| --- | --- | --- |
| PR1 | `agent-avatar-motion.spec.ts` | 답 자리가 보이면 위 막대 얼굴이 눈만 깜박인다 |
| PR1 | `browser-card.spec.ts`, `warm-chat-screen.spec.ts` | 상태 줄이 보이면 제목이 숨는다. 얼굴이 제목 왼쪽에 있다 |
| PR1 | `composer-start-agent.spec.ts`, `warm-chat-screen.spec.ts` | 빈 기본 대화(새 대화 화면)의 위 막대에 얼굴과 제목이 보인다 |
| PR2 | `agent-introduction.spec.ts`, `agent-team-delegation.spec.ts`, `agent-avatar-specialist.spec.ts` | 원 배지(`agent-badge`)와 첫 글자 배지의 글자 |
| PR1 | `agent-team-room.spec.ts`(53, 54줄), `agent-avatar-name.spec.ts`(139줄부터 152줄) | 위 막대 제목과 얼굴의 자리, 머리 줄 이름이 상태 줄 묶음(`conversation-status`) 안에 있다는 단언 |
| PR2 | `warm-chat-screen.spec.ts`, `conversation-header.spec.ts`, `agent-team-room.spec.ts`, `composer-start-agent.spec.ts` | `agent-badge` 가 0개라는 단언. 부품을 지우면 늘 참이라 아무것도 보지 않으므로, 이름표 젤리(`agent-avatar` class)가 없는지로 바꾼다 |

`agent-badge` 가 0개라는 단언은 부품을 지운 뒤 늘 참이라 원 배지가 다시 생기는 것을 막지 못한다. PR2 는 `test/repo/` 에 정적 검사를 더한다. `web/src` 에서 `AgentBadge`, `initialOf`, 이름이나 앱 이름의 첫 글자를 꺼내 그리는 식(`Array.from(name)[0]` 같은 것)이 다시 나오면 실패한다. 앱 아이콘 그림(`lib/app-icon.tsx`)만 예외로 둔다.

## 다른 기능의 규칙 변경

| 원본 | 고칠 것 | PR |
| --- | --- | --- |
| [에이전트 아바타 스펙](../agent-avatar/spec.md) REQ2, REQ6, DECISION5, DECISION13, DECISION20 | 맨 위 `고침:` 줄. 얼굴과 이름이 위 막대와 머리 줄 가운데에 있고, 답이 도는 동안 늘 움직이며, 상태 줄이 이름 아래 한 줄을 쓴다 | PR1 |
| [에이전트 아바타 설계](../agent-avatar/design.md) 의 "얼굴의 모습(PR2)", "화면 자리(PR2)", DECISION7 | `faceLook` 표와 답 자리 보임 관찰이 이 설계로 바뀌었다는 개정 줄 | PR1 |
| [따뜻한 동반자 스펙](../warm-companion/spec.md) REQ9, DECISION23 | 맨 위 `고침:` 줄. 얼굴이 앱 이름 앞이 아니라 가운데 묶음 위에 있다 | PR1 |
| [따뜻한 동반자 README](../warm-companion/README.md) 위 막대 문단, [에이전트 아바타 README](../agent-avatar/README.md) 의 위 막대와 머리 줄 문단 | 지금 동작 | PR1 |
| [대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) REQ10, DECISION48 | 맨 위 `고침:` 줄. 상태 줄이 이름 대신이 아니라 이름 아래 한 줄을 쓰고, 맡긴 일 한 줄과 한 자리를 나눠 쓴다 | PR1 |
| `web/docs/code-architecture.md` 화면 틀 그림, 위 막대 문단, 젤리 토큰 줄 | 기본 대화는 위 막대 없이 대화가 위 끝까지 올라가고 비서 묶음과 "할 일" 원이 떠 있으며 한 줄 자리 하나다. 다크의 비서 젤리 몸은 바탕과 구분되게 밝다 | PR1, 겹쳐 띄우기 고침, 위 막대 없애기 고침 |
| [에이전트 아바타 설계](../agent-avatar/design.md) 의 "캐릭터 그림(PR2)" 색 문단 | 다크의 비서 젤리 몸은 `primary-soft` 가 아니라 바탕과 대비 3 을 넘는 밝은 살구 갈색이라는 개정 줄(DECISION14) | 위 막대 없애기 고침 |
| [에이전트 아바타 스펙](../agent-avatar/spec.md) DECISION1, DECISION27 | 맨 위 `고침:` 줄. 원 배지가 없고 이모지가 없으면 배지 없는 색 젤리다 | PR2 |
| [에이전트 아바타 설계](../agent-avatar/design.md) 의 "캐릭터 색과 배지(PR3)" | 첫 글자 배지 줄과 "움직이지 않는 자리는 `AgentBadge` 그대로" 문단의 개정 줄 | PR2 |
| `web/docs/code-architecture.md` 색 표와 부품 자리 | `AgentBadge` 를 지우고 이름표 자리가 `AgentAvatar` 다 | PR2 |
| [할 일 화면 설계](../todo-screen/design.md) 의 "옆 패널 지우기(PR2)" | 묶음이 좌우 64px 를 비운 `absolute` 자리라 "할 일" 단추를 지워도 가운데에 남는다는 개정 줄 | PR1, 겹쳐 띄우기 고침 |
| [에이전트 팀 스펙](../../agent/agent-team/spec.md) DECISION3, [에이전트 팀 설계](../../agent/agent-team/design.md) 의 REQ2 줄과 화면 자리 표, 내장 위임 결과 줄의 이름표 문단, 기본 비서 판정 문단(관리자 목록에도 주인 기준 `primary` 가 있다), [에이전트 팀 README](../../agent/agent-team/README.md) 의 이름표 표와 목록 응답 `primary` 문단, [에이전트 아바타 README](../agent-avatar/README.md) 의 문장 "맡김 줄, 승인 카드의 요청자, 에이전트 목록, 답 옆 이름표는 지금 이모지 이름표 그대로다" 줄, [대화 README](../chat/README.md) 의 답 이름표 줄, [에이전트 아바타 README](../agent-avatar/README.md) 의 전문 에이전트 배지 줄 | 이름표가 원 배지가 아니라 젤리이고, 이모지를 고르지 않으면 배지 없는 색 젤리라는 개정 줄과 지금 동작 | PR2 |
| 이 기능의 README | 지금 동작과 상태 줄 | PR1, PR2 |

새 ADR 은 만들지 않는다. 스펙의 "결정 기록 연결" 이 정한 대로 원본마다 개정 줄을 단다.

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 가운데 묶음의 부품 | 새 `AssistantPresence` 하나를 위 막대와 머리 줄이 함께 쓴다 | 작성자 | 스펙 DECISION3 이 두 자리를 같은 모양으로 정했다. 두 벌로 그리면 크기와 줄 높이가 따로 바뀐다 |
| DECISION2 | 화면 가운데 맞추기 | 좌우를 64px 씩 비운 `absolute` 자리(`inset-x-[64px]`)에 묶음을 가운데 정렬한다. 처음 고른 좌우 3rem 고정 칸의 세 칸 grid 는 스펙 DECISION25 로 바꿨고, 스펙 DECISION26 뒤에도 같다 | 작성자, 2026-12-05 고침 | 묶음이 흐름 밖에 떠야 해서 grid 칸에 넣을 수 없다. 좌우를 같은 폭으로 비우면 단추가 있든 없든 가운데가 같고 말줄임 폭도 그 자리 폭이다. 처음 버린 까닭(단추와 겹침)은 64px 를 비워 막는다 |
| DECISION3 | 이름 아래 한 줄을 고르는 자리 | 대화 화면이 하나를 골라 지금의 한 줄 자리(`subtitle` slot)에 넣는다. 상태 줄 자리(`status` slot)는 없앤다 | 작성자 | 세 줄의 재료(카드, 답, 브라우저)는 모두 대화 화면의 상태다. 자리를 셋 두고 CSS 로 숨기면 우선순위가 CSS 선택자에 흩어진다 |
| DECISION4 | 지금 하는 일 글을 만드는 길 | `ActivityBlock` 의 계산을 순수 함수 `runningLine` 으로 옮겨 알약과 한 줄이 함께 쓴다 | 작성자 | 스펙 DECISION16 이 "알약의 문장과 대상" 이라 정했다. 같은 함수라야 두 글이 어긋나지 않는다 |
| DECISION5 | 지금 하는 일 줄을 누를 때 가는 곳 | 도는 답 줄(`data-live-answer`)의 끝이 보이게 스크롤한다 | 작성자 | 도는 답 줄 아래에 맨 아래 카드와 대기 말풍선이 올 수 있어 맨 아래로 가기(`scrollToBottom`)는 답 자리를 보장하지 못한다. 줄 요소는 글만 흐르는 답에도 있다. 버린 안: 맨 아래로 가기, 답 자리 캐릭터로 스크롤(글만 흐르는 답에는 캐릭터가 없다) |
| DECISION6 | 답 자리 보임 관찰 | 지운다 | 작성자 | 스펙 DECISION6 으로 큰 얼굴이 답 자리 보임을 보지 않는다. 쓰는 곳 없는 관찰은 스크롤마다 콜백과 상태 갱신만 남긴다 |
| DECISION7 | 위 막대 가운데를 비우는 길 | 화면 틀의 세 값 상태(`pending`, `shown`, `start`)와 `useShellPresence`(`useLayoutEffect`). 처음 값과 이력을 읽는 동안은 `pending` 이다 | 작성자 | 얼굴 모습을 알리는 길과 같은 꼴이다. 새 대화 화면인지는 이력을 다 읽어야 알 수 있어, 그 전에 얼굴을 그리면 빈 대화에서 얼굴이 보였다 사라진다. 묶음은 흐름 밖에 떠 있고 첫 줄 여백은 `pending` 동안에도 잡혀 있어 대화가 있는 기본 대화는 밀리지 않는다 |
| DECISION8 | 키보드가 올라온 것을 아는 길 | `html[data-keyboard="open"]` 과 `max-height: 30rem` 미디어 질의, 둘 다 CSS | 작성자 | 아이폰은 창이 줄지 않아 지금 훅의 표지만 맞고, 안드로이드 Chrome 은 창이 줄어 표지가 생기지 않는다. React 상태를 쓰지 않아 입력창이 다시 그려지지 않는다. 30rem(480px)은 키보드 없는 360x640 휴대폰의 보이는 높이(약 560px)보다 낮고 키보드가 올라온 높이보다 높다 |
| DECISION9 | 새 대화 캐릭터의 배치 | 인사 위 흐름 안. 입력창은 아래에 떠 있어 움직이지 않는다(2026-12-26 고침) | 작성자 | 스펙 DECISION23 이 입력창이 내려가도 된다고 정했다. 흐름 밖에 띄우면 낮은 화면에서 위 막대나 인사와 겹친다. 흐름 안이면 넘칠 때 시작 화면 상자가 스크롤된다. 입력창은 인사와 추천 질문 사이 가운데 자리 그대로다 |
| DECISION10 | 원 배지 자리의 부품 | `AgentBadge` 를 지우고 `AgentAvatar`(`idle`, `still`)를 쓴다 | 작성자 | 스펙 DECISION7 이 카드와 결과 줄의 캐릭터와 같은 모양이라 정했다. 같은 부품이라 색과 배지 규칙이 한 곳에 있다. 버린 안: `AgentBadge` 안에서 젤리를 그리는 것(같은 일을 하는 부품 둘이 남는다) |
| DECISION11 | 대화 화면 밖에서 기본 비서를 아는 길 | `AgentAvatar` 의 선택 속성 `primary` 가 문맥보다 앞선다 | 작성자 | 목록과 설정은 이미 `primary` 칸을 안다. 화면마다 `PrimaryAgentProvider` 를 두르면 목록을 한 번 더 찾아야 한다 |
| DECISION12 | 비서의 저장된 이모지와 색 | 화면에서 고르기를 빼고 저장 요청은 처음 읽은 값을 그대로 보낸다 | 작성자 | 스펙 DECISION14 이 값을 지우지 않기로 했다. API 와 저장을 바꾸지 않는다 |
| DECISION13 | 위 막대를 흐름에서 빼는 길 | 대화 화면이 `PresenceFloat.floating`(기본 대화이거나 이력을 읽는 중이고, 대화가 없는 화면은 아님)을 알리고, 화면 틀이 그 동안 위 막대를 세로 칸 위 끝의 `absolute` 자리로 두며 본문 위 여백을 없앤다. 넓은 화면은 대화 화면이 같은 값으로 머리 줄을 `absolute` 로 둔다. 처음 값은 참이다 | 작성자, 2026-12-05 | 화면 틀은 대화의 목적을 모른다. 경로만으로 빼면 작업 기록에서 연 기본 대화가 아닌 대화도 머리 줄이 떠서 겹친다. 목적을 모르는 동안도 띄워 두어 기본 대화로 정해질 때 대화가 밀리지 않는다. 버린 안: 막대 높이를 0 으로 두고 넘치게 그리기(위 막대 자리의 크기를 테스트와 읽기 프로그램이 알 수 없다) |
| DECISION14 | 다크의 비서 젤리 몸 색 | 몸 `#a8653f`, 깊은 색 `#74432b` 로 밝힌다. 다크 바탕과의 대비가 1.4 에서 3.8 로, 눈과 선(`--jelly-ink`)과 몸의 대비는 3.9 다 | 작성자, 2026-12-05 | 인수 검증에서 다크의 비서 젤리가 짙은 갈색(`primary-soft` 와 같은 몸)이라 어두운 바탕과 구분되지 않았다. 에이전트 아바타 스펙은 테마 색을 따르라고만 정하고(DECISION11) 다크 대비 기준은 두지 않아, 화면 요소의 대비 기준(3)을 맞췄다. 눈과 선이 밝은 색이라 몸을 라이트처럼 밝게 하면 눈이 묻혀 중간 밝기로 골랐다. 상태 그림은 모양과 소품으로 구분되어 흑백 사진에서도 그대로 구분된다. 전문 에이전트 젤리의 다크 색은 이름표 토큰을 따르므로 이번에 바꾸지 않았다 |
| DECISION15 | 이름 아래 한 줄 알약의 모양 | 시안 C-1 의 반투명 유리 알약(24px)으로 보이고, 시안의 깜박이는 노란 점은 두지 않는다 | 작성자, 2026-12-05 | 스펙 범위 밖이 "새 상태 그림이나 새 움직임" 이다. 한 줄에는 브라우저 상태 줄, 지금 하는 일, 맡긴 일 줄이 번갈아 들어 점의 뜻(기다리는 중)이 늘 맞지도 않는다 |
