# 비서 웹에서 원티드·LinkedIn 프로필 반영 기술 설계

고침: 2026-12-25 [일마다 브라우저 스펙](../browser-per-subtask/spec.md) DECISION5 가 "직접 할게요" 와 "돌려주기" 를 없앤다. 사람은 비서가 입력을 부탁한 열린 카드로만 화면을 쓴다. 아래에서 그 단추와 사람 잠금(`human_held_at`)을 다루는 줄은 지난 기록이다.

> 2026-12-17 사용자 결정으로 원티드 이력서 조회와 반영은 [공용 playbook 과 범용 브라우저 흐름](flow.md#원티드)으로 옮겼다. 원티드 전용 도구와 중계에 관한 아래 내용은 구현 당시의 기록이다.

옮긴 출처: fos-agents 의 `career-os/docs/features/profile-browser-sync/design.md`. 원티드 PR 들이 머지된 지금 코드에 맞춰 경로와 동작을 고쳤다. <!-- ref-ignore: 닫은 fos-agents 저장소의 옛 경로다 -->

스펙: [`spec.md`](spec.md). 세 PR 의 설계를 한 문서에 둔다.

| PR | 이 문서의 절 | 고치는 곳 |
| --- | --- | --- |
| 첫 PR(머지함) | 이름에 PR 이 없는 절. 원티드의 커리어 플러그인 도구다 | `connectors/career/plugin/src/` |
| 두 번째 PR(#1027) | 「두 번째 PR」 로 시작하는 절 가운데 이어 가기 밖. 범용 「내 브라우저」 조작의 승인 경계, 읽기와 조작 넓히기다 | Control Plane 의 브라우저 도구, 웹의 도구 이름표 |
| 이어 가기 PR | 「두 번째 PR 승인한 카드로 이어 가기」. 크기 때문에 두 번째 PR 에서 뗐다 | Control Plane 의 승인 결과 전달 |
| 세 번째 PR | 「세 번째 PR」 로 시작하는 절. LinkedIn 반영 지침이다 | 커리어 플러그인의 에이전트 스킬과 플러그인 설명뿐이다 |

LinkedIn 은 커리어 플러그인 도구를 두지 않고 범용 「내 브라우저」 조작과 스킬 지침으로 반영한다(스펙 DECISION35). 그래서 원티드 절의 CDP client 와 실행 규칙은 원티드에만 쓴다.
같은 범용 조작을 [대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md) 도 바꾼다. 경계와 순서는 아래 「다른 기능과의 순서」 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | READ 도구 `get_wanted_resume` 가 「내 브라우저」 중계로 새 탭을 열고, 원티드 탭 안에서 이력서 API 를 불러 칸 목록을 만든다. 칸마다 `field`, `label`, `value`, `fingerprint` 를 돌려준다 |
| REQ2 | 비교와 표는 비서가 한다. 도구는 비교에 쓸 지금 값과 칸 이름을 준다. 스킬 `career-connector` 에 「원고와 비교해 다른 칸만 표로」 순서를 둔다 |
| REQ3 | WRITE 도구 `update_wanted_resume` 를 `risk: WRITE`, `approval: required`, `outbound: true`, `grant: false` 로 선언한다. 대화 허락은 선언하지 않는다. 승인 인자 16KB 상한은 Control Plane 이 승인 전에 막으므로, 「16KB 를 넘을 변경은 칸을 나눠 부른다」 를 도구 설명에 둔다. 플러그인의 16,000바이트 검사는 실행 단계의 보조 검사다 |
| REQ4 | 실행은 칸마다 「서버 값 다시 읽기, 지문 대조, 화면 칸 확인, 넣기, 서버 값 다시 읽기, 글자 대조」 를 한 칸씩 한다. 글 칸은 API 로, 기간 칸은 편집 화면을 새로 열어 다시 읽는다 |
| REQ5 | 실행 결과는 `isError` 없는 결과의 `results[]` 에 칸마다 `inserted`, `failed`, `not_inserted` 와 이유를 담는다. 첫 실패나 지문 불일치에서 루프를 끝낸다. 실행의 멈춤은 모두 `status: "stopped"` 이고 오류로 내지 않는다. 예외는 아무 칸도 건드리기 전의 `CAREER_BROWSER_UNREACHABLE` 과 `CAREER_WANTED_RESUME_NOT_FOUND` 둘뿐이다. 승인한 실행의 오류는 선언한 코드만 에이전트에게 가서 칸별 결과가 사라진다([ADR-092](../../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md)) |
| REQ6 | 읽기 도구는 원티드 탭이 로그인·보안 확인 화면이거나 목록 API 가 401, 403 이면 `isError` 없는 넘기기 결과(`need: "login"`)를 돌려주고 탭을 남긴다. 쓰기 도구는 같은 화면에서 넘기기 모양을 내지 않고 `status: "stopped"` 와 칸별 결과(남은 칸 `not_inserted`, 이유 `login_required`)를 돌려준다. 도구 설명이 「`get_wanted_resume` 을 다시 불러 카드를 띄운다」 를 시킨다(스펙 DECISION24) |
| REQ7 | 넣기 전에 칸을 찾지 못하거나 화면 칸 값이 서버 값과 다르면 그 칸을 `not_inserted`(`page_changed`)로 적고 멈춘다. 넣는 도중 화면이 기대와 다르면 `failed`(`page_changed`)다. 읽기 도구는 같은 경우 `CAREER_WANTED_PAGE_CHANGED` 오류를 내고 멈춘 단계 `stage` 를 함께 낸다. 도구 설명이 대안(화면에서 직접 고치기)을 안내한다 |
| REQ8 | 원고는 작업 폴더의 `wanted.md` 파일이다. 스킬이 반영 뒤 「넣은 칸만 원고에 반영」 을 시키고, 고치기는 파일 도구로 한다 |
| REQ9 | 읽기 결과의 `outOfScope`(기술, 링크, AI 활용 경험의 지금 값)는 읽기만 한다. 쓰기 인자의 `field` 는 `about` 과 프로젝트 칸 모양만 허용한다 |
| REQ10 | 스킬 `career-connector` 의 「원티드 프로필 반영」 절에 반영 순서를 짧게 둔다. 칸 규칙과 결과 상태의 뜻은 도구 설명에 둔다(스펙 DECISION11) |
| REQ11 | `CAREER_BROWSER_URL` 이 비었거나 중계가 답하지 않으면 탭을 열기 전에 `CAREER_BROWSER_UNREACHABLE` 로 끝낸다 |
| REQ12 | 스킬에 「원고 문장과 사용자 문장만, 비서가 쓴 문장은 『비서 제안』」 을 둔다. 도구는 관여하지 않는다 |
| REQ13 | `resumeKey` 없이 부르면 원티드 목록 화면이 부르는 목록 API 를 탭 안에서 불러, 하나면 그 이력서를, 여럿이면 `status: "choose"` 와 `resumes[]`(키, 제목, 고친 날짜)를 돌려준다. 파일로 올린 이력서는 편집 화면이 없어 뺀다. 쓰기 인자에 `resumeKey` 와 `resumeTitle` 이 필수다 |
| REQ14 | 세 번째 PR 의 스킬 절 「LinkedIn 프로필 반영」 의 읽기 순서다(「세 번째 PR LinkedIn 반영 지침」). 탭은 `browser_tabs` 로 찾고 없으면 `browser_tab_open` 으로 연다. 두 번째 PR 부터 카드 없이 열리고 새 탭 번호가 돌아온다. 접힌 글과 프로젝트 목록 링크는 새 도구 `browser_page_click` 으로 카드 없이 누른다(DECISION7, DECISION8). 잘림은 읽기 결과의 `page_text_truncated` 와 펼친 뒤 남은 「더 보기」 로 판정한다 |
| REQ15 | 스킬이 절마다 「다시 읽기, 대조, 편집 화면 열기, 편집 화면 읽기, 쓰기 카드」 를 차례로 시킨다. 편집 단추가 `free_click` 이면 `browser_page_click`, 아니면 그 누르기 하나만 담은 `browser_page_act` 카드다. 쓰기 카드는 글자 넣기, 고르기, 바꿀 체크 칸과 스위치 누르기, 마지막 「저장」 을 담은 `browser_page_act` 한 장이다. 승인 결과는 두 번째 PR 의 이어 가기(REQ26)로 비서에게 돌아와 다음 절을 띄운다. 「저장」 이 사람 몫이면 지금은 넘기기 카드, 서비스 연결 스펙의 사람 몫 단추 PR 뒤에는 「저장」 하나만 담은 카드다(DECISION21). 진행 중 표시를 꺼야 종료 기간 칸이 나타나는 프로젝트만 카드 두 장이다(DECISION25) |
| REQ16 | 두 번째 PR 이 편집기에서 `\n` 하나를 문단 나눔 하나로 넣는다(DECISION12). 스킬은 원고의 빈 줄을 `\n\n` 으로, 문단 안의 줄바꿈도 `\n\n` 으로 바꿔 넣고, 저장 뒤 프로필 화면의 소개 글을 같은 규칙으로 바꾼 원고와 비교한다 |
| REQ17 | 두 번째 PR 의 읽기가 체크 칸의 `checked` 와 고르기 칸의 `selected`, `options` 를 돌려주고, 화면 조작에 `select` 단계가 생긴다(DECISION13, DECISION14). 스킬이 원고의 기간을 고르기 단계로, 진행 중 표시를 지금 상태와 다를 때만 누르기 단계로 바꾼다 |
| REQ18 | 스킬에 범위 밖 칸 목록과 「카드에 넣지 않고 알리기만」 을 둔다 |
| REQ19 | 스킬이 읽은 주소가 `/authwall` 로 끝나거나 화면이 로그인·보안 확인이면 칸을 넣지 않고 멈추게 한다. 사람에게 넘기는 길은 브라우저 도구의 안내를 따른다. 지금은 로그인 단추를 마지막 단계로 둔 넘기기 카드이고, 대화 안 로그인이 나오면 그 로그인 카드다 |
| REQ20 | 세 번째 PR 이 `career-connector` 의 설명과 「하지 않는 일」 의 LinkedIn 줄, `assistant.json` 의 `description` 을 고치고 「LinkedIn 프로필 반영」 절을 더한다. 원고 반영은 그 스킬의 「프로필 원고 읽고 고치기」 그대로다 |
| REQ21 | 두 번째 PR 의 `browser_page_act` 단계에 `action: "select"` 와 `option` 이 생기고, `type` 의 글에 든 `\n` 은 칸 종류마다 다르게 넣는다(DECISION12, DECISION13). 한 줄 입력 칸에 `\n` 이 든 단계는 요청 때 `invalid_step` 으로 거절한다 |
| REQ22 | 스킬이 프로젝트 목록 화면을 잘림 없이 읽었을 때만 「새 프로젝트」 를 올리고, 추가 폼을 연 뒤 같은 쓰기 카드로 등록하게 한다. 저장 뒤 목록을 다시 읽어 그 이름이 한 번인지 본다 |
| REQ23 | 관련 항목이 고르기 칸이면 스킬이 원고의 회사 이름과 같은 선택지가 정확히 하나일 때만 `select` 단계에 넣는다. 사이트의 프로젝트가 이미 다른 항목에 이어져 있으면 떼지 않고, 원고에 회사 이름이 없으면 잇지 않는다(스펙 DECISION57). 그 밖은 알리기만 한다 |
| REQ24 | 스킬이 원고 본문의 언어를 정하고 프로필 화면의 언어 표시와 비교하게 한다. 같은 언어의 프로필이 아니면 카드를 띄우지 않는다 |
| REQ25 | 두 번째 PR 의 `checked` 읽기와 승인 지문의 켜짐 상태(DECISION14)로 스킬이 켜진 스위치만 끄는 누르기를 담는다. 승인한 뒤 사람이 스위치를 바꿨으면 그 단계는 실행되지 않는다 |
| REQ26 | 이어 가기 PR 이 승인 결과 전달에 「이어 가는 브라우저 승인 카드」 판정을 더한다(「두 번째 PR 승인한 카드로 이어 가기」, DECISION15 부터 DECISION18). 판정을 통과한 줄은 플러그인 승인처럼 자동 turn 으로, 나머지는 지금처럼 알림 줄로만 간다. 사람이 그 카드를 승인할 때 자동 turn 수를 0 으로 돌린다 |
| REQ27 | 두 번째 PR 이 읽기 식에서 요소마다 쓰기가 아닌 누르기인지(`free_click`)를 정하고, 새 도구 `browser_page_click` 이 그 요소만 카드 없이 누른다. `browser_tab_open`, `browser_tab_close` 는 카드 없이 바로 한다. 막는 사이트, 쥔 탭, 지킬 탭, 사람 잠금 판정은 지금 자리 그대로다(「두 번째 PR 쓰기 판정과 승인 없는 동작」, DECISION7 부터 DECISION11) |

## 책임과 경계

경로는 `connectors/career/plugin/src/` 기준이다.

| 위치 | 책임 |
| --- | --- |
| `browser/cdp.ts` | 중계 주소로 Chrome 디버깅 HTTP 창구와 WebSocket 을 부르는 작은 CDP client. 사람 잠금(423, close 4423)을 `CAREER_BROWSER_IN_USE` 로 바꾼다. 원티드를 모른다 |
| `wanted/page.ts` | 원티드 탭 안에서 돌릴 표현식(목록 API 읽기, 이력서 API 읽기, 글 칸 넣기, 기간 넣기, 화면 칸 값 읽기). 지운 `sync-profile` 의 zsh 스크립트를 옮긴 것이다 |
| `wanted/fields.ts` | 순수 로직. API 응답을 칸 목록으로 바꾸기, 정규화와 지문(스펙 DECISION13), 칸 id 모양, 인자 검사와 16KB 검사 |
| `wanted/tools.ts` | 두 도구의 흐름. 탭 열기와 닫기, 로그인 판정, 실행 루프와 시간 제한, 결과 모양, 멈춘 단계 `stage` |
| `tools.ts`, `../assistant.json` | 도구 등록과 선언. `CareerTools.call` 에 두 도구가 있다 |

데이터는 원티드 서버가 갖는다. 플러그인은 아무것도 저장하지 않는다. 읽기 도구가 넘기기로 남긴 탭 번호만 프로세스 메모리에 두고 같은 프로세스의 다음 호출이 닫는다([ADR-20261111 / connector-handoff](../../../adr/ADR-20261111-connector-handoff.md) 의 남긴 탭 규칙). 쓰기 도구는 승인한 실행이 대화와 다른 프로세스에서 돌아 그 메모리를 나누지 못하므로 탭을 남기지 않고 늘 닫는다.
의존 방향은 `wanted/tools.ts → wanted/page.ts, wanted/fields.ts, browser/cdp.ts` 다. LinkedIn 은 이 CDP client 를 쓰지 않는다(스펙 DECISION35).
CDP client 는 네이버 블로그 플러그인의 것과 같은 계약(중계 경로, `Origin` 없음, 프록시 env 지우기, 사람 잠금 신호)으로 따로 쓴 것이다.

### 두 번째 PR 의 책임

「두 번째 PR 승인한 카드로 이어 가기」 는 크기 때문에 두 번째 PR 에서 떼어 뒤의 이어 가기 PR 이 맡는다. 아래 표의 「맡는 PR」 열이 나눈다.

범용 「내 브라우저」 조작의 모듈 경계는 [에이전트의 내 브라우저 조작 설계](../agent-browser/design.md) 의 「책임과 경계」 그대로다. 새 모듈과 새 테이블은 없다.

| 모듈 | 바뀌는 책임 | 맡는 PR |
| --- | --- | --- |
| `browser` | 읽기 식(`browser-image/service/page-read.ts`)이 요소마다 `free_click`, `toggle`, `checked`, `selected`, `options` 를 정한다. `PageReadScript` 가 그 칸을 정한 길이로만 옮기고 고르기와 문단 나눔 명령을 만든다. `PageRead` 가 단계의 대상을 이름으로 다시 찾는 열쇠(`두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때`)와 대상의 켜짐 상태를 갖는다. `BrowserPageActs` 가 카드 없는 누르기 하나(링크는 주소로 옮기기, 펼치기는 누르기)와 고르기, 문단 나눔을 한다. `BrowserTabControl.open` 이 꺼진 브라우저를 켤지 인자로 받는다 | 두 번째 PR |
| `mcp` | `McpBrowserTabTools` 가 새 도구 `browser_page_click` 을 두고, 탭 열기와 닫기를 카드 없이 `BrowserTabControl` 로 바로 한다. 먼저 살펴보기 트리인지는 `ProactiveCheckGuard.isCheckTree` 로 본다(`FollowUpRights` 와 같은 방식). 열기와 닫기의 「대화가 없으면 거절」 검사는 카드가 없어져 지운다. `McpBrowserActPlan` 이 `select` 단계와 줄바꿈 든 글을 검사한다 | 두 번째 PR |
| `connector.action` | 탭 열기·닫기 실행기와 카드 요청(`BrowserTabOpenRunner`, `BrowserTabCloseRunner`, `BrowserTabRequester` 의 두 요청)을 지운다. `BrowserTabRequester` 가 고르기와 켜고 끄기, 여러 줄 글의 카드 줄을 쓰고 `BrowserPageActRunner` 가 새 실행 칸과 옛 실행 칸을 읽는다 | 두 번째 PR |
| `connector.action` | 도메인 `ControlPlaneActions` 가 브라우저 승인 카드의 도구 집합(`BROWSER_APPROVAL_TOOLS`)과 줄만 보는 판정(도구, 상태, 넘기기, 오류 코드)을 갖는다. 트리와 깨우기 설정을 함께 보는 판정은 애플리케이션 층 `ConnectorActionDetails` 가 갖고 결과와 알림 줄 나누기에 쓴다. `ControlPlaneActionOutcome` 에 오류 코드 칸을 두고 `BrowserPageActRunner`, `BrowserTabRunners`, `ControlPlaneApprovals.record` 와 예외 경로가 그 코드를 적는다. `ControlPlaneApprovals` 가 그 카드를 승인할 때 자동 turn 수를 0 으로 돌린다 | 이어 가기 PR |
| `connector.approval` | `ConnectorActionResultSource` 가 이어 가는 줄의 알림 줄과 모델 입력을 만들고, `ConnectorActionListener` 가 그 줄에 깨우기를 부른다 | 이어 가기 PR |
| `runtime` | `WithheldToolContent.BROWSER_TOOLS` 에 새 도구를 더한다 | 두 번째 PR |
| 웹 | `tool-kind.ts`, `tool-label.ts` 에 새 도구의 종류와 이름표를 더한다 | 두 번째 PR |

의존 방향은 지금 그대로다. `connector` 는 `chat`(`ConversationWriter`)과 `orchestration`(`SessionOwnerResolver`)보다 위라 직접 부른다.

### 세 번째 PR 의 책임

코드를 고치지 않는다. 커리어 플러그인의 에이전트 스킬 `connectors/career/plugin/agent-skills/career-connector/SKILL.md` 와 `connectors/career/plugin/assistant.json` 의 `description` 만 고친다(스펙 DECISION35).
LinkedIn 화면을 아는 것은 그 스킬의 글뿐이다. 편집 화면 주소, 소개 문단을 `\n\n` 으로 넣는 요령, 「저장」 과 인맥 알림 스위치의 처리가 모두 그 스킬에 있다.
두 번째 PR 의 Control Plane 코드와 `browser-image/service/page-read.ts` 에는 사이트 이름과 사이트별 분기를 넣지 않는다. 판정은 요소의 성질(링크, `aria-expanded`, 체크 칸, 고르기 칸)로만 한다([ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md), 사용자 방향 2026-12-01 `backend 는 에이전트를 쓰고 관리하는 추상 영역, 구체 기능은 플러그인`).
로그인은 Control Plane 의 대화 안 로그인이 맡고, 스킬은 로그인 화면에서 멈추기만 한다(스펙 DECISION28).
LinkedIn 반영은 커리어 플러그인이 붙은 전문 에이전트(커리어 담당)가 한다. 기본 비서는 그 에이전트에게 맡기고, 카드 결과의 자동 turn 을 받으면 같은 에이전트에게 이어 맡긴다(DECISION18).

## 인터페이스와 데이터

### 선언(`assistant.json`)

- `owner_browser_env: "CAREER_BROWSER_URL"`. 비서 웹 설치가 값을 준다. 설치본 선언 `.mcp.json` 에는 `"CAREER_BROWSER_URL": "${CAREER_BROWSER_URL}"` 로 넣는다. 서버 env 와 선언이 맞지 않는 플러그인은 카탈로그에서 빠진다([플러그인 만들기](../../../../connectors/README.md)). 노트북 Claude Code 는 변수가 없어도 서버를 띄우고 `${CAREER_BROWSER_URL}` 글자를 그대로 넘긴다(2026-11-20 실측). 서버는 `${` 로 시작하는 값을 없는 값으로 보아 두 도구가 `CAREER_BROWSER_UNREACHABLE` 로 끝난다.
- `owner_browser_login_url: "https://www.wanted.co.kr/cv/list"`. 로그인돼 있지 않으면 원티드가 로그인 화면으로 보낸다. 로그인 화면 주소를 직접 적지 않아 원티드가 로그인 주소를 바꿔도 링크가 깨지지 않는다(스펙 DECISION10).
- 오류 코드와 공통 어휘의 원본 표는 [플러그인 연결](../../connectors/connector/flow.md) 의 "커리어 플러그인 오류 코드" 다. 이 기능이 더한 코드는 `CAREER_BROWSER_UNREACHABLE`, `CAREER_BROWSER_IN_USE`, `CAREER_WANTED_LOGIN_REQUIRED`, `CAREER_WANTED_PAGE_CHANGED`, `CAREER_WANTED_RESUME_NOT_FOUND` 다.

### 칸 id

| 칸 | `field` | 값 모양 |
| --- | --- | --- |
| 간단 소개 | `about` | 글 |
| 프로젝트 제목 | `project:<경력 순번>:<프로젝트 순번>:title` | 글 |
| 프로젝트 본문 | `project:<c>:<p>:description` | 글 |
| 시작월, 종료월 | `project:<c>:<p>:start`, `project:<c>:<p>:end` | `YYYY-MM` |

순번은 API 의 `careers[c].projects[p]` 차례다. 화면에서는 순번으로 찾지 않는다. `title`, `description` 키는 성과 항목에도 쓰여 화면 차례가 API 차례와 같다는 근거가 없기 때문이다.
화면의 프로젝트 상자는 「서버가 준 그 프로젝트의 지금 제목과 정규화 값이 같은 `[data-agent-field-key=title]` 칸이 화면에 정확히 하나」 로 찾고, 그 칸에서 위로 올라가 제목 칸 하나와 기간 단추 둘 이상을 담은 가장 가까운 상자를 프로젝트 상자로 본다. 본문 칸과 기간 단추는 그 상자 안에서만 찾는다. 같은 제목이 둘이거나 없거나 상자를 못 찾으면 `page_changed` 다. 사용자가 더한 빈 항목은 빈 제목이 하나뿐일 때만 찾힌다.
간단 소개는 `[data-agent-field-key=about]` 이 하나일 때만 찾는다.
실행은 넣기 전에 서버 값 지문과 위 방법으로 찾은 화면 칸의 값이 서버 값과 같은지를 함께 확인한다(REQ5, REQ7).
실행 첫머리에서는 칸을 건드리기 전에 `resumeTitle` 이 지금 이력서 이름과 같은지, 모든 `label` 이 지금 서버의 같은 순번 칸 이름과 같은지 본다. 읽은 뒤 항목이 늘어 순번이 밀리면, 값이 같은 다른 프로젝트 칸이 지문 대조를 통과할 수 있어서다. 하나라도 다르면 아무것도 넣지 않고 `page_changed` 로 멈춘다. 그래서 `label` 은 읽기 결과의 글을 그대로 넣는다.
기간 칸은 넣기 전마다 편집 화면을 새로 열어 그 값을 지문 대조와 화면 확인에 쓴다.
`label` 은 「<회사 이름 또는 경력 c> / <프로젝트 제목> / 본문」 처럼 사람이 읽는 이름이다. 회사 이름을 읽지 못하면 「경력 c」 를 쓴다. 비서는 이 이름으로 원고 항목과 짝짓는다(스펙 DECISION12).
지문은 정규화한 값의 SHA-256 앞 16자리 16진수다. 정규화는 CRLF 를 LF 로, 앞뒤 공백 제거다. 기간은 `YYYY-MM` 으로 맞춘 글이다.

### 도구

인자와 결과의 칸, 이유 값의 목록은 `assistant.json` 의 도구 설명과 `wanted/tools.ts` 가 갖는다. 여기에는 갈리는 지점만 적는다.

- `get_wanted_resume`: 이력서가 정해지면 `status: "ok"` 와 칸 목록, 읽지 못한 기간 칸 `unreadable`, 범위 밖 칸 `outOfScope` 를 낸다. 여럿이면 `status: "choose"` 다. 로그인 화면이면 넘기기 결과다.
- `update_wanted_resume`: `status` 는 `done` 이나 `stopped` 다. `browser_in_use` 는 탭을 열기 전에 사람이 브라우저를 쥐고 있던 경우로 모든 칸이 `not_inserted` 다. `browser_taken` 은 넣던 칸이 저장됐을 수 있어 `failed` 와 함께 쓴다. `too_long` 은 원티드 칸의 글자 수 제한을 넘어 넣지 않은 칸이다.

넘기기 결과는 공통 모양 `{status: "HUMAN_ACTION_REQUIRED", message, handoff: {code, need, tab}}` 이고 `get_wanted_resume` 만 낸다. `update_wanted_resume` 은 승인한 실행이라 넘기기를 내면 카드 없이 실패로 끝나고 결과가 버려진다. 그래서 로그인 화면과 사람 잠금도 `status: "stopped"` 로 낸다(스펙 DECISION18, DECISION19, DECISION24).

### 실행 흐름

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  A[중계 주소 확인]:::io --> B[지난 넘기기 탭 닫기]:::step --> C[새 탭에 편집 화면 열기]:::step
  C --> D{로그인 화면?}:::check
  D -- 예 --> H[남은 칸 not_inserted login_required]:::stop
  D -- 아니오 --> E[다음 칸]:::step
  E --> F{45초 넘었나}:::check
  F -- 예 --> T[남은 칸 not_inserted time_limit]:::stop
  F -- 아니오 --> G[서버 값 다시 읽기, 지문 대조, 화면 칸 확인]:::step
  G -- 다름 --> S[그 칸 멈춤]:::stop
  G -- 같음 --> I[넣기]:::step --> J[서버에서 다시 읽어 글자 대조]:::step
  J -- 다름 --> S
  J -- 같음 --> E
  classDef io fill:#dbeafe
  classDef step fill:#fef9c3
  classDef check fill:#ede9fe
  classDef stop fill:#fee2e2
```

- 글 칸 넣기는 `execCommand('insertText')` 뒤 React `onBlur` 를 직접 부른다.
- 기간 넣기는 상자가 프로젝트 제목 칸을 하나만 담는지 확인한 뒤 연도, 월, 「확인」 을 누른다. 확인은 편집 화면을 다시 열어 그 프로젝트의 기간 단추 글(`YYYY.MM`)을 읽는다. 원티드 API 의 기간 키 이름은 문서에 없어서 쓰지 않는다.
- 칸은 늦어도 시작 뒤 45초 안에 시작하고, 화면을 다시 여는 기간 칸은 30초 안에 시작한다. 탭 안 식 하나는 10초 제한이고, 실행 전체는 55초 마감이라 각 단계는 남은 시간까지만 기다린다. 마감을 넘기면 넣던 칸은 `failed`(`time_limit`), 남은 칸은 `not_inserted`(`time_limit`)다.
- 실행 시간 제한의 근거: 대시보드가 승인한 호출을 60초 기다린다([플러그인 만들기](../../../../connectors/README.md)). 넘으면 비서는 다시 읽어 남은 칸을 새로 승인받는다. 칸 하나가 몇 초라 보통은 한 번에 끝난다.
- 편집 화면은 load 사건 뒤 칸이 그려질 때까지 기다린다. 목록 API 가 원티드 이력서를 하나도 주지 않으면 화면이 바뀐 것으로 본다(`stage: list_items`).
- 쓰기 도구의 탭은 끝나면 늘 닫는다. 읽기 도구는 넘기기를 낼 때만 탭을 남긴다.
- 사람이 실행 중에 브라우저를 가져가면(WebSocket close 4423) 넣던 칸은 `failed`(`browser_taken`), 남은 칸은 `not_inserted` 다. 쓰기 승인은 사람 잠금 중에 받지 않지만, 실행이 시작된 뒤의 회수는 막지 않는다([함께 보기 설계](../browser-cowork/design.md)).

### 두 번째 PR 쓰기 판정과 승인 없는 동작

**쓰기가 아닌 누르기는 읽기 식이 요소의 성질로 정한다(DECISION7).** 읽기 결과의 요소에 `free_click: true` 가 붙으면 카드 없이 누를 수 있다.

| 요소 | 판정 |
| --- | --- |
| `kind: link` 이고 `href` 가 `http`, `https` 이며, 조각(`#` 뒤)을 뗀 주소가 지금 문서의 주소와 다르다 | 쓰기 아님. 단 링크를 누르지 않고 그 `href` 로 탭을 옮긴다(아래 「옮기기」) |
| `aria-expanded` 속성이 있는 단추(`kind: button`), `<summary>` | 쓰기 아님. 접힌 글과 메뉴를 펼치고 접는다. 요소를 누른다 |
| 켜고 끄는 요소(`toggle`), `aria-pressed` 가 있는 단추, `role` 이 `option`, `tab` 인 요소, `aria-expanded` 가 붙은 링크(`href="#"` 같은) | 쓰기다. `aria-expanded` 가 붙어 있어도 위 줄보다 먼저 본다. 링크는 첫 줄의 다른 문서 조건으로만 쓰기가 아니다 |
| 사람만 할 요소(`human_only`), 꺼진 요소, 양식 제출 단추 | 늘 쓰기다(스펙 DECISION62). 위 줄에 맞아도 `free_click` 을 붙이지 않는다 |
| 그 밖의 누르기(이름 없는 단추, `href="#"` 과 `javascript:` 링크 포함) | 쓰기다. 정할 수 없는 누르기는 쓰기로 본다(스펙 DECISION61) |

- **옮기기**: 링크의 카드 없는 누르기는 요소의 `click()` 을 부르지 않는다. 서버가 읽기에서 받은 그 링크의 `href` 를 지금처럼 공개 웹 주소와 막는 사이트로 판정한 뒤 CDP `Page.navigate` 로 그 탭을 옮긴다. 페이지 스크립트의 클릭 처리(`data-method`, `data-turbo-method`, `onclick`, `addEventListener`)가 돌지 않으므로 POST 나 API 호출이 일어나지 않는다. 그래서 같은 주소를 새 탭으로 여는 것(스펙 DECISION63)과 똑같은 GET 하나다. "팔로우" 처럼 링크로 만든 쓰기 단추를 눌러도 그 주소의 페이지를 열 뿐이다. 원래 `href` 는 모델에 주지 않고, 정리한 공개 주소만 `url` 로 준다([링크 주소](../agent-browser/design.md#링크-주소)).
- **펼치기**: `aria-expanded` 단추와 `<summary>` 는 요소를 누른다. 펼치기 단추의 클릭 처리가 데이터를 바꾸는 사이트는 그 단추를 승인 없이 누른다. 이 표시를 쓰기 단추에 붙이는 일은 드물다고 보고 감당한다(ADR 의 「감당할 것」).
- 판정은 읽기 식 안에서 한다. 링크의 목적지가 공개 웹 주소가 아니거나 막는 사이트면 지금처럼 서버가 `human_only`(`blocked`)로 바꾸므로 `free_click` 도 지운다.
- 이 판정은 사이트가 제 사용자를 속이는 경우를 막지 않는다. 그런 사이트는 페이지를 여는 것만으로 무엇이든 한다. 막으려는 것은 정직한 사이트에서 에이전트가 쓰기 단추를 승인 없이 누르는 것이다.

**새 도구 `browser_page_click`**(DECISION8):

| 인자 | 결과 |
| --- | --- |
| `tab_id`, `ref` | 눌렀으면 `{ status: "ok", site }`. 카드를 띄우지 않는다. 거절이면 까닭: `needs_approval`(`free_click` 이 아닌 요소. `browser_page_act` 로 부르라고 안내한다), `human_only`, `unknown_element`, `page_changed` 와 읽기의 실패 상태 |

- 순서: 스위치와 사람 잠금을 보고(`human_held`), 그 탭을 PR2 의 읽기로 읽어 요소를 찾고, `free_click` 이 참일 때만 그 탭을 쥔다(`BrowserAgentTabs.hold`). 링크면 그 읽기의 `href` 로 옮기고, 펼치기면 요소 하나를 다루는 식(`PageReadScript.command`, `op: click`)을 부른다. 식은 지금처럼 같은 차례로 요소를 다시 세어 종류와 이름이 같고 `free_click` 이 그대로일 때만 누른다. 다르면 `page_changed` 다.
- 누른 뒤 화면이 바뀌어도 결과에 새 화면을 넣지 않는다. 에이전트가 `browser_page_read` 로 다시 읽는다.
- 도구 줄과 실행 기록에는 사이트 이름만 남긴다(`BrowserToolSites`, `WithheldToolContent`). 화면 글과 요소 이름은 남기지 않는다(스펙 REQ27).
- 먼저 살펴보기 트리도 받는다. `McpBrowserTabCalls.NAMES` 에 들어가므로 `McpController` 의 살펴보기 판정을 그대로 지난다(스펙 DECISION64).
- `browser_page_act` 의 단계에 `free_click` 요소를 넣는 것도 지금처럼 받는다. 카드에 보이고 승인한 뒤에 누른다.

**탭 열기와 닫기는 카드 없이 바로 한다**(DECISION9).

| 도구 | 바뀐 결과 |
| --- | --- |
| `browser_tab_open` | 열었으면 `{ status: "ok", tab_id, site }`. 공개 웹 주소 검사와 막는 사이트 거절은 지금 그대로다. 브라우저가 꺼져 있으면 지금 실행기처럼 켠 뒤 연다. 먼저 살펴보기 트리(`ProactiveCheckGuard.checkOf` 가 있음)에서는 켜지 않고 `browser_stopped` 다. `BrowserTabControl.open` 이 켤지를 인자로 받는다 |
| `browser_tab_close` | 닫았으면 `{ status: "ok", closed, skipped }`. 탭 번호 하나라도 지금 목록에 없으면 지금처럼 아무것도 닫지 않고 `unknown_tab` 이다. 쥔 탭과 지킬 탭은 목록에 없으므로 닫히지 않는다. 사람 잠금이면 `human_held` 다 |

- 두 도구는 카드를 띄우던 자리에서 `BrowserTabControl.open`, `BrowserTabControl.close` 를 바로 부른다. 닫기의 주소 지문(`targets`)은 요청과 실행 사이에 틈이 없어 쓰지 않는다. 목록을 읽은 그 호출 안에서 닫는다.
- 여는 주소로 게시·결제 같은 동작을 알아보는 판정은 두지 않는다(DECISION10).
- 배포 때 이미 떠 있던 탭 열기·닫기 카드는 실행기가 없어 승인하면 실패로 끝난다(DECISION11).
- 사람이 없는 실행 가운데 사건 살펴보기(`EVENT`)와 아침 브리핑(`BRIEFING`)은 지금처럼 fos-ctx 의 안전 목록(`hermes/plugins/fos-ctx/tool_guard.py`)이 브라우저 도구를 막는다. 이 PR 은 그 목록을 바꾸지 않는다. 카드 없는 동작이 도는 사람 없는 실행은 단추 살펴보기, 매일 깨우기, 예약 작업이다.
- 개정(2026-12-11): 위 줄의 fos-ctx 안전 목록은 Hermes 내장 도구만 다룬다. fos-ctx 는 Control Plane MCP 도구를 묻지 않으므로, 브리핑 트리의 Control Plane 브라우저 도구는 지시 글로만 막혀 왔다. [아침 브리핑 맞춤 지침 설계](../../proactive/briefing-personalization/design.md) 의 "브리핑 트리의 브라우저 경계" 가 그 경계를 Control Plane 에 둔다. 그 범위(사용자가 브리핑에 등록한 웹 서비스의 사이트) 안에서는 이 절의 쓰기 판정을 넓혀 `role` 이 `tab`, `option` 인 요소, `aria-expanded` 가 붙은 링크, 정할 수 없는 누르기도 카드 없이 누른다. 켜고 끄는 요소, `aria-pressed` 단추, 사람만 할 요소, 꺼진 요소, 양식 제출 단추와 글 넣기는 그대로 막는다(스펙 DECISION31, 아직 구현하지 않았다)

### 두 번째 PR 체크 칸, 스위치, 고르기 칸 읽기

읽기 결과의 요소에 아래 칸을 더한다(스펙 DECISION67). 일반 글 칸의 현재 값은 [범용 읽기의 입력값 경계](../agent-browser/design.md#pr2-페이지-읽기)를 따른다(사용자 결정 2026-12-22).

| 칸 | 붙는 요소 | 값 |
| --- | --- | --- |
| `toggle: true` | `input[type=checkbox]`, `input[type=radio]`, `role` 이 `checkbox`, `radio`, `switch` 인 요소 | 켜고 끄는 요소다 |
| `checked` | 위 요소 가운데 상태를 정할 수 있는 것 | `input` 은 `checked`, 나머지는 `aria-checked` 가 `true` 나 `false` 일 때. `mixed` 이거나 속성이 없으면 칸이 없다. 칸이 없으면 상태를 모르는 것이다(스펙 DECISION71) |
| `selected` | `select` | 고른 선택지의 이름(80자). 고른 것이 없으면 칸이 없다 |
| `options`, `options_truncated` | `select` | 선택지 이름 목록. 칸 하나에 100개, 한 화면에 모두 400개까지다. 넘으면 자르고 `options_truncated` 를 참으로 둔다 |

- 읽기 식의 고르는 식에 `[role=switch]` 와 `summary` 를 더한다. 지금은 스위치 역할 요소를 고르지 않는다.
- 승인 지문은 단계의 대상이 `toggle` 요소일 때만 그 대상의 `checked` 를 함께 넣는다(DECISION14). 승인한 뒤 사람이 그 스위치를 바꿨으면 그 단계를 하지 않는다. 누르기는 상태를 뒤집으므로, 바뀐 상태에서 누르면 끄려던 알림 스위치를 켠다. 이름이 같은 대상 때문에 화면 전체 요소를 비교하는 목록(「PR3 화면 묶음 조작」 의 승인 지문)에는 `checked`, `selected` 를 넣지 않는다. 앞 단계가 누른 체크 칸 하나로 뒤 단계가 멈추지 않게 하려는 것이다.
- 카드의 단계 줄은 켜짐 상태로 쓴다. `checked: true` 인 요소의 누르기는 「「이름」 끄기」, `false` 는 「「이름」 켜기」, 모르면 지금처럼 「「이름」 누르기」 다.

### 두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때

지금 실행은 단계의 대상을 요소 번호(`ref`, 보이는 요소의 차례)로 찾는다. 체크 칸을 누르면 다른 칸이 사라지거나 생겨 뒤 단계의 번호가 밀리고, 그러면 남은 단계가 멈춘다. LinkedIn 의 「현재 이 프로젝트 작업 중」 을 켜면 종료 기간 칸이 사라진다(2026-10 실측). 그래서 실행이 대상을 다시 찾는 방법을 바꾼다(DECISION23).

- 승인 때 단계마다 대상의 「이름 열쇠」 를 적는다. 종류, 이름, 화면에서 종류와 이름이 같은 요소 가운데 몇 번째인지다. 실행 칸 `plan` 에 넣고 카드에는 보이지 않는다.
- 실행은 단계마다 화면을 다시 읽어 이름 열쇠로 대상을 찾는다. 먼저 지금처럼 같은 문서(문서 지문이 승인 때와 같음, `BrowserPageActs.unchanged`)인지 보고, 다른 문서면 멈춘다. 승인 때 이름이 하나뿐이던 대상은 지금도 그 이름의 요소가 정확히 하나일 때만 한다. 앞 단계 때문에 다른 요소가 생기거나 사라져도 그 단계를 한다.
- 승인 때 이름이 같은 요소가 여럿이던 대상(상품마다 있는 「담기」 같은)은 지금 규칙 그대로 그 화면의 요소 목록이 승인 때와 같아야 한다. 몇 번째인지만으로는 이웃 상품의 단추를 누를 수 있기 때문이다. 앞 단계가 화면 구성을 바꿨으면 그 단계에서 멈추고(`STOPPED`), 결과가 이어 가기로 돌아와 비서가 새 화면으로 다음 카드를 띄운다.
- 승인 때 보이지 않거나 꺼진 요소는 카드에 담지 못한다. 그래서 진행 중 표시를 꺼야 종료 기간 칸이 나타나는 절은 한 카드로 할 수 없다. 이 절만 카드가 두 장이다(DECISION25).
- 지침(세 번째 PR)은 켜고 끄는 누르기를 「저장」 바로 앞 단계로 둔다. 그러면 뒤에 남는 단계는 이름이 하나뿐인 「저장」 이라 멈추지 않는다.

### 두 번째 PR 문단 나눔과 고르기

`browser_page_act` 의 단계 모양이 넓어진다.

| `action` | 인자 | 하는 일 |
| --- | --- | --- |
| `click` | `ref` | 지금 그대로 |
| `type` | `ref`, `text` | 지금 그대로 내용을 모두 고른 뒤 바꿔 쓴다. `text` 의 `\n` 은 아래 표대로 넣는다 |
| `select` | `ref`, `option` | 고르기 칸에서 이름이 `option` 과 같은 선택지 하나를 고른다 |

| 칸 종류 | `\n` 이 든 `type` |
| --- | --- |
| 한 줄 입력 칸(`kind: input`) | 요청 때 `invalid_step` 으로 거절한다. Enter 가 양식을 제출할 수 있다 |
| 여러 줄 칸(`textarea`) | 글 전체를 `Input.insertText` 한 번으로 넣는다. 줄바꿈은 키 사건 없이 글로 들어간다 |
| 편집기(`kind: editor`) | `\n` 으로 나눈 조각마다 `Input.insertText` 로 넣고, 조각 사이에 격리된 실행 공간에서 `document.execCommand("insertParagraph")` 를 한 번 부른다. 빈 조각은 넣지 않고 문단 나눔만 한다 |

- **문단 나눔은 키 사건을 보내지 않는다(DECISION12).** `insertParagraph` 명령은 편집기에 `beforeinput`, `input` 사건(`inputType: insertParagraph`)만 보내고 `keydown` 을 보내지 않는다. Enter 키로 글을 보내는 메신저와 댓글 편집기는 대개 `keydown` 을 듣고 보내므로 글이 보내지지 않는다(스펙 DECISION68).
- 모바일 입력기를 받는 편집기 가운데는 `beforeinput` 의 문단 나눔을 보내기로 다루는 것이 있다. 이것은 막지 못하고 알아채기만 한다. 실행은 문단 나눔마다 그 편집기의 글에 앞 조각이 남아 있는지 요소 하나를 다루는 식으로 보고, 비었거나 편집기가 사라졌으면 남은 조각을 넣지 않고 멈춘다(오류 코드 `editor_cleared`). 사람은 카드에서 여러 문단 글을 그 칸에 넣는 것을 보고 승인했다. 대화 입력창에 여러 문단을 넣는 카드는 드물다고 보고 감당한다.
- `select` 는 요청 때 그 요소가 `select` 이고 꺼지지 않았으며 `options` 에 그 이름이 정확히 하나일 때만 받는다. 아니면 `invalid_step` 이고, 이름이 없으면 그 칸의 `options` 를 함께 돌려준다. 카드 줄은 「「이름」 에서 「선택지」 고르기」 다.
- 고르기 실행은 요소 하나를 다루는 식에 `op: select` 를 더한다. 같은 차례로 요소를 찾아 종류와 이름이 같은지 보고, 이름이 같은 선택지가 하나일 때만 그 값을 칸에 넣은 뒤 `input`, `change` 사건을 낸다. 격리된 실행 공간에서 값을 넣으므로 React 같은 화면 틀이 페이지 쪽에서 감싼 값 추적이 바뀐 값을 알아채고 `onChange` 를 부른다.
- 실행 칸 `plan` 의 단계는 `{ref, action, text?, option?}` 이다. `action` 이 `click`, `type`, `select` 가 아니면 그 단계를 읽지 않는다. `PageStep` 은 `boolean type` 대신 동작 종류를 갖는다.
- 넣을 글과 고를 선택지 이름이 카드 가림에 걸리면 지금처럼 카드를 띄우지 않는다(`text_not_displayable`). 카드는 칸 값을 줄바꿈 그대로 그리므로(`approval-card.tsx` 의 `whitespace-pre-wrap`) 문단이 보인다. 여러 줄 글의 단계는 첫 줄 「「이름」 에 넣기」 아래에 글을 두 칸 들여 쓴다. 다음 단계와 섞여 보이지 않게 하려는 것이다.

### 두 번째 PR 승인한 카드로 이어 가기

이 절은 두 번째 PR 의 크기 때문에 떼어 뒤의 이어 가기 PR 이 구현했다(PR #1027 본문의 「남은 범위」).

**이어 가는 카드인지는 결과를 전할 때 승인 줄로 정한다(DECISION15).** 아래를 모두 만족하는 줄이 이어 간다.

| 조건 | 까닭 |
| --- | --- |
| Control Plane 동작 가운데 `ControlPlaneActions.BROWSER_APPROVAL_TOOLS` 의 도구다. 지금은 `browser_page_act` 하나다 | 범용 「내 브라우저」 도구의 카드만 이어 간다(스펙 DECISION45). 탭 열기·닫기는 카드가 없어진다. 서비스 연결 스펙의 주의 카드처럼 새 브라우저 승인 카드는 이 집합에 더한다 |
| 상태가 `SUCCEEDED`, `FAILED`, `UNKNOWN` 이다 | 승인해 실행한 결과다. 거절과 만료는 지금처럼 알림 줄만 남긴다(스펙 DECISION46) |
| 넘기기(`ActionHandoff`)가 적히지 않았다 | 사람 몫 단추 앞에서 넘긴 카드는 「다 했어요」 로 이어 간다(스펙 DECISION46) |
| 오류 코드가 `human_held`, `taken_over` 가 아니다 | 사람이 브라우저를 쥐었거나 「직접 할게요」 로 가져갔다(스펙 DECISION52) |
| 줄의 `origin_execution_id` 의 트리가 사람이 없는 실행이 아니다(`SessionOwnerResolver.unattendedTree` 가 거짓) | 먼저 살펴보기(모든 계기), 매일 깨우기, 예약 작업과 그 결과를 전하는 turn 이 띄운 카드를 뺀다(스펙 DECISION51). 플러그인 도구의 사람 없는 실행 판정과 같은 자리다 |
| 깨우기 설정(`assistant.delegation-wake.enabled`)이 켜져 있다 | 끄면 지금 동작으로 돌아간다(스펙 DECISION48) |

- 줄만 보는 조건(도구, 상태, 넘기기, 오류 코드)은 도메인 `ControlPlaneActions` 가, 트리와 깨우기 설정은 애플리케이션 층 `ConnectorActionDetails` 가 본다. 판정은 `ConnectorActionDetails` 의 두 목록이 함께 쓴다. `undeliveredResults` 와 `resultsFor` 는 Control Plane 줄 가운데 이어 가는 줄만 더하고, `undeliveredClosures` 는 이어 가는 줄을 뺀다. 한 줄은 두 목록 가운데 하나에만 든다. 다시 전달에 쓰는 `resultsFor` 는 깨우기 설정을 보지 않는다. 자동 turn 으로 전한 뒤 깨우기를 꺼도 사용자가 고른 다시 전달에서 그 결과가 빠지지 않게 하려는 것이다.
- `ConnectorActionListener` 는 이어 가는 줄이 끝나면 플러그인 줄처럼 깨우기를 부른다. 그 뒤의 잠금, 전했다는 표시, 알림 줄 저장은 [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "플러그인 승인" 그대로다.
- 알림 줄은 지금 Control Plane 줄이 남기던 결과 글(「조작 3개를 했어요」 같은)을 그대로 쓴다. 모델 입력은 동작 이름, 상태, 오류 코드, 그 결과 글이다. 결과 글은 Control Plane 이 정한 글이라 `FAILED` 여도 넣는다. 화면 글과 넣은 글은 결과 글에 없다(스펙 DECISION46).
- 그 카드를 요청한 실행의 에이전트가 대화의 에이전트와 다르면 모델 입력에 「요청한 에이전트: 그 이름」 과 「그 일을 이어 가려면 그 에이전트에게 이 결과를 넘겨 이어서 맡긴다」 한 줄을 더한다(DECISION18). 맡은 에이전트가 이어 갈 상태(무엇을 승인받았고 무엇이 남았는지)는 그 에이전트의 지침이 작업 폴더 같은 자기 자리에 남긴다. Control Plane 은 일의 내용을 모른다.

**연속 상한은 카드를 승인할 때 새로 센다(DECISION16).** `ControlPlaneApprovals.begin` 의 트랜잭션에서, 이어 가는 도구이고 트리가 사람이 없는 실행이 아닌 줄을 승인하면 `ConversationWriter.resetAutoTurns` 로 그 대화의 자동 turn 수를 0 으로 돌린다. 사람이 메시지를 보낸 것과 같은 자리다. 승인 뒤 열린 자동 turn 이 띄운 다음 카드도 사람이 승인해야 하므로 사람 없이 끝없이 돌지 않는다.

**실패 결과는 까닭마다 오류 코드를 적는다(DECISION17).** 지금은 `ControlPlaneApprovals.record` 가 모든 실패를 `control_plane_failed` 하나로 적는다. `ControlPlaneActionOutcome` 에 오류 코드 칸을 두고, `BrowserPageActRunner` 와 `BrowserTabRunners` 가 아래 코드를 채우며, `record` 는 그 칸을 적는다. 코드가 없는 실패와 `approve` 의 예외 경로는 지금처럼 `control_plane_failed` 다. 모델은 이 코드로 다시 읽을지 사용자에게 물을지 정한다.

| 결과 | 오류 코드 |
| --- | --- |
| 화면이 승인 때와 달라 하지 않음 | `screen_changed` |
| 브라우저가 꺼져 있음 | `browser_stopped` |
| 탭이 없거나 다른 작업이 씀 | `unknown_tab` |
| 공개 웹이 아닌 주소(2026-12-09 개정 전에는 막는 사이트, `blocked_site`) | `non_public_address` |
| 스위치가 꺼짐 | `switched_off` |
| 사람이 쥐고 있었음 | `human_held` |
| 「직접 할게요」 로 가져감 | `taken_over` |
| 문단을 나누는 사이 편집기 글이 비었음 | `editor_cleared` |
| 사이트의 확인 창이 떠 있어 아무것도 하지 않음. 사람이 답해야 함 | `dialog_open` |
| 팝업 같은 다른 요소가 단추를 덮고 있어 아무것도 하지 않음 | `covered` |

중간에 멈춘 결과(`STOPPED`)는 지금처럼 `SUCCEEDED` 이고 결과 글에 한 수와 남은 수가 있다.
조작을 시작한 뒤 사이트의 확인 창이 떠서 멈춘 결과도 `SUCCEEDED` 다. 마지막 누르기가 이미 됐을 수 있어, 결과 글은 다시 부탁하라고 하지 않고 창에 답한 뒤 화면에서 결과를 확인하라고 한다. 사람이 가져갔으면 창이 떠 있어도 `taken_over` 다.

### 세 번째 PR LinkedIn 반영 지침

> 2026-12-26 사용자 결정으로 확인은 모든 절의 표를 보인 뒤 처음 한 번만 받는다. 지금 순서와 `runs/linkedin-sync.json` 의 상태는 [LinkedIn 흐름](flow.md#linkedin)이 갖는다. 절마다 카드를 띄우는 아래 내용은 구현 당시의 기록이다.

`career-connector` 에 「LinkedIn 프로필 반영」 절을 더한다(DECISION19). 칸 규칙과 멈춤 규칙도 이 절이 갖는다(스펙 DECISION11). 절이 시키는 흐름이다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  A[원고 linkedin.md 읽기, 언어 정하기]:::read --> B[LinkedIn 탭 찾기, 없으면 열기]:::free
  B --> C[프로필 화면과 프로젝트 목록 읽기, 접힌 글 펼치기]:::free
  C --> D[다른 칸만 변경 전후 표]:::talk --> E{먼저 물을 것이 없음}:::check
  E -- 예 --> F[다음 절을 다시 읽어 표의 변경 전 값과 대조]:::free
  F -- 다름 --> G[그 절의 표를 다시 보이고 멈춤]:::stop
  F -- 같음 --> H[편집 화면 열기, 편집 화면 읽기]:::free
  H --> I[쓰기 카드 한 장]:::card --> J[승인 결과로 자동 turn]:::talk
  J --> K[다시 읽어 넣으려던 값과 대조]:::free
  K -- 같음 --> F
  K -- 다름 --> L[그 절 실패, 남은 절 넣지 않음]:::stop
  F -- 남은 절 없음 --> M[절마다 결과 알리고 원고 고칠 안]:::talk
  classDef read fill:#dbeafe
  classDef free fill:#fef9c3
  classDef check fill:#ede9fe
  classDef card fill:#fed7aa
  classDef talk fill:#dcfce7
  classDef stop fill:#fee2e2
```

| 단계 | 지침이 정하는 것 |
| --- | --- |
| 원고 | `linkedin.md` 가 없으면 사이트를 읽지 않는다. 원고 본문이 주로 쓰인 언어를 정하고, 섞여 정할 수 없으면 묻는다 |
| 탭 | `browser_tabs` 에서 `linkedin.com` 탭을 하나 고르고, 없으면 `browser_tab_open` 으로 본인 프로필 주소(「구현 전 화면 확인」 이 정한 주소)를 연다. 반영 내내 그 탭 하나만 쓰고 끝나도 닫지 않는다. 필요한 링크가 읽기의 요소 상한(150개) 밖이라 목록에 없으면, 그 화면의 주소(본인 프로필 주소 뒤 `/details/projects/` 같은)를 새 탭으로 열고 앞 탭을 닫아 탭 하나를 지킨다 |
| 로그인 | 주소가 `/authwall` 로 끝나거나 로그인·보안 확인 화면이면 칸을 넣지 않고 멈춘다. 반영 중이면 넣은 절까지의 결과를 알린다 |
| 언어 | 프로필 화면의 언어 표시가 원고 언어와 다르면 카드를 띄우지 않고 멈춘다. 다른 언어 프로필이 있다는 표시는 알리기만 한다 |
| 읽기 | 헤드라인과 소개는 프로필 화면, 프로젝트는 목록 화면(`/details/projects/`)의 보이는 글로 읽는다. 「더 보기」 와 목록 링크는 `free_click` 이면 `browser_page_click`, 아니면 그 누르기만 담은 카드다. 펼친 뒤에도 「더 보기」 가 남거나 `page_text_truncated` 면 그 칸은 비교하지 않는다. 목록이 잘렸으면 「새 프로젝트」 를 올리지 않는다 |
| 비교 | 줄바꿈 모양과 앞뒤 공백만 맞춘 뒤 글자로 비교한다(스펙 DECISION13). 소개는 원고의 빈 줄과 문단 안의 줄을 모두 문단 경계로 본 모양과 비교한다. 범위 밖 칸은 원고에 적힌 것만 비교해 알린다 |
| 프로젝트 짝 | 이름으로 짝짓는다. 원고에만 있는 프로젝트는 「새 프로젝트」 다. 그때 사이트에만 있는 프로젝트가 함께 있으면 새로 더할지 그 프로젝트의 이름을 바꿀지 묻는다. 사이트에 같은 이름이 둘 이상이면 표에 올리지 않고 화면에서 고치라고 알린다(스펙 DECISION31) |
| 기간 | 원고에 진행 중이라고 적힌 프로젝트만 진행 중 표시를 켜고 종료 기간을 넣지 않는다. 종료월만 비고 진행 중이라는 말이 없거나 연도만 있으면 묻는다. 기간이 아예 없으면 사이트의 기간을 바꾸지 않고, 새 프로젝트는 기간 칸을 비워 둔다(스펙 DECISION26, DECISION56) |
| 표 | 원고 문장과 사용자 문장만 올리고 비서 문장은 "비서 제안". 표를 보인 같은 turn 에 확정한 표(절마다 변경 전 값과 넣을 값, 대화로 고친 문장 포함)를 작업 폴더의 `runs/linkedin-sync.json` 에 남기고 첫 절의 카드를 띄운다. 공개 여부, 기간, 프로젝트 이름 바꾸기처럼 물을 것이 있으면 그것만 먼저 묻는다(스펙 DECISION69 의 2026-12-03 개정) |
| 이어서 | 카드를 띄우기 직전에 그 절과 그 절에서 몇 번째 카드인지(칸 카드, 진행 중을 끈 뒤의 둘째 카드, 저장 카드)를 `runs/linkedin-sync.json` 에 적는다. 「이어서」 로 맡겨지거나 카드 결과를 받으면 그 파일과 지금 화면을 다시 읽는다. 진행 중인 절이 있으면 편집 화면을 떠나지 않고 그 절의 다음 카드를 띄운다. 떠나면 저장하지 않은 값이 사라진다. 진행 중인 절이 없으면 아직 넣지 않은 첫 절부터 잇는다. 절의 결과를 그 파일에 적고, 반영이 끝나면 그 파일을 지운다 |
| 절 순서 | 헤드라인, 소개, 원고 순서의 프로젝트. 프로젝트 하나가 한 절이다 |
| 편집 화면 | 편집 단추나 「프로젝트 추가」 를 누른 뒤 편집 화면을 읽는다. 화면에 보이는 글자 수 상한을 넘는 칸이 있으면 카드를 띄우지 않고 그 절의 표를 다시 보인다. 진행 중 체크 칸이나 인맥 알림 스위치가 있는데 `checked` 가 없으면 카드를 띄우지 않고 멈춘다 |
| 쓰기 카드 | 바꿀 칸만 담는다. 헤드라인과 소개는 편집기 `type`, 소개의 문단 경계는 `\n\n` 이다. 프로젝트 이름은 입력 칸, 설명은 여러 줄 칸 `type` 이고 원고의 줄바꿈 그대로다(스펙 DECISION72). 기간은 `select`, 관련 항목은 회사 이름과 같은 선택지가 하나일 때만 `select`. 진행 중 표시와 인맥 알림 스위치는 원고와 다를 때만 누르고, 「저장」 바로 앞 단계로 둔다. 마지막 단계는 「저장」 이다 |
| 진행 중 끄기 | 원고에서는 끝났는데 사이트가 진행 중이면 첫 카드에 다른 칸과 진행 중 끄기를 담는다(「저장」 없음). 그 결과가 오면 파일에 적은 차례를 보고 같은 편집 화면에서 나타난 종료 기간 칸과 「저장」 을 담은 둘째 카드를 띄운다(DECISION25) |
| 저장 카드 | 브라우저 도구가 사람 몫 단추를 다른 단계와 한 카드에 받지 않고 따로 받으라고 안내하면(서비스 연결 스펙의 사람 몫 단추 PR 뒤), 「저장」 을 뺀 칸 카드를 먼저 띄운다. 그 결과가 오면 대조하지 않고, 파일에 적은 차례를 보고 같은 편집 화면에서 「저장」 하나만 담은 카드를 띄우고, 그 결과가 온 뒤에 대조한다 |
| 저장 확인 | 「저장」 이 끝난 결과가 오면 프로필 화면이나 목록 화면을 다시 읽어 넣으려던 값과 비교한다. 새 프로젝트는 목록에 그 이름이 한 번만 있어야 「넣음」 이다 |
| 넘기기 | 「저장」 이 사람 몫이라 넘기기 카드가 뜨면 사용자의 「다 했어요」 뒤에 다시 읽는다. 값이 그대로면 그 절은 「실패」 이고 저장되지 않은 것 같다고 알린다 |
| 멈춤 | 실패, 거절, 만료, 대조가 다를 때 그 절에서 멈추고 남은 절은 「넣지 않음」 이다. 카드 결과가 오지 않은 채 사용자가 말하면 다시 읽어 어디까지 들어갔는지 확인한 뒤 알린다 |
| 끝 | 절마다 "넣음 / 실패 / 넣지 않음" 과 이유를 알리고, 넣은 절만 원고에 반영하고 무엇을 바꿨는지 알린다. 원고는 사용자가 쓴 모양 그대로 둔다 |

- 위 표의 화면 이름과 주소는 2026-10 실측이다. 화면이 다르면 지침은 「화면이 예상과 다름」 으로 멈춘 절과 대안(화면에서 직접 고치기)을 알리게 한다. 아래 「구현 전 화면 확인」 이 세 번째 PR 전에 맞춰 본다.
- 이어 맡기기: 카드 결과의 자동 turn 은 기본 비서가 받고, 모델 입력의 「요청한 에이전트」 줄(DECISION18)을 보고 커리어 담당에게 이어서 맡긴다. 커리어 담당은 확정한 표를 기본 비서의 맡기는 글이 아니라 작업 폴더의 파일에서 읽는다(DECISION24). 그래서 대화로 고친 문장과 「비서 제안」 으로 받아들인 문장이 맡김 사이에 사라지지 않는다.
- `career-connector` 의 설명 끝 「LinkedIn 사이트 반영에는 사용하지 않는다」 와 「하지 않는 일」 의 LinkedIn 줄을 지운다. 설명에 「LinkedIn 프로필 반영해 줘」 를 더한다. `assistant.json` 의 `description` 에 LinkedIn 반영을 한 구절 더한다.

## 실패와 일관성

- 쓰기의 원자성은 없다. 원티드는 칸을 벗어날 때 바로 저장된다. 그래서 칸 단위로 확인하고 첫 실패에서 멈춘다(스펙 DECISION5).
- 경쟁: 승인과 실행 사이에 다른 곳에서 고친 값은 지문으로 잡는다. 같은 칸을 동시에 고치는 두 실행은 막지 않는다. 한 사람이 쓰는 기능이고, 두 번째 실행은 첫 실행이 바꾼 값 때문에 지문이 달라 멈춘다.
- 재시도: 도구는 자동으로 다시 보내지 않는다. 실행 결과가 오지 않으면 비서는 `get_wanted_resume` 으로 다시 읽어 확인한다.
- 원티드 화면이나 API 가 바뀌면 읽기는 `stage` 를 남기고 멈춘다. 화면 탐색을 범용 읽기로 옮기는 일은 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 의 「옮길 순서의 방향」 을 따라 따로 한다.

### 두 번째 PR 의 실패와 일관성

- 카드 없는 누르기는 읽기와 누르기 사이에 화면이 바뀔 수 있다. 요소를 다루는 식이 같은 호출 안에서 종류, 이름, `free_click` 을 다시 보고, 다르면 누르지 않는다. 다른 실행이 쥔 탭과 넘기기 카드가 지키는 탭은 목록에 없어 누르지도 닫지도 않는다.
- 카드 없는 누르기와 탭 닫기는 사람이 쓰던 글을 잃게 할 수 있다(스펙 DECISION64). 사이트가 떠날지 묻는 창(`beforeunload`)을 띄우면 지금처럼 사람이 정한다. 도구는 그 창을 닫지 않는다.
- 이어 가는 줄은 결과 전달의 기존 경합 처리(전했다는 표시를 먼저 적은 쪽만 전함, ADR-075)를 그대로 쓴다. 같은 줄이 자동 turn 과 알림 줄로 두 번 가지 않는 것은 한 줄을 두 목록 가운데 하나에만 넣는 판정이 지킨다. 판정에 쓰는 값(도구, 상태, 넘기기, 오류 코드, 트리)은 실행이 끝난 뒤 바뀌지 않는다. 깨우기 설정만 바뀔 수 있고, 바뀌면 다음 전달부터 다른 목록으로 간다.
- 이어 간 자동 turn 이 다시 카드를 띄우고 사람이 거절하면 그 줄은 알림 줄만 남기고 흐름이 멈춘다. 사람 없이 이어지는 길은 없다.
- 호환과 배포 순서: 데이터 이전은 없다. 웹 이름표(`tool-label.ts`)는 모르는 도구 이름을 일반 이름표로 그리므로, 웹이 늦게 나가도 새 도구 줄이 깨지지 않고 사이트 이름만 빠진다. 배포 때 떠 있던 탭 열기·닫기 카드는 실패로 끝난다(DECISION11). 화면 조작 카드는 옛 `plan` 모양을 읽지만 이름 열쇠가 없으므로 지금처럼 번호로 대상을 찾는다. 승인 지문의 계산이 바뀌어 화면이 같아도 `screen_changed` 로 끝날 수 있다. 안전한 쪽의 실패라 다시 부탁하면 된다.

### 세 번째 PR 의 실패와 일관성

- LinkedIn 은 절마다 「저장」 으로 반영되고 여러 절을 한 번에 되돌리지 않는다. 그래서 절 단위로 확인하고 첫 실패에서 멈춘다(스펙 DECISION53).
- 카드를 띄운 뒤 승인할 때까지 다른 곳에서 바뀐 값은 대조하지 못한다(스펙 DECISION32). 범용 조작에 지문 대조가 없다는 것을 사용자가 알고 골랐다.
- 다시 읽은 값이 다르면 비서는 같은 카드를 다시 띄우지 않는다. 사용자가 다시 하자고 하면 새로 읽고 새 표로 시작한다.

## 다른 기능과의 순서

[대화로 하는 서비스 연결 스펙](../../connectors/chat-service-connection/spec.md)(확인 2026-12-01)도 범용 `내 브라우저` 조작을 바꾼다. 두 기능은 같은 파일(`browser-image/service/page-read.ts`, `McpBrowserTabTools`, `McpBrowserActPlan`, `ControlPlaneActions`, 기능 파일 `agent-browser.md`)을 고친다. 아래처럼 나눈다.

| 무엇 | 이 기능 | 서비스 연결 기능 |
| --- | --- | --- |
| 쓰기 판정과 승인 없는 누르기, 탭 열기·닫기 | 두 번째 PR 이 만든다. 탭 열기·닫기의 카드 실행기를 지운다 | 그 위에서 주의 카드를 더한다(그 스펙 PR6, DECISION70). 승인하면 탭을 여는 주의 카드는 PR6 이 자기 실행기를 만든다(그 스펙 DECISION75) |
| 체크 칸·스위치·고르기 칸 읽기, 고르기와 문단 나눔 | 두 번째 PR | 바꾸지 않는다 |
| 승인한 카드로 이어 가기 | 이어 가기 PR(두 번째 PR 에서 뗐다). 도구 집합 `BROWSER_APPROVAL_TOOLS` 로 판정한다 | 새 브라우저 승인 카드(주의 카드)를 그 집합에 더하면 같이 이어 간다. 사람이 없는 실행이 남긴 주의 카드는 이 판정의 트리 조건으로 빠진다(그 스펙 DECISION75) |
| 막는 사이트 목록 | 지금 그대로 쓴다. 승인 없는 동작도 막는 사이트를 열거나 누르지 않는다 | 목록을 지운다(그 스펙 PR6). 그 뒤에는 내부 주소 거절만 남는다 |
| 사람 몫 단추 | 지금 그대로다. 카드의 마지막 단계로만 받아 누르지 않고 넘긴다. 승인 없는 누르기로는 누르지 않는다 | 그 단추 하나만 담은 카드를 승인하면 비서가 누른다(그 스펙 PR7) |
| 브라우저를 켜는 때 | 열기가 꺼진 브라우저를 켜는 것은 지금 실행기와 같고, 먼저 살펴보기 트리에서는 켜지 않는다 | 필요할 때 저절로 만들고 켜는 때를 넓힌다(그 스펙 PR1). 먼저 살펴보기에서 켜지 않는 것은 같다 |
| 도구 줄의 상태 | 새 도구 `browser_page_click` 의 종류를 웹 `tool-kind.ts` 에 더한다 | 상태 줄(그 스펙 PR5)이 이 도구를 「웹 둘러보는 중」 으로 보인다 |
| LinkedIn 의 「저장」 | 세 번째 PR 의 지침이 두 경우를 모두 갖는다. 도구가 「저장」 을 따로 받으라고 안내하면 칸 카드 뒤에 저장 카드를 띄우고, 저장 결과가 온 뒤에 대조한다(DECISION21) | PR7 뒤에는 「저장」 이 따로 카드 한 장이 된다. PR7 의 거절 안내가 「사람 몫 단추는 그 단추만 담아 다시 부른다」 는 뜻을 담으면 지침을 고치지 않는다 |

**순서**

1. 이 기능의 두 번째 PR 이 먼저 머지된다. 서비스 연결 스펙이 PR6, PR7 의 선행 조건으로 「원티드·LinkedIn 스펙의 쓰기 판정」 을 적었다.
2. 서비스 연결의 PR1 부터 PR5 는 이 두 번째 PR 과 순서가 없다. PR5 가 먼저 나가면 이 두 번째 PR 이 새 도구를 상태 줄의 「웹 둘러보는 중」 에 더하고, 늦게 나가면 PR5 가 더한다.
3. 서비스 연결의 PR6 은 이 두 번째 PR 위에서 막는 사이트 판정을 지운다. 이 두 번째 PR 은 막는 사이트 판정을 새 자리에 더하지 않고 지금 자리(`BrowserTabControl` 의 목록과 읽기, `BrowserSiteBlocks`, 링크의 `blocked`)만 쓴다. 그래서 PR6 이 지울 곳이 늘지 않는다.
4. 이 기능의 세 번째 PR 은 두 번째 PR 을 배포하고 「구현 전 화면 확인」 을 마친 뒤에 낸다. 서비스 연결의 PR7 과는 순서가 없다(DECISION21).

**서로 두는 전제**

- 서비스 연결 스펙의 「코드에 남기는 최소 경계」(그 스펙 DECISION68 의 1)는 이 기능의 쓰기 판정(스펙 DECISION61)을 쓴다. 그래서 이 판정은 사이트 목록이나 사이트 이름 없이 요소의 성질로만 정한다(DECISION7).
- 이 기능은 서비스 연결 스펙이 바꾼 LinkedIn 결정(스펙 DECISION37, DECISION62, DECISION63 의 사람 몫 단추와 막는 사이트)을 받아들인다. 두 스펙의 결정이 부딪치는 곳은 찾지 못했다. 다만 서비스 연결 PR7 뒤에는 「저장」 이 사람 몫인 LinkedIn 편집 화면의 카드가 한 장에서 두 장(칸 넣기, 「저장」)이 된다. 지금도 그 화면은 카드 한 장과 넘기기 카드 한 장이라 사람이 하는 일의 수는 같다.

## LinkedIn 화면(옛 sync-profile 의 LinkedIn 참조, 2026-10 실측)

세 번째 PR 지침의 출발점이다. 실제 화면은 「구현 전 화면 확인」 에서 다시 본다.

fos-agents 이력의 `sync-profile/references/linkedin.md` 와 `linkedin_set_paragraphs.sh`, `linkedin_fill_project.sh`(`8dfb805a`)에서 옮긴 사실이다. 2026-11-30 지금 화면과 같은지는 확인하지 않았다.

- 절마다 편집 화면이 따로 있고, 「저장」 을 눌러야 반영된다. 원티드처럼 칸을 벗어날 때 저장되지 않는다.
- 편집 진입 주소는 본인 프로필 주소 뒤에 붙인다. 헤드라인은 `/edit/intro/`, 소개는 `/edit/forms/summary/new/`, 프로젝트 목록은 `/details/projects/`, 프로젝트 추가는 `/edit/forms/project/new/` 다. `https://www.linkedin.com/in/` 을 열면 로그인한 본인 프로필 주소로 간다.
- 헤드라인과 소개는 편집기(contenteditable)다. 소개는 문단마다 문단 나눔을 두 번 넣어야 저장 뒤에도 문단이 남는다. 줄바꿈이 든 글을 한 번에 넣으면 화면에서는 나뉘어 보여도 저장할 때 한 덩어리로 붙는다(다섯 문단 864자가 줄바꿈 없이 저장됐다).
- 프로젝트는 경력과 따로 등록하고 「관련 항목」 으로 프로필에 있는 경력이나 학력에 잇는다. 이름은 입력 칸, 설명은 여러 줄 칸이고, 시작·종료의 월과 연도는 고르기 칸이다. 「현재 이 프로젝트 작업 중」 을 켜면 종료 칸이 사라진다. 추가 폼은 대화상자가 아니라 본문에 그려진다. 2026-10 에 프로젝트 일곱 개를 하나씩 추가해 모두 한 번에 등록됐다.
- 로그인이 없으면 주소가 `/authwall` 로 끝나는 가입 화면으로 간다.
- 프로필 언어가 여럿이면 한국어와 영어 프로필을 따로 고쳐야 한다.
- 「저장」 단추가 양식 제출 단추인지, 편집 화면에 인맥에게 알리는 스위치가 있는지는 적혀 있지 않다.
- 대표 보유기술은 자동완성 목록에서 골라야 하고, 영문으로 치면 어색한 번역어가 나온다.

## 함께 고칠 문서

스펙의 결정이 바꾼 다른 스펙과 문서다. 「승인한 카드로 이어 가기」(REQ26, DECISION15 부터 DECISION18)는 두 번째 PR 에서 떼어 뒤의 이어 가기 PR 로 미뤘다. 그래서 각 줄을 고치는 PR 을 표에 적는다.

| 바꿀 곳 | 바꿀 내용 | 확정 근거 | 고치는 PR |
| --- | --- | --- | --- |
| [에이전트의 내 브라우저 조작 설계](../agent-browser/design.md) 의 "PR1 도구" 와 "PR3 화면 묶음 조작", [기능 파일](../agent-browser/flow.md) 의 "도구" | "승인 결과는 알림 줄로만 남고 에이전트를 깨우지 않는다" 를 REQ26 대로 바꾼다 | 사용자 2026-12-01(DECISION44) | 이어 가기 PR |
| [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "플러그인 승인" | "Control Plane 동작의 줄은 자동 turn 을 열지 않는다" 에 범용 "내 브라우저" 도구 카드의 예외를 둔다 | 사용자 2026-12-01(DECISION44), 작성자(DECISION45) | 이어 가기 PR |
| [에이전트의 내 브라우저 조작 스펙](../agent-browser/spec.md) 의 REQ3 과 DECISION8 | 「승인 전이나 거절 뒤에는 조작하지 않는다」 와 「같은 화면에서 할 조작을 묶어 승인받는다」 를 쓰기 단계에만 적용한다. 쓰기가 아닌 누르기와 탭 열기·닫기는 승인 없이 한다. 사람 몫 판정(REQ5, DECISION2)과 막는 사이트(REQ7)는 바꾸지 않는다 | 사용자 2026-12-01(DECISION60, DECISION61, DECISION63, DECISION64), 작성자(DECISION62) | 두 번째 PR |
| 같은 스펙의 REQ6 과 DECISION10 | 사람이 없는 실행에서도 쓰기가 아닌 누르기와 탭 열기·닫기는 승인 없이 한다. 쓰기 단계는 지금처럼 승인받거나 할 일로 남긴다 | 사용자 2026-12-01(DECISION60, DECISION64) | 두 번째 PR |
| 같은 스펙의 REQ4, DECISION1, DECISION13 | 사람 탭을 닫거나 다른 페이지로 옮기는 것을 화면 묶음 승인 없이 한다. 그래서 탭 정리(목록, 열기, 닫기)도 승인 없이 하고, 작성 중인 글이 사라지는 것을 승인 없이 감수한다. 입력값을 덮어쓰는 글자 넣기는 쓰기라 지금처럼 카드를 받는다 | 사용자 2026-12-01(DECISION63, DECISION64) | 두 번째 PR |
| [기능 파일](../agent-browser/flow.md) 의 "도구" | `browser_page_read` 가 체크 칸과 스위치의 켜짐 상태와 고른 선택지를 돌려주고, 쓰기가 아닌 누르기와 `browser_tab_open`, `browser_tab_close` 를 카드 없이 하는 동작을 옮긴다 | 사용자 2026-12-01(DECISION60, DECISION63), 작성자(DECISION67) | 두 번째 PR |
| [ADR-20261128 / agent-browser](../../../adr/ADR-20261128-agent-browser.md) 이 정한 「탭이나 화면을 바꾸는 동작은 늘 승인 카드로 한다」, [ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 에 둔 브라우저 예외 | 같은 방향이 아니다. 화면만 바꾸는 누르기와 탭 열기·닫기를 승인 없이 하므로 두 번째 PR 의 기술 설계가 이 부분을 대체하는 ADR 을 쓴다. 데이터를 바꾸는 동작은 사람이 승인해야만 일어난다는 부분은 그대로다 | 사용자 2026-12-01(DECISION60, DECISION63) | 두 번째 PR |
| [ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 의 결정 표 「연속 상한」 행 | 「사용자가 다시 질문하면 새로 센다」 에 「사람이 범용 「내 브라우저」 카드를 승인해 연 자동 turn 에서도 새로 센다」 를 더한다 | 사용자 2026-12-01(DECISION44), 작성자(DECISION47) | 이어 가기 PR |
| [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "플러그인 승인" | 승인 결과의 자동 turn 이 "위임 결과와 같은 잠금과 같은 연속 상한을 쓴다" 는 문장에, 범용 "내 브라우저" 카드를 승인해 연 자동 turn 은 연속 상한을 새로 센다는 예외를 더한다 | 사용자 2026-12-01(DECISION44), 작성자(DECISION47) | 이어 가기 PR |
| [ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 의 「브라우저 예외(2026-11-28)」 | 살펴보기 트리에서 실행되는 것을 「승인 카드로 승인한 탭과 화면 동작」 에서, 승인 없는 누르기(펼치기, 화면 옮기기)와 탭 열기·닫기까지 넓힌다. 쓰기 단계는 지금처럼 승인 카드로 승인한 것만 실행된다 | 사용자 2026-12-01(DECISION60, DECISION63, DECISION64) | 두 번째 PR |

두 번째 PR 이 구현과 함께 고친다. 지금 동작을 적은 문서가 구현과 어긋나지 않게 하려는 것이다([rule-52](../../../code-rules/rule-52.md)).

- [에이전트의 내 브라우저 조작](../agent-browser/flow.md) 의 "도구", "사람 몫 자동 멈춤", "뒤에 할 것" 과 그 [스펙](../agent-browser/spec.md) 의 REQ3, REQ4, REQ6, DECISION1, DECISION8, DECISION10, DECISION13, [설계](../agent-browser/design.md) 의 "PR1 도구" 와 "PR3 화면 묶음 조작" 에서 쓰기 판정과 승인 없는 동작, 고르기와 문단 나눔에 걸린 부분(위 표의 "두 번째 PR" 줄)

이어 가기 PR 이 구현과 함께 고쳤다.

- 위 표의 「이어 가기 PR」 줄과 기능 파일 「도구」 의 「승인 결과는 알림 줄로 남는다」 줄
- [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "플러그인 승인" 의 Control Plane 동작 줄과 연속 상한 문장
- [서비스 개념 스펙](../../agent/service-concepts/spec.md) DECISION21 의 「Control Plane 동작의 결과는 알림 줄로만」 에 브라우저 승인 카드 예외
- `ControlPlaneApprovals`, `ControlPlaneActions`, `BrowserPageActRunner` 의 클래스 주석에 있는 「승인 결과는 알림 줄로만 남고 에이전트를 깨우지 않는다」

세 번째 PR 은 [기능 파일](README.md) 의 LinkedIn 절을 지금 동작으로 고친다.

## 구현 전 화면 확인

두 번째 PR 을 배포한 뒤, 세 번째 PR 을 구현하기 전에 코디네이터가 사용자와 실제 LinkedIn 계정에서 확인한다(DECISION22). 저장하는 확인은 같은 글을 다시 저장하고, 인맥 알림 스위치를 끈 채로 한다. 결과는 이 절에 수치와 예·아니오로만 적는다.

| 확인할 것 | 아니면 |
| --- | --- |
| 본인 프로필로 가는 주소(`https://www.linkedin.com/in/` 인지 다른 주소인지) | 지침에 적을 주소를 그 결과로 정한다 |
| 편집 단추, 「더 보기」, 「모든 프로젝트 보기」 가 `free_click` 이다 | 그 누르기마다 카드가 한 장 더 뜬다(스펙 DECISION61). 지침은 바꾸지 않는다 |
| 프로필 화면과 목록 화면에서 필요한 링크와 단추가 읽기의 요소 상한(150개) 안에 든다 | 지침의 대안(그 화면 주소를 새 탭으로 열고 앞 탭 닫기)을 쓴다. 편집 단추가 상한 밖이면 그 절은 화면에서 고치라고 알린다 |
| 진행 중 표시를 켜고 끌 때 종료 기간 칸이 숨거나 나타난다 | 숨지 않으면 DECISION25 의 두 장 카드가 필요 없고 한 장에 담는다 |
| 소개 편집기에 `\n\n` 이 든 글을 넣고 저장하면 다시 읽은 소개의 문단 수가 같다 | 스펙으로 돌려보낸다. 소개를 이 기능에서 뺄지 사용자가 정한다(스펙 DECISION36 은 일부만 내지 않기로 했다) |
| 프로젝트 기간과 관련 항목이 기본 고르기 칸(`select`)이다 | 스펙 DECISION73 대로 두 번째 PR 의 범위를 넓힐지 사용자에게 다시 묻는다 |
| 진행 중 체크 칸과 인맥 알림 스위치의 `checked` 가 읽힌다 | 그 절은 카드를 띄우지 않고 멈춘다(스펙 DECISION71). 많은 절이 멈추면 사용자에게 알리고 다음을 묻는다 |
| 「저장」 이 사람 몫(`human_only`)인지 | 어느 쪽이든 지침은 같다(DECISION21). 결과는 카드 수를 알리는 데만 쓴다 |
| 프로젝트 설명의 줄바꿈이 저장 뒤에도 남는다 | 스펙 DECISION72 대로 소개와 같은 규칙으로 바꾼다. 지침 한 줄만 바뀐다 |

## 검증 전략

| 대상 | 경계 | 환경 |
| --- | --- | --- |
| REQ1, REQ4, REQ5, REQ6, REQ7, REQ11, REQ13 | 가짜 원티드 화면 fixture 와 가짜 중계. 테스트가 Bun 서버로 CDP HTTP 창구와 WebSocket 을 흉내 내고, 탭 안 표현식의 결과를 시나리오별로 돌려준다 | `bun test` |
| 탭 안 표현식(`wanted/page.ts`) | 개발 의존성 `happy-dom` 으로 원티드를 흉내 낸 작은 고정 화면에 식을 그대로 돌려 상자 찾기, `AMBIGUOUS`, `BOUNDARY`, 기간 단추, 고르기 창 안의 확인 단추, 화면 판정을 확인한다. 고정 화면의 구조는 가정이라 실제 화면은 실제 계정 확인에서 본다 | `bun test`, 실제 계정 |
| REQ3, REQ9 | 인자 검사(16KB, 범위 밖 칸, 중복)와 `assistant.json` 선언 테스트 | `bun test` |
| REQ10 | 스킬 검사 | `bun test` |
| REQ2, REQ8, REQ12 | 비서의 대화 흐름 | 배포 뒤 실제 계정 확인(코디네이터와 사용자) |
| REQ21, REQ27 의 읽기 식 | 지금 `browser-image/service/page-read.ts` 테스트의 고정 화면에 링크, `aria-expanded` 단추, `summary`, `href="#"` 링크, 양식 제출 단추, 체크 칸, 스위치 역할 요소, 고르기 칸을 두고 `free_click`, `toggle`, `checked`, `selected`, `options` 를 본다. Enter 를 받으면 글을 비우고 `보냄` 을 적는 가짜 편집기에 문단 나눔을 넣어 문단이 둘이 되고 보내지 않는 것을 본다 | 브라우저 테스트(실제 Chrome) |
| REQ21, REQ27 의 도구 | `McpBrowserTabToolsTest` 와 `BrowserPageActs` 테스트. 카드 없는 누르기, `needs_approval` 거절, 사람 몫 요소 거절, 탭 열기·닫기가 카드 없이 실행되고 막는 사이트와 쥔 탭이 그대로 막히는 것, `select` 단계와 한 줄 칸의 `\n` 거절, 켜짐 상태가 바뀐 스위치 단계를 하지 않는 것, 카드 줄의 「끄기」, 「고르기」 문구, 도구 줄의 사이트 이름만 남는 것 | backend 테스트 |
| 카드 없는 누르기의 옮기기 | `data-method="post"` 링크와 `onclick` 으로 기록을 남기는 링크를 카드 없이 누르면, 클릭 처리가 돌지 않고 그 `href` 로 GET 이동만 일어난다 | 브라우저 테스트 |
| 한 카드 안의 화면 구성 변화 | 체크 칸을 누르면 다른 칸이 사라지는 고정 화면에서, 체크 칸 뒤의 이름이 하나뿐인 「저장」 단계는 실행되고, 이름이 같은 요소가 여럿인 뒤 단계는 멈춘다. `beforeinput` 의 문단 나눔을 받으면 글을 비우고 「보냄」 을 적는 가짜 편집기에서는 남은 조각을 넣지 않고 `editor_cleared` 로 끝난다 | 브라우저 테스트 |
| REQ26 | Control Plane 통합 테스트(가짜 Hermes). 사람이 친 메시지의 turn 이 띄운 화면 조작 카드를 승인하면 자동 turn 이 열리고 모델 입력에 결과 글이 든다. 화면이 달라 하지 않은 결과도 연다. 거절, 만료, 넘긴 카드, `human_held`, `taken_over` 는 열지 않는다. 위임 결과를 전하는 turn 의 카드는 이어 간다. 먼저 살펴보기와 예약 작업의 카드는 알림 줄만 남는다. 카드 열한 장을 사용자 메시지 없이 차례로 승인해도 열한 번째까지 열린다. 깨우기 설정을 끄면 알림 줄만 남는다 | backend 통합 테스트 |
| REQ27 의 살펴보기 경계 | 먼저 살펴보기(매일 깨우기 포함)와 예약 작업 실행의 카드 없는 누르기와 탭 열기·닫기가 거절되지 않고, 같은 실행의 글자 넣기는 카드를 받는다 | backend 통합 테스트 |
| 두 번째 PR 의 실제 브라우저 | LinkedIn 이 아닌 공개 페이지에서 접힌 글 펼치기, 링크로 옮기기, 탭 열기·닫기가 카드 없이 되고 스위치를 바꾸는 카드를 승인하면 자동 turn 이 이어지는지 본다. 실제 「내 브라우저」 에서만 보이는 동작이라 기능 묶음 문항으로 대신하지 않는다(AGENTS.md 「운영」) | 배포 뒤 사람 계정 한 번 왕복 |
| REQ14 부터 REQ20, REQ22 부터 REQ25 | 커리어 플러그인의 스킬 검사(`connectors/career/plugin/scripts/agent-skills.test.ts`)가 절과 설명을 보고, 반영 흐름은 실제 계정 확인에서 본다. 사람이 연결한 계정이 필요해 기능 묶음 문항으로 대신하지 못한다(스펙 DECISION9) | `bun test`, 배포 뒤 실제 계정 확인(코디네이터와 사용자) |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 실행 모델 | 동기 실행에 45초 제한. 네이버 블로그의 분리 작업 프로세스는 쓰지 않는다 | 작성자 | 칸 하나가 몇 초라 보통 한 번에 끝난다. 작업 파일과 조회 도구가 늘지 않는다. 넘치면 스펙 DECISION20 의 「나눠 승인」 과 같은 길로 간다 |
| DECISION2 | 기간 확인 방법 | 편집 화면을 다시 열어 기간 단추 글을 읽는다 | 작성자 | API 의 기간 키 이름을 확인한 근거가 없다. 화면은 서버 값으로 다시 그려진다 |
| DECISION3 | CDP client | 커리어 플러그인 안에 따로 쓴다. 새 의존성 없음 | 작성자 | 옮기기 전에는 다른 저장소라 가져올 수 없었다. Bun 의 `fetch` 와 `WebSocket` 으로 충분하다 |
| DECISION4 | 로그인 링크 | `https://www.wanted.co.kr/cv/list` | 작성자 | 로그인돼 있지 않으면 원티드가 로그인 화면으로 보낸다 |
| DECISION5 | 칸 id 와 화면 칸 찾기 | 칸 id 는 API 차례의 순번. 화면 칸은 서버의 지금 제목과 같은 제목 칸이 하나인 상자로 찾는다 | 작성자 | API 항목 id 키를 확인한 근거가 없고, 화면 차례가 API 차례와 같다는 근거도 없다. 제목이 유일하지 않으면 멈춘다 |
| DECISION6 | 이력서 목록 읽기 | 목록 화면의 카드 대신 목록 화면이 부르는 목록 API 의 `key` 로 읽는다 | 작성자 | 2026-11-29 원티드 목록 카드가 링크 없는 단추로 바뀌어 화면에서 키를 얻지 못했다(#913) |
| DECISION7 | 쓰기가 아닌 누르기의 판정(스펙 DECISION61) | 읽기 식이 요소의 성질로 정한다. 다른 문서로 가는 `http`, `https` 링크와 `aria-expanded` 단추, `<summary>` 만 쓰기가 아니다. 켜고 끄는 요소, 선택지, 탭 모양 요소, 사람 몫 요소, 양식 제출 단추는 늘 쓰기다. 링크는 누르지 않고 그 `href` 로 탭을 옮긴다 | 작성자 | 링크를 누르면 사이트의 클릭 처리(`data-method`, `onclick`)가 POST 나 API 호출을 할 수 있다. `href` 로 옮기면 같은 주소를 새 탭으로 여는 것과 같은 GET 하나이고, 탭 열기는 이미 카드가 없다(스펙 DECISION63). `aria-expanded` 는 접고 펴는 요소의 표준 표시다. 버린 대안: 모델이 누르기마다 「옮기기」 라고 밝히게 하는 방법은 웹 글에 속은 모델이 쓰기 단추를 옮기기라고 부를 수 있다. 이름 글자 규칙(「더 보기」, 「편집」)은 사이트와 언어마다 달라 넘치거나 모자란다 |
| DECISION8 | 카드 없는 누르기의 길 | 새 도구 `browser_page_click` 이 `free_click` 요소 하나만 바로 누른다. `browser_page_act` 는 늘 카드다 | 작성자 | 도구 하나가 한 가지로만 동작해야 모델이 결과를 「했다」 와 「카드가 떴다」 로 헷갈리지 않는다. `browser_page_act` 가 단계에 따라 바로 하거나 카드를 띄우면, 섞인 단계의 결과가 반쯤 한 것인지 모델이 알기 어렵다. 한 번에 하나만 누르면 누른 뒤 바뀐 화면을 다시 읽고 다음을 정한다 |
| DECISION9 | 탭 열기와 닫기(스펙 DECISION63) | 같은 도구 이름으로 카드 없이 바로 한다. 열기는 새 탭 번호를 돌려준다. 먼저 살펴보기 트리에서는 꺼진 브라우저를 켜지 않는다 | 작성자 | 이름을 바꾸면 지침과 웹 이름표가 함께 바뀐다. 탭 번호를 돌려주면 연 탭을 바로 읽는다. 살펴보기가 브라우저를 켜지 않는 것은 서비스 연결 스펙 DECISION61 과 같은 경계이고, 지금도 살펴보기에서 켜는 일은 사람이 열기 카드를 승인할 때만 일어난다 |
| DECISION10 | 여는 주소로 게시·결제 같은 동작을 미리 알아볼지(스펙 DECISION63 이 넘긴 질문) | 두지 않는다 | 작성자 | 주소만으로 알아보려면 사이트마다 주소 규칙 목록이 필요하고, 서비스 연결 스펙 DECISION66 이 사이트 목록을 두지 않기로 했다. 주소를 여는 것만으로 쓰는 사이트는 드물고, 같은 주소는 링크 누르기로도 닿는다. 내부 주소를 열지 않는 검사는 그대로다 |
| DECISION11 | 배포 때 떠 있던 탭 열기·닫기 카드 | 실행기를 지운다. 승인하면 실행기가 없는 줄의 지금 실패 글(「요청 내용을 읽을 수 없어 실행하지 않았어요」)로 끝나고 사용자가 다시 부탁한다 | 작성자 | 카드는 24시간 뒤 만료된다(`approval-ttl`). 하루를 위해 두 실행기와 요청 코드를 남기면 승인 경계가 두 갈래로 읽힌다. 동작 이름과 카드 제목(`ControlPlaneActions` 의 정책)은 지난 줄이 카드로 보이도록 남긴다 |
| DECISION12 | 편집기의 문단 나눔(스펙 DECISION68) | 조각 사이에 `document.execCommand("insertParagraph")` 를 부른다. 여러 줄 칸은 글 그대로 넣고, 한 줄 칸은 거절한다 | 작성자 | 키 사건 없이 `beforeinput` 의 문단 나눔만 보내므로 Enter 로 보내는 편집기도 보내지 않는다. 버린 대안: CDP 로 Enter 키를 보내면 메신저가 보낸다. `\n` 을 한 번에 넣으면 LinkedIn 이 저장할 때 문단을 붙였다(2026-10 실측). Shift+Enter 는 보내지 않지만 문단이 아니라 줄바꿈이라 같은 문제가 남는다. LinkedIn 에서 저장 뒤에도 문단이 남는지는 「구현 전 화면 확인」 이 본다 |
| DECISION13 | 고르기 칸 | 선택지를 이름으로 고르고, 읽기가 선택지 이름을 돌려준다. 값은 격리된 실행 공간에서 넣고 `input`, `change` 사건을 낸다 | 작성자 | 선택지 이름은 사이트가 정한 고정 이름이라 사람이 쓴 글이 아니다(스펙 DECISION67). 선택지 값(`value`)은 사람이 카드에서 알아볼 수 없다. 키보드로 고르면 선택지 순서와 글자 찾기에 기대 틀릴 수 있다. 상한(칸 하나 100개, 화면 400개)은 연도 목록 하나가 들어가고 읽기 결과가 지금의 글 상한을 크게 넘지 않는 크기다 |
| DECISION14 | 스위치를 누르는 단계의 승인 | 대상이 켜고 끄는 요소면 승인 지문에 켜짐 상태를 넣고, 카드에 「끄기」, 「켜기」 로 보인다 | 작성자 | 누르기는 상태를 뒤집는다. 승인한 뒤 사람이 바꾼 스위치를 누르면 끄려던 인맥 알림을 켠다(스펙 REQ25). 글자 넣기와 고르기는 결과가 같은 값이라 상태를 넣지 않는다 |
| DECISION15 | 이어 갈지 정하는 자리 | 결과를 전할 때 승인 줄의 도구, 상태, 넘기기, 오류 코드, 트리, 깨우기 설정으로 정한다. 새 칸을 두지 않는다 | 작성자 | 판정에 쓰는 값이 모두 줄과 실행 트리에 이미 있다. 요청 때 표시를 적어 두면 깨우기 설정을 끈 것을 반영하지 못한다. 플러그인 도구의 사람 없는 실행 판정(`SessionOwnerResolver.unattendedTree`)과 같은 자리를 쓴다 |
| DECISION16 | 연속 상한을 새로 세는 때(스펙 DECISION47) | 이어 가는 카드를 사람이 승인하는 트랜잭션에서 자동 turn 수를 0 으로 돌린다 | 작성자 | 자동 turn 을 열기 전에 상한을 보므로 결과를 전할 때 돌리면 이미 늦다. 사람이 승인한 순간이 사용자 메시지와 같은 사람의 행동이다 |
| DECISION17 | 화면 조작 실패의 오류 코드 | 까닭마다 코드를 적는다 | 작성자 | `FAILED` 결과의 모델 입력은 오류 코드를 받는다. 이어 간 비서가 「화면이 달라 하지 않음」 과 「브라우저가 꺼짐」 을 구분해야 다시 읽을지 사용자에게 물을지 정한다. 「직접 할게요」 는 코드로만 이어 가기에서 뺄 수 있다 |
| DECISION18 | 위임 자식이 띄운 카드의 결과 | 자동 turn 은 지금처럼 대화의 에이전트가 받고, 모델 입력에 요청한 에이전트의 이름을 넣어 그 에이전트에게 이어 맡기게 한다 | 작성자 | 자동 turn 을 자식 에이전트의 session 으로 보내는 길은 없고 새로 만들면 위임 결과 전달([ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md))을 바꾼다. LinkedIn 은 커리어 담당이 하고 기본 비서가 결과를 받으므로, 누구의 일인지 입력에 있어야 이어 맡긴다. 플러그인 도구의 결과 입력은 바꾸지 않는다 |
| DECISION19 | LinkedIn 지침의 자리 | `career-connector` 에 절 하나를 더한다. 새 스킬을 만들지 않는다 | 작성자 | 원고 파일, 공개 범위, 승인 규칙을 같은 스킬이 이미 갖는다. 스킬을 나누면 원고 고치기 절차가 두 곳에 생긴다 |
| DECISION20 | LinkedIn 의 대조에 쓰는 화면 | 프로필 화면과 프로젝트 목록 화면의 보이는 글로 대조한다. 저장된 상태는 편집 화면 바깥에서 확인한다 | 작성자 | 프로필과 프로젝트 목록은 저장된 값을 서버가 다시 그린 화면이다(스펙 REQ14). 일반 글 칸의 현재 값은 2026-12-22 사용자 결정에 따라 범용 읽기로 확인할 수 있다 |
| DECISION21 | LinkedIn 의 「저장」 이 사람 몫일 때 | 지침은 「저장」 을 마지막 단계로 두고 도구의 안내를 따르게 한다. 지금은 넘기기 카드, 서비스 연결 스펙의 사람 몫 단추 PR 뒤에는 칸을 넣는 카드와 「저장」 하나만 담은 카드 두 장이다 | 작성자 | 서비스 연결 스펙이 원티드·LinkedIn 스펙 DECISION37 을 「사람 몫 단추도 그 단추만 담은 카드를 승인하면 비서가 누른다」 로 바꿨다(그 스펙 DECISION56). 지침이 도구의 거절 안내를 따르면 어느 PR 이 먼저 나가도 지침을 다시 고치지 않는다 |
| DECISION22 | 실제 LinkedIn 화면의 확인 시점 | 두 번째 PR 을 배포한 뒤, 세 번째 PR 을 구현하기 전에 코디네이터가 사용자와 실제 계정에서 「구현 전 화면 확인」 을 한다 | 작성자 | 문단 나눔과 판정이 실제 LinkedIn 에서 맞는지는 두 번째 PR 의 코드로만 확인할 수 있다. 사람이 연결한 계정이라 CI 에서 하지 못한다(스펙 DECISION9). 이 설계를 쓰는 동안에는 사용자의 계정에 들어가지 않았다 |
| DECISION23 | 한 카드 안에서 대상을 다시 찾는 방법 | 실행이 단계마다 같은 문서인지 본 뒤 대상을 종류, 이름, 같은 이름 가운데 몇 번째인지로 다시 찾는다. 승인 때 이름이 하나뿐이던 대상은 다른 요소가 생기거나 사라져도 한다. 이름이 같은 대상이 여럿이면 지금처럼 화면 요소 목록이 같아야 한다 | 작성자 | 체크 칸을 누르면 다른 칸이 숨거나 나타나 번호가 밀린다. 번호로 찾으면 그 뒤 단계가 모두 멈추고 카드가 늘어난다. 이름이 같은 대상의 엄격한 비교는 이웃 상품의 단추를 누르지 않게 하려고 남긴다(에이전트의 내 브라우저 조작 설계의 「PR3 화면 묶음 조작」) |
| DECISION24 | 맡김 사이에 LinkedIn 반영 상태를 두는 곳 | 커리어 담당의 지침이 확정한 표, 절마다의 결과, 진행 중인 절과 그 절의 몇 번째 카드인지를 작업 폴더 `runs/linkedin-sync.json` 에 남기고 「이어서」 로 맡겨지면 읽는다. 진행 중인 절이 있으면 편집 화면을 떠나지 않고 그 절의 다음 카드를 띄운다 | 작성자 | 카드 결과는 기본 비서가 받고 커리어 담당은 새로 맡겨진다. 기본 비서의 맡기는 글에 표를 옮기게 하면 그 지시를 둘 곳이 기본 비서의 공통 지시뿐이고, 일의 내용을 Control Plane 이 알게 된다. 작업 폴더는 원고 파일이 이미 있는 그 담당의 자리다 |
| DECISION25 | 진행 중 표시를 꺼야 종료 기간 칸이 나타나는 절의 카드 | 그 절만 카드 두 장이다. 첫 장은 다른 칸과 진행 중 끄기, 둘째 장은 나타난 종료 기간과 「저장」 이다. 둘째 장은 이어 가기로 저절로 뜬다. 스펙 REQ15 의 「편집 화면마다 쓰기 카드 한 장」 의 예외다(스펙 DECISION74) | 사용자 2026-12-01 | 카드는 화면에 보이는 칸만 담는다(DECISION23). 버린 안은 앞 단계 뒤에 나타날 칸을 이름만으로 미리 담는 것이었다. 사람이 화면에 없는 칸을 승인하게 되고, 이름을 잘못 짐작하면 어차피 멈춘다. 이 경우는 프로젝트가 끝났을 때 한 번 생긴다 |

## 도메인 규칙

도메인 규칙 변경 없음: 스펙이 바꾼 규칙이 없다.

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 비서 웹의 사이트 반영은 MCP 서버가 "내 브라우저" 중계로 한다 | architecture | 옮기기 전 fos-agents 의 ADR-145 가 남겼고 이 저장소로는 옮기지 않았다. 지금 방향은 [ADR-20261129 / plugin-safety-boundary](../../../adr/ADR-20261129-plugin-safety-boundary.md) 가 갖는다. 그 ADR 은 화면 탐색을 범용 도구로 옮기고 플러그인에는 안전 경계만 두기로 했다 | [지금의 원티드 반영 흐름](flow.md#원티드) |
| 스펙 DECISION60 부터 DECISION64, 이 설계의 DECISION7 부터 DECISION11 | architecture | 새 ADR [ADR-20261201 / browser-write-approval](../../../../backend/docs/adr/ADR-20261201-browser-write-approval.md). [ADR-20261128 / agent-browser](../../../adr/ADR-20261128-agent-browser.md) 이 정한 "탭이나 화면을 바꾸는 동작은 늘 승인 카드로 한다" 와 [ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 에 둔 브라우저 예외를 일부 대체하고, 두 ADR 의 "대체된 부분" 에 적는다 | 이 설계의 "두 번째 PR 쓰기 판정과 승인 없는 동작", 구현한 뒤에는 [에이전트의 내 브라우저 조작](../agent-browser/flow.md) 의 "도구" |
| 스펙 DECISION44, DECISION47, 이 설계의 DECISION15, DECISION16 | architecture | 새 ADR [ADR-20261201 / browser-approval-wake](../../../../backend/docs/adr/ADR-20261201-browser-approval-wake.md). [ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 결정 표의 연속 상한 행을 일부 대체하고 그 ADR 의 "대체된 부분" 에 적는다 | 이 설계의 "두 번째 PR 승인한 카드로 이어 가기", 구현한 뒤에는 [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "플러그인 승인" |
| DECISION12 부터 DECISION14, DECISION17 부터 DECISION25 | 필요 없음 | 범용 조작의 동작 방법과 지침의 자리라 이 설계와 기능 파일이 갖는다. 되돌릴 때 데이터나 외부 계약을 바꾸지 않는다 | 이 설계, 구현한 뒤에는 [에이전트의 내 브라우저 조작](../agent-browser/README.md) 과 [기능 파일](README.md) |
