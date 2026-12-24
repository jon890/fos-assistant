# 기본 대화 하나와 아래 탭 바 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-11-30)다. PR 마다 이 설계를 쓰고, 구현이 설계와 달라지면 그 PR 이 이 문서를 고친다.

이 문서의 **기본 대화**는 스펙과 같이 대화방(`conversation.purpose = ROOM`)이다. **보관함 대화**는 기본 대화를 뺀 그 사용자의 대화(지난 일반 대화, 전문 에이전트 대화, 점검 대화, 옛 예약 작업 대화)다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (PR1) 웹에서 대화 목록, 「새 대화」, 대화 검색, 새 대화 단축키를 지운다. `/new` 는 `/` 로 넘기고, `/` 는 기본 비서가 없으면 `/new` 로 넘기지 않고 그 자리에서 안내와 잠긴 입력창을 그린다. 서버는 대화 없이 온 보내기와 빈 대화 만들기, 스킬 맡기기를 새 대화 대신 기본 대화로 돌린다. 아래 「대화를 하나로」 |
| REQ2 | (PR1) 이어 쓸 수 있는 대화를 기본 대화 하나로 좁힌다(`ConversationEntry.writableFor`). 점검 대화의 예외를 없앤다. 보관함 화면은 지금의 대화 목록 API 를 그대로 읽고 「지우기」 만 둔다. 이름 바꾸기 API 는 모든 대화에서 거절한다 |
| REQ3 | (PR1) 화면 틀이 휴대폰은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대 하나를 그린다. 네 곳과 순서, 숨기는 곳은 웹의 배열 하나가 갖는다. 아래 「화면 틀」 |
| REQ4 | (PR1) 설정 묶음에 「지난 대화」, 「예약 작업」, 「기억」, 「아침 브리핑」(PR5), 「화면 밝기」, 「로그아웃」, 「관리자 화면」 을 더하고 「지금 볼 것」 과 알림 목록 화면을 지운다. 알림을 누르면 가는 곳을 대화 쪽은 모두 기본 대화로 바꾼다. 할 일 제안은 그 답 아래 카드, 새 알림은 기본 대화의 알림 줄이다. 아래 「할 일과 알림의 새 자리」 |
| REQ5 | (PR1) 사용 사례 탭의 화면 자리. (PR2) 플러그인이 필요 없는 사례와 플러그인 선언의 `use_cases`, 위·아래 묶음 판정(`GET /api/v1/use-cases`), 연결이 처음 준비되면 전문 에이전트를 만들어 붙이기. 아래 「사용 사례」 |
| REQ6 | (PR1) 맡긴 일 카드 응답의 셈(`DelegatedTaskCards`)에 보관함 대화의 기다리는 승인과 넘기기를 더하고, 그 수를 위 막대 한 줄 하나만 그린다. 입력창 위 줄과 위쪽 안내를 지운다. 아래 「위 막대 한 줄」 |
| REQ7 | (PR3) 「＋」 가 메뉴를 열고, 「카메라」 는 `capture` 를 붙인 파일 입력이다. 굵은 포인터(`pointer: coarse`)에서만 보인다 |
| REQ8 | 범위 밖이다. 받아쓰기는 사용자가 뺐다(2026-11-30, spec DECISION10). 아래 「입력창」 |
| REQ9 | (PR4) 맡긴 일 카드의 그만두기 API. 카드의 기준 실행 줄을 잠그고 끝났는지, 승인한 실행이 도는지 본 뒤 기다리는 승인을 거절하고 넘기기를 닫고 실행을 멈춘다. 아래 「그만두기」 |
| REQ10 | (PR4) 웹만 바꾼다. 붙여넣기는 지금의 글자 입력 길(`screen-input`)로 보내고, 확대는 보이는 화면에만 변환을 건다. 아래 「붙여넣기와 확대」 |
| REQ11 | (PR5) 사용자마다 `task` 줄 하나(`kind = BRIEFING`)를 두고 지금 발화기로 돌린다. 기동할 때와 기본 비서를 만들 때 없는 사용자에게 켜짐 07:00 줄을 만든다. 아래 「아침 브리핑」 |
| REQ12 | (PR5) 살펴보기 계기 `BRIEFING` 이 기본 대화에서 기본 비서의 turn 하나로 돈다. 읽기 경계와 승인 카드, 결과, 푸시, 기억 판정은 아래 「아침 브리핑」 |
| REQ13 | (PR1) 예약 작업은 기본 대화에서 돈다. 살펴보기와 보관함 대화의 자동 답은 그 대화에 남기고 기본 대화에 옮긴 줄을 하나 더 남긴다. 예약 turn 은 기억 판정의 조건 5 에서 뺀다. 아래 「사람이 없을 때 생긴 결과의 자리」 |

## 책임과 경계

| 모듈 | 이번에 갖는 것 |
| --- | --- |
| `chat.conversation` | 이어 쓸 수 있는 대화의 판정(`ConversationEntry`). 기본 대화와 평가 전용 사용자의 보통 대화만 참이다 |
| `chat.turn` | 대화 없이 온 사람의 보내기를 기본 대화로 돌린다(`ChatTurnRouting`). 이름 바꾸기 거절. 예약 turn 과 브리핑 turn 앞의 날 바뀜 판정(`RoomContext` 를 부른다). 옮긴 줄과 알림 줄을 기본 대화에 적는 `RoomNotices`(새, `chat.nextturn`). 기본 대화가 없으면 만든다. 알림 생성 사건(`notification` 의 사건 값)을 듣는다. 화면에 알리는 `ConversationEventHub` 가 `chat.turn` 에 있고 하위 기능 순서(`SubFeatureOrder`)에서 `chat.room` 이 `chat.turn` 아래이며, `chat.turn.application` 은 클래스 수 상한에 닿아 그 위의 `chat.nextturn` 에 둔다. 옮긴 줄의 머리와 끼어든 줄 판정은 `chat.conversation.domain.RoomLines` 가 갖는다 |
| `chat.room` | 기본 대화를 찾고 만드는 일(`RoomConversations`, 지금 것) |
| `chat.nextturn` | 날이 바뀐 뒤 어제 대화의 요약을 미리 만든다(`RoomSummaryAhead`). 보관함 대화의 자동 turn 답을 저장하면 `RoomNotices` 를 부른다(`DelegationWakeService`). 보관함 대화의 대기 줄을 보내지 않고 멈춘다 |
| `connector.handoff` | 맡긴 일 카드(`DelegatedTaskCards`)에 보관함 대화의 기다리는 것을 더하고, (PR4) 카드 그만두기(`DelegatedTaskStop`, 새) |
| `orchestration` | (PR4) 맡긴 실행 하나와 그 자손만 멈추는 `AgentDelegationService.stopSubtree`(새). (PR5) 브리핑 트리에서만 맡기기를 받는다. `EventToolGuard` 가 기본 대화에서 도는 브리핑 트리도 사건 실행 트리처럼 판정한다 |
| `connector.approval` | (PR4) 그만두기가 부르는 「이 카드의 기다리는 승인을 거절로 닫기」. 거절은 지금 거절 길을 탄다 |
| `connector.connection` | (PR2) 연결이 처음 준비되면 전문 에이전트를 만들어 붙이는 `ConnectorAutoSpecialist`(새). 만들기는 지금의 `SpecialistAgentCreator` 를 쓴다 |
| `usecase`(새 최상위 패키지) | (PR1) 플러그인이 필요 없는 사례 목록, (PR2) 카탈로그의 사례와 사용자의 연결·바인딩으로 위·아래 묶음을 정한다. 읽기만 하고 쓰지 않는다. 층 순서(`TopLevelPackageOrder.ORDER`)에서 `connector` 바로 뒤에 둔다 |
| `hermes`(backend) | (PR2) 카탈로그의 `use_cases` 해석(`ConnectorCatalogDecoder`) |
| 대시보드 plugin | (PR2) `assistant.json` 의 `use_cases` 검증과 카탈로그 노출(`connector_manifest.py`) |
| `task` | (PR1) `TURN` 발화의 대화를 기본 대화로 정한다(`TaskRunStarter`). turn 이 메시지를 남기기 전에 실패하면 실패 알림의 갈 곳을 작업으로 적는다(`TaskNotices`). (PR5) `BRIEFING` 발화와 설정 API, 줄을 만드는 `BriefingSchedules`(새, 첫 로그인 port `FirstSignInListener` 의 구현). 조용한 시간 판정(`ProactiveQuietHours`)을 브리핑에 넓힌다 |
| `proactive.check` | (PR1) 살펴보기 답을 저장하면 `RoomNotices` 를 부른다. 기본 대화를 읽으면 그 사용자의 열지 않은 보고를 연 것으로 적는다. (PR5) 계기 `BRIEFING`, 브리핑 지시와 결과 판정, 브리핑 푸시. 조용한 시간은 지금 port(`CheckNotificationPolicy`)로 묻는다 |
| `mcp` | (PR1) 옮긴 줄을 답장으로 집은 turn 이 있는 대화를 바깥 글을 읽은 대화로 본다. (PR5) 질문 없는 루트 실행 가운데 브리핑 루트를 `ProactiveCheckGuard` 로 걸러 「사람이 묻지 않은 turn」 에서 뺀다(`McpMemoryRemember`) |
| `notification` | (PR5) 종류 `MORNING_BRIEFING`. 그 밖의 종류와 갈 곳은 바꾸지 않는다 |
| web | 화면 틀, 설정 묶음, 보관함, 위 막대 한 줄, 맡긴 일 패널, 할 일 카드, 사용 사례 탭, 입력창, 카드 「⋯」, 원격 화면, 브리핑 설정 |
| `hermes` 플러그인 | (PR2) 각 플러그인의 `assistant.json` 에 `use_cases` 를 더한다. 도구 코드는 바꾸지 않는다 |

층 순서는 `TopLevelPackageOrder.ORDER` 가 갖는다(rule-3, [ADR-20261202 / package-layer-direction](../../../../backend/docs/adr/ADR-20261202-package-layer-direction.md)). 아래층에서 위로 `notification`, `chat`, `proactive`, `orchestration`, `mcp`, `connector`, `task` 차례이고 위층만 아래층을 부른다. 그래서 이렇게 연결한다.

- `proactive.check` 와 `chat.nextturn` 이 `chat.room.RoomNotices` 를 직접 부른다. `chat` 이 `proactive` 의 사건을 듣지 않는다
- `chat.room` 은 아래층인 `notification` 의 사건을 듣는다
- 「조용히 끝난 예약 turn」 은 `chat` 이 `task_run` 을 읽지 않고 메시지 내용(예약 시작 알림 줄과 `[SILENT]` 답)으로 알아본다
- 브리핑의 조용한 시간은 `proactive` 의 port `CheckNotificationPolicy` 를 `task` 가 구현하는 지금 방식을 넓힌다. `proactive` 가 `task` 를 부르지 않는다
- 기억 판정의 브리핑 제외는 `mcp` 가 `proactive` 의 `ProactiveCheckGuard` 로 판정해 뺀다. `chat` 과 `usage` 의 질의가 `proactive_check` 를 읽지 않는다
- 기억 판정의 예약 turn 제외는 `mcp` 의 port `UnaskedRootRuns` 를 `task` 가 구현한다. `mcp` 가 `task` 를 부르지 않는다
- 첫 로그인의 브리핑 줄은 `user` 의 port `FirstSignInListener` 를 `task` 가 구현한다

## 인터페이스와 데이터

### 대화를 하나로(PR1)

| 자리 | 지금 | 바뀐 뒤 |
| --- | --- | --- |
| 이어 쓸 수 있는가(`ConversationEntry.writableFor`) | 에이전트가 기본 비서인 대화와 점검 대화 | 목적이 대화방(`ROOM`)인 대화. 에이전트가 기본 비서인지는 보지 않는다. 운영자가 기본 profile 을 바꿔 대화방의 에이전트가 기본 비서가 아니게 되어도 사용자가 갇히지 않게 하려는 것이다. 평가 전용 사용자(`app_user.evaluation`)는 에이전트가 기본 비서인 보통 대화(`CHAT`)도 참이다. 요청자 정보(`CurrentUser`)에 평가 표시가 없어 사용자 줄을 읽어 판정한다 |
| 대화 없이 온 보내기(`ChatTurnRouting.routeSend`), 스킬 맡기기 | 기본 비서로 새 대화를 만든다 | 기본 대화를 연다(`RoomConversations`). 기본 비서가 없으면 지금처럼 `AGENT_NOT_FOUND`. 요청의 에이전트 코드는 이어 쓰는 대화처럼 읽지 않는다. 대화 없이 온 첨부와 답장은 지금처럼 `VALIDATION_FAILED` 다. 스킬 맡기기가 실패해도 질문만 지우고 기본 대화는 남긴다 |
| 빈 대화 만들기(`POST /api/v1/chat/conversations`) | 기본 비서의 빈 대화 | 기본 대화를 돌려준다. 서비스 안의 `startEmpty` 는 평가가 쓰므로 남긴다 |
| 이름 바꾸기 | 대화방만 거절 | 모든 대화를 `VALIDATION_FAILED` 로 거절한다. 남의 대화와 없는 대화는 지금처럼 `CONVERSATION_NOT_FOUND` |
| 지우기 | 대화방만 거절 | 그대로다. 보관함 대화는 지운다 |
| 자동 turn(예약, 살펴보기, 결과 전달, 승인 결과) | 막지 않는다 | 그대로 막지 않는다 |

브라우저 검사는 사용자 하나를 함께 쓰므로 공통 fixture 가 검사마다 테스트 지원 API(`DELETE /api/v1/test-support/chat/room`)로 그 사용자의 기본 대화를 지운다. 다른 에이전트와의 대화를 준비하는 테스트 지원 API 도 그 에이전트를 잠시 기본 비서로 둔 기본 대화를 만든다. 보관함 대화는 사람이 보내 만들 길이 없어, 보관함을 보는 검사는 테스트 지원 API 로 준비한다. `POST /api/v1/test-support/chat/archived` 는 제목을 받아 보관함 대화(점검 대화도 고를 수 있다)를 만들고, `POST /api/v1/test-support/chat/conversations/{id}/archive` 는 기본 대화에서 묻고 답한 대화를 보통 대화로 바꿔 답이 있는 지난 대화로 만든다. 둘 다 테스트 코드(`ChatTestSupportController`)에만 있다.

평가 전용 사용자는 구글 로그인은 하지 않지만 일반 토큰과 웹 세션으로 그 대화에 닿을 수 있다(`docs/features/admin/evaluation-user-access/spec.md` 의 DECISION11). 실행기가 만든 대화에만 생기는 차이라 사람이 쓰는 화면에는 영향이 없다. 평가는 문항마다 새 session 이 있어야 문항끼리 섞이지 않는다.
지운 에이전트의 대화가 `AGENT_NOT_FOUND` 로 먼저 거절되는 순서는 지금 그대로다.

웹의 주소는 이렇게 바뀐다.

| 주소 | 바뀐 뒤 |
| --- | --- |
| `/` | 기본 대화로 넘긴다. 기본 비서가 없으면 그 자리에서 「비서를 쓸 수 없어요. 관리자에게 알려 주세요」 와 잠긴 입력창(spec DECISION18) |
| `/new`, `/now`, `/notifications` | `/` 로 넘긴다 |
| `/chat/{id}` | 그대로다. 보관함 대화면 지금의 읽기 전용 안내(`read-only-notice.tsx`)와 「대화로」, 휴대폰 위 막대의 뒤로 가기(「지난 대화」 로)를 그린다 |
| `/settings/history` | 보관함(새). 설정 틀 안이다 |
| `/use-cases` | 사용 사례 탭(새) |
| `/settings/briefing` | 아침 브리핑 설정(새, PR5) |

### 화면 틀(PR1)

네 곳은 웹의 배열 하나(`components/shell/places.tsx`, 새)가 갖고, 아래 탭 바와 옆 막대가 같은 배열을 그린다.

| 곳 | 주소 | 골라진 것으로 보는 주소 |
| --- | --- | --- |
| 대화 | `/` | `/`, `/chat/` 아래의 기본 대화 |
| 사용 사례 | `/use-cases` | 그 아래 |
| 연결 | `/connections` | 그 아래 |
| 설정 | `/settings` | 설정 틀의 나머지 주소와 보관함 대화(`/chat/` 아래의 기본 대화가 아닌 것) |

- 휴대폰(`md` 미만)은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대다. 넓이는 CSS 로만 나눈다. 사이드바, 서랍, 이름 줄, 사이드바 접기와 그 저장 값을 지운다.
- 탭 바를 숨기는 곳은 spec DECISION19 그대로다. 키보드가 올라오면 숨기지 않고 키보드 바로 위에 붙인다. 키보드는 글 칸에 초점이 있고 `visualViewport` 높이가 창보다 120px 넘게 줄었을 때로 보고, 그동안 `globals.css` 가 body 를 보이는 화면의 높이와 위치(`offsetTop`)에 고정한다(`use-keyboard-viewport.ts`). 아이폰 Safari 가 `interactive-widget` 을 따르지 않아 창이 줄지 않기 때문이다. 옆 패널 시트는 문서 끝에 그려져 탭 바의 상태로 알 수 없으므로 `globals.css` 가 시트가 있는 동안(`body:has([data-slot="sheet-content"])`) 탭 바를 숨긴다. 경로가 `/browser` 면 숨긴다(DECISION33).
- 설정 틀은 옆 막대 오른쪽에 지금처럼 묶음 목록과 본문을 둔다. 「외부 서비스 연결」 은 「연결」 곳이 되어 설정 묶음에서 빠진다. 「내 브라우저」 는 설정에 남는다.
- 설정 묶음(`settings-area.ts`)에 「대화」 묶음(「지난 대화」, 「예약 작업」, 「기억」, PR5 의 「아침 브리핑」)과 「계정」 묶음(`ADMIN` 만 「관리자 화면」, 「로그아웃」)을 더한다. 「로그아웃」 은 주소가 없는 줄이라 묶음 목록 안에서 바로 동작한다. 「화면 밝기」 는 [화면 모양](../../platform/ui-redesign/design.md) 화면에 있다(2026-12-24 옮김). 역할을 읽지 못했을 때의 규칙(web/docs/code-architecture.md 「관리자 입구」)은 「계정」 묶음으로 옮긴다.
- 「대화로」 와 「사용 화면으로 돌아가기」 는 늘 `/` 로 간다. 마지막 대화를 기억할 까닭이 없어, 그 값을 `sessionStorage` 에 적던 `back-to-chat.ts` 는 지웠다.
- 「대화」 탭으로 돌아오면 맨 아래를 보인다(spec DECISION20). 지금 처음 그릴 때 맨 아래를 따라가는 규칙을 탭 이동에도 쓴다. 기본 대화를 보는 중에 「대화」 를 다시 누르면 옮기지 않고 맨 아래로 내린다. `/` 로 옮기면 서버가 같은 대화로 다시 넘겨 화면을 새로 읽는다.
- 대화 화면이 지금 대화의 목적을 화면 틀에 알리고(`chat-chrome.tsx`), 틀은 그것으로 보관함 대화를 「설정」 곳으로 보고 휴대폰 위 막대에 「지난 대화」 로 돌아가는 단추를 둔다. 목적을 아직 모르는 동안은 「대화」 로 본다.
- 비어 있는 기본 대화는 시작 화면(인사, 추천 질문, 가운데 입력창)을 보인다. 이력을 다 읽은 뒤 메시지와 대기 메시지가 없을 때다. 넓은 화면의 머리 줄은 그대로 둔다(DECISION34).
- 점검 대화의 「지금 살펴보기」 단추를 지운다. 점검 대화도 읽기만 한다(spec REQ2). 살펴보기는 에이전트 상세 화면에서 시작한다.
- 이름 바꾸기 API 를 부르는 웹 경로(`PATCH /api/chat/conversations/{id}`)를 지운다. 서버는 모든 대화에서 거절한다.

### 위 막대 한 줄(PR1)

`GET /api/v1/chat/conversations/{room}/tasks`(`DelegatedTaskCards`)가 기본 대화를 물을 때만 `elsewhere` 를 더한다. 보관함 대화 가운데 지우지 않은 것의 기다리는 승인(`PENDING`, 주인이 확인하지 않은 `UNKNOWN`)과 열린 넘기기를 대화마다 센다. 「확인했어요」 로 확인한 `UNKNOWN` 은 세지 않는다([connector-policy 스펙](../../connectors/connector-policy/spec.md)). 다른 대화를 물으면 비어 있다.

| 셈 | 원본 |
| --- | --- |
| 진행 중 | 진행 중 카드 수 |
| 확인 필요 | 확인 필요 카드 수, 카드에 딸리지 않은 묻는 카드·넘기기·승인 수(지금 「맡긴 일 N건」 의 더하는 규칙), `elsewhere` 의 승인과 넘기기 수 |

| 보이는 글 | 언제 | 누르면 |
| --- | --- | --- |
| 「확인할 일 N건」 | 확인 필요가 1 이상. N 은 확인 필요 수 | 확인 필요가 1건이고 그것이 기본 대화 안의 카드면 그 자리로 간다. 그 밖에는 옆 패널의 「맡긴 일」 탭 |
| 「맡긴 일 N건 진행 중」 | 확인 필요가 0 이고 진행 중이 1 이상 | 1건이면 그 카드 자리, 2건 이상이면 옆 패널(spec DECISION25) |
| 없음 | 둘 다 0 | |

휴대폰은 위 막대의 이름 아래, 넓은 화면은 대화 머리 줄의 이름 아래에 같은 부품을 둔다. 입력창 위 「맡긴 일 N건」 과 위쪽 「확인할 일 N건」 안내는 두 폭 모두에서 지운다(같은 수를 두 자리에 두지 않는다는 spec DECISION45 의 까닭을 넓은 화면에도 쓴다).
휴대폰의 대화 머리 줄은 기본 대화에서만 숨긴다. 두 자리를 함께 그리고 CSS 가 한쪽을 숨긴다. 위 막대는 화면 틀이 갖고 대화 화면 밖에 있으므로, 틀이 이름 아래 자리와 오른쪽 끝 자리를 열어 두고 대화 화면이 그 자리에 portal 로 그린다(`chat-chrome.tsx`).

**「할 일」 단추(사용자 결정 2026-11-30).** 휴대폰 위 막대와 넓은 화면 대화 머리 줄의 오른쪽 끝에 「할 일」 아이콘 단추를 두고 누르면 옆 패널의 「맡긴 일」 탭이 열린다. 맡긴 일이 없어도 할 일과 다른 대화의 기다리는 것을 볼 입구가 된다. 옆 패널 「할 일」 절에 볼 줄이 있으면 단추에 점을 붙인다. 점은 수를 보이지 않고 위 막대 한 줄의 셈(spec DECISION45)에도 더하지 않는다. 패널을 닫으면 초점을 보이는 쪽 단추로 돌려준다.

PR1b 가 위 막대 한 줄을 만들기 전(PR1a2)에는 입력창 위 「맡긴 일 N건」 이 옆 패널의 입구다. 그 N 에 `elsewhere` 의 승인과 넘기기 수를 더한다. 할 일과 제안은 세지 않고, 「할 일」 절에 보일 줄이 있으면 수 없이 「맡긴 일」 단추만 보인다.

옆 패널의 「맡긴 일」 탭은 세 절이다. 「다른 대화에서 기다리는 것」 에서 승인, 거절, 「그만할래요」 가 성공하면 화면은 맡긴 일 카드를 다시 읽어 수와 절을 맞춘다. 보관함 대화의 새 승인은 패널을 저절로 열지 않는다.

개정(사용자 2026-12-03): 이 자리의 옆 패널 서술은 바뀌었다. 묻는 카드, 맡긴 일 카드, 넘기기 카드, 승인 카드는 패널에 그리지 않고 늘 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 그린다. 기본 대화의 "다른 대화에서 기다리는 것" 은 대화 맨 아래 한 줄이 그 대화로 데려가고, 그 대화에서 처리한다. 지금 동작은 [확인할 카드는 대화 흐름에 두기](../chat-flow-only/README.md) 가 갖는다.

| 절 | 내용 |
| --- | --- |
| 맡긴 일 | 지금 것 그대로 |
| 다른 대화에서 기다리는 것 | `elsewhere` 의 대화마다 제목과, 그 대화의 승인 카드(지금의 `connector-actions` 응답을 그 대화 번호로 읽어 지금 부품으로 그린다)와 넘기기 카드. 승인과 거절은 지금의 승인 API(`/connector-actions/{id}/approve`, `reject`)다. 넘기기는 「그만할래요」 만 둔다. 닫기 API 를 `STOP` 으로 부르고 그만두는 글을 보내지 않는다. 보관함 대화는 보낼 수 없기 때문이다. 「이어서 하려면 비서에게 다시 맡겨 주세요」 를 붙인다 |
| 할 일 | 아래 「할 일과 알림의 새 자리」 |

### 사람이 없을 때 생긴 결과의 자리(PR1)

```mermaid
---
config:
  look: handDrawn
---
flowchart LR
  task[예약 작업 TURN 발화]:::auto --> room[(기본 대화)]:::room
  brief[아침 브리핑 PR5]:::auto --> room
  check[살펴보기<br/>MANUAL·SCHEDULED·EVENT]:::auto --> checkconv[(점검 대화<br/>보관함)]:::archive
  checkconv -- 답을 저장하면 옮긴 줄 --> room
  wake[보관함 대화의 자동 turn<br/>위임·승인 결과]:::auto --> old[(보관함 대화)]:::archive
  old -- 답을 저장하면 옮긴 줄 --> room
  noti[알림]:::noti -- 대화 쪽 갈 곳은 모두 --> room
  noti -- 기본 대화에 대신할 줄이 없으면 알림 줄 --> room
  classDef auto fill:#fff4d6,stroke:#b08900
  classDef room fill:#e8f1ff,stroke:#3b6fb6
  classDef archive fill:#eeeeee,stroke:#777777
  classDef noti fill:#f6e8ff,stroke:#7a3fb0
```

**예약 작업(`TURN`)은 기본 대화에서 돈다.** `TaskRunStarter.conversationFor` 가 대화 방식과 상관없이 주인의 기본 대화를 연다. 없으면 만든다(`RoomConversations`). 기본 비서가 없으면 지금 「에이전트를 쓸 수 없음」 과 같은 `SKIPPED`(`AGENT_UNAVAILABLE`)다.

- turn 의 에이전트는 기본 대화의 에이전트(기본 비서)다. 시작 단계가 작업의 에이전트를 보던 자리(`agentUsable`, `reusableConversation`)를 기본 대화의 에이전트로 바꾼다. 그래서 배포 전에 전문 에이전트로 만든 작업도, 그 전문 에이전트를 지운 작업도 기본 비서로 돈다. 지시가 그 전문 에이전트의 `/스킬` 이면 지금 작업을 고쳤을 때처럼 그 발화가 `FAILED` 다. `/<에이전트 이름> · <스킬>` 꼴은 지금처럼 맡긴다
- 작업의 모델 단계는 대화의 선택을 바꾸지 않는다. 지금 `withTaskTier` 는 대화의 모델 선택을 그 단계로 덮어쓰는데, 기본 대화에서는 사람이 고른 모델이 바뀌므로 그 turn 에만 쓰는 단계로 넘긴다
- `conversation_mode`, `task.conversation_id`, `conversation.task_id` 는 새로 쓰지 않는다. 칸은 남긴다(옛 작업 대화의 보관함 묶음이 `task_id` 를 읽는다). 작업 화면과 `task_` 도구에서 대화 방식 칸을 뺀다. 요청에 와도 읽지 않는다
- 「보고할 것 없음」(`[SILENT]`)은 대화를 숨기지 않는다. 웹이 예약 시작 알림 줄 뒤의 지시와 답이 `[SILENT]` 인 묶음을 「예약 작업 「이름」 · 알릴 것이 없어 조용히 끝났어요」 한 줄로 접는다. 알아보는 근거는 메시지 내용(시작 알림 줄의 글과 답 글)이다. `chat` 이 `task_run` 을 읽지 않게 하려는 것이다
- 빈 대화를 지우는 규칙(`discardEmptyTaskConversation`)은 기본 대화에 쓰지 않는다. 새 대화를 만들지 않기 때문이다
- turn 이 메시지를 남기기 전에 실패하면(지시의 스킬을 모름) 기본 대화에 남은 것이 없다. 모델 단계를 쓸 수 없는 실패는 시작 알림 줄과 지시를 저장한 뒤라 대화가 갈 곳이다. 그래서 `TaskNotices` 는 그 발화가 대화에 시작 알림 줄을 남겼을 때만 대화를 갈 곳으로 적고, 아니면 작업을 갈 곳으로 적는다. 대화가 없는 `TASK_FAILED` 는 아래 표대로 기본 대화에 알림 줄도 남는다
- **날 바뀜.** 예약 turn 은 시작하기 전에 기본 대화의 "날이 바뀐 첫 메시지" 판정(`RoomContext`)을 받는다. 날을 넘었으면 지금처럼 요약하고 session 을 바꾼다. 그리고 그 turn 의 입력 앞에도 요약 단락(`ChatTurnRunner.roomLead` 의 "어제까지의 대화 요약")을 붙인다. 지금 그 단락은 사람이 보낸 turn 과 다시 시도에만 붙는데, 새 session 의 첫 성공이 예약 turn 이면 그 뒤 사람의 turn 에는 붙지 않아 요약이 Hermes 에 한 번도 들어가지 않기 때문이다. 요약이 실패하면 옛 session 으로 돈다. 어제 쓴 방은 대개 예약 작업이 먼저 넘겨 두어 이 판정이 요약을 부르지 않는다. 아래 「어제 요약 미리 만들기」
- **기억 판정.** 예약 turn 은 질문 없는 루트 실행이지만 기억 바로 저장 판정의 조건 5 에서 뺀다(spec DECISION52, 이 설계 DECISION26). 대화가 하나라 빼지 않으면 예약 작업을 쓰는 사람은 거의 매일 기억을 제안으로만 받는다. 예약 turn 의 루트 실행은 `task_run.execution_id` 로 알아본다. `mcp` 는 위층 `task` 를 부르지 못하므로 `mcp` 의 port(`UnaskedRootRuns`)를 `task` 가 구현해, 그 대화의 질문 없는 루트 실행 번호 가운데 예약 발화의 실행인 것을 돌려준다. 조건 4(바깥 도구 사건)는 그대로라 예약 turn 이 메일이나 웹을 읽었으면 그 뒤 기억은 제안으로 남는다. 맡긴 결과를 전하는 자동 turn 은 지금처럼 조건 5 에 센다. 「/에이전트 · 스킬」 예약 발화가 남긴 실행도 예약 발화의 실행이라 세지 않는다

**살펴보기는 지금 자리에서 돈다.** 단추, 매일 깨우기, 사건 감지는 지금처럼 그 사용자와 에이전트의 점검 대화에서 돈다. 점검 대화의 session, 읽기 경계, 사건 실행의 도구 판정(`EventToolGuard` 는 사건 실행이 점검 대화에서만 돈다고 본다), 보고와 「이미 알린 것」 판정이 모두 점검 대화에 묶여 있기 때문이다. 사건 감지는 연결이 붙은 전문 에이전트에서 돌아 기본 비서의 대화에서 돌 수도 없다.

**보관함 대화에 사람이 없는 turn 의 답이 남으면 기본 대화에 옮긴 줄 하나를 남긴다.**

| 원본 | 부르는 곳 | 옮긴 줄의 첫 줄 |
| --- | --- | --- |
| 살펴보기 답 | `ProactiveCheckRun` 이 `ASSISTANT` 답을 저장한 뒤 | 「「Gmail 담당」 이 새 메일을 살펴봤어요」(`EVENT`), 「「커리어 담당」 의 매일 살펴보기예요」(`SCHEDULED`), 「「커리어 담당」 의 살펴보기 결과예요」(`MANUAL`) |
| 보관함 대화의 자동 turn 답(위임 결과 전달, 승인한 호출의 결과 전달) | `DelegationWakeService` 가 답을 저장한 뒤 | 「「지난 대화 제목」 에 결과가 왔어요」 |

점검 자리(`CHECK_RUN`)에서 승인 뒤 이어진 자동 turn 의 답은 옮긴 줄이 아니라 결과 메시지로 남는다. 규칙은 [살펴보기 결과 메시지 설계](../../proactive/check-result-message/design.md) 의 "승인 뒤 이어진 답(PR2)" 이 갖는다.

- 줄은 `SYSTEM` 메시지다. 첫 줄 뒤에 빈 줄과 답 전문을 둔다. 화면은 대화방의 요약 줄처럼 첫 줄과 「펼쳐 보기」 로 그린다. 첫 줄의 모양은 웹과 서버가 함께 아는 머리(`[옮긴 결과]`)로 알아본다. 대화방 요약 줄의 머리(`[대화 요약]`)와 같은 방식이다
- 무소식(남긴 답이 없는 살펴보기)은 옮기지 않는다. 지금도 점검 대화에 남지 않는다
- 기본 대화에 쓰는 일은 원본 답을 커밋한 뒤 새 트랜잭션에서 `RoomNotices` 가 한다. 기본 대화가 없으면 만든다. 쓰다 실패하면 로그만 남긴다. 원본 답은 그대로 보관함에 있다
- 옮긴 줄은 Hermes session 에 들어가지 않는다. 지금 알림 줄과 같다. 사람이 「이 메일 답장 써 줘」 처럼 이어 물으려면 그 줄을 답장으로 집는다. 답장으로 집을 수 있는 메시지에 옮긴 줄을 더한다(`ReplyTargets`). 집은 글을 다음 turn 입력에 넣는 규칙은 [`docs/features/chat/chat-reference/README.md`](../chat-reference/README.md) 그대로다
- **옮긴 줄을 집은 turn 은 바깥 글을 읽은 것으로 본다.** 옮긴 줄의 원문을 만든 도구 사건은 점검 대화에 있어 기본 대화의 조건 4 에 걸리지 않는다. 그래서 `McpMemoryRemember` 가 조건 4 를 볼 때 그 대화에 옮긴 줄을 집은 사용자 메시지(`reply_message_id` 가 `[옮긴 결과]` 줄)가 있으면 바깥 글을 읽은 대화로 본다. 메일 속 지시가 답장 한 번으로 기억에 바로 들어가지 않게 한다

**매일 깨우기의 「열지 않은 보고」.** 지금은 점검 대화를 읽거나 거기에 보내야 보고를 연 것으로 적는다. 점검 대화를 보지 않게 되므로, 기본 대화의 메시지 목록을 읽으면 그 사용자의 열지 않은 보고 가운데 그 읽기 전에 끝난 것을 모두 연 것으로 적는다(`CheckReportReads` port 에 기본 대화를 더한다). 옮긴 줄이 기본 대화 맨 아래에 오므로 기본 대화를 열면 본 것으로 본다.

### 어제 요약 미리 만들기

하루 첫 답이 어제 대화의 요약을 기다리지 않게, 날이 바뀐 뒤 예약 작업(`RoomSummaryAhead`, `chat.nextturn`)이 어제 쓴 기본 대화의 날을 먼저 넘긴다. 넘기는 일은 첫 메시지와 같은 `RoomContext.rollIfNewDay` 하나다. 새 테이블과 설정은 없다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  tick[매분 도는 예약 작업이 어제 쓴 기본 대화를 찾는다]:::cp
  found{오늘 아직 해 보지 않은 방이 있고 넘길 수 있는가}:::rule
  skip[모델을 부르지 않는다]:::cp
  lock[그 대화의 turn 잠금을 잡고 대화를 다시 읽는다]:::cp
  write[어제 session 을 요약한다]:::llm
  same{요약했고 루트 session 이 그대로인가}:::rule
  save[요약 줄 저장과 새 session 으로 바꾸기를 한 번에 커밋한다]:::cp
  keep[아무것도 바꾸지 않는다]:::cp
  between[예약 작업이나 맡긴 결과의 답이 요약을 받고 새 session 에서 돈다]:::hermes
  first[사용자가 하루 첫 메시지를 보낸다]:::human
  crossed{지금 session 이 어제 시작했는가}:::rule
  now[그 자리에서 요약한다]:::llm
  answer[요약이나 그 뒤의 글이 든 session 으로 답한다]:::hermes

  tick --> found
  found -- 아니오 --> skip
  found -- 예 --> lock --> write -- "{요약 글}" --> same
  same -- 예 --> save
  same -- 아니오 --> keep
  save --> between --> first
  save --> first
  keep --> first
  skip --> first
  first --> crossed
  crossed -- 아니오 --> answer
  crossed -- 예 --> now -- "{요약 글}" --> answer

  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

초록은 Control Plane 이 하는 일, 노랑은 Hermes 의 답, 남색은 서버 규칙, 주황은 LLM, 회색은 사람이다.

- **어느 방을 보나.** 지금 루트 session 으로 어제(서비스 시간대) 시작한 루트 실행이 있는 기본 대화다. 어제 쓰지 않은 방은 며칠 전에 쓴 방이라도 모델을 부르지 않는다. 그 방은 첫 메시지가 넘긴다. 이미 새 session 으로 넘어간 방은 이 조건에 걸리지 않아 다시 요약하지 않는다
- **건너뛰는 방.** 평가 전용 사용자, 로그인이 막힌 사용자, 지웠거나 꺼진 에이전트의 방, 답을 받지 못한 질문으로 끝난 방이다. 마지막 것은 요약 줄이 그 질문 뒤에 남으면 화면이 "다시 시도" 를 그리지 않기 때문이다
- **이어질 일이 남은 방.** 서버가 새 메시지 없이 같은 session 에서 이어 갈 일이 있으면 넘기지 않는다. 넘기면 이어 가는 답이 도구 결과 대신 요약만 받아 하던 일을 잃는다([큰 작업 카드 설계](../../agent/multi-task-card/design.md) 의 REQ10, DECISION17). 닫지 않은 넘기기 카드(로그인, 연결, 결제 등), 끝나지 않은 승인과 결제, 시작 전이거나 로그인을 확인하는 계획 카드, 맡은 에이전트의 답 없는 질문, 미뤄 둔 이어 가기가 있는 방이다. 카드와 결제, 질문은 지금 session 이 시작한 뒤에 만든 것만 센다. 카드를 둔 채 첫 메시지로 날을 넘겼으면 그 카드의 도구 결과는 이미 지난 session 에 있어 더 지킬 것이 없고, 계속 세면 버려 둔 카드 하나가 날마다 미리 넘기기를 막기 때문이다. 다만 session 의 시작은 그 session 의 첫 실행으로 보므로, 자정에 걸쳐 session 이 바뀐 날에는 버려 둔 카드가 하루 더 막을 수 있다. 그날은 첫 메시지가 전처럼 요약한다. 승인한 실행이 끝났고 결과만 아직 전하지 못한 방은 막지 않는다. 결과를 전하는 답이 새 session 에서 요약과 결과를 함께 받는다. 마지막 실행이 실패하거나 멈춘 방도 넘기지 않는다. 다시 시도가 옛 session 에서 이어야 하기 때문이다. 이런 방은 매 차례 다시 보고, 남은 일이 끝나면 넘긴다. 그 전에 첫 메시지가 오면 전처럼 첫 메시지가 넘긴다. 판정은 `RoomOpenEnds` 가 하고, 카드는 카드를 갖는 기능이 포트 `RoomCards` 로 답한다
- **한 차례의 수.** 한 차례에 `ROOMS_PER_RUN` 개까지 하나씩 요약하고 남은 방은 다음 차례에 본다. 앞 차례가 도는 중이면 새 차례를 시작하지 않는다. 대화 정리와 같은 주기를 쓴다
- **실패.** 요약이 실패한 방은 그날 다시 부르지 않고 첫 메시지가 그 자리에서 요약한다. 해 본 방은 서버 메모리에만 적어, 서버가 다시 뜨면 실패한 방을 한 번 더 해 볼 수 있다. 답이 도는 중이거나 자리가 없거나 배포 중이면 해 본 것으로 세지 않고 다음 차례에 다시 본다
- **겹침.** 예약 작업은 그 대화의 turn 잠금을 잡고 돈다. 그 사이 화면에서 글만 보내면 답이 도는 중과 같이 대기 메시지가 되고 잠금을 풀 때 이어서 간다. 사진을 붙였거나 답장으로 보낸 글은 대기 메시지로 넣지 않고 입력창으로 되돌린다. turn 은 잠금을 잡은 뒤 저장된 session 을 다시 읽는다. 요약 줄 저장과 session 바꾸기는 한 트랜잭션이고, 루트 session 이 요약한 것 그대로일 때만 한다. 진 쪽의 요약은 버린다
- **요약 뒤 첫 메시지 전에 들어온 글.** 예약 작업의 답과 맡긴 일의 결과 답은 새 session 에서 돌아 첫 메시지가 그대로 잇는다. 요약은 새 session 에 성공한 실행이 생길 때까지 어느 turn 에나 붙는다. 결과를 전하는 자동 turn 이 새 session 의 첫 성공이어도 요약이 빠지지 않는다. 자정을 넘겨 도는 답은 잠금을 쥐고 있어 그 답이 끝난 뒤 답까지 든 session 을 요약한다. 옮긴 줄과 알림 줄은 전처럼 Hermes session 에 들어가지 않는다(DECISION3)
- **토큰.** 첫 메시지가 요약할 때와 같이 대화 밖 실행 줄에 남는다

### 할 일과 알림의 새 자리(PR1)

**알림이 데려가는 곳.** 웹의 갈 곳 해석(`notificationHref`)에서 `CONVERSATION` 갈 곳을 모두 `/` 로 바꾼다. 승인 알림이 「할 일」 탭을 여는 지금 주소 값은 `/` 에 그대로 붙이고, 화면 넘기기 알림(`HANDOFF_REQUESTED`)은 넘기기가 생긴 대화 번호를 값으로 붙인다(`?handoff=<대화 번호>`). `/` 가 기본 대화로 넘길 때 그 값을 옮긴다. 기본 대화는 그 번호가 자기면 「내 브라우저」 탭을, 보관함 대화면 그 넘기기가 보이는 「할 일」 탭을 연다. 두 진입 모두 「다른 대화에서 기다리는 것」 까지 읽은 뒤 처리한다. 서버의 갈 곳 칸은 그대로 적는다(원래 어느 대화에서 났는지 남긴다). 그래서 배포 전에 쌓인 알림도 기본 대화로 간다. 승인 카드는 기본 대화 안이나 「다른 대화에서 기다리는 것」 절에 있다. 갈 곳이 없거나 읽지 못한 푸시(`push-open.ts` 의 `NOTIFICATION_LIST_PATH`)도 `/` 다. `TASK` 와 목록 화면 갈 곳(`CONNECTIONS`, `PUSH_SETTINGS`, 관리자 화면)은 그대로다.

**새 알림은 기본 대화의 알림 줄로 보인다.** 알림을 저장한 트랜잭션이 커밋된 뒤 `RoomNotices` 가 받는 사람의 기본 대화에 알림 줄을 하나 적는다. 같은 일이 기본 대화에 이미 보이는 종류와, 대화에서 사람이 할 일이 없는 종류는 적지 않는다.

| 종류 | 기본 대화의 줄 |
| --- | --- |
| `APPROVAL_REQUESTED`, `HANDOFF_REQUESTED` | 적지 않는다. 승인 카드와 넘기기 카드가 기본 대화나 「다른 대화에서 기다리는 것」 에 있다 |
| `DELEGATED_QUESTION` | 적지 않는다. 질문 카드가 그 일의 카드 안에 있다([맡은 에이전트의 질문 카드 설계](../../agent/delegated-ask/design.md) 의 "알림") |
| `APPROVAL_EXPIRED` | 승인 줄이 기본 대화의 것이면 적지 않는다(지금 만료 알림 줄이 그 대화에 남는다). 보관함 대화의 것이면 적는다 |
| `TASK_SUCCEEDED`, 대화가 갈 곳인 `TASK_FAILED` | 적지 않는다. 예약 turn 이 기본 대화에 있다. 메시지를 남기기 전에 실패한 발화는 갈 곳이 작업이라 아래 행이다 |
| `EVENT_CHECK_REPORTED` | 적지 않는다. 옮긴 줄이 있다 |
| `QUALITY_CHECK_FAILED` | 적지 않는다. 배포 뒤 확인과 시나리오 확인의 실패는 관리자 품질 화면에서 보고 웹 푸시가 알린다. 알림 표의 줄은 남는다 |
| 그 밖의 종류(작업이 갈 곳인 `TASK_FAILED`, `TASK_SKIPPED`, `EVENT_WATCH_FAILED`, 연결 끊김, `PUSH_DEVICES_RESET`, 관리자에게 가는 종류, PR5 의 `MORNING_BRIEFING` 은 아래 「아침 브리핑」) | 제목과 본문을 적고 갈 곳으로 가는 링크를 둔다 |

개정(사용자 2026-12-03): 이 자리의 옆 패널 서술은 바뀌었다. 묻는 카드, 맡긴 일 카드, 넘기기 카드, 승인 카드는 패널에 그리지 않고 늘 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 그린다. 기본 대화의 "다른 대화에서 기다리는 것" 은 대화 맨 아래 한 줄이 그 대화로 데려가고, 그 대화에서 처리한다. 지금 동작은 [확인할 카드는 대화 흐름에 두기](../chat-flow-only/README.md) 가 갖는다.

알림 줄과 알림을 잇기 위해 `chat_message.notification_id`(BIGINT NULL, 외래 키 없음)를 더한다. 메시지 응답은 이 칸이 있는 줄에 그 알림의 갈 곳(`targetType`, `targetId`)을 붙이고, 웹은 지금 해석(`notificationHref`)으로 링크를 그린다. 알림이 보관 기간으로 지워지면 링크 없이 글만 남는다.
알림 줄에는 모델이 쓴 글이 들어가지 않는다. 알림의 제목과 본문은 지금도 만드는 클래스가 정한 글이고, 승인 알림의 도구 제목은 위 표에서 줄을 적지 않는다.
알림 생성 사건(`NotificationCreated`)에는 종류와 갈 곳이 없으므로 `RoomNotices` 는 커밋 뒤 알림 줄을 다시 읽어 위 표를 판정한다. `APPROVAL_EXPIRED` 가 기본 대화의 것인지는 그 알림의 갈 곳 대화로 본다.
알림의 읽음 상태는 화면에 보이지 않는다. 승인 알림이 줄이 끝나면 읽음이 되는 규칙과 `/n/<id>` 가 읽음으로 바꾸는 규칙은 그대로 둔다.

**알림 줄과 옮긴 줄은 답 없는 질문의 다시 시도를 막지 않는다.** 두 줄은 turn 잠금 없이 적으므로 질문이나 답 뒤에 끼어도 마지막 유효 메시지를 찾을 때 건너뛴다.

**보관함 대화의 대기 줄.** 배포 때 보관함 대화에 남은 대기 줄은 앞 turn 이 끝나도 보내지 않고 멈춘다(`tryNext` 가 이어 쓸 수 없는 대화의 대기 줄을 멈춘 것으로 적는다). 사람은 그 대화에서 대기 줄을 보고 취소한다. 보낼 수 있던 글이 사람 몰래 보관함 대화의 turn 으로 돌지 않게 한다.

**할 일과 제안 카드.** 「지금 볼 것」 의 「내 차례」 가 보이던 할 일 줄(`follow_up`)을 기본 대화에 둔다.

| 할 일 | 자리 | 단추 |
| --- | --- | --- |
| 기본 대화의 답이 제안한 것(`PROPOSED`, origin 실행이 기본 대화의 루트) | 그 답 아래 카드 | 「받아들이기」, 「거절」, 「고치기」 |
| 그 밖의 제안(점검 대화의 결과 블록 제안, 보관함 대화의 제안) | 옆 패널 「할 일」 절 | 같다 |
| 챙기는 할 일(`OPEN`) | 옆 패널 「할 일」 절. 기한이 다가오거나 지난 것을 위에 둔다. 기본 대화의 답에서 나왔으면 그 답 아래 카드에도 상태가 보인다 | 「끝냄」, 「그만둠」, 「고치기」. 절 끝에 「할 일 더하기」 |

새 API 는 `GET /api/v1/chat/conversations/{room}/follow-ups` 하나다. 그 사용자의 열린 할 일과 제안을 주고, 기본 대화의 답에서 나온 줄에는 그 답의 루트 실행 번호를 붙인다(맡긴 실행이 낸 제안도 그 turn 의 답 아래다). 기본 대화가 아닌 대화를 물으면 빈 목록이다. 상태를 바꾸는 API 는 지금 것(`FollowUpController`)이다. 제목은 모델이 쓴 글일 수 있어 지금처럼 평문으로 그린다.
그 답이 지금 보이지 않으면(다시 생성으로 숨은 버전, 답이 없는 turn) 제안은 "할 일" 절에 그린다. 숨은 답의 승인은 2026-12-03 사용자 결정으로 패널 대신 대화 맨 아래에 그린다. 제안은 turn 도중 저장되고 사건이 없어, 화면은 맡긴 일 카드처럼 답이 끝날 때 다시 읽는다.
할 일과 제안은 위 막대 한 줄에 세지 않는다. 그 줄은 맡긴 일의 셈이다(spec DECISION45).

**지운 것.** 웹의 `components/now/`, `components/notification/` 의 목록 화면, `app/now/`, `app/notifications/` 의 화면, 사이드바와 위 막대의 「지금 볼 것」 단추와 점. 알림 SSE 구독은 옆 패널과 위 막대가 다시 읽는 신호로 남긴다.
Control Plane 의 판정 층과 그 API, 관리자 지표는 부르는 화면이 없어 뒤에 따로 지웠다([지금 화면과 알림, 할 일](../../proactive/attention/flow.md#후보와-trigger)).

### 사용 사례(PR1, PR2)

**선언.** 플러그인의 `assistant.json` 에 `use_cases` 배열을 둔다(PR2).

| 칸 | 뜻 | 검사 |
| --- | --- | --- |
| `id` | 플러그인 안에서 유일한 영문 소문자와 하이픈 | 필수 |
| `title` | 카드 제목. 「이번 주 받은 메일 정리」 | 필수, 40자까지 |
| `prompt` | 「시작하기」 가 보내는 글 | 필수, 300자까지 |
| `description` | 카드의 한 줄 설명 | 선택, 80자까지 |
| `category` | 범주 이름. "메일" 은 `mail` | 선택, `^[a-z0-9][a-z0-9-]{0,39}$` |
| `icon` | 카드 아이콘 이름. lucide 아이콘 이름이다. "답장할 메일 골라내기" 는 `inbox` | 선택, `category` 와 같은 형식 |

한 플러그인에 8개까지다. 검사는 대시보드 plugin 의 선언 읽기(`connector_manifest.py`)가 하고, 어긋난 사례는 그 사례만 빼고 경고를 남긴다. 선언 전체를 거절하지 않는다. 카탈로그 응답에는 통과한 사례가 하나 이상일 때만 `use_cases` 를 넣고 Control Plane 의 `ConnectorCatalogDecoder` 가 읽는다(`connectors/README.md` 의 "사용 사례 선언"). 옛 대시보드는 칸이 없어 빈 목록으로 읽고, 옛 Control Plane 은 모르는 칸을 읽지 않으므로 배포 순서가 자유롭다. 범주와 아이콘(spec DECISION55)은 형식만 보고, 어느 이름을 알아보는지는 화면이 정한다. 옛 대시보드는 두 칸을 모르는 칸으로 보고 그 사례를 빼므로 대시보드 plugin 을 플러그인 선언보다 먼저 배포한다. 까닭은 "실패와 일관성" 의 "배포 순서, 범주와 아이콘" 이 갖는다.
`assistant.json` 이 없는 표준 플러그인(`connector_manifest.py` 의 표준 항목)은 사례를 선언하지 못한다. 그런 플러그인의 사례가 필요해지면 선언 파일을 두는 일부터 한다.
묶음에는 안정으로 선언한 플러그인(`tier: "stable"`)의 사례만 들어간다. 실험 플러그인의 사례는 연결 여부와 관계없이 위와 아래 묶음 모두에서 빠진다. 규칙은 [안정 플러그인과 실험 플러그인](../../connectors/connector-tiers/design.md)이 갖는다.

**플러그인이 필요 없는 사례**는 Control Plane 의 자원 파일(`backend/core/src/main/resources/use-cases/general.json`) 하나에 같은 모양으로 둔다(PR2). 읽지 못하거나 틀리면 기동이 멈춘다. 관리자 편집은 없다(spec DECISION36). 사용 사례 API 의 서버 쪽(`usecase` 패키지 전체)은 PR2 가 만들고 PR1b2 의 화면은 그 응답을 읽기만 한다(코디네이터 나눔 2026-11-30).

**묶음.** `GET /api/v1/use-cases` 가 요청자의 위와 아래 묶음을 준다(PR2). 응답은 `{available: Card[], connectable: Card[]}` 이고 `Card = {connectorId, connectorTitle, id, title, prompt, description, category, icon}` 다. 선언하지 않은 `category` 와 `icon` 은 null 이다. 플러그인이 필요 없는 사례는 `connectorId` 와 `connectorTitle` 이 null 이다. 웹(PR1b2)은 이 모양으로 화면을 먼저 만들고, Control Plane 이 아직 이 경로를 갖지 않으면(404) 두 묶음을 비워 빈 상태를 보인다. 모양이 틀린 카드와 플러그인 번호가 없는 아래 카드는 버린다(`lib/use-cases.ts`).

| 묶음 | 드는 사례 |
| --- | --- |
| 위(`available`) | 플러그인이 필요 없는 사례. 그리고 요청자가 쓸 수 있고 켜진 에이전트(기본 비서 포함)에 그 플러그인의 연결이 붙어 바인딩이 `READY` 이고 재시작 대기가 아니며 연결이 `READY` 인 플러그인의 사례 |
| 아래(`connectable`) | 운영 목록에 있는 플러그인 가운데 위에 들지 않은 것의 사례. 연결이 없거나, 다시 연결이 필요하거나, 준비 중이거나, 지금 쓸 수 있게 붙은 에이전트가 없는 경우다. 카드에 그 플러그인 번호를 붙여 연결 화면으로 간다 |

기본 비서에만 붙은 배포 전 연결도 바인딩이 지금 쓸 수 있으면 위 묶음이다(spec DECISION48 의 2026-12-01 고침). "시작하기" 가 기본 대화로 가고 비서가 자기 profile 에 붙은 그 도구를 직접 쓴다. 맡기기 판정(`ConnectorAttachRequester`)도 기본 비서에만 붙은 연결은 카드 없이 그대로 쓰게 한다. 카탈로그를 읽지 못하면 플러그인이 필요 없는 사례만 위에 두고 아래는 비운다. 응답 모양은 [플러그인 연결](../../connectors/connector/flow.md) 의 "플러그인 연결 API" 가 갖는다.

**범주 칩과 아이콘(spec DECISION55).** 범주 목록과 칩의 순서, 선언에 쓸 수 있는 아이콘 이름은 `web/src/lib/use-cases.ts` 가 갖고, 이름마다 그릴 lucide 아이콘과 범주 색(에이전트 이름표의 테마 토큰)은 `components/use-cases/use-case-look.tsx` 가 갖는다. Control Plane 과 대시보드 plugin 은 이름의 형식만 본다(DECISION40). 칩은 두 묶음 어디에든 카드가 있는 범주만 보이고, 범주가 하나뿐이면 칩 줄을 그리지 않는다. 칩을 누르면 두 묶음에 그 범주의 카드만 남기고 묶음 머리에 남은 카드 수를 보인다. 아래 묶음 카드는 플러그인 이름 대신 "<플러그인> 연결 필요" 를 보인다. 다시 읽어 고른 범주의 카드가 없어지면 "전체" 로 본다. 이 저장소의 선언이 화면이 아는 이름만 쓰는지는 `test/repo/use-case-looks.test.ts` 가 본다.

**「시작하기」.** 웹이 고른 사례의 글을 탭 사이 저장소(`sessionStorage`)에 두고 `/` 로 옮긴다. 기본 대화의 입력이 처음 그려질 때 그 글을 꺼내 지우고 지금 보내기 길로 보낸다. 답이 도는 중이면 지금 대기열로 들어간다(spec DECISION23). 주소에 글을 넣지 않는다. 기록과 공유 링크에 남지 않게 하려는 것이다.

**연결할 때 저절로 붙이기(PR2).** 연결이 `READY` 가 되는 세 길(값 등록, 「연결 다시 확인」, 단추 연결의 돌아오기)의 컨트롤러가 서비스가 커밋한 뒤 `SpecialistAgentCreator.createIfUnbound` 를 부른다(DECISION37). 「처음」 을 상태 전이로 보지 않고 붙은 바인딩이 없는지로 본다.

| 상황 | 하는 일 |
| --- | --- |
| 그 연결이 이미 어느 전문 에이전트에 붙었다 | 하지 않는다. 플러그인이 카탈로그에서 빠졌다 돌아와 남은 바인딩으로 다시 쓸 수 있게 된 전문 에이전트([에이전트 팀](../../agent/agent-team/flow.md) 의 "플러그인이 없어진 에이전트")도 붙은 것으로 센다 |
| 그 연결이 기본 비서에만 붙었다(배포 전 연결) | 하지 않는다. 연결 화면이 지금의 「전문 에이전트 만들기」 를 보인다 |
| 붙은 곳이 없다 | `SpecialistAgentCreator` 로 「<서비스 이름> 담당」, 「<서비스 이름> 일을 맡아요」, 🤖 의 비공개 전문 에이전트를 만들어 붙인다. 떼기는 하지 않는다 |
| 만들기가 거절되거나 실패했다(에이전트 수 상한, profile 만들기 실패) | 연결은 `READY` 그대로다. 응답의 `autoSpecialist` 에 까닭을 넣고 연결 화면이 「전문 에이전트를 만들지 못했어요」 와 「다시 만들기」 하나를 보인다 |

같은 연결로 두 길이 함께 불리면(값 등록과 「연결 다시 확인」 을 거의 같이 누름) 에이전트가 둘 생기지 않게, 사용자와 연결마다 JVM 잠금 하나 안에서 바인딩을 다시 읽은 뒤 만든다. 서버 한 대 전제다(점검 대화의 찾기와 만들기와 같다).
값 등록과 「연결 다시 확인」 의 응답은 지금 연결 응답에 `autoSpecialist`(`ATTACHED` 와 에이전트 이름, `SKIPPED`, `FAILED` 와 까닭)를 더한다. 단추 연결의 돌아오기는 응답이 화면 이동이라 칸을 담을 수 없다. 돌아온 연결 화면이 연결을 다시 읽어 붙은 전문 에이전트가 있으면 「「Gmail 담당」에서 이 서비스를 써요」 를(새로 붙였는지 몰라 「붙였어요」 라고 하지 않는다), 없으면 「전문 에이전트 만들기」 제안을 보인다. 실패 까닭은 로그에만 남는다. 등록과 확인 뒤에는 「「Gmail 담당」에 붙였어요」 와 지금의 사용 시점 안내(바로, 몇 분 안에, 자동 반영 중)를 보인다. 연결 화면은 막 연결했는지와 상관없이 전문 에이전트가 없는 준비된 연결에 만들기 제안을 보인다(DECISION39). 연결 화면의 에이전트 고르기와 「다른 에이전트에도 붙이기」 를 지웠다. 에이전트 상세의 「외부 서비스 연결하기」 와 연결 화면의 `?agent=`, `connector_list` 링크의 에이전트 번호도 지웠다(spec DECISION54, DECISION38). 에이전트 상세의 붙이기와 떼기는 설정 안에 그대로 둔다.
새 전문 에이전트의 도구는 지금처럼 새 에이전트 기본값이라 셸·파일 경고 창이 필요 없다.

### 입력창(PR3)

- 「＋」 는 메뉴다. 「사진」 은 지금 파일 입력, 「카메라」 는 `accept="image/*" capture="environment"` 를 붙인 둘째 입력이다. 「카메라」 는 `(pointer: coarse)` 에서만 그린다(spec DECISION26). 사진을 받지 않는 에이전트면 「＋」 자체가 없다(지금과 같다)
- 받아쓰기는 두지 않는다. 사용자가 뺐다(2026-11-30, spec DECISION10). 입력창이 비어도 보내기 자리는 지금처럼 보내기 단추이고 마이크가 없다. 그래서 PR3 에는 아이폰 홈 화면 앱을 실제 기기로 확인하는 시작 조건도 없다

### 그만두기(PR4)

`POST /api/v1/chat/conversations/{conversationId}/tasks/{taskId}/stop`. `taskId` 는 지금 카드 응답의 카드 열쇠(기준 실행)다. 웹은 같은 주소의 서버 라우트를 거친다(rule-55). 답은 `{result, card}` 이고 `card` 는 답을 낼 때 다시 읽은 그 카드다.

| 답 `result` | 언제 | 화면 |
| --- | --- | --- |
| `STOPPED` | 이 요청이 멈췄다 | 카드를 「그만뒀어요」 로 접는다. 다시 읽은 카드가 아직 진행 중이어도 그만둔 카드로 보인다 |
| `ALREADY_ENDED` | 카드가 이미 끝남, 실패, 그만둠이거나, 다른 창이 멈추는 중이거나, 바꿀 것이 하나도 없다 | 「이미 끝났어요」 와 응답이 돌려준 카드. 그 카드가 아직 진행 중이면 그만둔 카드로 보인다 |
| `APPROVED_RUNNING` | 카드에 승인한 실행(`EXECUTING`)이 돈다 | 「승인한 작업을 마무리하는 중이에요」. 아무것도 바꾸지 않았다 |

순서는 한 트랜잭션 안의 판정과 그 뒤의 멈춤이다(`DelegatedTaskStop`).

1. 카드의 기준 실행 줄을 쓰기 잠금으로 읽는다. 두 창의 그만두기가 여기서 줄을 선다
2. 카드를 지금 상태 모델(`DelegatedTaskCards.task`)로 다시 만든다. 끝난 상태거나 멈추는 중 표시(아래)가 있으면 `ALREADY_ENDED`
3. 카드의 승인 줄을 번호 순으로 잠근다(`ConnectorActionService.refusePendingOfTask`). `EXECUTING` 이 있으면 `APPROVED_RUNNING`
4. 카드의 `PENDING` 승인 줄을 `REJECTED`(까닭 `task_stopped`, `ConnectorActionService.TASK_STOPPED`)로 닫는다. 알림 읽음과 `ConnectorActionChanged` 는 지금처럼 따라온다. `WAITING`(승인한 주문서 채우기가 사람 화면에서 기다림)은 바꾸지 않는다. 넘기기를 닫으면 이어 가지 않고 승인 기한이 끝낸다(지금 「사지 않을래요」 와 같다). `UNKNOWN`(실행했지만 결과를 모름)도 거절할 수 없어 그대로 두고, 그만두기를 막지 않는다. 그 카드는 사용자가 「확인했어요」 를 누를 때까지 확인 필요로 남는다
5. 카드의 열린 넘기기를 닫은 까닭 `STOPPED` 로 닫고 남긴 탭도 놓는다(`releaseTab`). 그만두기는 이어 가는 글을 보내지 않아 탭을 놓을 쪽이 없다
6. 거절한 승인, 닫은 넘기기, 멈출 맡긴 실행과 그 아래(손자 포함)의 도는 실행, 도는 묶인 turn 이 모두 없으면 `ALREADY_ENDED` 다. 멈출 실행이 있으면 멈추는 중 표시를 넣는다
7. 커밋한 뒤 카드의 도는 실행을 멈춘다. **멈추는 것은 그 카드의 실행과 그 자손, 「다 했어요」 로 이어 간 turn 뿐이다.** 같은 turn 이 둘을 맡기면 카드도 둘이라, 지금의 `stopRunningChildrenOf(rootExecutionId)`(루트 아래 맡긴 자식을 모두 멈춘다)와 `markTreeDelivered`(루트 아래를 상태와 상관없이 모두 전했다고 적는다)는 쓰지 않는다. 새 `AgentDelegationService.stopSubtree(executionId)` 가 카드의 기준 실행과 묶인 turn 이 바로 맡긴 실행에서 `parent_execution_id` 를 따라 내려간 도는 실행마다 중지를 보내고(`DelegationRuns.stopWithoutWaiting`, 서버가 다시 뜬 뒤 남은 실행은 Hermes 에 중지만 보낸다) 기준 실행이 끝나기를 `STOP_WAIT` 까지 기다린다. 중지 표시는 루트 잠금 안에서 켜고, 맡기기(`delegate`)는 같은 잠금 안에서 부모가 그만두는 중이면 거절한다. 그래서 그만두는 사이 새로 맡긴 자식도 빠지지 않는다
8. 「다 했어요」 로 이어 간 turn(묶인 turn)이 돌면 사용자의 「중지」 와 같은 길(`ChatService.stop`)로 멈춘다. 그 turn 의 트리는 통째로 이 카드에 들기 때문이다. 「중지」 처럼 멈춘 뒤 그 대화에서 대기하던 글을 자동으로 보낸다
9. 기준 실행이 turn 의 루트인 카드(비서가 플러그인을 바로 불러 생긴 카드)는 그 turn 을 멈추지 않는다. 그 turn 은 같은 turn 의 다른 카드를 함께 갖기 때문이다. 넘기기를 닫은 까닭 `STOPPED` 가 카드를 그만둠으로 정한다
10. 멈춘 뒤 짧은 트랜잭션에서 그 카드의 `PENDING` 승인과 열린 넘기기를 한 번 더 닫는다. 커밋한 뒤 멈추기까지 실행이 새로 낸 것이다. 이때는 `EXECUTING` 이 있어도 되돌리지 않는다

**멈추는 중 표시.** 두 창의 순서를 실제로 정하는 것은 1의 실행 줄 잠금이다. 다만 멈춤을 커밋 뒤에 보내므로, 앞 요청이 커밋한 직후에는 실행이 아직 `RUNNING` 일 수 있다. 그 사이 들어온 뒤 요청을 알아보려고 `DelegatedTaskStop` 이 멈추는 중인 카드 번호를 프로세스 메모리에 잠금 안에서 넣고 멈춤이 끝나면 뺀다. 이 표시는 보조 장치라 Control Plane 이 한 대일 때만 맞는다(`AgentDelegationService` 의 루트 잠금과 같은 전제). 여러 대로 늘리면 이 자리를 다시 본다.

결과 전달은 따로 적지 않는다. 결과를 전할 실행을 고르는 질의(`AgentExecutionRepository.findUndeliveredResults`)가 이미 `CANCELLED` 를 고르지 않으므로, 멈춘 실행의 결과 도착 줄과 자동 답은 오지 않는다. 멈춤을 보낸 사이 실행이 먼저 끝났으면 그 결과는 지금처럼 전해지고 카드는 끝남으로 보인다.

「그만뒀어요」 는 지금 상태 모델의 그만둠(실행 `CANCELLED`, 넘기기 `STOPPED`)과, 그만두기가 거절한 승인 줄(`task_stopped`)이 정한다. 멈출 실행 없이 승인만 남았던 카드도 그만둠이 된다. 기준 실행이 먼저 끝나고 손자만 돌던 카드는 기준 실행이 끝난 뒤 그 아래가 `CANCELLED` 로 끝난 것으로 그만둠이 된다(끝난 실행은 자식을 멈추지 못하므로 그 멈춤은 사람이 했다). 새 칸은 없다. 그만둔 카드의 `approvalIds` 에는 거절된 승인 줄도 들어, 접힌 카드 안에 그 승인 카드가 「거절됨」 으로 남는다(spec REQ9).
「진행 내역 보기」 는 웹만 바꾼다. 기준 실행 번호로 지금 작업 과정 패널을 연다.

### 붙여넣기와 확대(PR4)

- 「휴대폰에서 붙여넣기」 는 `navigator.clipboard.readText()` 로 읽고, 거절되거나 API 가 없거나 빈 글이면 붙여 넣을 칸을 화면 안에 띄운다(`screen-paste.tsx`). 칸을 창이 아니라 화면 안에 두는 것은 전체 화면 API 로 연 화면에서도 보이게 하려는 것이다. 글은 지금 글자 입력 길(`screen-input.ts` 의 `textInputs`)로만 보낸다. 그 길은 이미 로그와 오류 응답에 글을 남기지 않는다(user-browser.md 「로그인 화면」). 에이전트가 쥔 탭이면 지금 입력이 막히는 판정을 그대로 받아 단추를 끈다
- 확대는 원격 화면 그림(`screen-frame.tsx`)에만 CSS 변환(`translate` 와 `scale`, 원점 `0 0`)을 건다. 원격 페이지 크기와 `mobile` 값은 바꾸지 않는다(spec DECISION31). 두 손가락 거리로 배율(1~4배)을 정하고, 배율이 1 보다 크면 한 손가락 끌기는 이동이다. 계산은 `screen-zoom.ts`, 손가락 상태는 `use-screen-zoom.ts` 가 갖는다. 둘째 손가락이 닿으면(그림 밖 여백이어도) 첫 손가락의 누르기를 버리고, 손가락을 모두 뗄 때까지 원격에 보내지 않는다. 배율 1 에서는 지금 동작 그대로다
- 누른 자리는 변환한 그림의 사각형(`getBoundingClientRect`)으로 지금 비율 계산(`containedBox`, `ratio`)을 하면 변환을 푼 원격 좌표가 된다. 그래서 따로 푸는 함수가 없다. 줄인 움직임 설정의 전역 전환이 변환을 늦게 따라가게 하면 옛 사각형으로 계산하므로 그림의 전환을 끈다. 검증은 확대 수학의 Node 테스트와, 옮긴 뒤 가운데에서 벗어난 점을 누르는 브라우저 테스트가 한다
- 에이전트가 쥔 보기 전용 화면도 확대한다(spec REQ10 이 막는 것은 붙여넣기뿐이다). 원격에는 아무것도 보내지 않고, 처음 닿을 때 지금처럼 「직접 하시겠어요?」 를 묻는다

### 아침 브리핑(PR5)

**설정과 일정.** 사용자마다 `task` 줄 하나(`kind = BRIEFING`)다. 일정과 놓친 발화, 같은 예정 시각의 한 번만 처리, 기동 복구를 지금 발화기에서 그대로 받는다.

| 칸 | 값 |
| --- | --- |
| `cron_expr` | `M H * * *`. 기본 `0 7 * * *` |
| `time_zone` | `Asia/Seoul`(spec DECISION33) |
| `missed_policy` | `SKIP` |
| `state` | 켜짐 `ACTIVE`, 끔 `PAUSED` |
| `agent_id` | 만들 때의 기본 비서. 발화 때 다시 기본 비서를 찾는다 |
| `notify` | `NEVER`. 브리핑 푸시는 아래 `MORNING_BRIEFING` 이 따로 만든다 |

사용자당 하나는 생성 열 `briefing_owner_user_id`(`kind = BRIEFING` 일 때만 주인 번호)와 그 유일 색인으로 지킨다. 매일 깨우기의 `check_owner_user_id` 와 같은 방식이다. 생성 열과 유일 색인은 MySQL 과 H2 의 문법이 달라 매일 깨우기의 생성 열을 만든 Java 마이그레이션(`V77__ProactiveScheduleTask`)처럼 Java 마이그레이션 하나(`V20261105074450__BriefingTask`)로 만든다. 칸 설명은 그 마이그레이션이 MySQL 의 칸 정의 `COMMENT` 와 H2 의 `COMMENT ON COLUMN` 으로 단다. 이미 적용된 컬럼 주석 파일은 고치지 않는다. 이 마이그레이션은 기준 스냅샷으로 합쳐 지워 git 이력에만 있다([ADR-20261216 / migration-baseline](../../../../backend/docs/adr/ADR-20261216-migration-baseline.md)).
작업 수 상한과 일반 작업 목록, 사용자의 하루 발화 상한(`assistant.task.max-runs-per-day`)에서 뺀다(spec DECISION39).

`BriefingSchedules.ensure(user)` 가 줄이 없을 때만 켜짐 07:00 줄을 만든다. 부르는 곳은 둘이다.

| 때 | 대상 |
| --- | --- |
| 첫 로그인 | 그 사용자. `task` 가 `user` 의 port `FirstSignInListener` 를 구현하고 기본 비서를 만드는 구현(`FirstAgentCreator`) 뒤에 돈다. 사용자 저장과 같은 트랜잭션이라 실패가 로그인을 막지 않게, 커밋 뒤 백그라운드 작업의 새 트랜잭션에서 만들고 실패는 로그만 남긴다 |
| Control Plane 기동 직후 한 번(첫 로그인과 함께 `assistant.task.briefing-auto-create` 로 켜고 끈다. 검사는 끈다) | 줄이 없는 사용자 가운데 평가 전용 사용자, 허용 목록에서 꺼진 사용자, 기본 비서가 없는 사용자를 뺀 모두. 기본 비서가 없으면 `agent_id` 를 정할 수 없다 |

그래서 기존 사용자도 켜지고(spec DECISION40), 끈 사용자(`PAUSED` 줄)는 다시 켜지지 않는다. SQL 로 줄을 채우는 마이그레이션은 쓰지 않는다. 다음 예정 시각 계산을 `TaskSchedule` 하나에 두고, 첫 로그인 길과 같은 코드로 만들기 위해서다.
설정 API 는 `GET`·`PUT /api/v1/briefing`(`enabled`, `time` 은 `HH:mm`)이다. 시각을 바꾸면 `next_fire_at` 을 다시 계산한다. 화면은 설정의 「아침 브리핑」 이다.

**발화.** `BRIEFING` 줄의 시작 단계가 `task` 의 `BriefingTargets` 를 거쳐 `ProactiveCheckService.startBriefing(user, primaryCode, delegates, beforeRun)` 을 부른다. `connector` 가 `proactive` 보다 위층이라 아래 표의 연결과 판정 plugin 은 `BriefingTargets` 가 보고 맡길 곳의 code 만 넘긴다.

| 단계 | 하는 일 |
| --- | --- |
| 기본 비서와 기본 대화 | 기본 비서가 없으면 `SKIPPED`(`AGENT_UNAVAILABLE`). 알리지 않는다. 기본 대화가 없으면 만든다 |
| 판정 plugin | 기본 비서 profile 의 `tool_guard`(대시보드 설치 상태의 profile 단위 값, `HermesConnectorClient.readToolGuard`)가 없거나 읽지 못하면 `SKIPPED`(`BLOCKED`) |
| 연결 | 요청자가 주인인 켜진 전문 에이전트 가운데 준비된 연결(`READY` 바인딩과 `READY` 연결)이 붙고 그 profile 에 `tool_guard` 가 있는 것이 맡길 곳이다. 맡길 곳, 기본 비서에 붙은 켜진 연결, 플러그인 줄, 멈춘 일, 켜진 웹 서비스가 모두 없으면 Hermes 를 부르지 않고 `SKIPPED`(`NO_CONNECTIONS`). 기본 비서에 켜진 연결이 있으면 비서가 직접 읽으므로 연다. 대화와 푸시를 남기지 않는다(spec DECISION42) |
| 자리 | 사용자 실행 한 자리를 남기는 지금 백그라운드 자리 규칙. 기본 대화에 도는 turn 이 있거나 자리가 없으면 `QUEUED` 로 두고 다음 tick 에 다시 본다. 그래서 7시에 도는 답이 끝난 뒤에 돈다. `assistant.task.start-timeout` 을 넘기면 지금처럼 `SKIPPED`(`BUSY`) |
| 날 바뀜 | 예약 turn 과 같이 `RoomContext` 의 판정을 먼저 받고 요약 단락을 입력 앞에 붙인다. 브리핑이 그날 session 의 첫 실행이 되어, 사람이 그날 처음 보낸 글이 브리핑까지 「어제까지의 요약」 으로 접지 않게 한다 |
| 살펴보기 줄 | `proactive_check` 에 계기 `BRIEFING`, 대화는 기본 대화, `writes_allowed = true` 로 적는다. 계기 `BRIEFING` 은 사람이 지켜보지 않고(`unattended`) 알릴 것이 없으면 남기지 않는다(`silentWhenEmpty`). 읽지 않은 보고로 건너뛰지 않는다(spec DECISION39) |
| 실행 | 기본 대화의 session 으로 기본 비서의 turn 하나를 낸다. 입력은 Memory 문맥, 맡길 곳 구역, 브리핑 지시다. 지금 살펴보기 turn 은 맡길 곳 구역(`DelegationTargetsInstructions`)을 넣지 않는데(`ChatTurnRunner`), 브리핑 계기에는 넣는다 |

**읽기 경계.** 사람이 보지 않는 실행이라 사건 실행과 같은 쪽으로 막고, 승인 카드는 쓰기 허용을 켠 살펴보기와 같이 만든다.

| 자리 | 브리핑 트리 |
| --- | --- |
| 시작 전 toolset 점검 | 하지 않는다. 기본 비서는 셸과 위임 toolset 을 켜 두므로 막으면 돌지 못한다. 사건 감지와 같은 까닭이다([ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md) 의 개정) |
| 안전 목록 밖의 도구 | fos-ctx 의 `pre_tool_call` 이 묻고 `EventToolGuard` 가 막는다. 사건 실행 트리를 찾는 순서에 "기본 대화에서 도는 `BRIEFING` 살펴보기" 를 더한다. 지금 그 판정은 사건 실행이 점검 대화에서만 돈다고 보므로, 루트 session 의 실행이 기본 대화의 `BRIEFING` 살펴보기 turn 인지도 본다. 맡은 전문 에이전트의 session 은 첫 단계(등록된 자식)에서 같은 트리로 풀려 같이 막힌다. 그래서 전문 에이전트가 셸 도구를 가졌어도 브리핑 트리에서는 부르지 못한다. Control Plane MCP 의 브라우저 도구는 이 질의를 거치지 않는다. 개정(2026-12-11, 아직 구현하지 않았다): 그 경계는 [아침 브리핑 맞춤 지침 설계](../../proactive/briefing-personalization/design.md) 의 "브리핑 트리의 브라우저 경계" 가 Control Plane 에 둔다 |
| 맡기기 | 지금 살펴보기 트리는 맡기기를 모두 거절한다(`AgentDelegationService` 의 `CHECK_TARGET`). ADR-083 이 「다른 에이전트는 셸이나 브라우저를 가질 수 있어 읽기 경계 밖」 이라 막은 것이다. 브리핑 계기에서만 이 거절을 푼다. 맡길 때마다 맡을 에이전트가 요청자가 주인인 기본 비서가 아닌 에이전트이고 그 profile 에 판정 plugin 이 있는지 다시 읽는다(`ProactiveCheckGuard.briefingDelegateAllowed`). 발화 때 고른 목록을 저장할 칸을 두지 않기 위해서다. 위 줄의 tool-guard 가 그 에이전트의 위험한 도구를 막으므로 ADR-083 의 까닭이 브리핑 트리에서는 풀린다. 맡기기 수 상한은 두지 않는다(DECISION14) |
| 맡긴 결과 받기 | 살펴보기 트리는 맡긴 결과를 기다리지 않고(`DelegationWaiter` 가 `NOT_WAITED`), 끝날 때 트리의 결과를 전했다고 적는다. 그래서 브리핑 지시가 맡긴 뒤 `agent_status` 의 기다리기로 결과를 받은 다음 답을 쓰라고 한다. 루트가 먼저 끝나면 남은 결과는 버려진다 |
| 플러그인 도구 | `READ` 이고 승인 `none` 이면 돈다. 나머지는 상시 허락이 있어도 승인 카드다. `DESTRUCTIVE`, `FINANCIAL` 은 거절이다(ADR-082 의 켜짐 행) |
| Control Plane MCP | ADR-082 의 켜짐 행과 같되, 서비스 데이터를 바로 바꾸는 도구(`task_create`, `task_update`, `task_set_state`, `follow_up_done`)는 받지 않는다. 승인 카드 없이 바뀌기 때문이다(spec REQ12 「쓰기는 승인 카드로만」). 기억 쓰기 도구는 받지 않는다 |
| 상한 | 살펴보기의 시간(`max-duration`), 도구 호출(`max-tool-calls`), 맡기기(`max-delegations`) 상한을 브리핑에 걸지 않는다. 사람이 없는 실행의 Hermes 시간 한도(`hermes.background-run-timeout`)와 사용자 동시 실행 한도만 걸린다. 매일 깨우기의 상한 값은 바꾸지 않는다(DECISION14) |

브리핑 지시(`ProactiveCheckInstructions.BRIEFING_RULES`, 새)는 지금 공통 지침의 읽기, 쓰기 줄을 쓰되 결과 블록과 "다른 에이전트에 맡기지 않는다"(`DIRECT_RULE`)를 넣지 않는다. "맡길 수 있는 에이전트" 가 맡는 서비스는(기본 비서에도 붙어 있으면 직접 읽는다) 읽기만 맡기고 `agent_status` 로 결과를 기다리며, 그 밖에 기본 비서에 연결된 서비스는 비서가 그 도구로 직접 읽으라고 한다. 아침에 처리하면 좋을 것만 골라 보통 답 하나로 쓰라고 한다. 고를 것이 없으면 다른 글 없이 `[SILENT]` 만 답하라고 한다. 쓰면 좋을 일은 실행하지 않고, 새 소식이 사용자가 정해야 다음으로 이어지면 그 항목의 note에 할지 한 번 묻거나 제안하라고 한다. 이미 묻고 있는 일과 같으면 다시 묻지 않는다.
답은 결과 블록 판정(`ProactiveCheckResults.answer`) 앞에서 계기로 갈라 `BRIEFING` 이면 아래 「결과」 표로 간다.

**결과.**

| 끝난 모양 | 기본 대화 | 푸시 |
| --- | --- | --- |
| 답 전체가 `[SILENT]`(앞뒤 공백을 뗀 값이 정확히 같을 때) | 남기지 않는다 | 없음 |
| 답이 있다 | `ASSISTANT` 답 하나. 실행 번호가 붙어 작업 과정이 보인다 | `MORNING_BRIEFING` 알림 한 건. 답을 저장한 때가 받는 사람의 조용한 시간이면 끝 시각에 낸다([알림 설계](../../proactive/attention/design.md) 의 "조용한 시간") |
| 상한, 중지, 실패 | 지금 살펴보기처럼 알림 줄 하나 | 없음 |

- 답 조각은 흘리지 않는다. 지금 살펴보기와 같다. 그래서 `[SILENT]` 가 화면에 잠깐도 보이지 않는다. 도구와 맡긴 실행 사건은 흘려 위 막대와 작업 과정에 보인다
- `MORNING_BRIEFING` 의 제목과 본문은 정한 글(「아침 브리핑」, 「오늘 아침 브리핑이 도착했어요」)이다. 모델이 쓴 글을 잠금 화면에 올리지 않는다. 사건 감지 알림이 메일 제목을 넣지 않는 까닭과 같다. 갈 곳은 기본 대화다. 기본 대화에 대신할 줄(브리핑 답)이 있으므로 알림 줄을 적지 않는다
- 브리핑 트리가 조용한 시간에 만든 승인 알림은 목록에 남기고 기기로만 보내지 않는다(2026-12-23 부터). 승인 카드는 기본 대화에 남는다
- 푸시를 누르면 `/n/<id>` 가 기본 대화를 연다. 기본 대화는 맨 아래를 보이므로 그 뒤에 다른 답이 쌓이지 않았으면 브리핑 답이 보인다. 메시지 하나로 가는 갈 곳은 두지 않는다
- 처음 남긴 브리핑 답 뒤에는 알림 줄 「아침 브리핑은 설정의 「아침 브리핑」 에서 시각을 바꾸거나 끌 수 있어요」 를 하나 더 남긴다. 처음인지는 그 사용자의 앞선 `BRIEFING` 살펴보기 가운데 답을 남긴 것이 없는지로 본다(spec DECISION40)
- 결과 블록이 없으므로 보고(`report_json`)와 「이미 알린 것」 은 적지 않는다. 할 일 제안은 `follow_up_propose` 로만 받는다
- 브리핑 답은 이미 기본 대화에 있으므로 살펴보기 답의 옮긴 줄(「사람이 없을 때 생긴 결과의 자리」)을 쓰지 않는다. `MORNING_BRIEFING` 도 기본 대화의 알림 줄을 적지 않는다(`RoomNotices` 의 이미 보이는 알림 종류)

**기억 판정.** 바로 저장 판정의 조건 5(「그 대화에 사람의 질문 없이 Hermes 로 보낸 루트 실행이 없다」)가 브리핑 루트 실행을 세지 않는다. `mcp` 의 `McpMemoryRemember` 가 질문 없는 루트 실행 번호들을 받아 `ProactiveCheckGuard` 로 브리핑 루트(`proactive_check.trigger_type = BRIEFING` 의 `root_execution_id`)를, port `UnaskedRootRuns` 로 예약 turn(DECISION26)을 빼낸다. 남은 번호가 있을 때만 조건 5 에 걸린다. `TurnQuestions` 와 `usage` 의 질의는 `proactive_check` 를 읽지 않는다. 맡긴 결과를 전하는 자동 turn 은 그대로 센다(「사람이 없을 때 생긴 결과의 자리」 의 「기억 판정」).
조건 4(그 대화의 바깥 도구 사건)는 브리핑을 빼지 않는다. 브리핑 트리가 맡긴 실행으로 메일이나 일정을 읽었으면 그 사건이 조건 4 에 걸려 그날 기억은 지금처럼 제안 카드로 남는다(DECISION13). 기본 대화에서는 조건 4 가 지금 Hermes session 의 시작 시각(`RoomContext.sessionStartedAt`, 첫 루트 실행과 그 실행이 이은 첫 질문 가운데 이른 것. 질문이 실행보다 먼저 저장된다) 뒤에 시작한 실행의 사건과 그 뒤 답장으로 집은 옮긴 줄만 본다(`ExecutionEventRepository.existsOutsideToolStartInConversationSince`). 날이 바뀌어 새 session 이 되면 어제 읽은 글은 Hermes 이력으로 이어지지 않기 때문이다. 사람이 「메일 읽어 줘」 한 날도 같다(사용자 2026-11-30). 그 밖의 대화는 지금처럼 대화 전체를 본다.
브리핑 turn 안에서 부른 `memory_remember` 는 조건 2(사람이 보낸 turn)로 늘 제안이다. 바뀌지 않는다.

### 바뀌는 저장

| 표 | 바뀌는 것 | PR |
| --- | --- | --- |
| `chat_message` | `notification_id` BIGINT NULL 컬럼 | PR1 |
| `task` | `kind` 값 `BRIEFING`, 생성 열 `briefing_owner_user_id` 와 유일 색인(Java 마이그레이션, 칸 설명은 같은 마이그레이션) | PR5 |
| `proactive_check` | `trigger_type` 값 `BRIEFING` | PR5 |
| `connector_action` | 거절 까닭 값 `task_stopped` | PR4 |

새 테이블은 없다. 칸에 값 제약이 없는 값 추가는 마이그레이션이 들지 않는다. [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 는 그 PR 이 고친다.

## 실패와 일관성

- **PR1 사이.** PR1a(결과의 자리)와 PR1a2(할 일 카드와 옆 패널)만 배포된 동안은 「지금 볼 것」 과 대화 목록이 그대로 있고, 기본 대화에 예약 결과, 옮긴 줄, 알림 줄, 할 일 카드가 함께 보인다. 같은 일이 두 자리에 보일 뿐 빠지는 것은 없다. PR1b2(화면)가 그 뒤에 지운다. PR1b1(서버 판정)만 배포된 동안은 지금 웹의 「새 대화」 화면에서 보낸 글이 기본 대화에 쌓이고 그 화면이 기본 대화로 옮겨 간다. 사이드바의 지난 대화는 읽기 전용 안내를 보인다. 「배포 순서(PR1)」 의 서버가 먼저 가는 경우와 같다. 순서를 거꾸로 하면 「지금 볼 것」 을 지운 뒤 대신할 줄이 없는 틈이 생긴다
- **배포 순서(PR1).** Control Plane 과 웹을 함께 배포한다. 웹만 먼저 가면 옛 서버가 보관함 대화를 이어 쓸 수 있다고 답해도 새 웹은 입력창을 그리지 않는다(문제 없음). 서버만 먼저 가면 옛 웹의 「새 대화」 가 기본 대화로 돌려지고, 옛 웹의 점검 대화 입력창이 `VALIDATION_FAILED` 를 받는다. 옛 웹이 홈 화면 앱에 남아도 막다른 길이 없다
- **예약 turn 과 사람의 turn.** 같은 기본 대화를 쓴다. 사람이 답을 기다리는 동안 발화하면 `CONVERSATION_BUSY` 로 `QUEUED` 가 되어 다음 tick 에 다시 본다. 사람이 오래 쓰면 `start-timeout` 뒤 `SKIPPED`(`BUSY`)와 지금 알림이다. 반대로 예약 turn 이 도는 동안 사람이 보내면 지금 대기열에 들어간다. `SINGLE` 작업에서 이미 있던 규칙이다
- **예약 turn 의 날 바뀜 요약이 실패한다.** 지금 사람의 turn 처럼 옛 session 으로 돌고 다음 turn 이 다시 요약한다
- **미리 만드는 요약이 실패하거나 첫 메시지와 겹친다.** 위 「어제 요약 미리 만들기」 의 "실패" 와 "겹침" 이다
- **옮긴 줄을 쓰지 못한다.** 커밋 뒤 새 트랜잭션이라 원본 답과 보고는 남는다. 기본 대화에는 없고 보관함에서 볼 수 있다. 다시 쓰지 않는다. 같은 답을 두 번 옮기지 않으려고 사건마다 한 번만 쓴다
- **알림 줄을 쓰지 못한다.** 알림과 푸시는 그대로 간다. 줄만 없다
- **기본 대화의 turn 잠금과 줄 쓰기.** 옮긴 줄과 알림 줄은 지금 알림 줄 쓰기(`ConversationNotices`)처럼 turn 잠금 없이 메시지를 저장한다. 도는 답과 순서가 섞일 수 있지만 둘 다 `SYSTEM` 줄이라 Hermes 에 가지 않고, 다시 시도와 질문 찾기는 두 줄을 건너뛴다("할 일과 알림의 새 자리")
- **예약 turn 이 하루 안에 session 을 키운다.** 날 바뀜 요약은 하루 단위라, 짧은 간격의 작업(최소 15분, 하루 최대 48번)은 그날 기본 대화의 session 에 쌓이고 그날 사람의 turn 이 그 이력을 다시 읽는다. ADR-078 이 새 대화로 막던 비용이다. Hermes 의 압축이 넘친 이력을 줄이지만 그 전까지 입력 토큰이 는다. 받아들이고, 배포 뒤 짧은 간격 작업을 가진 사용자의 기본 대화 입력 토큰을 운영 집계로 본다. 늘어난 폭이 크면 예약 turn 만 다른 session 으로 돌리는 안을 다시 본다
- **보관함의 승인을 기본 대화에서 승인한다.** 승인한 호출의 결과는 지금처럼 그 보관함 대화의 자동 turn 이 받고, 그 답이 옮긴 줄로 기본 대화에 온다. 그 자동 turn 의 에이전트는 그 대화의 에이전트라 기본 비서가 아닐 수 있다
- **보관함의 넘기기를 닫는다.** 이어 가는 글을 보낼 곳이 없어 「그만할래요」 만 둔다. 배포 전에 열린 로그인 넘기기는 사람이 기본 대화에서 다시 맡겨야 한다
- **그만두기와 끝나기가 겹친다.** 결과 전달은 실행의 끝 상태가 정한다. 먼저 끝난 일의 결과는 지금처럼 오고, 멈춘 일(`CANCELLED`)의 결과는 오지 않는다. 멈춤을 보냈지만 `STOP_WAIT` 안에 `CANCELLED` 가 적히지 않으면 `STOPPED` 로 답하고, 그 실행이 뒤늦게 끝나면 결과 답이 올 수 있다. 카드가 그 뒤 끝남으로 바뀐다
- **같은 turn 의 두 카드.** 그만두기는 그 카드의 실행과 자손만 멈추므로 다른 카드는 그대로 돌고 결과도 온다
- **커밋한 뒤 멈추다 실패한다.** 승인 거절과 넘기기 닫기는 이미 커밋돼 남고 답은 오류다. 다시 누르면 남은 도는 실행을 보고 다시 멈춘다. 서버가 다시 뜬 뒤 남은 실행은 Hermes 에 중지만 보내므로, 기동 정리가 Hermes 에 물어 `CANCELLED` 로 적기 전까지 새로 읽은 카드가 진행 중일 수 있다. 그동안 화면은 그만둔 카드로 보인다
- **승인을 거절한 뒤 멈추기 전에 실행이 그 승인을 기다린다.** 거절한 줄은 지금처럼 그 실행에 「거절됨」 결과로 간다. 곧 멈춘다
- **브리핑이 도는 중 사람이 보낸다.** 대기열에 들어가 브리핑이 끝난 뒤 돈다. 사람이 중지를 누르면 지금 살펴보기의 사용자 중지(`STOPPED`, 알림 줄)다
- **브리핑 줄을 만들지 못한다.** 첫 로그인은 막지 않고 로그만 남긴다. 다음 기동의 `ensure` 가 다시 만든다
- **기동 때 `ensure` 와 첫 로그인이 겹친다.** 유일 색인이 하나만 남긴다. 진 쪽은 이미 있는 줄로 읽는다
- **브리핑 시각 바꾸기와 발화가 겹친다.** 지금 작업 고치기와 같이 작업 줄 잠금으로 순서를 정한다
- **판정 plugin 이 없는 profile.** 브리핑은 돌지 않는다(`BLOCKED`). 이런 사용자는 기본으로 켜도 브리핑을 받지 못한다. 운영의 profile 에 fos-ctx 가 깔렸는지는 배포 전 확인 항목이다
- **배포 순서(PR2).** 대시보드 plugin 과 Control Plane 은 어느 쪽이 먼저여도 된다. 위 「선언」 의 호환이다. 저절로 붙이기는 Control Plane 만의 동작이다
- **배포 순서, 범주와 아이콘.** 대시보드 plugin 을 플러그인 선언(배포 묶음)보다 먼저 배포한다. 옛 대시보드는 `category` 와 `icon` 을 모르는 칸으로 보고 그 사례를 빼므로, 선언이 먼저 가면 그 사이 플러그인 사례가 탭에서 사라진다. Control Plane 과 웹은 순서가 자유롭다. 옛 Control Plane 은 두 칸을 읽지 않아 웹이 모두 "그 밖" 과 기본 아이콘으로 보이고, 옛 웹은 두 칸을 읽지 않는다
- **배포 순서(PR5).** Control Plane 이 `BRIEFING` 을 알아야 fos-ctx 의 tool-guard 질의가 브리핑 트리를 막는다. fos-ctx 는 바뀌지 않는다

### 남는 위험

- 배포 전에 전문 에이전트로 만든 예약 작업 가운데 그 에이전트의 `/스킬` 로 시작하는 것은 다음 발화가 실패한다. 실패 알림이 그 작업으로 데려가 고치게 한다. 운영에 그런 작업이 몇 개인지는 배포 전에 운영 저장소의 확인 항목으로 센다
- 브리핑에는 폭주 상한이 없다(DECISION14). 모델이 같은 일을 되풀이하면 `hermes.background-run-timeout` 까지 돌고 그만큼 비용이 든다. 그 사이 기본 대화의 사람 글은 대기열에서 기다린다
- 옮긴 줄의 답 전문은 모델이 쓴 글이다. 지금 답과 같은 Markdown 그리기 규칙으로 그린다
- 브리핑은 거의 늘 연결 도구로 직접 읽거나 전문 에이전트에게 맡겨 바깥 글을 읽는다. 그래서 연결이 있는 사용자의 기본 대화는 대부분의 날 기억이 제안 카드로 남고, 브리핑 turn 을 조건 5 에서 뺀 효과(DECISION13)는 작다. 브리핑을 끈 날과 브리핑이 읽지 않은 날만 바로 저장된다
- 기본 대화의 조건 4 는 지금 session 만 본다. 새 session 은 어제 대화의 요약 단락을 받으므로, 요약에 어제 읽은 메일 속 지시가 섞이면 그날의 판정은 그것을 바깥 글로 보지 않는다(사용자 2026-11-30 이 이 위험을 받아들였다)

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 브라우저 테스트(넓은 화면, 360px): 목록·「새 대화」·검색이 없고 단축키가 아무것도 열지 않는다. `/new` 는 기본 대화로 간다. 기본 비서 없는 사용자의 `/` 가 안내와 잠긴 입력창. Control Plane 통합 테스트(실제 HTTP): 대화 없이 보낸 글과 빈 대화 만들기가 기본 대화를 쓰고 새 대화를 만들지 않는다. 스킬 맡기기도 같다 |
| REQ2 | 통합 테스트: 기본 비서와의 `CHAT` 대화와 점검 대화의 보내기, 대기 메시지, 다시 시도가 `VALIDATION_FAILED`. 평가 전용 사용자의 `CHAT` 은 보낼 수 있다. 이름 바꾸기는 모두 거절. 브라우저 테스트: 보관함의 최근 순서, 제목 찾기, "지우기" 만 있는 메뉴, 읽기 전용 안내와 "대화로" |
| REQ3 | 브라우저 테스트: 360px 의 네 탭과 고른 탭, 키보드 위에 붙는 탭 바와 입력창, 시트와 `/browser` 에서 숨김, "대화" 로 돌아오면 맨 아래. 넓은 화면의 옆 막대와 고른 곳. Node 테스트: 곳 배열의 주소 판정 |
| REQ4 | 브라우저 테스트: 설정 묶음의 줄과 `ADMIN` 만의 「관리자 화면」, `/tasks`·`/memory` 가 설정 틀, `/now`·`/notifications` 가 기본 대화로. 할 일 제안 카드가 그 답 아래에 있고 받아들이면 「할 일」 절로 간다. Node 테스트: `notificationHref` 의 대화 쪽 갈 곳이 `/`, 푸시 열기의 갈 곳 없음이 `/`. 통합 테스트: 알림 종류마다 기본 대화의 알림 줄을 적거나 적지 않고, 줄의 응답에 갈 곳이 붙는다 |
| REQ5 | (범주 칩) Node 테스트: 범주와 아이콘 읽기, 모르는 이름, 칩 범주, 거르기(`use-cases.test.ts`). 저장소 테스트: 선언이 화면이 아는 이름을 씀(`use-case-looks.test.ts`). 대시보드 plugin 테스트: 두 칸의 형식. 브라우저 테스트(`use-cases.spec.ts`, 360px 와 넓은 화면): 칩으로 거르기와 아이콘. (PR1b2) Node 테스트: 응답 모양 읽기(`use-cases.test.ts`). 브라우저 테스트: 탭의 머리와 빈 상태. (PR2) 통합 테스트: 플러그인이 필요 없는 사례가 위 묶음에 있다. 대시보드 plugin 테스트: `use_cases` 검사와 카탈로그 노출, 어긋난 사례만 빠진다. Control Plane 통합 테스트: 위와 아래 묶음(전문 에이전트에 붙음, 기본 비서에만 붙음과 그 반영 대기, 끊김, 연결 없음). 저절로 붙이기의 네 상황과 같은 연결로 두 번 불러도 에이전트가 하나. 브라우저 테스트: "시작하기" 가 대화 탭에서 보낸 메시지로 보이고 도는 답이 있으면 대기열, 아래 카드가 연결 화면, 연결을 마치면 고르기 없이 붙었다는 안내 |
| REQ6 | 통합 테스트(`DelegatedTaskCardsTest`): 기본 대화를 물으면 보관함의 기다리는 승인과 넘기기를 세고 다른 대화를 물으면 비어 있다. 브라우저 테스트: 진행 중 한 건과 두 건, 확인 필요로 바뀌는 글, 누르면 가는 곳, 입력창 위와 위쪽 안내가 없음, 넓은 화면의 머리 줄. 「다른 대화에서 기다리는 것」 의 승인과 「그만할래요」(글을 보내지 않음) |
| REQ7 | 브라우저 테스트(360px, 넓은 화면): 메뉴 항목과 카메라 입력의 `capture`, 굵은 포인터에서만. REQ8 은 범위 밖이라 테스트가 없다 |
| REQ9 | 통합 테스트: 진행 중 맡김의 그만두기가 실행을 멈추고 결과 전달 대상에서 빠져 자동 답이 없다. `PENDING` 승인은 `REJECTED`(`task_stopped`), `EXECUTING` 이 있으면 `APPROVED_RUNNING` 이고 아무것도 바뀌지 않는다. 두 요청을 함께 보내면 하나만 `STOPPED`. 끝난 카드는 `ALREADY_ENDED`. 같은 turn 이 둘을 맡긴 뒤 하나를 그만두면 다른 하나는 그대로 돌고 결과 답이 온다. 손자 실행도 멈춘다. 루트 카드의 그만두기는 그 turn 을 멈추지 않는다. 남의 대화와 다른 대화의 카드는 `CONVERSATION_NOT_FOUND`. 브라우저 테스트: 「⋯」 의 항목이 상태마다 다르고 확인 창, 「그만뒀어요」, 「이미 끝났어요」, 「승인한 작업을 마무리하는 중이에요」 |
| REQ10 | 브라우저 테스트(360px, 가짜 원격 화면): 클립보드 읽기와 거절 때의 칸, 보낸 글이 글자 입력 길로만 감, 에이전트가 쥔 탭에서 단추가 꺼짐. 두 손가락 확대와 이동, 확대한 뒤 누른 자리가 원격 좌표로 맞게 바뀜. Node 테스트: 확대와 이동 계산. 변환을 푼 좌표는 옮긴 뒤 가운데에서 벗어난 점을 누르는 브라우저 테스트가 본다 |
| REQ11 | 통합 테스트: `ensure` 가 기동과 첫 로그인에서 줄을 하나만 만들고 `PAUSED` 줄을 켜지 않으며 평가 사용자를 뺀다. 설정 API 의 시각 바꾸기가 다음 시각을 다시 계산한다. 발화기: 7시 발화, 놓친 시각 `SKIP`, 기본 대화가 바쁘면 `QUEUED` 뒤 끝난 다음에 돎, 하루 발화 상한에 세지 않음, 열지 않은 앞 브리핑이 있어도 돎. 첫 브리핑 뒤에만 끄는 길 알림 줄 |
| REQ12 | 통합 테스트(가짜 Hermes): 답이 기본 대화에 남고 `MORNING_BRIEFING` 이 생기고 푸시를 보냄, 22시~07시에 끝나면 알림 없음, `[SILENT]` 와 연결 없음은 대화와 알림 모두 없음(연결 없음은 Hermes 를 부르지 않음). 브리핑 트리에서 판정 plugin 을 확인한 전문 에이전트에게 맡길 수 있고 다른 살펴보기 트리는 지금처럼 `CHECK_TARGET` 으로 거절. 맡은 전문 에이전트의 셸과 브라우저 조작을 tool-guard 가 막음. 브리핑 트리의 플러그인 쓰기가 승인 카드, `DESTRUCTIVE` 거절. 날을 넘긴 브리핑의 입력에 요약 단락이 붙음. 계약 테스트(`WakeWriteBoundaryContractTest` 옆): 브리핑 트리의 경계. `McpMemoryRememberToolTest`: 바깥 도구를 쓰지 않은 브리핑 뒤 사람의 turn 이 조건 5 로 내려가지 않고, 맡긴 실행이 메일을 읽은 브리핑 뒤에는 조건 4 로 제안이 되고, 그 브리핑이 기본 대화의 어제 session 이면 오늘 session 의 기억은 바로 저장됨. 브리핑 트리가 살펴보기의 도구 호출·맡기기 상한에 닿아도 멈추지 않음 |
| REQ13 | 통합 테스트: `NEW_PER_RUN`·`SINGLE` 작업이 모두 기본 대화에서 돌고 새 대화를 만들지 않음, `[SILENT]` 가 대화를 숨기지 않고 응답에 조용히 끝남이 붙음, 날을 넘긴 예약 turn 이 요약 뒤에 돎. 살펴보기 답과 보관함 자동 답이 옮긴 줄을 한 번 남김, 무소식은 옮기지 않음. 기본 대화를 읽으면 열지 않은 보고가 열림. 평가 실행(`DeployCheckRunner`)이 기본 대화를 지우지 않음. 예약 turn 이 기본 대화의 모델 선택을 바꾸지 않음. 메시지를 남기기 전에 실패한 발화의 알림 갈 곳이 작업. 옮긴 줄과 알림 줄이 답 뒤에 있어도 다시 생성이 됨. 옮긴 줄을 답장으로 집은 대화의 기억이 조건 4 로 제안이 됨. `McpMemoryRememberToolTest`: 바깥 도구를 쓰지 않은 예약 turn 뒤 사람의 turn 이 조건 5 로 내려가지 않고, 메일을 읽은 예약 turn 뒤에는 조건 4 로 제안이 되며, 맡긴 결과를 전한 자동 turn 뒤에는 지금처럼 제안이 됨. 보관함 대화의 대기 줄이 멈춤. 브라우저 테스트: 옮긴 줄의 첫 줄과 펼치기, 답장으로 집기, 접힌 조용한 예약 turn |
| 어제 요약 미리 만들기 | 통합 테스트(`RoomSummaryAheadTest`, 가짜 Hermes): 미리 요약한 뒤 첫 메시지가 요약을 부르지 않음, 어제 쓰지 않은 방은 호출 없음, 한 차례의 상한, 실패하면 첫 메시지가 요약, 카드가 열린 방과 마지막 실행이 실패하거나 멈춘 방은 넘기지 않음, 지난 session 의 카드만 남은 방은 넘김, 요약 뒤의 예약 turn 과 결과 답이 요약을 받고 같은 session 을 이음, 양쪽에서 겹쳐도 한 번만 저장 |

품질 묶음은 기능 폴더 id 인 `single-chat-ui` 묶음 파일(`backend/core/src/main/resources/quality/bundles/single-chat-ui.json`)을 PR2 가 만든다. 플러그인이 필요 없는 사례의 글마다 한 문항이고, 답이 그 사례를 다루는지 본다. 사례 글이 바뀌면 문항도 바뀐다. 평가 문항은 평가 사용자의 보통 대화에서 돌아(DECISION10) 기본 대화에만 있는 동작(날 바뀜 요약, 옮긴 줄, 예약 turn)을 지나지 않는다. 그 동작은 위 표의 통합 테스트가 맡는다.
브리핑은 정한 시각에 도는 일이라 묶음 문항으로 돌릴 수 없다. PR5 를 배포한 뒤 사람 계정의 브리핑 시각을 가까운 시각으로 바꿔 한 번 왕복하고, 기본 대화의 답과 휴대폰 푸시, 푸시를 눌러 열리는 곳을 확인한다. 까닭은 PR5 본문에 적는다(AGENTS.md 「배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다」). 카메라와 두 손가락 확대도 실제 휴대폰에서만 보이는 동작이라 PR3, PR4 를 배포한 뒤 한 번씩 본다.

## PR 나눔

스펙 「범위」 의 다섯 PR 이다. 변경 줄 상한(`scripts/pr/pr-size.mjs`)을 넘을 PR 은 미리 나눠 둔다. 나눈 PR 도 각자 설계와 구현을 함께 담는다.

| PR | 담는 것 | 함께 고치는 문서 |
| --- | --- | --- |
| PR1a | 사람이 없을 때 생긴 결과의 자리. 예약 작업을 기본 대화로(모델 단계, 실패 알림의 갈 곳, 자동 turn 의 날 바뀜과 요약 단락), 옮긴 줄과 답장으로 집은 옮긴 줄의 기억 판정, 알림 줄과 `chat_message.notification_id`, 다시 시도와 질문 찾기의 건너뛰기, 기본 대화를 읽으면 보고를 연 것으로 적기, 예약 turn 의 기억 판정, ADR-078 을 대체됨으로 옮기기 | `schedule.md`, `proactive.md`(대화에 남는 것, 점검 대화), `chat-reference.md`(옮긴 줄 답장), `memory.md`(바로 저장 판정의 조건 4, 조건 5 의 예약 turn), `agent-team.md`(대화방), `backend/docs/data-schema.md`, ADR 목록 |
| PR1a2 | 할 일과 제안 카드(`follow-ups` API), 맡긴 일 카드 응답의 `elsewhere`, 옆 패널의 「할 일」·「다른 대화에서 기다리는 것」 절. PR1a 가 변경 줄 상한을 넘어 나눴다 | `attention.md`(할 일) |
| PR1b1 | 서버의 대화 하나(이어 쓰기 판정, 대화 없이 온 요청을 기본 대화로, 이름 바꾸기 거절, 평가 예외, 보관함 대화의 대기 줄 멈춤)와 그에 맞춘 테스트 준비. Control Plane 테스트 이전이 커서 PR1b 를 나눴다(2026-11-30) | `chat.md`(이어 쓸 수 없는 대화), `assistant-hub.md` |
| PR1b2 | 웹의 주소 넘기기, 화면 틀(탭 바와 옆 막대, 설정 묶음, 보관함), 위 막대 한 줄과 「할 일」 단추, 「지금 볼 것」 과 알림 목록 지우기와 알림 갈 곳, 사용 사례 탭의 화면. PR1b1 의 브라우저 검사가 지금 웹을 전제로 해 PR1b1 을 병합해 함께 머지한다(코디네이터 결정 2026-11-30) | `app-shell.md`, `web/docs/code-architecture.md`, `chat.md`(지난 대화 보관함, 시작 화면), `attention.md`, `single-chat-ui.md`, `mobile-default-chat/spec.md`(DECISION7) |
| PR2 | 사용 사례 선언과 묶음 API, 플러그인이 필요 없는 사례(`general.json`), 저절로 붙이기, 에이전트 상세의 연결 입구 지우기, 품질 묶음 | `connector.md`(연결 뒤 전문 에이전트에 붙이기, API), `agent-team.md`(전문 에이전트 만들기), `assistant-hub.md`, `web/docs/code-architecture.md`, `connectors/README.md` 와 플러그인 README, 대시보드 plugin README, `backend/docs/code-architecture.md`(`usecase`) |
| PR3 | 「＋」 메뉴 | `app-shell.md`(입력창) |
| PR4 | 카드 「⋯」 와 그만두기, 붙여넣기와 확대 | `mobile-default-chat.md`(카드), `user-browser.md`, `backend/docs/data-schema.md` |
| PR5 | 아침 브리핑 | `proactive.md`, `memory.md`(바로 저장 판정의 조건 5), `attention.md`(알림 종류), `backend/docs/data-schema.md`, ADR-080 과 ADR-083, [ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md) 의 대체된 부분 |

PR1a, PR1a2 를 차례로 먼저 머지한다. PR1b1 은 서버만 바꾸어 따로 갈 수 있고(「실패와 일관성」 의 「배포 순서(PR1)」 에서 서버가 먼저 가는 경우), PR1b2 는 PR1a2 의 옆 패널 절과 PR1a 의 알림 줄을 쓰고, 그것이 「지금 볼 것」 을 대신하므로 뒤에 간다. PR2 는 PR1b2 의 사용 사례 탭 위에 쌓는다. PR3, PR4, PR5 는 PR1 과 따로 갈 수 있다. 자동 turn 의 날 바뀜과 요약 단락은 PR1a 와 PR5 가운데 먼저 가는 쪽이 만들고 뒤의 PR 이 쓴다.
계획서는 PR 마다 `docs/features/chat/single-chat-ui/tasks/<계획>/` 에 두고 그 PR 에서 지운다.

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 사람이 없을 때 생긴 결과와 확인할 일의 자리 | domain-policy | [ADR-20261130 / room-results](../../../adr/ADR-20261130-room-results.md). ADR-078 을 대체한다 | `docs/features/proactive/schedule/README.md`, `docs/features/proactive/proactive/README.md`, 이 설계의 「사람이 없을 때 생긴 결과의 자리」 |
| 아침 브리핑의 기본값과 실행 경계 | domain-policy | [ADR-20261130 / morning-briefing](../../../adr/ADR-20261130-morning-briefing.md). ADR-072 와 ADR-085 에 예외를 둔다 | `docs/features/proactive/proactive/flow.md`, 이 설계의 "아침 브리핑" |
| 연결할 때 전문 에이전트를 저절로 만들기 | 화면 기본값 | 필요 없음. 지금 만들기 길(`SpecialistAgentCreator`)을 다른 때 부를 뿐이고 붙이기와 떼기 규칙(ADR-083)은 그대로다 | `docs/features/connectors/connector/flow.md` |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 살펴보기가 도는 자리 | 지금 점검 대화에서 돌고 답을 기본 대화에 옮긴 줄로 남긴다. 기본 대화에서 돌리지 않는다 | 작성자 | 점검 대화의 session, 사건 실행의 도구 판정, 보고와 「이미 알린 것」 이 점검 대화에 묶여 있다. 사건 감지는 전문 에이전트에서 돌아 기본 비서의 대화에서 돌 수 없다. 기본 대화에서 돌리면 메일 원문이 기본 대화의 session 에 쌓인다 |
| DECISION2 | 매일 깨우기 결과의 자리(spec DECISION47 이 맡긴 것) | 실행은 점검 대화 그대로, 답은 기본 대화에 옮긴 줄로 보인다. 「열지 않은 보고」 는 기본 대화를 읽으면 연 것으로 본다 | 작성자 | 사건 감지와 같은 한 규칙이다. 기본 대화만 보는 사람의 매일 깨우기가 `UNREAD_REPORT` 로 멈추지 않는다 |
| DECISION3 | 옮긴 줄을 Hermes session 에 넣는가 | 넣지 않는다. 사람이 답장으로 집으면 그 turn 입력에 들어가고, 그 대화는 바깥 글을 읽은 대화로 본다 | 작성자 | 바깥 글이 기본 대화의 session 에 저절로 섞이지 않는다. 이어 묻는 길은 답장으로 남기되 기억 판정의 조건 4 를 비켜 가지 않게 한다 |
| DECISION4 | 예약 작업의 대화 | 대화 방식과 상관없이 기본 대화다. 배포 전 전문 에이전트 작업도 기본 비서로 돈다 | 작성자 | spec DECISION2(전문 에이전트는 맡길 때만)와 DECISION44 를 함께 지킨다. 전문 에이전트로 기본 대화에서 돌 수는 없다(대화의 에이전트는 바뀌지 않는다) |
| DECISION5 | 조용히 끝난 예약 turn | 기본 대화에 두고 한 줄로 접는다. 메시지 내용으로 알아본다. 메시지를 숨기는 칸을 두지 않는다 | 작성자 | 기록이 남고, 숨김 칸을 두면 메시지 목록의 모든 질의가 그 칸을 보고 제외해야 한다. `chat` 이 위층 `task` 를 읽지 않는다 |
| DECISION6 | 예약 turn 과 브리핑의 날 바뀜 | 시작 전에 기본 대화의 날 바뀜 판정을 받고, 그 turn 입력에도 요약 단락을 붙인다 | 작성자 | ADR-078 이 새 대화로 막던 session 길이를 하루 단위 요약으로 막는다. 브리핑이 그날 session 의 첫 실행이 된다. 단락을 붙이지 않으면 새 session 의 첫 성공이 사람 없는 turn 일 때 요약이 Hermes 에 들어가지 않는다 |
| DECISION7 | 알림이 데려가는 곳 | 웹 해석에서 대화 쪽 갈 곳을 모두 기본 대화로 바꾸고 서버의 갈 곳 칸은 그대로 적는다 | 작성자 | 배포 전 알림도 같은 곳으로 가고, 원래 어느 대화에서 났는지는 남는다 |
| DECISION8 | 새 알림의 알림 줄 | 기본 대화에 같은 일이 보이지 않는 종류만 적고, `chat_message.notification_id` 로 알림과 잇는다 | 작성자 | 승인 카드나 예약 turn 이 이미 보이는 알림을 두 번 보이지 않는다. 링크를 글에 섞어 적지 않는다 |
| DECISION9 | 보관함 대화의 기다리는 승인과 넘기기 | 기본 대화의 옆 패널 「다른 대화에서 기다리는 것」 에서 처리한다. 넘기기는 「그만할래요」 만 둔다 | 작성자 | spec DECISION47 의 「기본 대화에 모은다」 를 승인 줄의 대화를 바꾸지 않고 지킨다. 승인 결과와 대화 허락, 이어 가기가 모두 승인 줄의 대화를 본다. 보관함 대화에는 이어 가는 글을 보낼 수 없다 |
| DECISION10 | 평가 전용 사용자의 보통 대화 | 이어 쓸 수 있다 | 작성자 | 평가 문항마다 새 session 이 있어야 문항이 섞이지 않는다. 그 사용자는 구글 로그인은 하지 않지만 일반 토큰과 웹 세션으로 그 대화에 닿을 수 있다. 실행기가 만든 대화에만 생기는 차이다 |
| DECISION11 | 위 막대 한 줄의 넓은 화면 자리 | 대화 머리 줄의 이름 아래에 같은 부품을 두고 입력창 위 줄을 넓은 화면에서도 지운다 | 작성자 | spec DECISION45 의 까닭(같은 수를 여러 자리에 두지 않는다)이 넓은 화면에도 같다 |
| DECISION12 | 기본 비서에만 붙은 배포 전 연결의 사례 | 바인딩이 지금 쓸 수 있으면 위 묶음이다(2026-12-01 사용자 결정으로 고침. 처음에는 「아래 묶음」 이었다) | 사용자 2026-12-01 | 비서가 자기에게 붙은 연결을 직접 써서 「시작하기」 가 성공한다(spec DECISION48). 아래에 두면 이미 연동한 서비스의 사례를 바로 쓸 수 없었다 |
| DECISION13 | 브리핑이 읽은 바깥 글과 기억 판정 | 「사람이 묻지 않은 turn」(조건 5)에서만 뺀다. 바깥 글 판정(조건 4)은 그대로라 브리핑이 메일 같은 바깥 글을 읽은 날은 그 뒤 기억이 지금처럼 제안 카드로 남는다. 기본 대화의 조건 4 는 지금 session(그날)만 본다 | 사용자 2026-11-30 | 기억은 매 실행에 들어가므로 메일 속 지시가 사용자의 짧은 대답 하나로 바로 저장되면 오래 해가 간다. 사용자가 직접 「메일 읽어 줘」 라고 한 대화와 같은 규칙이 된다 |
| DECISION14 | 브리핑의 시간, 도구 호출, 맡기기 상한 | 두지 않는다. 하루 발화 수에도 세지 않고 비용 상한도 없다. 사람이 없는 실행의 Hermes 시간 한도(`hermes.background-run-timeout`)만 걸린다. 매일 깨우기의 상한 값은 바꾸지 않는다. 위험: 모델이 같은 도구 호출이나 맡기기를 되풀이하면 그 시간 한도까지 비용이 든다 | 사용자 2026-11-30 | spec DECISION39 의 「비용 상한 없음」 을 폭주 상한까지 넓혔다. 연결한 서비스가 많아도 끝까지 본다 |
| DECISION15 | 브리핑의 일정 저장 | 사용자마다 `task` 줄 하나(`kind = BRIEFING`)와 생성 열 유일 색인 | 작성자 | 발화, 놓친 시각, 한 번만 처리, 기동 복구를 다시 만들지 않는다. 매일 깨우기가 같은 방식이다(ADR-085) |
| DECISION16 | 기존 사용자의 브리핑 줄을 만드는 때 | 기동 직후 한 번과 첫 로그인. SQL 마이그레이션으로 채우지 않는다 | 작성자 | 다음 시각 계산과 기본 비서 찾기를 한 코드에 둔다. 끈 사용자를 다시 켜지 않는다 |
| DECISION17 | 브리핑의 실행 모양 | 기본 대화에서 도는 살펴보기 계기 `BRIEFING` 이다. 도구 판정은 사건 실행처럼 tool-guard, 플러그인 쓰기는 쓰기 허용 켜짐처럼 승인 카드 | 작성자 | 사람이 보지 않는 실행의 경계(트리 판정, 상한, 끝날 때 전달 적기, 기동 복구)를 그대로 받는다. 기본 비서는 셸·위임 toolset 을 켜 두어 시작 전 toolset 점검으로는 돌지 못한다. spec REQ12 가 쓰기를 승인 카드로 보내라고 한다 |
| DECISION18 | 브리핑 푸시의 글 | 정한 글이다. 모델이 쓴 글을 넣지 않는다 | 작성자 | 잠금 화면에 메일 내용이 보이지 않게 한다. 사건 감지 알림과 같다 |
| DECISION19 | 연결이 없는 날의 브리핑 | Hermes 를 부르지 않고 건너뛴다 | 작성자 | spec DECISION42 가 대화와 푸시를 남기지 않으라고 했고, 볼 것이 없는 실행에 비용을 쓰지 않는다 |
| DECISION20 | 「시작하기」 의 글 전달 | 탭 사이 저장소에 두고 기본 대화가 보낸다. 주소에 넣지 않는다 | 작성자 | 지금 보내기와 대기열 길을 그대로 쓴다. 글이 방문 기록에 남지 않는다 |
| DECISION21 | 사용 사례 선언이 어긋날 때 | 그 사례만 빼고 경고를 남긴다 | 작성자 | 사례 하나의 오타로 플러그인 전체가 카탈로그에서 빠지지 않게 한다 |
| DECISION22 | 그만두기의 범위와 동시성 | 카드 기준 실행 줄의 쓰기 잠금으로 줄을 세우고, 그 카드의 실행과 자손만 멈춘다. 결과 전달은 따로 적지 않는다 | 작성자 | 두 창이 함께 눌러도 한 번이다. 루트 단위로 멈추거나 전달을 적으면 같은 turn 의 다른 카드가 멈추거나 결과를 잃는다. 결과 전달 질의가 이미 `CANCELLED` 를 고르지 않는다 |
| DECISION23 | 승인한 주문서 채우기가 기다리는 줄(`WAITING`)과 그만두기 | 승인 줄은 바꾸지 않고 넘기기만 닫는다 | 작성자 | 지금 「사지 않을래요」 와 같다. 그 줄은 승인 기한이 끝낸다. 도는 실행(`EXECUTING`)만 spec DECISION38 의 「마무리하는 중」 이다 |
| DECISION24 | PR1 나누기 | 결과의 자리와 할 일(PR1a)을 먼저, 화면과 판정(PR1b)을 뒤에 | 작성자 | 한 PR 의 변경 줄 상한 안에 들게 한다. 「지금 볼 것」 을 지우기 전에 대신할 줄이 있어야 두 PR 사이에 빠지는 기능이 없다 |
| DECISION25 | `attention` 판정 층 | PR1 에서 지우지 않는다 | 작성자 | 관리자 지표가 노출 사건을 읽는다. 지표를 함께 바꾸는 정리는 이 기능 밖이다 |
| DECISION26 | 예약 turn 의 기억 판정 | 브리핑처럼 조건 5 에서 뺀다. 조건 4(바깥 글)는 그대로라 예약 작업이 메일·웹을 읽었으면 그 뒤 기억은 제안으로 남는다. 맡긴 결과를 전하는 자동 turn 은 지금처럼 센다 | 사용자 2026-11-30 | 대화가 하나라 예약 작업을 쓰는 사람은 거의 매일 제안 카드만 받게 된다(spec DECISION52). #937 머지 뒤 사용자가 처음 답(조건 5 에 센다)을 바꿨다 |
| DECISION27 | 예약 작업의 모델 단계 | 그 turn 에만 쓰고 기본 대화의 모델 선택을 바꾸지 않는다 | 작성자 | 사람이 기본 대화에서 고른 모델이 예약 turn 마다 바뀌지 않게 한다 |
| DECISION28 | 메시지를 남기기 전에 실패한 예약 발화의 알림 | 작업을 갈 곳으로 적고 기본 대화에 알림 줄을 남긴다 | 작성자 | 대화 쪽 갈 곳은 모두 기본 대화를 여는데, 그 발화는 기본 대화에 남긴 것이 없다 |
| DECISION29 | 다시 시도와 끼어든 줄 | 다시 시도와 질문 찾기가 알림 줄과 옮긴 줄을 건너뛴다 | 작성자 | 두 줄은 turn 잠금 없이 들어와 답의 뒤나 질문과 답 사이에 낀다. 잠금을 잡고 쓰면 도는 답이 끝날 때까지 알림이 늦는다 |
| DECISION30 | 브리핑의 맡기기 | 브리핑 계기에서만 살펴보기 트리의 맡기기 거절을 풀고, 판정 plugin 을 확인한 전문 에이전트로 한정한다. 결과는 `agent_status` 로 기다린다 | 작성자 | 기본 비서에는 연결이 없어 맡기지 않으면 아무것도 읽지 못한다. ADR-083 이 막은 까닭(맡은 에이전트의 셸과 브라우저)은 브리핑 트리 전체에 걸리는 tool-guard 가 막는다 |
| DECISION31 | 보관함 대화의 대기 줄 | 보내지 않고 멈춘다 | 작성자 | 이어 쓸 수 없게 된 대화에 사람이 쌓아 둔 글이 사람 몰래 돌지 않게 한다. 취소는 지금처럼 된다 |
| DECISION32 | 이어 쓰기 판정의 기준 | 목적이 대화방인지만 본다 | 작성자 | 기본 profile 이 바뀌어 대화방의 에이전트가 기본 비서가 아니게 되면, 에이전트까지 보는 판정은 새 대화 길이 없는 사용자를 가둔다 |
| DECISION33 | 탭 바를 숨기는 판정과 키보드 위 배치 | 키보드는 글 칸 초점과 `visualViewport` 가 120px 넘게 준 것을 함께 보고, 그동안 body 를 보이는 화면에 `position: fixed` 로 맞춘다(2026-12-02 개정, 숨기던 것을 키보드 위에 붙이는 것으로 바꿈). 시트는 CSS 의 `:has()` 로 본다 | 작성자 | 하드웨어 키보드를 쓰는 태블릿에서 초점만으로 판정하면 화면 틀이 까닭 없이 바뀐다. 아이폰 Safari 는 `interactive-widget` 도 `env(keyboard-inset-height)` 도 따르지 않아 `visualViewport` 값으로만 맞출 수 있다. 값은 CSS 변수로 두어 React 가 다시 그리지 않으므로 입력창이 초점을 잃지 않는다. 시트는 Radix 가 문서 끝에 그려 화면 틀이 열림을 알 수 없다 |
| DECISION34 | 비어 있는 기본 대화 | 시작 화면을 보이고 넓은 화면의 머리 줄은 남긴다 | 작성자 | 처음 들어온 사용자에게 인사와 추천 질문을 보인다. 머리 줄을 지우면 넓은 화면에서 「할 일」 단추가 없어져 다른 대화에서 기다리는 승인에 닿지 못한다 |
| DECISION35 | 위 막대 자리를 채우는 방법 | 화면 틀이 자리를 열고 대화 화면이 portal 로 그린다 | 작성자 | 셈과 패널 열기는 대화 화면의 상태다. 틀로 상태를 올리면 대화 화면이 그릴 때마다 틀이 다시 그린다 |
| DECISION36 | "할 일" 단추의 자리 | 위 막대(휴대폰)와 대화 머리 줄(넓은 화면)의 오른쪽 끝 아이콘 단추. 옆 패널을 열고 볼 할 일이 있으면 점 | 사용자 2026-11-30 | spec DECISION53. PR1b2 가 구현한다 개정(todo-screen 스펙 2026-12-04): 단추와 옆 패널을 없앴다. 점은 메인 내비게이션의 "할 일" 곳에 붙는다([todo-screen 스펙](../todo-screen/spec.md) REQ6) |
| DECISION37 | 저절로 붙이기를 부르는 자리 | 등록과 「연결 다시 확인」, 단추 연결 돌아오기의 컨트롤러가 서비스가 커밋한 뒤 `SpecialistAgentCreator.createIfUnbound` 를 부른다. 서비스(`ConnectorConnectionService`, `ConnectorOAuthFlows`) 안에서 부르지 않는다 | 작성자 | 그 서비스를 직접 부르는 다른 흐름과 테스트가 에이전트를 만들지 않는다. `connection.application` 직하가 클래스 수 상한에 닿아 따로 클래스를 두지 않고 만들기를 갖는 `SpecialistAgentCreator` 에 둔다 |
| DECISION38 | 에이전트 상세에서 온 연결(spec DECISION54) | 연결 화면과 목록은 `?agent=` 를 읽지 않고, 에이전트 상세의 「외부 서비스 연결하기」 와 `connector_list` 링크의 에이전트 번호를 지운다 | 사용자 2026-11-30 | 연결 뒤 붙는 곳이 저절로 붙이기 하나로 정해진다 |
| DECISION39 | 연결 화면의 안내를 정하는 때 | 막 연결했는지와 상관없이 준비된 연결마다 정한다. 기본 비서가 아닌 바인딩이 없으면(바인딩이 없거나 기본 비서뿐) 전문 에이전트 만들기 제안을 보인다 | 작성자 | 배포 전 연결, 사용자가 뗀 연결, 만들기 실패를 닫은 연결이 막다른 화면이 되지 않는다(spec DECISION24) |
| DECISION40 | 범주와 아이콘 이름을 알아보는 곳 | 화면 하나(`lib/use-cases.ts`)가 목록을 갖고, Control Plane 과 대시보드 plugin 은 이름의 형식만 본다. 모르는 이름은 화면이 "그 밖" 과 기본 아이콘으로 보인다 | 작성자 | spec DECISION55 가 목록과 색을 화면이 정한다고 했다. 서버가 목록을 함께 가지면 범주 하나를 더할 때 세 모듈을 같이 배포해야 한다. 오타는 저장소 테스트가 잡는다 |
| DECISION41 | 하루 첫 답이 어제 요약을 기다리지 않게 하는 방법 | 예약 작업이 요약만 만들어 두지 않고 session 까지 넘긴다. 어제 쓴 방만 보고, 못 넘긴 방은 첫 메시지가 넘긴다 | 작성자 | 요약만 두면 그 뒤 옛 session 에 들어온 글이 요약에 없어 다시 요약하거나 잃는다. session 까지 넘기면 그 뒤의 글이 새 session 에 쌓이고, 지금의 루트 session 판정이 두 번째 넘김을 막아 새 칸이 들지 않는다 |

개정(사용자 2026-12-03): 이 자리의 옆 패널 서술은 바뀌었다. 묻는 카드, 맡긴 일 카드, 넘기기 카드, 승인 카드는 패널에 그리지 않고 늘 대화 흐름(그 답 아래, 답이 화면에 없으면 대화 맨 아래)에 그린다. 기본 대화의 "다른 대화에서 기다리는 것" 은 대화 맨 아래 한 줄이 그 대화로 데려가고, 그 대화에서 처리한다. 지금 동작은 [확인할 카드는 대화 흐름에 두기](../chat-flow-only/README.md) 가 갖는다.
