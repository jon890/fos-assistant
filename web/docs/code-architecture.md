# web 화면의 구조

화면 목록과 화면 틀, 부품을 두는 자리, 화면 전체에 걸리는 규칙을 갖는다.
화면이 보이는 것과 화면 전환, 부르는 순서는 [`docs/features/`](../../docs/features/) 의 기능 파일이 갖는다.

## 웹 패키지

- `web/src` 는 Next.js 앱이다. 사용자 화면과 `/admin`, `/api/admin` 의 라우트를 갖는다.
- `@fos/shared` 는 양쪽 화면이 쓰는 UI 부품과 호출 도우미를 갖는다.
- `@fos/admin` 은 관리자 화면과 관리자 전용 호출을 갖는다. 앱의 관리자 라우트에서 불러온다.

앱의 `@/` 별칭은 먼저 앱을 찾고 이어서 공용 소스를 찾는다. 패키지에서는 상대 경로나 패키지 이름을 쓴다. ESLint가 사용자 화면과 공용 코드의 관리자 패키지 참조를 막는다. Next.js가 두 패키지의 소스를 앱과 함께 컴파일하고 하나의 웹 이미지로 빌드한다.

## 화면 목록

아래가 화면이고, 나머지는 이 화면들을 이루는 부품이다.

| 경로 | 화면 |
| --- | --- |
| `/` | 기본 대화를 열어 `/chat/{id}` 로 넘긴다. 기본 비서가 없으면 그 자리에서 안내와 잠긴 입력창. 알림이 붙인 `?todo=open`, `?handoff=<대화 번호 또는 open>` 과 보드의 `?retry=<승인 공개 번호>` 는 넘길 주소에 옮긴다 |
| `/settings` | 「설정」. 묶음 목록과, 넓은 화면에서 처음 골라진 「에이전트」 화면. 아래 「설정 틀」 |
| `/settings/notifications` | 설정의 "알림". 이 기기에서 웹 푸시를 받을지와 내 기기 목록([`docs/features/proactive/attention/flow.md`](../../docs/features/proactive/attention/flow.md) 의 "웹 푸시") |
| `/settings/briefing` | 설정의 "아침 브리핑". 켜짐과 시각(한국 시간)을 바꾼다([`docs/features/proactive/proactive/flow.md`](../../docs/features/proactive/proactive/flow.md) 의 "아침 브리핑") |
| `/settings/profile` | 설정의 "내 프로필". 사용자 프로필의 다섯 칸을 칸마다 저장하고 비우며, 기억에서 가져온 확인 전 칸을 확인한다. `?confirm=<칸 키>` 는 기억 화면 표시에서 온 주소이고 그 칸으로 스크롤해 강조한다([`docs/features/memory/user-profile/design.md`](../../docs/features/memory/user-profile/design.md) 의 "화면(PR3)") |
| `/n/{id}` | 푸시를 누르면 여는 주소. 알림을 읽음으로 바꾸고 그 알림이 가리키는 곳으로 넘긴다. 화면을 그리지 않는다 |
| `/now` | 전의 "지금 볼 것" 주소. `/` 로 넘긴다([`docs/features/proactive/attention/flow.md`](../../docs/features/proactive/attention/flow.md) 의 "주소와 화면") |
| `/chat/{id}` | 대화 하나. `{id}` 는 대화의 공개 식별자 |
| `/c/{번호}` | 옛 주소. 주인이면 `/chat/{id}` 로, 없거나 남의 대화면 `/` 로 넘긴다. 그 밖의 실패는 오류 화면이다 |
| `/signin` | 로그인 |
| `/privacy` | 데이터 보관 안내. 로그인 없이 열리며 로그인 화면에서 안내 링크로 간다. [`docs/privacy.md`](../../docs/privacy.md)의 대화 보관·암호화 한계·모델 제공사 전달·삭제와 연결 해제 안내를 다섯 절로 요약한다. 공개 화면 틀을 쓰며 로그인 없는 렌더는 Control Plane을 부르지 않는다. 로그인한 사용자가 열면 설정 틀 안에 보이고 로그인 안내와 「로그인 화면으로」 를 그리지 않는다 |
| `/memory` | 에이전트가 남긴 기억의 검토와 고치기, 개인 문서. 구성은 [`docs/features/memory/memory/README.md`](../../docs/features/memory/memory/README.md) |
| `/new` | 전의 새 대화 주소. `/` 로 넘긴다 |
| `/todo` | "할 일" 곳. 대기, 진행 중, 완료 세 열의 작업 보드(1024px 미만은 위에서 아래로). 대기와 진행 중은 `/api/work-tree`, 완료는 `/api/finished-work` 를 읽는다([`docs/features/agent/work-tree/flow.md`](../../docs/features/agent/work-tree/flow.md)). 실행하지 못한 승인의 "다시 시도" 는 `/?retry=<승인 공개 번호>` 로 기본 대화에 들어가 대화 화면이 한 번 보낸다. 카드와 완료 줄의 "대화에서 보기" 는 `/chat/{id}?at=<실행 번호>&card=<카드 열쇠>`(질문 메시지 아래 카드면 `atMessage=<메시지 번호>`)로 가고 대화 화면이 한 번 읽고 지운다([`docs/features/chat/todo-screen/README.md`](../../docs/features/chat/todo-screen/README.md)) |
| `/use-cases` | "맡길 일" 곳. 지금 맡길 사례와 연결하면 맡길 사례의 카드, 누르면 단계를 보이는 상세 창([`docs/features/chat/single-chat-ui/README.md`](../../docs/features/chat/single-chat-ui/README.md) 의 "맡길 일 탭", [`docs/features/agent/task-catalog/`](../../docs/features/agent/task-catalog/README.md)) |
| `/settings/history` | 지난 대화의 옛 주소다. `/settings` 로 넘긴다 |
| `/executions/{id}` | 실행 하나의 도구와 하위 에이전트 실행 트리 |
| `/agents` | 내가 쓸 수 있는 에이전트 목록과 「새 에이전트」. `?new=1` 이면 「새 에이전트」 창이 열린 채로 보이고, 뒤로 가기나 새로 고침에 다시 열리지 않게 주소에서 `new=1` 을 지운다 |
| `/agents/{code}` | 에이전트 하나의 설정. 성격, 도구, 스킬, 먼저 살펴보기와 매일 깨우기. 주인과 `ADMIN` 에게 공개와 삭제 |
| `/agents/{code}/skills/new` | 새 스킬. 주인과 `ADMIN` |
| `/agents/{code}/skills/{name}` | 올린 스킬 편집. 주인과 `ADMIN` |
| `/connections` | "연결" 곳의 "외부 서비스 연결". 플러그인 카드와 저장한 로그인을 한 목록으로 보고 끊는다. 위의 "전체", "연결함", "연결 안 함" 필터는 주소의 `filter` 에 남고, "연결하기" 는 대화로 간다([`docs/features/connectors/chat-service-connection/design.md`](../../docs/features/connectors/chat-service-connection/design.md) 의 "PR3 연결 관리 화면"). [`docs/features/connectors/connector/flow.md`](../../docs/features/connectors/connector/flow.md) 의 "연결 뒤 전문 에이전트에 붙이기" 를 따른다. 카드마다 아이콘, 이름, 연결 상태, 설명, 링크, 도구 수와 위험도별 수, 붙인 에이전트 수를 보인다([ADR-20261008 / connector-card](../../docs/adr/ADR-20261008-connector-card.md)) |
| `/connections/{id}` | 플러그인 하나의 외부 서비스 연결 화면. 머리에 아이콘, 이름, 설명, 링크를 보이고, 계정을 연결하고, 이 연결을 붙인 에이전트를 보인다 |
| `/connections/oauth/callback` | 단추 연결의 서비스 화면에서 돌아오는 주소. 결과를 그 연결 화면으로 넘긴다([`docs/features/connectors/connector-oauth/design.md`](../../docs/features/connectors/connector-oauth/design.md) 의 「웹 화면」) |
| `/connections/accountbook` | 옛 주소. `/connections/{id}` 로 넘긴다 |
| `/browser` | 내 브라우저. 만들기, 켜기, 끄기, 지우기와 자동 중지 안내, 켜져 있거나 꺼져 있을 때 로그인 화면(「화면 열기」). `?url=` 은 화면을 열 때 갈 시작 주소이고 `http`, `https` 가 아니면 무시한다. 설정의 「연결」 묶음과 `/connections` 위쪽의 「내 브라우저」 링크로 간다. 원격 화면이 폭과 높이를 다 쓰므로 휴대폰의 아래 탭 바를 숨긴다([`docs/features/browser/user-browser/README.md`](../../docs/features/browser/user-browser/README.md)) |
| `/files` | 파일 공간. "내 파일" 목록을 먼저 보이고 "에이전트 작업 폴더" 는 링크로 들어간다. 옛 실행 공간 주소(`?path=`, `?file=`)는 `/files/workspace` 의 같은 자리로 넘긴다. 설정의 "내 데이터" 묶음에서 간다. [`docs/features/agent/workspace/flow.md`](../../docs/features/agent/workspace/flow.md) 의 "파일 공간" |
| `/files/workspace` | 에이전트 작업 폴더. 내 에이전트들이 함께 쓰는 실행 공간의 목록, 미리보기, 내려받기, 지우기. `?path=` 는 연 디렉터리이고 `?file=` 은 미리 보는 파일이다 |
| `/dev-docs` | 개발 문서. 로그인한 모든 사용자. 배포 커밋의 로드맵(`docs/prd.md` 의 「로드맵」)과 문서 목록. 설정의 「도움말」 묶음에서 간다([`docs/features/admin/dev-overview/README.md`](../../docs/features/admin/dev-overview/README.md)) |
| `/dev-docs/{저장소 경로}` | 개발 문서 하나. 목록에 든 문서만 열고 나머지는 404 다 |
| `/tasks` | 내 예약 작업 목록과 "새 작업"([`docs/features/proactive/schedule/flow.md`](../../docs/features/proactive/schedule/flow.md) 의 "화면(예약 작업)") |
| `/tasks/new` | 예약 작업 만들기 |
| `/tasks/{id}` | 예약 작업 하나. 고치기, 멈추기와 다시 켜기, 지우기, 최근 실행 |
| `/notifications` | 전의 알림 화면 주소. `/` 로 넘긴다([`docs/features/proactive/attention/flow.md`](../../docs/features/proactive/attention/flow.md) 의 "화면(알림)") |
| `/admin` | 관리자 영역의 첫 화면(요약). 그룹 전체의 최근 7일 실패와 이번 달 사용량 카드 둘. 카드마다 따로 읽는다([`docs/features/admin/admin-area/README.md`](../../docs/features/admin/admin-area/README.md)). 평가 전용 사용자는 두 카드의 합계에서 빠지고 사용량 카드에 「평가」 한 줄로 따로 보인다 |
| `/admin/quality` | 품질. 첫 칸은 배포 뒤 확인 기록이다. 시각, 계기, 결과, 걸린 시간을 한 줄로, 펼치면 기능별 결과와 까닭을 보인다. 실패 기능은 남겨 둔 평가 대화의 실행 트리(`/admin/quality/executions/{id}`)로 잇는다. "확인 시작", "다시 확인". 둘째 칸은 평가 기록이다. 시각, 고른 묶음, 모델 단계, 결과, 걸린 시간을 한 줄로, 펼치면 묶음 결과와 문항 결과를 보이고, 남긴 대화(`/admin/quality/conversations/{publicId}`, 읽기 전용)와 실행 트리로 잇는다. "지금 돌리기" 는 묶음과 모델 단계를 고르는 작은 창이고, 도는 평가가 있으면 막힌다. 셋째 칸은 시나리오다. 목록에서 시나리오 하나를 골라 "시나리오 시작" 으로 돌리고, 실행을 최근 순으로 보인다. 펼치면 단계마다 상태와 까닭, 기대와 관측 요약을 보이고 남긴 대화로 잇는다. 제품 실패("실패")와 서버 재시작으로 끊긴 실행("끊김"), 판정이나 실행기 오류("실행 오류")를 나눠 보인다([`docs/features/admin/scenario-checks/README.md`](../../docs/features/admin/scenario-checks/README.md)). 평가 사용자가 없거나 덜 준비됐으면 "평가 사용자 준비" 칸을 보인다([`docs/features/admin/agent-quality/design.md`](../../docs/features/admin/agent-quality/design.md)) |
| `/admin/people` | 사용자 관리 |
| `/admin/agents` | 그룹의 모든 에이전트와 운영 profile 등록 |
| `/admin/agents/{code}` | 에이전트 하나의 관리. 일반 상세의 절에 「모델」, 「기억 영역」, 「관리」 절이 더해진다 |
| `/admin/models` | 그룹 모델 설정과 모델 숨김 |
| `/admin/tools` | 그룹의 화면에 보일 도구와 도구마다 켜진 에이전트 수 |
| `/admin/instructions` | 공통 지침의 절 목록. 절마다 넣는 실행, 상태(기본값, 고침, 기본값이 바뀜), 마지막으로 고친 사람과 때, 글자 수. "전체 미리보기" 창이 실행 종류별 전체 글과 글자 수를 보인다. 읽지 못한 줄이 있으면 목록 대신 그 안내([`docs/features/admin/shared-instructions/README.md`](../../docs/features/admin/shared-instructions/README.md)) |
| `/admin/instructions/{key}` | 공통 지침 절 하나. 경고, 편집 영역과 글자 수, 저장과 기본값으로 되돌리기, 충돌 때 쓰던 글과의 비교, 기본값이 바뀐 절의 비교와 두 단추, 이력의 줄 단위 비교와 되돌리기, 짝 품질 묶음의 평가 시작 |
| `/admin/usage` | 금액, 모델, 토큰이 보이는 사용량 |
| `/admin/executions/{id}` | 실제 모델과 토큰, 금액, 시각 구간, 오류 코드, 도구 원본, 실은 문맥 항목의 참조가 보이는 실행 하나. 참조의 뜻은 [`docs/features/memory/memory/flow.md`](../../docs/features/memory/memory/flow.md) 의 "로그와 저장" 이 갖는다 |
| `/admin/connections` | 자동 반영이 실패했거나 24시간 넘게 남은 바인딩의 "다시 확인"([`docs/features/connectors/connector/flow.md`](../../docs/features/connectors/connector/flow.md)) |
| `/admin/browsers` | 모든 사용자 브라우저의 사용자 이름, 상태, 마지막 사용 시각, 오류 코드와 끄기, 지우기 |
| `/admin/secrets` | 서버 비밀값. 브라우저 중계 서명 비밀의 입력됨 여부, 앞부분, 마지막으로 바꾼 사람과 시각, 새로 만들기와 지우기. 값이 있을 때 다시 만들면 바인딩 다시 설치 확인 창을 거친다. KEK 가 없으면 단추를 끄고 안내한다. 단추 연결의 OAuth 앱 줄과 서명 비밀 줄도 둔다. 원문은 그리지 않는다([`docs/features/platform/secret-store/README.md`](../../docs/features/platform/secret-store/README.md), [`docs/features/connectors/connector-oauth/design.md`](../../docs/features/connectors/connector-oauth/design.md)) |
| `/admin/workspaces` | 실행 공간마다 주인, 용량, 항목 수와 일부만 셌는지. 주인은 사용자 이름이거나 「에이전트 · <이름>」 이고 이름이 없으면 「알 수 없음」 이다. 일부만 센 공간에 「일부만 셈」 배지. 루트가 없으면 「파일 공간을 쓸 수 없어요」, 공간이 없으면 「아직 실행 공간이 없어요」, 실패는 「불러오지 못했어요」 와 다시 읽기. 관리자 영역이지만 오류 코드와 파일 이름은 그리지 않는다 |

`/admin` 아래는 `ADMIN` 만 연다.

## 화면 틀

위쪽 가로 메뉴를 두지 않는다. 다섯 곳(대화, 할 일, 맡길 일, 연결, 설정)을 휴대폰(`md` 미만)은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대로 보인다([`docs/features/chat/single-chat-ui/spec.md`](../../docs/features/chat/single-chat-ui/spec.md) 의 REQ3, DECISION4, DECISION34, [`docs/features/chat/todo-screen/spec.md`](../../docs/features/chat/todo-screen/spec.md) 의 REQ1, DECISION3).
화면 높이를 채우고 그 안에서 메시지 영역만 스크롤한다. 입력창은 늘 아래(휴대폰은 탭 바 바로 위)에 붙어 있다.

```
넓은 화면
┌막대┬─ 대화 ─────────────────────────────┬─ 옆 패널 ─┐
│ 대화│            (얼굴)                  │ 작업 과정, │
│ 할 일│          비서 이름                │ 결과물    │
│ 사용│      검색하고 있어요 날씨          │           │
│ 사례├───────────────────────────────────┤           │
│ 연결│ 메시지                             │           │
│ 설정├───────────────────────────────────┤ (열었을 때)│
│     │ 입력창                       ■ / ↑ │           │
└─────┴───────────────────────────────────┴───────────┘

휴대폰
┌────────────────────────────┐
│        (얼굴)              │  ← 기본 대화는 위 막대가 없다. 대화가 맨 위까지 올라가고
│       비서 이름             │     위쪽만 옅게 흐린 위에 비서 묶음이 떠 있다
│     확인할 일 1건           │
│ 메시지                      │
├────────────────────────────┤
│ 입력창                ■ / ↑ │
├─────┬─────┬─────┬────┬────┤
│(대화)│할 일•│맡길 일│연결│설정│  ← 아래 탭 바. 골라진 탭의 아이콘 뒤에 알약, • 은 할 일 점
└─────┴─────┴─────┴────┴────┘
```

다섯 곳과 순서는 `components/shell/places.tsx` 의 배열 하나가 갖고 탭 바와 옆 막대가 같은 배열을 그린다.
"할 일" 곳은 사용자의 열린 할 일이 하나라도 있으면 아이콘 옆에 점을 붙이고 이름에도 "볼 것이 있어요" 를 알린다. 화면 틀의 `TodoDotProvider`(`components/shell/todo-dot.tsx`)가 `GET /api/follow-ups` 와 할 일 변경 사건(`ATTENTION_CHANGED_EVENT`), 기본 대화와 "할 일" 화면이 읽은 목록으로 정한다. 넓이는 CSS 로만 나누고, 숨긴 쪽은 낭독기에도 보이지 않아 두 막대의 이름이 같다("주요 화면").
골라진 곳만 옅은 주색(`primary-soft`) 알약 바탕에 본문 글자색이다. 탭 바는 아이콘 뒤의 작은 알약, 옆 막대는 줄 전체가 알약이다. 탭은 아이콘과 이름을 함께 두고 높이 44px 이상이다([따뜻한 동반자](../../docs/features/chat/warm-companion/README.md) 스펙 REQ11).

| 곳 | 주소 | 골라진 것으로 보는 주소 |
| --- | --- | --- |
| 대화 | `/` | `/`, `/chat/` 아래의 기본 대화. 대화 화면이 목적을 알리기 전에는 「대화」 로 본다 |
| 할 일 | `/todo` | 그 아래 |
| 맡길 일 | `/use-cases` | 그 아래 |
| 연결 | `/connections` | 그 아래 |
| 설정 | `/settings` | 설정 틀의 나머지 주소와 보관함 대화(`/chat/` 아래의 기본 대화가 아닌 것) |

판정은 `components/shell/place-of.ts` 가 한다. 기본 대화에서 「대화」 를 다시 누르면 옮기지 않고 메시지를 맨 아래로 내린다(spec DECISION20). `/` 로 옮기면 서버가 같은 대화로 다시 넘겨 화면을 새로 읽기 때문이다.

**아래 탭 바를 숨기는 곳.** 작업 과정이나 결과물 패널의 시트가 화면을 덮는 동안, 카드 자리의 원격 화면(넘기기, 브라우저 카드, 로그인 카드)이 1024px 미만에서 전체 화면으로 덮는 동안, `/browser` 에서 숨긴다(spec DECISION19 개정). 시트는 `globals.css` 의 `body:has([data-slot="sheet-content"])` 규칙이, 원격 화면은 그 상자의 `data-card-screen` 표시와 `body:has([data-card-screen])` 규칙이 갖는다. 대화 옆 할 일 패널은 없다([ADR-20261204 / no-side-panel](adr/ADR-20261204-no-side-panel.md)).

**키보드가 올라온 동안.** 글 칸에 초점이 있고 보이는 화면(`visualViewport`)이 창보다 120px 넘게 줄었으면 body 를 보이는 화면의 높이와 위치에 고정한다. 아이폰 Safari 는 키보드가 올라와도 창이 줄지 않아, 이렇게 해야 탭 바가 키보드 바로 위에, 입력창이 그 위에 온다. 창이 함께 주는 안드로이드 Chrome 은 조건이 맞지 않아 `interactive-widget=resizes-content` 로 같은 배치가 된다. 판정과 값은 `use-keyboard-viewport.ts`, 고정은 `globals.css` 의 `html[data-keyboard="open"]` 규칙이 갖는다.

**좁은 화면 위 막대는 서랍 단추와 "새 대화" 가 없다.** 제목은 화면이 정한 이름이고 없으면 앱 이름이다. 기본 대화는 비서 이름을 짓기 전(이름이 "비서")이면 제목을 정하지 않아 앱 이름이고, 지었으면 그 이름이다(`lib/agent.ts` 의 `chosenAssistantName`). 막대는 56px 한 줄이다. 다만 기본 대화는 막대가 레이아웃 흐름 밖의 84px 위쪽 자리가 되어 대화가 화면 맨 위까지 올라가고, 그 자리만 흐림과 바탕색 그러데이션으로 옅게 덮은 위에 비서 묶음(`shell/assistant-presence.tsx`)이 떠 있다. 흐름 밖으로 빼는 조건은 대화 화면이 알린 `floating`(기본 대화이거나 목적을 아직 모르는 동안)이고, 그 동안 본문 위 여백도 없앤다. 묶음은 60px 비서 얼굴(`shell/assistant-face.tsx`)과 그 뒤 원형 흐림, 얼굴 아래쪽에 겹친 제목 알약, 줄이 있을 때만 보이는 이름 아래 한 줄 알약이다. 빈 곳은 누르기를 대화로 통과시키고, 얼굴과 제목을 누르면 "할 일" 화면(`/todo`)으로 가며, 스크롤해도 접지 않는다. 얼굴은 비서 젤리 캐릭터(`agent/agent-jelly.tsx`)이고, 기본 대화가 `useShellFace` 로 알린 모습(답의 상태, 확인할 일)으로 움직인다. 묶음을 보일지는 대화 화면이 `useShellPresence` 로 알린다. 이력을 읽는 동안과 메시지가 없는 새 대화 화면은 묶음을 그리지 않는다. 넓은 화면 기본 대화도 머리 줄 없이 같은 방식으로 대화 화면 위 끝에 묶음을 띄운다. 이름 아래 한 줄은 대화 화면이 브라우저 상태 줄, 답이 도는 동안의 지금 하는 일, 맡긴 일 한 줄 가운데 하나를 골라 이 막대의 자리에 그린다. 오른쪽 위에 떠 있던 "할 일" 단추는 없앴고 둘째 곳 "할 일" 이 대신한다([할 일 화면 스펙](../../docs/features/chat/todo-screen/spec.md) REQ6). 대화 머리 줄은 휴대폰에서 숨긴다. 위 막대의 자리는 화면 틀이 갖고 대화 화면이 그 자리에 그린다(`chat-chrome.tsx`).

**항목마다 아이콘을 글자 앞이나 위에 둔다.** 아이콘은 `lucide-react` 에서 고르고 낭독기에서는 숨긴다. 이름은 글자가 읽는다.

| 항목 | 아이콘 |
| --- | --- |
| 대화 | `MessageSquare`. 설정 틀의 「대화로」 와 같다 |
| 맡길 일 | `Lightbulb` |
| 연결 | `Plug`. 플러그인 아이콘이 없는 서비스의 카드도 같다 |
| 설정 | `Settings` |
| 할 일 | `ListTodo` |

사이드바, 서랍, 대화 목록, 대화 검색, 새 대화 단축키, 이름 메뉴는 없다.

### 관리자 입구

설정 「계정」 묶음의 「관리자 화면」 은 `ADMIN` 에게만 보이는 줄이고 `/admin` 으로 간다.
**일반 화면에서 관리자 영역으로 가는 입구는 이것 하나다.** 다른 자리에 관리 화면 링크를 따로 두지 않는다.

**역할을 읽지 못했으면 입구를 말없이 빼지 않는다.**
레이아웃이 `/api/v1/me` 를 읽지 못하면 역할을 알 수 없다. 그때 `MEMBER` 로 치면 관리자의 입구가 까닭 없이 사라진다.
화면 틀이 브라우저에서 `/api/me` 를 한 번 다시 읽고, 그래도 못 읽으면 「계정」 묶음에 「계정 정보를 읽지 못했어요」 와 「다시 읽기」 단추를 보인다.
읽지 못한 동안 「관리자 화면」 과 관리자 전용 표시는 그리지 않는다. 로그아웃할 길은 남는다.

### 설정 틀

`/settings`, `/agents`, `/browser`, `/files`, `/dev-docs`, `/tasks`, `/memory` 와 그 아래, 로그인한 `/privacy` 는 설정 틀을 쓴다. 설정 틀은 옆 막대(넓은 화면)와 아래 탭 바(휴대폰) 사이에 놓인다. `/connections` 는 「연결」 곳이라 설정 틀 밖이다.
어느 경로가 드는지와 묶음 목록은 `web/src/components/shell/settings-area.ts` 가 갖는다. 「대화」 묶음(지난 대화, 예약 작업, 기억)이 있고, 묶음 목록 맨 아래의 「계정」 묶음(이름, 「화면 밝기」 라디오 셋, `ADMIN` 만 「관리자 화면」, 「로그아웃」)은 주소가 없는 줄이라 `settings-account.tsx` 가 목록 안에서 바로 동작하게 그린다.

- 머리에 「설정」 과 오른쪽 「대화로」 를 둔다. 「대화로」 는 관리자 틀의 「사용 화면으로 돌아가기」 와 같이 늘 `/` 로 간다. 대화가 하나라 마지막 대화를 기억할 까닭이 없다.
- 넓은 화면은 왼쪽에 묶음 목록, 오른쪽에 본문이다. `/settings` 자체는 「에이전트」 가 골라진 것으로 치고, 그 아래 주소(`/settings/notifications`)는 자기 줄이 골라진다. 실행 하나의 화면은 설정 틀 밖에서 보인다.
- 좁은 화면은 `/settings` 에서 묶음 목록만, 다른 주소에서는 본문만 보이고 머리 왼쪽의 뒤로 가기가 목록으로 돌아간다. 넓이는 CSS 로만 나눈다.
- 대화 목록과 알림 구독은 끄지 않는다. 「대화로」 로 돌아갈 때 다시 읽지 않는다.
- 묶음 목록이 왼쪽에 더 있어 "연결", "맡길 일" 곳의 화면과는 제목의 왼쪽 끝이 다르다. 본문 폭은 같다.

### 화면 머리 틀과 세 안내

탭과 설정에서 여는 화면은 `components/ui/page-frame.tsx` 의 `PageFrame` 하나로 감싼다. 대상 화면과 문구는 [`docs/features/chat/app-shell/design.md`](../../docs/features/chat/app-shell/design.md) 의 「같은 머리 틀」 이 갖는다.

- **화면이 폭 클래스와 `h1` 을 따로 갖지 않는다.** `PageFrame` 이 바깥 폭, 뒤로 가기(상세 화면), 제목과 한 줄 설명, 오른쪽 주 단추, 본문 자리를 그린다. 폭을 고르는 prop 은 없다. 화면마다 폭을 고르면 화면을 옮길 때 내용이 좌우로 튄다.
- 목록 화면의 제목과 설명은 `lib/page-head.ts` 가 갖고 page 와 `loading.tsx` 가 같은 값을 읽는다.
- `loading.tsx` 는 `PageFrame` 을 `busy` 로 그린다. 머리는 실제 글자이고 본문에 뼈대를 둔다. 이름을 아직 모르는 상세 화면만 제목 자리에 뼈대를 둔다.
- 에이전트 상세의 절 부품은 폭을 갖지 않는다. `AgentDetailBody` 가 일반 화면은 `PageFrame` 으로, 관리자 영역은 그 영역의 폭으로 감싼다.

화면의 목록이 비었을 때, 불러오지 못했을 때, 읽는 중일 때는 아래 부품을 쓴다.

| 상태 | 부품 |
| --- | --- |
| 빈 목록 | `components/ui/empty-state.tsx` 의 `EmptyState` |
| 불러오기 실패 | `components/ui/page-state.tsx` 의 `LoadFailure`. 한 줄과 「다시 읽기」 다. 브라우저가 읽는 화면은 다시 읽는 함수를 `onRetry` 로 넘기고, 서버가 읽는 화면은 넘기지 않아 문서를 새로 연다 |
| 읽는 중 | 같은 파일의 `ListSkeleton` |

화면 안쪽의 작은 목록(에이전트 상세의 절, 기억의 필터 결과, 작업 폴더 탐색기)은 대상이 아니다.

### 관리자 영역의 틀

`/admin` 아래의 화면은 탭 바와 옆 막대를 그리지 않고 자기 틀을 쓴다. 대화 목록도 읽지 않는다.

```
넓은 화면
┌──────────────────────────────────────────────────────┐
│ [관리자]                    ← 사용 화면으로 돌아가기   │
├───────────┬──────────────────────────────────────────┤
│ 메뉴       │                                          │
│ (세로 목록) │   고른 메뉴의 화면                        │
│           │                                          │
└───────────┴──────────────────────────────────────────┘

좁은 화면
┌────────────────────────────┐
│ ☰ [관리자]   ← 사용 화면으로 │  ← ☰ 가 같은 메뉴를 왼쪽 서랍으로 연다
├────────────────────────────┤
│ 고른 메뉴의 화면             │
└────────────────────────────┘
```

메뉴는 "살펴보기", "비서 설정", "사용자와 자원" 세 묶음이고 묶음 제목은 누를 수 없다. 묶음과 순서는 [`docs/features/platform/users/flow.md`](../../docs/features/platform/users/flow.md) "관리자 영역" 의 표와 같고, 목록은 `components/shell/admin-shell.tsx` 가 갖는다.
「요약」 줄은 `/admin` 과 주소가 같을 때만 골라진다. 좁은 화면의 서랍은 줄을 고르거나 바깥을 누르거나 `Esc` 로 닫힌다.

머리의 「관리자」 는 배지다. 색과 부품은 일반 화면과 같은 토큰을 쓴다.
관리자 메뉴도 항목마다 아이콘을 둔다. 요약 `LayoutDashboard`, 사용자 `Users`, 에이전트 `Bot`, 모델 `Cpu`, 사용량과 비용 `Receipt`, 도구 `Wrench`, 외부 서비스 연결 `Plug`, 브라우저 `Globe`, 파일 공간 `HardDrive`, 서버 비밀값 `KeyRound` 다.
머리에 특정 그룹을 뜻하는 이름을 적지 않는다.

**「사용 화면으로 돌아가기」 는 기본 대화(`/`)로 간다.**

`MEMBER` 역할 사용자가 `/admin` 아래의 주소를 열면 `/` 로 넘긴다. 역할을 읽지 못했으면 넘기지 않고 읽지 못했다는 안내를 보인다.
화면 목록과 일반 화면에서 옮겨 온 것은 [`docs/features/platform/users/flow.md`](../../docs/features/platform/users/flow.md) 의 "관리자 영역" 절이 갖는다.

| 너비 | 다섯 곳 | 작업 과정 패널 |
| --- | --- | --- |
| `lg` 이상 | 왼쪽 옆 막대 | 대화 오른쪽에 붙는다 |
| `md` 이상 `lg` 미만 | 왼쪽 옆 막대 | 대화 위에 겹친다 |
| `md` 미만 | 아래 탭 바 | 화면 전체를 덮는다. 덮는 동안 탭 바를 숨긴다 |

위 표는 일반 화면의 것이다.

`Esc` 는 아래 차례로 하나만 한다.

**`Esc` 는 한 곳에서만 해석한다.** 대화 화면의 처리기 하나가 아래 차례로 보고 처음 맞는 하나만 한다.

1. 한글을 조합하는 중이면 아무것도 하지 않는다
2. 확인 창, 시트, `@` 목록처럼 더 안쪽의 것이 이미 처리했으면 아무것도 하지 않는다.
   그것들은 `Esc` 를 처리하면 전파를 막는다.
   Radix 부품이 `Esc` 로 닫으면 기본 동작이 막혀 대화 화면의 처리기가 건너뛴다. 막지 않는 부품이면 `onEscapeKeyDown` 에서 막는다.
   「중지」 의 풀이는 예외다. 풀이가 열려 있으면 `Esc` 가 풀이를 닫고 3번으로 넘어간다.
   마우스를 올려 둔 채 누른 `Esc` 가 풀이만 닫고 답을 멈추지 않으면 사용자는 두 번 눌러야 한다.
   이미 닫히고 있는 풀이도 같다. 어느 단추의 풀이든 닫히는 움직임이 끝날 때까지 화면에 남아 `Esc` 를 받는데,
   사용자에게는 닫을 것이 보이지 않으므로 그 `Esc` 는 3번으로 넘어간다.
   창이나 확인 창, 메뉴가 열려 있을 때는 넘기지 않는다.
   1024px 미만에서 전체 화면으로 펼친 넘기기 원격 화면도 여기에 든다. 그 화면이 먼저 `Esc` 를 받아 화면만 접고 기본 동작을 막는다
3. 작업 과정이나 결과물 패널이 열려 있으면 닫는다
4. 답을 만드는 중이면 중지한다

확인 창을 `Esc` 로 닫았는데 돌던 답까지 멈추면 안 된다.

**입력창은 대화가 바뀔 때만 새로 만든다.**
입력창이 올린 사진을 갖고 있고, 없어질 때 보내지 않은 사진을 서버에서 지운다.
대화 식별자가 생겼다고 새로 만들면 방금 올린 사진이 사라진다.
배치를 옮길 때도 같은 입력창 하나를 그대로 두고 자리만 바꾼다. 시작 화면의 가운데에서 아래로 내려갈 때가 그렇다.

### 새 메시지를 따라간다

메시지가 늘면 아래로 따라 내려간다.
다만 사용자가 위로 올려 지난 대화를 읽고 있으면 따라가지 않는다.
읽던 자리가 밀려나기 때문이다. 대신 `새 메시지` 단추를 띄워 누르면 내려간다.

## 디렉터리

`app/` 은 경로와 서버에서 읽는 것만 담고, 화면을 이루는 부품은 `components/` 에 둔다.
`components/ui/` 는 어느 화면에도 속하지 않는 조각이고, 그 밖의 파일은 한 화면의 부품이다.

**서버에서 데이터를 읽는 화면 경로는 `loading.tsx` 를 함께 둔다.** 옮기는 동안 보일 뼈대다.
뼈대는 그 화면의 바깥 틀(최대 폭, 제목 자리, 목록이나 표의 줄 높이)을 `page.tsx` 와 같게 둔다.
화면 머리 틀을 쓰는 화면은 같은 틀을 `busy` 로 그려 폭과 제목 자리를 맞추고, 본문은 화면과 상관없이 같은 `ListSkeleton` 을 둔다. 읽는 중의 모양을 화면마다 같게 하려는 것이라 줄 높이는 맞추지 않는다.
`/` 에는 두지 않는다. 로그인 확인 말고는 서버에서 읽는 데이터가 없다.

**`components/ui/` 를 shadcn/ui 에서 복사한 부품으로 채우기로 했다.** 근거는
[ADR-023](adr/ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) 에 있다.
대화상자, 메뉴, 서랍, 알림 풍선을 직접 만들지 않는다.

## 색과 간격은 테마 토큰이 소유한다

색과 간격을 인라인 스타일로 적지 않고 `globals.css` 의 토큰과 Tailwind 클래스로 쓴다.
규칙의 까닭과 예외는 [rule-56](../../docs/code-rules/rule-56.md)이 갖는다.

토큰은 `globals.css` 한 곳에서만 선언한다. 밝기 모드도 거기서 갈린다.

토큰 이름은 shadcn 의 이름 체계를 쓴다. 옛 이름과의 대응표와 근거는 [ADR-023](adr/ADR-023-화면-컴포넌트는-shadcn-ui-를-저장소에-복사해-쓴다.md) 이 갖는다.
색 값과 모서리, 그림자 토큰의 값과 근거는 [ADR-20261203 / warm-palette](adr/ADR-20261203-warm-palette.md) 가, 움직임 토큰은 [ADR-20261204 / motion-tokens](adr/ADR-20261204-motion-tokens.md) 가, 의미 색과 아이콘은 [ADR-20261204 / semantic-colors](adr/ADR-20261204-semantic-colors.md) 가 갖는다.

## 우리 화면의 정체성

가족이 쓰는 개인형 비서다. 대화가 중심이고 관리 도구처럼 보이지 않게 한다.
팔레트는 "따뜻한 동반자" 다. 바탕은 살구빛 미색, 주색은 진한 살구빛(`primary`, 라이트 `#B4501F`)이고, 비서가 일하는 중이라는 신호만 청록(`signal`)이 맡는다.
값과 근거는 [ADR-20261203 / warm-palette](adr/ADR-20261203-warm-palette.md) 가 갖는다.

| 토큰 | 쓰는 곳 |
| --- | --- |
| `primary` | 주 단추(한 화면에서 지금 누를 단추 하나)와 사람이 보낸 말풍선. 그 위 글자는 `primary-foreground` 다 |
| `primary-strong` | 주 단추를 눌렀을 때와 마우스를 올렸을 때 |
| `primary-soft`, `primary-soft-foreground` | 지금 고른 것의 바탕과 글자(본문 글자색). 골라진 탭과 옆 막대의 알약 |
| `jelly-*` | 비서 젤리 캐릭터의 몸, 선, 볼 홍조, 땀방울. 캐릭터만 쓰므로 `@theme` 에 두지 않고 `globals.css` 의 젤리 절이 읽는다. 몸 바탕은 라이트에서 `primary-soft` 와 같은 살구빛이고, 다크에서는 어두운 바탕과 구분되게 그보다 밝은 살구 갈색이다. 전문 에이전트 캐릭터(`agent/agent-avatar.tsx`)는 `jelly-tint-*` class 가 이 토큰을 그 에이전트의 이름표 색(`agent-*`, `agent-*-soft`)으로 덮는다. 이름표 자리(맡김 줄, 답 옆, 머리 줄, 에이전트 목록, 설정)도 원 배지가 아니라 움직이지 않는 이 캐릭터다 |
| `ring` | 초점 테두리 |
| `signal`, `pill` | 일하는 중을 알리는 청록 점과 작업 과정 알약 |
| `success`, `warning`, `info`, `destructive` 와 각 `-soft` | 상태를 알리는 배지와 알림 상자. 안내(`info`)는 중립 갈색이다 |
| `card` | 한 층 위의 표면. 카드, 비서 말풍선, 입력창, 아래 탭 바 |
| `accent` | 마우스를 올린 자리, 고른 줄, 강조 줄, 비활성 단추, 뼈대 |
| `muted` | 상태를 알리지 않는 낮은 표면. 라이트에서 바탕과 거의 같아 상태 표시에는 쓰지 않는다 |
| `foreground-soft` | 옅은 바탕(옅은 주색, 알약, 고른 줄) 위의 설명과 시각. 보조 글자(`muted-foreground`)는 그 위에서 대비가 모자란다 |

**상태는 색과 아이콘을 함께 쓴다.** 비서 젤리 캐릭터의 상태도 색이 아닌 모양과 소품으로 나눈다. 링크는 글자색에 늘 밑줄이다.
강조 색과 공통 부품, 움직임 토큰의 규칙은 [rule-56](../../docs/code-rules/rule-56.md)이 갖는다.

글꼴은 Pretendard 다. 한국어 화면에서 인상의 절반을 글꼴이 정한다.

**글꼴 파일을 우리가 들고 배포한다.** 외부 CDN 에서 받지 않는다.
가족만 쓰는 화면이라 화면을 열 때마다 외부에 요청이 나가는 것을 원하지 않는다.
망이 끊긴 집에서도 같은 화면이 나와야 한다.

대화 화면의 구조는 ChatGPT 의 배치에 따뜻한 동반자 말풍선을 더한다([따뜻한 동반자](../../docs/features/chat/warm-companion/README.md) 스펙 REQ10, REQ11).

| 요소 | 규칙 |
| --- | --- |
| 화면 틀 | 휴대폰은 아래 탭 바, 넓은 화면은 왼쪽 옆 막대. 위쪽 가로 메뉴를 두지 않는다 |
| 대화 열 | 가운데 정렬한 좁은 열. 화면 폭을 다 쓰지 않는다 |
| 내가 보낸 줄 | 오른쪽 정렬 주색 말풍선. 폭은 열의 70% 까지. 상자는 `chat/user-bubble.tsx` 한 곳이다 |
| 비서가 답한 줄 | 열 전체 폭. 글 문단(문단, 제목, 목록, 인용, 출처 절)은 왼쪽에 붙은 흰 말풍선에 담고, 표, 코드, 그림 하나뿐인 문단과 선택, 결과, 승인 카드는 말풍선 밖 대화 폭에 둔다. 기본 비서의 답 옆에는 얼굴과 이름표가 없다. 묶기는 `chat/markdown-plugins.ts` 의 `rehypeAnswerBubbles` 가 한다 |
| 입력창 | 떠 있는 둥근 상자 하나에 두 줄(테두리 `input`, 그림자 `shadow-float`). 위 줄은 글 칸, 아래 줄은 왼쪽에 "＋"(사진 첨부)와 모델 단계 단추, 오른쪽에 원형 보내기 단추. 답을 만드는 동안 보내기 옆에 중지 단추가 나온다. 상자 밖에 따로 떠 있는 줄은 없다 |
| 작업 과정 | 답 위에 접힌 블록 하나. 펼치거나 오른쪽 패널로 연다. 답이 도는 동안은 상자 없는 옅은 청록 알약 한 줄(지금 하는 일, 대상, 걸린 시간)이고 누르면 알약 아래 상자에 펼친다 |
| 메시지 동작 | 답 아래 한 줄. 복사, 다시 생성, 판 넘기기 |
| 시작 화면 | 비어 있는 기본 대화. 입력창이 가운데. 위에 인사, 아래에 추천 질문 |

**대화 목록은 화면 틀이 갖는다.** 대화 화면이 갖지 않는다.
보관함과 대화 화면이 같은 목록을 쓰고, 대화 화면은 보낸 뒤 목록에 알리기만 한다.
`components/shell/` 의 목록 context 가 목록을 읽고, 대화 화면이 그 context 의 갱신 함수를 부른다.

**목록은 한 쪽(30개)만 읽고 끝에 닿으면 이어 읽는다.** 사용자의 대화가 수백 개가 돼도 첫 화면은 한 쪽만 부른다.
갱신 함수(`refresh`)는 첫 쪽만 다시 읽고 이어 읽어 둔 줄은 남긴다. 읽는 중에 여러 번 불려도 진행 중인 읽기에 얹혀 많아야 두 번 나간다.
첫 쪽에 없는 오래된 대화를 주소로 열면 `useConversation` 이 그 대화 한 줄만 따로 읽는다. 목록의 순서에는 끼지 않는다.
보관함의 대화 링크는 `prefetch={false}` 다. 보이는 링크마다 대화 화면을 미리 읽으면 한 화면에서 요청이 수십 개 한꺼번에 나가 edge 의 요청 상한(429)에 닿는다.

비서의 답만 폭을 다 쓰는 이유는 표와 코드 블록이 오기 때문이다.
좁은 말풍선에 넣으면 그 안에서 가로로 밀어야 읽힌다.

## 화면 밖에서 오는 글은 마크다운으로 읽는다

에이전트의 답은 마크다운으로 그려 표와 목록과 코드 블록이 제 모양으로 보이게 한다.
외부 본문의 렌더링 경계는 [rule-57](../../docs/code-rules/rule-57.md)이 갖는다.

## 밝기 모드

설정 「계정」 묶음의 「화면 밝기」 에서 밝게, 어둡게, 기기 설정 셋 중에서 고른다. 고른 값은 그 브라우저에 남는다.
아무것도 고르지 않았으면 시스템 설정을 따른다.

첫 화면이 밝게 그려졌다가 어둡게 바뀌는 일이 없어야 한다.
`next-themes` 가 그리기 전에 저장된 값을 읽어 `html` 에 붙인다.
