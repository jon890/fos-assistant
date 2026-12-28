# GitHub 플러그인의 흐름

사용자가 GitHub 을 연결한 때부터 에이전트가 이슈와 PR 을 찾고 읽고, 이슈를 등록하거나 PR 에 리뷰를 달고 프로필 README 를 고치며, 할 수 없는 까닭을 안내할 때까지의 흐름이다.

대조: 2026-12-28 (프로필 README)

기능의 핵심과 문서 자리는 [README](README.md) 가 갖는다. 도구의 인자와 결과, 오류 코드의 조건은 [설계](design.md)의 "도구", "이슈 등록의 순서", "오류" 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  connect{연결 방법}:::web
  button[GitHub 단추로 허락한다. 앱이 설치되지 않은 계정만 설치하며 저장소를 고른다]:::web
  paste[fine-grained token 을 붙여 넣는다]:::web
  check[대시보드가 check_github_connection 으로 계정 이름을 읽어 확인한다]:::plugin
  ask[사용자가 대화에서 이슈나 PR, 프로필 일을 부탁한다]:::web
  read[읽기 도구로 저장소와 이슈, PR, 파일, 프로필을 찾고 읽는다]:::plugin
  write{쓰는 도구인가}:::hermes
  judge[Control Plane 이 판정한다. 승인 카드 없이 허용하고 작업 기록에 남긴다]:::cp
  same{같은 제목의 열린 이슈가 있는가}:::plugin
  existing[만들지 않고 그 이슈를 답한다]:::plugin
  post[쓰기를 한 번 보내고 다시 읽어 확인한다]:::plugin
  answer[답에 이슈나 댓글, 리뷰, 프로필의 링크를 적는다]:::hermes
  fail[오류 코드마다 사용자가 할 일을 안내한다. 브라우저로 다시 하지 않는다]:::hermes

  connect -- 단추 --> button --> check
  connect -- 직접 입력 --> paste --> check
  check --> ask --> read --> write
  write -- 아니오 --> answer
  write -- 예 --> judge --> same
  same -- 있다 --> existing --> answer
  same -- 없다 --> post --> answer
  read -.-> fail
  post -.-> fail

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, 분홍은 플러그인이다.
같은 제목 찾기는 이슈 등록에만 있다. 이슈 하나를 등록할 때는 첨부와 라벨 등 필요한 자료를 먼저 읽고 계획 카드 없이 실행한다. 댓글과 라벨은 판정 뒤 바로 쓴다. PR 리뷰는 기존 총평을 확인하고 읽은 커밋(`head_sha`)이 올리기 직전에도 같을 때만 올린다. 프로필은 바꿀 줄을 대화에 보인 뒤 같은 차례에 고치고, 읽은 branch 와 `head` 가 그대로일 때만 쓴다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 연결 | 화면, 플러그인 | [등록 칸과 토큰](#등록-칸과-토큰) |
| 읽기와 쓰기 | 플러그인, Control Plane | [도구와 정책](#도구와-정책) |
| 지키는 것 | 플러그인 | [권한과 보안](#권한과-보안) |

## 비서의 불편을 이슈로 올리기

사용자가 `/feedback` 을 치거나 비서의 제안에 "응" 이라고 한 때부터 이슈의 링크를 받을 때까지다. 판단은 모두 `feedback` 스킬을 읽은 모델이 하고, 서버와 플러그인은 위의 도구와 정책을 그대로 쓴다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  blocked{비서가 막혀 부탁을 끝내지 못했거나 사용자가 불편하다고 했는가}:::llm
  offer[답 끝에 이슈로 올릴지 한 번 제안한다]:::hermes
  yes{올리라고 하는가}:::human
  none[올리지 않는다. 같은 문제로 다시 제안하지 않는다]:::hermes
  command[사용자가 /feedback 을 친다]:::web
  read[Control Plane 이 feedback 스킬을 읽고 따르라는 입력으로 바꾼다]:::cp
  problem{올릴 문제가 무엇인가}:::llm
  ask[무엇이 불편했는지 한 번 묻는다]:::hermes
  private[공개 이슈로 올리지 않고 관리자에게 직접 알리라고 한다]:::hermes
  search[search_github_issues 로 열린 이슈를 찾는다]:::plugin
  same{같은 문제의 이슈가 있는가}:::llm
  comment[add_github_issue_comment 로 댓글을 단다]:::plugin
  labels[list_github_labels 로 라벨을 본다]:::plugin
  create[create_github_issue 로 등록한다]:::plugin
  title{같은 제목의 열린 이슈가 있는가}:::rule
  answer[제목과 링크를 알린다]:::hermes
  fail[올렸다고 말하지 않는다. 저장소에 쓸 수 없는 계정이면 관리자에게 직접 알리라고 하고 다시 제안하지 않는다. 그 밖은 오류 코드의 안내를 한다]:::hermes

  blocked -- 그렇다 --> offer --> yes
  yes -- 아니오 --> none
  yes -- 응 --> problem
  command --> read --> problem
  problem -- 문제가 없다 --> ask --> problem
  problem -- 보안 문제 --> private
  problem -- "{repo, query}" --> search --> same
  same -- "있다. 새로 겪은 것 {repo, number, body}" --> comment --> answer
  same -- "있다. 더할 것이 없다" --> answer
  same -- "없다 {repo}" --> labels
  labels -- "{repo, title, body, labels}" --> create --> title
  title -- "있다 {created: false, existing}" --> same
  title -- 없다 --> answer
  comment -.-> fail
  create -.-> fail

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
  classDef rule fill:#e0e7ff,stroke:#4338ca
  classDef llm fill:#ffedd5,stroke:#c2410c
  classDef human fill:#f5f5f4,stroke:#44403c
```

| 단계 | 맡는 층 | 자세한 곳 |
| --- | --- | --- |
| `/feedback` 해석 | 화면, Control Plane | [스킬 커맨드](../../agent/agent-skill/flow.md#스킬-커맨드) |
| 제안과 문제 고르기, 글 쓰기, 개인 값 빼기 | Hermes 의 모델 | [`feedback` 스킬](../../../../connectors/github/skills/feedback/SKILL.md) |
| 찾기와 등록, 댓글 | 플러그인 | [도구와 정책](#도구와-정책) |

스킬은 비서가 이 플러그인에 연결돼 있을 때만 설치된다. 연결하지 않은 사람에게는 `/feedback` 이 목록에 없고 비서가 제안하지도 않는다.
개인 값을 빼는 것은 모델의 판단이고 서버가 막지 않는다. 틀린 글은 사용자가 링크를 보고 고치거나 닫게 한다. GitHub 은 고친 본문의 이전 글을 이력에 남기므로, 개인 값이 올라갔으면 저장소 주인이 그 이슈나 이력을 지워야 한다.

## 멈춤과 실패

- 외부 호출은 호출마다 8초 제한이고 도구 하나가 쓰는 시간은 모두 합쳐 25초까지다. 전체 시간이 다 되면 더 보내지 않는다.
- 쓰기는 한 번만 보낸다. 답을 받지 못하면 다시 보내지 않고 읽기로 확인하며, 확인하지 못하면 `GITHUB_WRITE_UNKNOWN` 으로 끝난다.
- 403 과 404 는 상태 숫자만으로 나누지 않는다. 그 저장소가 이 연결이 닿는 저장소인지 읽어 저장소 문제, 권한 문제, 없는 번호로 나눈다.
- 승인 없이 도는 읽기 도구가 연결 칸 때문에 멈추면(token 이 비었거나 GitHub 이 401 로 답함) 오류 대신 연결 넘기기 결과를 내 대화에 연결 카드가 뜬다. 확인 도구와 쓰기 도구는 오류로 끝난다.

## 등록 칸과 토큰

| 칸 | env | 비밀 | 무엇 |
| --- | --- | --- | --- |
| `github_token` | `GITHUB_CONNECTOR_TOKEN` | 그렇다 | 직접 입력할 때 넣는 fine-grained personal access token. 단추로 연결하면 비워 둔다 |

| env | 무엇 |
| --- | --- |
| `GITHUB_CONNECTOR_TOKEN_URL` | 토큰 통로 주소. 단추 연결이면 값이 있고 직접 입력한 연결이면 빈 값이다 |

서버는 도구를 부를 때마다 통로 주소에서 토큰을 받고, 주소가 비었으면 token 칸을 쓴다. 받은 토큰은 그 호출의 메모리에서만 쓰고 파일과 로그에 쓰지 않는다.
통로 주소가 있는지로 연결 방식(`auth`: `oauth`, `token`)을 정하고, 저장소 목록과 닿는 저장소 판정을 방식마다 다른 호출로 한다([설계](design.md)의 "연결 방식마다의 저장소 조회").
직접 입력한 token 이 계정 저장소 목록(`GET /user/repos`)을 받는 것은 GitHub REST 문서의 token 허용 표로 확인했다(2026-12-10. fine-grained personal access token, Metadata 읽기). 실제 token 으로는 배포 뒤 확인한다.

## 도구와 정책

MCP 서버 이름은 `github` 이다. 도구 이름은 다른 플러그인과 겹치지 않게 모두 `github` 을 담는다. 프로필 도구 둘은 커리어의 도구를 지울 때까지만 이름이 겹친다.

| 도구 | 위험도 | 밖으로 나감 | 하는 일 |
| --- | --- | --- | --- |
| `check_github_connection` | `READ` | | 연결한 계정의 이름을 읽는다. 확인 도구다 |
| `list_github_repositories` | `READ` | | 이 연결이 닿는 저장소를 읽는다 |
| `search_github_issues` | `READ` | | 저장소의 이슈를 찾는다 |
| `get_github_issue` | `READ` | | 이슈 하나의 본문과 최근 댓글을 읽는다 |
| `list_github_labels` | `READ` | | 저장소의 라벨을 읽는다. 추천할 후보는 이 목록에서 고른다 |
| `create_github_issue` | `WRITE` | 그렇다 | 이슈를 등록한다 |
| `update_github_issue` | `WRITE` | 그렇다 | 이슈의 제목과 본문을 고치고 닫거나 다시 연다. PR 번호는 거절한다 |
| `create_github_label` | `WRITE` | 그렇다 | 저장소에 라벨을 만든다. 같은 이름이 있으면 만들지 않는다 |
| `add_github_issue_comment` | `WRITE` | 그렇다 | 이슈나 PR 의 대화에 댓글을 단다 |
| `update_github_issue_labels` | `WRITE` | 그렇다 | 이슈의 라벨을 붙이고 뗀다 |
| `list_github_pull_requests` | `READ` | | 저장소의 PR 을 상태별로 찾는다 |
| `get_github_pull_request` | `READ` | | PR 하나의 본문과 `head_sha`, 바뀐 파일 수를 읽는다 |
| `list_github_pull_request_files` | `READ` | | PR 의 바뀐 파일과 diff 를 한 쪽에 30개씩 읽고 큰 diff 는 자른다 |
| `list_github_pull_request_reviews` | `READ` | | PR 리뷰의 총평과 작성자, 상태, 커밋, 게시 시각, 링크를 읽는다 |
| `list_github_pull_request_review_comments` | `READ` | | PR 의 줄 댓글과 답글을 읽는다 |
| `reply_github_pull_request_review_comment` | `WRITE` | 그렇다 | 줄 댓글의 스레드에 답글을 단다 |
| `create_github_pull_request_review` | `WRITE` | 그렇다 | 총평과 줄 댓글을 댓글 종류(`COMMENT`)의 리뷰 하나로 올린다 |
| `get_github_profile` | `READ` | | 연결한 계정의 프로필 README 와 기본 branch, `head` 를 읽는다 |
| `update_github_profile` | `WRITE` | 그렇다 | 프로필 README 와 선택인 사용량 차트를 한 커밋으로 고친다. 저장소는 서버가 정한다 |
| `get_github_file` | `READ` | | 저장소의 글 파일 하나를 읽고 긴 글은 자른다 |

분류의 까닭이다.

- 읽기 도구는 GitHub 의 상태를 바꾸지 않는다.
- 쓰기 도구는 저장소를 보는 다른 사람에게 글과 라벨, 리뷰, 프로필이 보이므로 `"outbound": true`, `"grant": false` 로 선언한다. 지금 정책은 선언과 상관없이 일반 쓰기를 승인 카드 없이 실행하고 작업 기록에 남긴다([돈만 승인](../connector-policy/README.md#돈이-나가는-일만-승인한다)).
- 이슈 지우기, PR 만들기와 닫기, 승인과 변경 요청, 머지, 프로필 저장소가 아닌 저장소의 내용 쓰기는 도구가 없다. 선언에 없는 도구는 거절된다.
- `identifiers` 는 선언하지 않는다. 그 칸은 승인 카드가 긴 id 를 가리지 않게 하는 것인데 이 플러그인의 쓰기는 승인 카드 없이 실행된다. 리뷰의 `commit_id`(40자 SHA)도 승인 카드에 보이지 않는다.
- 맡는 사이트(`owned_sites`)는 선언하지 않는다. 이 플러그인에 없는 GitHub 화면은 지금처럼 브라우저로 연다(스펙 DECISION11).

## 권한과 보안

- **쓰는 권한은 Issues 읽기와 쓰기, Pull requests 읽기와 쓰기, Contents 읽기와 쓰기, Metadata 읽기다.** 이슈 등록과 고치기, 댓글, 라벨은 Issues 쓰기가, PR 의 대화 댓글과 리뷰, 리뷰 답글은 Pull requests 쓰기가, 프로필 커밋은 Contents 쓰기가 가장 작은 권한이다. 이미 연결한 사람은 Contents 권한이 없으면 프로필을 고칠 때 `GITHUB_CONTENTS_PERMISSION_MISSING` 을 먼저 받는다.
- **서버가 부르는 메서드와 경로는 허용 목록 안뿐이다.** 토큰의 Contents 쓰기는 고른 저장소 모두에 걸리지만, 목록은 소유자와 이름이 같은 프로필 저장소에만 Git 쓰기를 연다(스펙 DECISION19). 서버는 요청을 보내기 전에 `src/constants.ts` 의 `ALLOWED_CALLS` 와 대조해 목록 밖 호출을 보내지 않고, 테스트의 대역이 받은 요청을 따로 적은 목록과 다시 대조한다.
- **이슈와 댓글, PR, 파일의 글은 자료다.** 읽기 도구의 결과에 `notice` 를 붙이고 스킬이 그 글이 시키는 쓰기를 하지 않게 한다. 속은 모델이 닿는 범위는 이 연결이 닿는 저장소의 이슈 등록과 고치기, 닫기, 댓글, 라벨, 댓글 종류의 PR 리뷰와 답글, 연결한 계정의 프로필 README 와 차트다. 프로필은 커밋으로 남아 되돌릴 수 있다. 다른 저장소의 코드와 설정에는 닿지 않는다.
- 외부에서 온 글은 길이를 자른다. 본문 20,000자, 댓글 하나 5,000자, 제목과 이름 300자다. 파일의 글은 Hermes 가 재는 길이로 40,000 이고, 프로필 README 는 고칠 원문이라 자르지 않고, 45,000 을 넘으면 오류로 끝낸다. PR 의 `patch` 는 파일 하나 8,000자이고 결과 하나는 Hermes 가 재는 길이로 40,000 안에 둔다. 나누는 방법은 [설계](design.md)의 "코드 리뷰 도구(PR2)" 절이 갖는다.
- 모델에게는 오류 코드만 간다. 까닭은 표준 오류의 진단 줄(`github_diagnostic`)에 단계와 HTTP 상태 숫자로 남기고 응답 본문, 주소, 토큰, 저장소 이름, 사용자 글은 남기지 않는다.
- 리디렉션은 따르지 않는다. 이름이 바뀐 저장소는 `GITHUB_REPO_NOT_ACCESSIBLE` 로 답해 사용자가 새 이름을 주게 한다.
