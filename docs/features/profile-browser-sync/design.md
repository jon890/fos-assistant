# 비서 웹에서 원티드 프로필 반영 기술 설계

옮긴 출처: fos-agents 의 `career-os/docs/features/profile-browser-sync/design.md`. 원티드 PR 들이 머지된 지금 코드에 맞춰 경로와 동작을 고쳤다. <!-- ref-ignore: 닫은 fos-agents 저장소의 옛 경로다 -->

스펙: [`spec.md`](spec.md). 원티드 기준이다. LinkedIn 은 커리어 플러그인 도구를 두지 않고 범용 「내 브라우저」 조작과 스킬 지침으로 반영한다(스펙 DECISION35). 그 설계는 다음 단계에서 이 문서에 더한다. 아래의 브라우저 연결과 실행 규칙은 원티드에만 쓴다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | READ 도구 `get_wanted_resume` 가 「내 브라우저」 중계로 새 탭을 열고, 원티드 탭 안에서 이력서 API 를 불러 칸 목록을 만든다. 칸마다 `field`, `label`, `value`, `fingerprint` 를 돌려준다 |
| REQ2 | 비교와 표는 비서가 한다. 도구는 비교에 쓸 지금 값과 칸 이름을 준다. 스킬 `career-connector` 에 「원고와 비교해 다른 칸만 표로」 순서를 둔다 |
| REQ3 | WRITE 도구 `update_wanted_resume` 를 `risk: WRITE`, `approval: required`, `outbound: true`, `grant: false` 로 선언한다. 대화 허락은 선언하지 않는다. 승인 인자 16KB 상한은 Control Plane 이 승인 전에 막으므로, 「16KB 를 넘을 변경은 칸을 나눠 부른다」 를 도구 설명에 둔다. 플러그인의 16,000바이트 검사는 실행 단계의 보조 검사다 |
| REQ4 | 실행은 칸마다 「서버 값 다시 읽기, 지문 대조, 화면 칸 확인, 넣기, 서버 값 다시 읽기, 글자 대조」 를 한 칸씩 한다. 글 칸은 API 로, 기간 칸은 편집 화면을 새로 열어 다시 읽는다 |
| REQ5 | 실행 결과는 `isError` 없는 결과의 `results[]` 에 칸마다 `inserted`, `failed`, `not_inserted` 와 이유를 담는다. 첫 실패나 지문 불일치에서 루프를 끝낸다. 실행의 멈춤은 모두 `status: "stopped"` 이고 오류로 내지 않는다. 예외는 아무 칸도 건드리기 전의 `CAREER_BROWSER_UNREACHABLE` 과 `CAREER_WANTED_RESUME_NOT_FOUND` 둘뿐이다. 승인한 실행의 오류는 선언한 코드만 에이전트에게 가서 칸별 결과가 사라진다([ADR-092](../../adr/ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-어휘와-정수-세부만-에이전트까지-전한다.md)) |
| REQ6 | 읽기 도구는 원티드 탭이 로그인·보안 확인 화면이거나 목록 API 가 401, 403 이면 `isError` 없는 넘기기 결과(`need: "login"`)를 돌려주고 탭을 남긴다. 쓰기 도구는 같은 화면에서 넘기기 모양을 내지 않고 `status: "stopped"` 와 칸별 결과(남은 칸 `not_inserted`, 이유 `login_required`)를 돌려준다. 도구 설명이 「`get_wanted_resume` 을 다시 불러 카드를 띄운다」 를 시킨다(스펙 DECISION24) |
| REQ7 | 넣기 전에 칸을 찾지 못하거나 화면 칸 값이 서버 값과 다르면 그 칸을 `not_inserted`(`page_changed`)로 적고 멈춘다. 넣는 도중 화면이 기대와 다르면 `failed`(`page_changed`)다. 읽기 도구는 같은 경우 `CAREER_WANTED_PAGE_CHANGED` 오류를 내고 멈춘 단계 `stage` 를 함께 낸다. 도구 설명이 대안(화면에서 직접 고치기)을 안내한다 |
| REQ8 | 원고는 작업 폴더의 `wanted.md` 파일이다. 스킬이 반영 뒤 「넣은 칸만 원고에 반영」 을 시키고, 고치기는 파일 도구로 한다 |
| REQ9 | 읽기 결과의 `outOfScope`(기술, 링크, AI 활용 경험의 지금 값)는 읽기만 한다. 쓰기 인자의 `field` 는 `about` 과 프로젝트 칸 모양만 허용한다 |
| REQ10 | 스킬 `career-connector` 의 「원티드 프로필 반영」 절에 반영 순서를 짧게 둔다. 칸 규칙과 결과 상태의 뜻은 도구 설명에 둔다(스펙 DECISION11) |
| REQ11 | `CAREER_BROWSER_URL` 이 비었거나 중계가 답하지 않으면 탭을 열기 전에 `CAREER_BROWSER_UNREACHABLE` 로 끝낸다 |
| REQ12 | 스킬에 「원고 문장과 사용자 문장만, 비서가 쓴 문장은 『비서 제안』」 을 둔다. 도구는 관여하지 않는다 |
| REQ13 | `resumeKey` 없이 부르면 원티드 목록 화면이 부르는 목록 API 를 탭 안에서 불러, 하나면 그 이력서를, 여럿이면 `status: "choose"` 와 `resumes[]`(키, 제목, 고친 날짜)를 돌려준다. 파일로 올린 이력서는 편집 화면이 없어 뺀다. 쓰기 인자에 `resumeKey` 와 `resumeTitle` 이 필수다 |

## 책임과 경계

경로는 `connectors/career/plugin/src/` 기준이다.

| 위치 | 책임 |
| --- | --- |
| `browser/cdp.ts` | 중계 주소로 Chrome 디버깅 HTTP 창구와 WebSocket 을 부르는 작은 CDP client. 사람 잠금(423, close 4423)을 `CAREER_BROWSER_IN_USE` 로 바꾼다. 원티드를 모른다 |
| `wanted/page.ts` | 원티드 탭 안에서 돌릴 표현식(목록 API 읽기, 이력서 API 읽기, 글 칸 넣기, 기간 넣기, 화면 칸 값 읽기). 지운 `sync-profile` 의 zsh 스크립트를 옮긴 것이다 |
| `wanted/fields.ts` | 순수 로직. API 응답을 칸 목록으로 바꾸기, 정규화와 지문(스펙 DECISION13), 칸 id 모양, 인자 검사와 16KB 검사 |
| `wanted/tools.ts` | 두 도구의 흐름. 탭 열기와 닫기, 로그인 판정, 실행 루프와 시간 제한, 결과 모양, 멈춘 단계 `stage` |
| `tools.ts`, `../assistant.json` | 도구 등록과 선언. `CareerTools.call` 에 두 도구가 있다 |

데이터는 원티드 서버가 갖는다. 플러그인은 아무것도 저장하지 않는다. 읽기 도구가 넘기기로 남긴 탭 번호만 프로세스 메모리에 두고 같은 프로세스의 다음 호출이 닫는다([ADR-20261111 / connector-handoff](../../adr/ADR-20261111-connector-handoff.md) 의 남긴 탭 규칙). 쓰기 도구는 승인한 실행이 대화와 다른 프로세스에서 돌아 그 메모리를 나누지 못하므로 탭을 남기지 않고 늘 닫는다.
의존 방향은 `wanted/tools.ts → wanted/page.ts, wanted/fields.ts, browser/cdp.ts` 다. LinkedIn 은 이 CDP client 를 쓰지 않는다(스펙 DECISION35).
CDP client 는 네이버 블로그 플러그인의 것과 같은 계약(중계 경로, `Origin` 없음, 프록시 env 지우기, 사람 잠금 신호)으로 따로 쓴 것이다.

## 인터페이스와 데이터

### 선언(`assistant.json`)

- `owner_browser_env: "CAREER_BROWSER_URL"`. 비서 웹 설치가 값을 준다. 설치본 선언 `.mcp.json` 에는 `"CAREER_BROWSER_URL": "${CAREER_BROWSER_URL}"` 로 넣는다. 서버 env 와 선언이 맞지 않는 플러그인은 카탈로그에서 빠진다([플러그인 만들기](../../../hermes/connectors/README.md)). 노트북 Claude Code 는 변수가 없어도 서버를 띄우고 `${CAREER_BROWSER_URL}` 글자를 그대로 넘긴다(2026-11-20 실측). 서버는 `${` 로 시작하는 값을 없는 값으로 보아 두 도구가 `CAREER_BROWSER_UNREACHABLE` 로 끝난다.
- `owner_browser_login_url: "https://www.wanted.co.kr/cv/list"`. 로그인돼 있지 않으면 원티드가 로그인 화면으로 보낸다. 로그인 화면 주소를 직접 적지 않아 원티드가 로그인 주소를 바꿔도 링크가 깨지지 않는다(스펙 DECISION10).
- 오류 코드와 공통 어휘의 원본 표는 [플러그인 연결](../connector.md) 의 「커리어 플러그인 오류 코드」 다. 이 기능이 더한 코드는 `CAREER_BROWSER_UNREACHABLE`, `CAREER_BROWSER_IN_USE`, `CAREER_WANTED_LOGIN_REQUIRED`, `CAREER_WANTED_PAGE_CHANGED`, `CAREER_WANTED_RESUME_NOT_FOUND` 다.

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
- 실행 시간 제한의 근거: 대시보드가 승인한 호출을 60초 기다린다([플러그인 만들기](../../../hermes/connectors/README.md)). 넘으면 비서는 다시 읽어 남은 칸을 새로 승인받는다. 칸 하나가 몇 초라 보통은 한 번에 끝난다.
- 편집 화면은 load 사건 뒤 칸이 그려질 때까지 기다린다. 목록 API 가 원티드 이력서를 하나도 주지 않으면 화면이 바뀐 것으로 본다(`stage: list_items`).
- 쓰기 도구의 탭은 끝나면 늘 닫는다. 읽기 도구는 넘기기를 낼 때만 탭을 남긴다.
- 사람이 실행 중에 브라우저를 가져가면(WebSocket close 4423) 넣던 칸은 `failed`(`browser_taken`), 남은 칸은 `not_inserted` 다. 쓰기 승인은 사람 잠금 중에 받지 않지만, 실행이 시작된 뒤의 회수는 막지 않는다([함께 보기 설계](../browser-cowork/design.md)).

## 실패와 일관성

- 쓰기의 원자성은 없다. 원티드는 칸을 벗어날 때 바로 저장된다. 그래서 칸 단위로 확인하고 첫 실패에서 멈춘다(스펙 DECISION5).
- 경쟁: 승인과 실행 사이에 다른 곳에서 고친 값은 지문으로 잡는다. 같은 칸을 동시에 고치는 두 실행은 막지 않는다. 한 사람이 쓰는 기능이고, 두 번째 실행은 첫 실행이 바꾼 값 때문에 지문이 달라 멈춘다.
- 재시도: 도구는 자동으로 다시 보내지 않는다. 실행 결과가 오지 않으면 비서는 `get_wanted_resume` 으로 다시 읽어 확인한다.
- 원티드 화면이나 API 가 바뀌면 읽기는 `stage` 를 남기고 멈춘다. 화면 탐색을 범용 읽기로 옮기는 일은 [ADR-20261129 / plugin-safety-boundary](../../adr/ADR-20261129-plugin-safety-boundary.md) 의 「옮길 순서의 방향」 을 따라 따로 한다.

## 검증 전략

| 대상 | 경계 | 환경 |
| --- | --- | --- |
| REQ1, REQ4, REQ5, REQ6, REQ7, REQ11, REQ13 | 가짜 원티드 화면 fixture 와 가짜 중계. 테스트가 Bun 서버로 CDP HTTP 창구와 WebSocket 을 흉내 내고, 탭 안 표현식의 결과를 시나리오별로 돌려준다 | `bun test` |
| 탭 안 표현식(`wanted/page.ts`) | 개발 의존성 `happy-dom` 으로 원티드를 흉내 낸 작은 고정 화면에 식을 그대로 돌려 상자 찾기, `AMBIGUOUS`, `BOUNDARY`, 기간 단추, 고르기 창 안의 확인 단추, 화면 판정을 확인한다. 고정 화면의 구조는 가정이라 실제 화면은 실제 계정 확인에서 본다 | `bun test`, 실제 계정 |
| REQ3, REQ9 | 인자 검사(16KB, 범위 밖 칸, 중복)와 `assistant.json` 선언 테스트 | `bun test` |
| REQ10 | 스킬 검사 | `bun test` |
| REQ2, REQ8, REQ12 | 비서의 대화 흐름 | 배포 뒤 실제 계정 확인(코디네이터와 사용자) |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 실행 모델 | 동기 실행에 45초 제한. 네이버 블로그의 분리 작업 프로세스는 쓰지 않는다 | 작성자 | 칸 하나가 몇 초라 보통 한 번에 끝난다. 작업 파일과 조회 도구가 늘지 않는다. 넘치면 스펙 DECISION20 의 「나눠 승인」 과 같은 길로 간다 |
| DECISION2 | 기간 확인 방법 | 편집 화면을 다시 열어 기간 단추 글을 읽는다 | 작성자 | API 의 기간 키 이름을 확인한 근거가 없다. 화면은 서버 값으로 다시 그려진다 |
| DECISION3 | CDP client | 커리어 플러그인 안에 따로 쓴다. 새 의존성 없음 | 작성자 | 옮기기 전에는 다른 저장소라 가져올 수 없었다. Bun 의 `fetch` 와 `WebSocket` 으로 충분하다 |
| DECISION4 | 로그인 링크 | `https://www.wanted.co.kr/cv/list` | 작성자 | 로그인돼 있지 않으면 원티드가 로그인 화면으로 보낸다 |
| DECISION5 | 칸 id 와 화면 칸 찾기 | 칸 id 는 API 차례의 순번. 화면 칸은 서버의 지금 제목과 같은 제목 칸이 하나인 상자로 찾는다 | 작성자 | API 항목 id 키를 확인한 근거가 없고, 화면 차례가 API 차례와 같다는 근거도 없다. 제목이 유일하지 않으면 멈춘다 |
| DECISION6 | 이력서 목록 읽기 | 목록 화면의 카드 대신 목록 화면이 부르는 목록 API 의 `key` 로 읽는다 | 작성자 | 2026-11-29 원티드 목록 카드가 링크 없는 단추로 바뀌어 화면에서 키를 얻지 못했다(#913) |

## 도메인 규칙

도메인 규칙 변경 없음: 스펙이 바꾼 규칙이 없다.

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 비서 웹의 사이트 반영은 MCP 서버가 「내 브라우저」 중계로 한다 | architecture | 옮기기 전 fos-agents 의 ADR-145 가 남겼고 이 저장소로는 옮기지 않았다. 지금 방향은 [ADR-20261129 / plugin-safety-boundary](../../adr/ADR-20261129-plugin-safety-boundary.md) 가 갖는다. 그 ADR 은 화면 탐색을 범용 도구로 옮기고 플러그인에는 안전 경계만 두기로 했다 | 이 설계와 `connectors/career/plugin/src/wanted/` |
