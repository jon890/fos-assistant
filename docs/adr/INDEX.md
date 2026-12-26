# ADR 목록

ADR 은 그 결정을 지키는 코드가 있는 모듈의 `docs/adr/` 에 둔다.
이 파일은 여러 모듈에 걸친 결정의 목록과, 모든 ADR 의 둘 곳과 작성 규칙을 갖는다.

| 모듈 | 목록 |
| --- | --- |
| backend | [`backend/docs/adr/INDEX.md`](../../backend/docs/adr/INDEX.md) |
| web | [`web/docs/adr/INDEX.md`](../../web/docs/adr/INDEX.md) |
| hermes | [`hermes/docs/adr/INDEX.md`](../../hermes/docs/adr/INDEX.md) |
| career 플러그인 | [`connectors/career/docs/adr/INDEX.md`](../../connectors/career/docs/adr/INDEX.md) |
| gmail 플러그인 | [`connectors/gmail/docs/adr/INDEX.md`](../../connectors/gmail/docs/adr/INDEX.md) |
| google-calendar 플러그인 | [`connectors/google-calendar/docs/adr/INDEX.md`](../../connectors/google-calendar/docs/adr/INDEX.md) |
| tossinvest 플러그인 | [`connectors/tossinvest/docs/adr/INDEX.md`](../../connectors/tossinvest/docs/adr/INDEX.md) |

## 둘 곳

층은 그 결정을 지키는 코드가 있는 쪽이다. `backend`, `frontend`, `hermes` 가운데 하나 이상을 적거나 `공통` 이라 적는다.

| 층 | 둘 곳 |
| --- | --- |
| `backend` 하나 | `backend/docs/adr/` |
| `frontend` 하나 | `web/docs/adr/` |
| `hermes` 하나 | `hermes/docs/adr/` |
| 플러그인 하나의 코드만 | 그 플러그인의 `docs/adr/`. 범용 플러그인은 `connectors/<id>/docs/adr/`, 커리어는 `connectors/career/docs/adr/` 다 |
| 둘 이상이거나 `공통` | 이 디렉터리. 아래 목록의 층 칸에 적는다 |

모듈 목록에는 층 칸을 두지 않는다. 디렉터리가 층이다.

플러그인 하나의 코드만 지키는 결정은 서비스 이름이 붙고 그 플러그인을 고치는 사람이 함께 읽으므로 플러그인 곁에 둔다. 여러 플러그인에 걸친 규칙(선언 형식, 묶음, 공통 검사)은 `hermes` 층으로 보고, Control Plane 이나 화면도 함께 지키는 결정은 서비스 이름이 붙어도 위 표대로 둔다.
플러그인 root 의 `docs/` 는 설치 묶음과 버전 올림 검사에서 빠지므로 ADR 만 고쳐도 플러그인 버전이 바뀌지 않는다. 플러그인에 ADR 폴더를 처음 만들면 `INDEX.md` 를 함께 두고 위 모듈 표, `test/repo/adr-index.test.ts` 의 디렉터리 목록, 개발 문서 화면의 `web/src/lib/dev-docs/catalog.ts` 와 `web/Dockerfile` 의 복사 목록에 더한다.

결정 전체가 대체되거나 퇴역하면 보관하지 않고 같은 PR 에서 파일과 목록의 행을 지운다([ADR-20261226 / remove-retired-adr](ADR-20261226-remove-retired-adr.md)). 옛 글은 Git 이력에 남는다.

1. 지울 ADR 에만 있고 지금 코드가 지키는 규칙은 유효한 ADR 이나 기능 문서로 먼저 옮긴다.
2. 새 ADR 의 「대안 기각」 에 옛 방식을 버린 까닭을 한 줄 남긴다.
3. 지울 ADR 을 가리키는 문서와 코드 주석은 지금 결정을 가리키게 고친다. 가리킬 결정이 없으면 그 문장을 뺀다. 이미 적용된 마이그레이션의 주석은 그대로 둔다.

일부만 대체된 ADR 은 지우지 않는다. 바뀐 부분은 지금 무엇을 따르는지만 적는다.

파일을 다른 모듈로 옮겨도 파일 이름과 식별자는 바꾸지 않는다. 코드와 마이그레이션은 ADR 을 식별자로만 가리키므로 고칠 것이 없다.
ADR 끼리의 링크와 문서의 링크는 옮기는 커밋에서 함께 고친다.

## 작성과 정렬 규칙

- ADR 하나에는 따로 바꿀 수 있는 결정 하나를 담는다.
- 결정을 대체할 때는 그 결정을 가리키거나 되풀이하는 문서와 코드 주석을 함께 확인해 고친다. 부분 대체가 겹쳐 지금 결정이 흩어져 있으면 현행 결정을 관심사별로 새 ADR 에 쓰고, 기존 ADR 은 지운다.

새 ADR 은 `ADR-<YYYYMMDD>-<슬러그>.md` 로 만든다. 날짜는 결정한 날이며 `Date` 와 같다.
제목 머리는 `## ADR-YYYYMMDD / <슬러그>: <제목>` 이다. 슬러그는 내용을 나타내는 짧은 소문자 영문과 숫자, 하이픈으로 쓴다.
같은 날의 ADR 은 서로 다른 슬러그로 구분한다. 기존 `ADR-001` 부터의 번호와 식별자는 유지하고, 제목을 고치면 슬러그도 새 제목을 따른다. 제목 머리는 `## ADR-NNN: <제목>` 이다.

목록은 기존 숫자 ADR 을 번호 오름차순으로 먼저 두고, 새 ADR 은 날짜 오름차순으로 그 뒤에 둔다.
같은 날짜는 슬러그의 사전 순서로 정렬한다.
새 ADR 의 식별자 칸과 문서 안의 참조는 `[ADR-YYYYMMDD / 슬러그](ADR-YYYYMMDD-슬러그.md)` 로 쓴다.
날짜만으로 가리키지 않고 파일로 링크하여 같은 날의 결정을 구분한다. 기존 ADR 의 참조 표기는 유지한다.

`test/repo/adr-index.test.ts` 가 파일과 목록, status 와 상태 칸, 둘 곳, 정렬, 제목 머리가 맞는지 확인한다.

## 결정 목록

| 식별자 | 제목 | 층 | 상태 |
| --- | --- | --- | --- |
| [ADR-001](ADR-001-hermes를-런타임으로-두고-core를-고치지-않는다.md) | Hermes 는 고치지 않고 실행 엔진으로만 쓴다 | 공통 | Accepted |
| [ADR-025](ADR-025-대화는-주소에-공개-식별자를-쓰고-번호는-안에만-둔다.md) | 대화 주소에는 맞힐 수 없는 식별자를 쓰고, 번호는 서버 안에서만 쓴다 | backend, frontend | Accepted |
| [ADR-026](ADR-026-에이전트가-물을-것은-답-끝의-태그로-두고-화면이-카드로-그린다.md) | 에이전트의 질문은 답 끝의 태그로 받고, 화면이 선택 카드로 그린다 | backend, frontend | Accepted |
| [ADR-027](ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md) | 에이전트가 만든 HTML 은 대화별 폴더에 두고 스크립트 없이 보인다 | backend, frontend | Accepted |
| [ADR-038](ADR-038-도구의-명령-원문은-관리자에게만-보내고-사용자에게는-사람-말로-보인다.md) | 도구가 받은 내용은 관리자에게만 보내고, 사용자에게는 무엇을 하는지 사람 말로 보인다 | backend, frontend | Accepted |
| [ADR-041](ADR-041-hermes-에-설치하는-plugin-과-profile-틀은-이-저장소가-소유한다.md) | Hermes 에 설치하는 plugin 과 profile 틀은 이 저장소에 둔다 | 공통 | Accepted |
| [ADR-042](ADR-042-코드-품질-규칙은-도구-설정이-갖고-기존-위반은-기준-파일에-둔다.md) | 코드 품질 규칙은 도구 설정이 갖고 기존 위반은 기준 파일에 둔다 | 공통 | Accepted. 기준 파일은 Java 구조 규칙에만 남았다. 까닭과 예외는 [ADR-20261016 / code-rules](ADR-20261016-code-rules.md) 에 따라 번호 문서가 갖는다 |
| [ADR-048](ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md) | 답이 도는 중 보낸 글은 서버가 쌓아 두고, 다음 차례에 하나로 합쳐 보낸다 | backend, frontend | Accepted |
| [ADR-057](ADR-057-문서는-사람이-화면에서-직접-쓰고-고친다.md) | 문서는 사람이 화면에서 직접 쓰고 고친다 | backend, frontend | Accepted. ADR-012 의 승인 원칙을 문서에 적용한다. 문서마다의 민감 구분은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. `knowledge` collection 의 문서를 에이전트가 쓰는 부분은 [ADR-20261203 / personal-knowledge](ADR-20261203-personal-knowledge.md) 가 개정한다 |
| [ADR-059](ADR-059-꺼진-사용자는-control-plane-이-요청마다-막고-웹이-세션을-끊는다.md) | 관리자가 끈 사용자는 다음 요청부터 서버가 막는다 | backend, frontend | Accepted |
| [ADR-065](ADR-065-외부로-보내는-도구는-선언으로-상시-허락을-막을-수-있다.md) | 외부로 보내는 도구는 선언으로 상시 허락을 막을 수 있다 | backend, hermes | Accepted. ADR-050 의 상시 허락에 도구별 선언을 더한다. 서비스별 도구의 의미는 플러그인에 둔다([ADR-20261204 / connector-generic-connection](../../backend/docs/adr/ADR-20261204-connector-generic-connection.md)). `outbound` 가 참인 도구는 [ADR-20261012 / conversation-grant](ADR-20261012-conversation-grant.md) 의 대화 허락도 선언할 수 없다 |
| [ADR-069](ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md) | 한 사용자가 동시에 돌리는 실행은, 열린 대화와 도는 실행을 한 잠금 안에서 함께 세어 막는다 | backend, frontend | Accepted |
| [ADR-070](ADR-070-알림은-control-plane-의-notification-테이블이-원장이고-웹은-사용자-단위-sse-로-받는다.md) | 알림은 표에 한 줄로 저장하고, 웹은 사용자 단위 SSE 로 새로 읽으라는 신호만 받는다 | backend, frontend | Accepted |
| [ADR-075](ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md) | 자동 turn 이 넘기는 결과는 전달 묶음 한 행과 마지막 시도로 남기고, 사용자는 저장된 결과만 다시 전달한다 | backend, frontend | Accepted. ADR-040 의 "turn 이 실패해도 같은 결과로 다시 깨우지 않는다" 는 그대로 두고 사용자가 요청하는 복구를 더한다. 일 묶음은 [ADR-040](../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 가 부분 대체한다 |
| [ADR-080](ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) | 먼저 살펴보기는 점검 대화의 turn 하나로 돌고 읽기 경계를 Control Plane 이 강제한다 | backend, frontend | Accepted. ADR-040 의 "부모는 맡긴 뒤 기다리지 않는다" 에 살펴보기 트리의 예외를 둔다. 맡길 곳을 커넥터 에이전트로 한정한 부분은 [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) 가 대체한다. 매일 깨우기에 맞춘 개정은 ADR-085 가 한다. 브라우저 예외는 [화면 조작의 쓰기 판정 규칙](../features/browser/agent-browser/README.md#정한-규칙) 이 바꿨다. 점검 대화를 이어 쓰는 부분은 [ADR-20261203 / check-run-spot](ADR-20261203-check-run-spot.md) 이 대체했다. 시작 전 도구 조건과 읽기 경계는 [ADR-20261203 / unattended-tools](ADR-20261203-unattended-tools.md) 이 대체했다. |
| [ADR-086](ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) | 셸과 파일 도구는 사용자별 docker 실행 공간에서만 돈다 | backend, frontend, hermes | Accepted. 정책의 범위는 [실행 공간 기본 정책](../../hermes/docs/adr/ADR-20261121-sandbox-default-policy.md) 이 확장했다. 정책 밖 profile 의 local 허용은 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다. 살펴보기가 셸을 쓸 때의 위험을 사용자 실행 공간 안으로 줄인다. ADR-029 의 "파일 접근을 격리하지 않는다" 전제는 실행 공간이 적용된 profile 에서 바뀐다. 사진 첨부를 실행 공간에 붙이는 방식은 ADR-091 이 정한다 |
| [ADR-089](ADR-089-커넥터가-식별자로-선언한-인자는-승인-카드에서-길이와-모양으로-가리지-않고-값을-보인다.md) | 커넥터가 식별자로 선언한 인자는 승인 카드에서 길이와 모양으로 가리지 않고 값을 보인다 | backend, frontend, hermes | Accepted. ADR-065 의 "가려진 인자" 에 플러그인 선언으로만 받는 예외를 더한다. 도구 인자의 의미는 플러그인에 둔다([ADR-20261204 / connector-generic-connection](../../backend/docs/adr/ADR-20261204-connector-generic-connection.md)) |
| [ADR-091](ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) | 사진과 문서는 사용자별 폴더에 파일로 두고 실행 공간에는 그 사용자의 폴더만 붙인다 | backend, hermes | Accepted |
| [ADR-092](ADR-092-승인한-실행의-실패는-커넥터가-선언한-오류-코드와-복구-방법-정수-세부-값만-에이전트까지-전한다.md) | 승인한 실행의 실패는 커넥터가 선언한 오류 코드와 복구 방법, 정수 세부 값만 에이전트까지 전한다 | backend, hermes | Accepted. 공통 오류 어휘에 승인한 실행의 오류 코드와 복구 정보를 더하고 ADR-050 의 실패 결과 저장을 바꾼다. 연결 확인 오류는 [ADR-20261204 / connector-setup-probes](../../backend/docs/adr/ADR-20261204-connector-setup-probes.md) 가 정한다. 복구 어휘 `workaround` 는 [ADR-20261204 / task-knowledge](ADR-20261204-task-knowledge.md) 가 더한다 |
| [ADR-20261007 / connector-owner-attachments](ADR-20261007-connector-owner-attachments.md) | 사용자 첨부를 읽는 커넥터는 바인딩 주인의 첨부 디렉터리를 설치가 정한 env 로만 받는다 | backend, hermes | Accepted. ADR-091 의 사용자별 첨부 경계를 커넥터 MCP 서버까지 넓힌다. 확인하지 못했을 때의 붙이기 오류 코드는 [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) 가 바꾼다 |
| [ADR-20261007 / numbering-scheme](ADR-20261007-numbering-scheme.md) | Flyway 는 UTC 시각 버전을 쓰고 ADR 은 결정 날짜와 슬러그로 구분한다 | 공통 | Accepted. ADR 제목 머리와 파일을 옮기지 않는다는 부분은 [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) 이 개정한다 |
| [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) | 관리자가 에이전트의 Memory collection 을 한 번에 바꾸고, 누가 언제 무엇을 바꿨는지 테이블에 남긴다 | backend, frontend | Accepted. ADR-053 의 "다음" 에 적은 관리 경로를 정한다. 기록을 지우지 않는다는 부분은 지운 에이전트를 정리할 때에 한해 [ADR-20261009 / agent-purge](../../backend/docs/adr/ADR-20261009-agent-purge.md) 가 대체한다. 민감 허용과 `SENSITIVE_CHANGED` 기록은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 대체한다. `knowledge` collection 을 모든 에이전트가 받는 부분은 [ADR-20261203 / personal-knowledge](ADR-20261203-personal-knowledge.md) 가 개정한다 |
| [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) | 커넥터는 연결 하나를 에이전트 하나에만 붙이라고, 실행 공간이 있는 profile 에만 붙이라고 선언할 수 있다 | 공통 | Accepted. [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) 의 "연결은 여러 에이전트에 붙는다" 에 커넥터가 고르는 예외를 둔다 |
| [ADR-20261008 / connector-card](ADR-20261008-connector-card.md) | 커넥터 아이콘은 plugin 안의 파일을 카탈로그에 넣어 같은 출처의 이미지로만 그리고, 링크는 https 만 받는다 | 공통 | Accepted. 화면용 선택 칸은 [ADR-20261026 / plugin-standard-format](../../hermes/docs/adr/ADR-20261026-plugin-standard-format.md) 에 따라 `assistant.json` 에 선언한다 |
| [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) | 기본 에이전트는 web 과 셸, 파일, 코드 실행을 켜고 시작하되 셸 계열은 실행 공간이 있을 때만 켠다 | 공통 | Accepted. ADR-086 의 도구 저장에 local 로 돌리지 않는 쓰기를 더한다. 「사람의 저장은 local 로 켠다」 전제는 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다. 선언한 플러그인의 전문 에이전트 예외는 [ADR-20261201 / specialist-sandbox](ADR-20261201-specialist-sandbox.md) 가 둔다 |
| [ADR-20261008 / memory-facts](ADR-20261008-memory-facts.md) | 짧은 개인 기억은 본문까지 "개인 사실 구역"에 넣고, 답마다 참고한 기억을 사용자에게 보인다 | backend, frontend | Accepted. ADR-015 에 예외를 둔다. 옛 값과 새 값이 함께 실리는 문제는 [ADR-20261202 / memory-supersede](ADR-20261202-memory-supersede.md) 가 푼다. 민감 허용과 민감도 `NORMAL` 조건은 [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) 이 없앤다. 요약 구역을 모든 개인 주제 문서로 넓히는 개정은 [ADR-20261204 / memory-topic-document](ADR-20261204-memory-topic-document.md) 가 한다. 프로필로 옮기는 중인 기억을 가린 글로 읽는 개정은 [ADR-20261207 / user-profile-source](ADR-20261207-user-profile-source.md) 가 한다. |
| [ADR-20261008 / read-data-flow](ADR-20261008-read-data-flow.md) | 커넥터 READ 결과는 가는 곳마다 따로 판정하고, 통제하지 못하는 곳은 감수할 위험으로 적는다 | 공통 | Accepted. [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) 와 ADR-086 의 "감당할 것" 을 흐름마다 나눠 적는다 |
| [ADR-20261008 / tool-catalog-visibility](ADR-20261008-tool-catalog-visibility.md) | 관리자는 그룹의 도구 선택 목록을 정하고 숨김은 활성 상태를 바꾸지 않는다 | backend, frontend | Accepted. ADR-029의 도구 조회와 저장에 그룹별 숨김을 더한다 |
| [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) | ADR 은 지키는 코드의 모듈에 두고, 여러 모듈에 걸친 것과 작성 규칙만 루트에 둔다 | 공통 | Accepted. [ADR-20261007 / numbering-scheme](ADR-20261007-numbering-scheme.md) 의 ADR 제목 머리와 파일을 옮기지 않는다는 부분을 개정한다 |
| [ADR-20261009 / connector-install-drift](ADR-20261009-connector-install-drift.md) | 서버 정의의 `tools` 어긋남은 그 커넥터만 막고, Control Plane 이 어긋난 바인딩을 찾아 다시 설치한다 | 공통 | Accepted. [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) 의 바인딩 판정과 [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md) 의 반영 예정 확인을 보완한다. 2026-12-03 개정 절이 낡은 금융 보호 해시도 어긋남으로 본다 |
| [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) | 문서는 모듈마다 정해진 파일 몇 개로 두고, 코드가 가진 값은 옮겨 적지 않는다 | 공통 | Accepted. [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) 의 자리 규칙을 문서 전체로 넓힌다. 모듈 prd 와 flow 를 두는 부분은 [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 가 대체한다. 루트 `connectors/` 모듈은 [ADR-20261201 / connectors-root](ADR-20261201-connectors-root.md) 가 더한다. `docs/flows/` 는 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 더한다 |
| [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) | 문서는 기능마다 한 파일로 두고 모듈 docs 에는 모듈 안의 규칙만 남긴다 | 공통 | Accepted. [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 의 모듈 prd 와 flow 를 두는 부분을 대체한다. 기능 폴더(스펙, 설계, 계획) 예외는 [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 가 더한다. 기능 파일이 흐름을 함께 갖는 부분은 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 고친다 |
| [ADR-20261009 / skill-package](ADR-20261009-skill-package.md) | 스킬은 zip 묶음으로도 올리고, `scripts/` 가 든 스킬은 실행 공간이 있는 에이전트에만 받는다 | 공통 | Accepted. ADR-034 의 스크립트 기각을 대체한다. "정책 밖 셸은 local 로 돈다" 전제는 [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) 이 대체한다 |
| [ADR-20261009 / workspace-explorer](ADR-20261009-workspace-explorer.md) | 작업 폴더는 Control Plane 이 읽기만 하고 지우기는 운영의 도우미에 맡긴다 | backend, frontend | Accepted |

| [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) | 금융 실행 내용은 승인 이력에 묶어 불변으로 저장한다 | backend, hermes | Accepted. "적용 범위" 의 닫힌 경로는 [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md) 이 일반 주문과 조건주문의 생성과 취소에 한해 연다. |
| [ADR-20261011 / content-snapshot-job](ADR-20261011-content-snapshot-job.md) | 승인한 원고는 불변 참조와 예약 job으로 한 번만 저장한다 | backend, hermes | Accepted |
| [ADR-20261012 / conversation-grant](ADR-20261012-conversation-grant.md) | 승인 카드에서 도구를 그 대화에서만 계속 허용할 수 있고, 커넥터가 도구마다 연다고 선언한 것만 받는다 | backend, frontend, hermes | Accepted. ADR-050 의 상시 허락 옆에 대화 범위의 허락을 더한다. `conversation_grant` 를 선언한 도구만 열고 ADR-065 의 `outbound` 도구는 선언해도 닫는다. 허락은 승인 줄의 `grant_*` 칸에 둔다 |
| [ADR-20261012 / financial-unsent-proof](ADR-20261012-financial-unsent-proof.md) | 소비하지 않은 금융 ticket 은 미전송의 증거로 보고 결과 불명 대신 실패로 끝낸다 | backend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 claim 위에 선다. 2026-11-01 개정 절이 claim 없이 온 성공 응답을 `UNKNOWN` 으로 바꾼다 |
| [ADR-20261013 / financial-order-opening](ADR-20261013-financial-order-opening.md) | 토스 일반 주문의 생성과 취소를 준비 도구 하나로 열고, 계좌는 한 사용자에게만 묶는다 | backend, frontend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 와 [ADR-20261012 / financial-unsent-proof](ADR-20261012-financial-unsent-proof.md) 위에 선다. ADR-049 의 "`FINANCIAL` 은 wrapper 뒤에 연다" 와 [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 "경로를 열지 않는다" 를 일반 주문의 생성과 취소에 한해 개정한다. 2026-11-03 개정 절이 같은 의도 차단의 상태를 모델에게 밝히고, 기한이 지난 승인 대기는 막지 않게 한다. 2026-12-03 개정 절이 준비 도구의 선언된 거절 코드와 연결 상태 거절을 모델에게 밝힌다. 2026-12-04 개정 절이 조건주문의 만들기와 취소를 같은 준비 도구로 열고, 여는 동작을 플러그인 선언에 맡긴다 |
| [ADR-20261013 / unknown-retry-key](ADR-20261013-unknown-retry-key.md) | 결과를 모르는 승인 실행은 커넥터가 선언한 오류 코드와 재시도 식별자 하나만 에이전트까지 전한다 | backend, hermes | Accepted. ADR-092 의 「`outcome_unknown` 은 객체 항목을 쓸 수 없다」 를 개정한다. ADR-050 의 자동 재전송 금지는 그대로다 |
| [ADR-20261015 / memory-maintenance](ADR-20261015-memory-maintenance.md) | 기억 정비는 신호를 쌓아 규칙으로 처리하고, 처음 4주는 제안만 기록한 뒤 정밀도를 보고 자동으로 바꾼다 | backend, frontend | Accepted. 아직 구현하지 않았다. [ADR-20261007 / decision-feedback](../../backend/docs/adr/ADR-20261007-decision-feedback.md) 에 "참고한 기억" 단추 사건을 더한다. 제안 모드를 자동 보관과 하루 기억 정리로 바꾸는 개정은 기억 저장 기준 스펙 DECISION17, DECISION41 과 [ADR-20261204 / memory-job-runs](ADR-20261204-memory-job-runs.md) 가 한다(아직 구현하지 않았다). |
| [ADR-20261016 / code-rules](ADR-20261016-code-rules.md) | 규칙의 까닭과 예외는 번호 문서가, 실행 조건은 검사 코드가 갖는다 | 공통 | Accepted. ADR-042의 설명 소유권과 [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md)의 문서 배치 예외를 보완한다 |
| [ADR-20261026 / plugin-naming](ADR-20261026-plugin-naming.md) | "커넥터" 는 화면과 문서에서 "플러그인" 이고, 코드 식별자는 `connector` 를 그대로 쓴다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다. [ADR-20261026 / remote-mcp-plugin](../../hermes/docs/adr/ADR-20261026-remote-mcp-plugin.md) 의 옮기는 순서 셋째 단계에서 바꾼다 |
| [ADR-20261101 / artifact-vault](ADR-20261101-artifact-vault.md) | 보관한 파일은 암호화한 사본을 결과물 표의 새 행에 두고 대화와 따로 남긴다 | backend, frontend | Accepted |
| [ADR-20261101 / model-setting](ADR-20261101-model-setting.md) | 모델은 그룹 설정 한 곳에서만 정하고, 모든 에이전트가 그 설정을 따른다 | backend, frontend | Accepted |
| [ADR-20261101 / proactive-suggestion](ADR-20261101-proactive-suggestion.md) | 비서의 제안은 할 일 줄로, 반응은 반응 기록으로 저장하고, 무엇이 중요한지는 모델에게 맡긴다 | backend, frontend | Accepted |
| [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) | 기능 스펙은 기능 파일 옆 `docs/features/<id>/spec.md` 에 두고, PR 의 독립 리뷰는 verify 로 한다 | 공통 | Accepted. [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 의 하위 디렉터리 금지에 기능 폴더 예외(스펙, 설계, 계획)를 더한다. 독립 verify 는 기능 루프 PR 과 위험 라벨 PR 만 받는다. 새 스펙과 설계의 ID 는 REQ1, DECISION1 이다(2026-11-03 개정). PR 은 처음부터 Ready 로 열어 전체 CI, 자동 리뷰, 독립 verify 를 함께 돌리고, 머지 전에 실제 검증하는 PR 만 Draft 로 연다(2026-12-25 개정). PR 은 줄 수가 아니라 층으로 나누고 줄 수 기준은 경고만 한다(2026-12-06 개정). 기능 파일 칸의 흐름은 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 `flow.md` 로 옮긴다. 독립 재검증과 재리뷰의 기준은 `review-fix` 스킬에 맞춘다(2026-12-18 개정) |
| [ADR-20261103 / memory-sensitivity-removal](ADR-20261103-memory-sensitivity-removal.md) | 기억의 민감 구분을 없애고, 같은 글이 같은 값이어야 하는 칸은 주인 key 의 HMAC 으로 둔다 | backend, frontend | Accepted. ADR-052 의 민감도, ADR-053 의 민감 허용 조건, [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) 의 민감 허용을 대체하고 남은 옛 key 읽기를 거둔다. 옛 칸 여섯 개는 배포를 확인한 뒤 지웠다 |
| [ADR-20261105 / event-watch](ADR-20261105-event-watch.md) | 사건 감지는 Control Plane 이 실행 밖에서 플러그인의 목록을 식별자와 받은 시각, 라벨만 받아 보고, 새 항목이 있을 때만 읽기 경계의 살펴보기를 연다 | backend, frontend, hermes | Accepted. ADR-080 의 살펴보기 위에 계기 `EVENT` 를 더한다. 조용한 시간 묶음 알림과 하루 상한은 [무인 살펴보기 횟수 규칙](../features/proactive/personal-knowledge/README.md#정한-규칙) 이 개정한다 |
| [ADR-20261110 / naver-shopping-connector](ADR-20261110-naver-shopping-connector.md) | 네이버 쇼핑은 내 브라우저로 화면의 상태 JSON 을 읽고, 쇼핑 도구는 사람이 연 대화에서만 부른다 | backend, hermes | Accepted. [ADR-20261007 / user-browser](../../browser-image/docs/adr/ADR-20261007-user-browser.md) 의 브라우저와 중계를 쓰고, ADR-080 의 살펴보기 읽기 경계 옆에 도구 단위의 `attended_only` 경계를 더한다. 요청당 검색 횟수는 네이버 쇼핑 스펙 DECISION34 가 대체한다. [ADR-20261213 / api-plugins-browser-playbooks](ADR-20261213-api-plugins-browser-playbooks.md)가 네이버 전용 화면 플러그인 결정을 대체한다 |
| [ADR-20261113 / purchase-checkout](ADR-20261113-purchase-checkout.md) | 구매는 사용자 상한 안에서 매번 승인한 주문서까지만 채우고, 금융 승인 흐름을 위험도 `PURCHASE` 로 함께 쓴다 | backend, frontend, hermes | Accepted. [ADR-20261010 / financial-execution-guard](ADR-20261010-financial-execution-guard.md) 의 틀에 주문서 종류 `CHECKOUT` 과 위험도 `PURCHASE` 를 더하고, [ADR-20261110 / naver-shopping-connector](ADR-20261110-naver-shopping-connector.md) 의 "읽기 도구는 누르지 않는다" 에 옵션 드롭다운 열기 예외를 둔다. 승인 카드, 구매 상한, 결제 직전 금액 판정, 결제 단추를 사람이 누르는 결정은 [ADR-20261214 / purchase-last-choice](ADR-20261214-purchase-last-choice.md) 가 대체한다 |
| [ADR-20261116 / browser-lock](ADR-20261116-browser-lock.md) | "내 브라우저" 는 에이전트와 사람 가운데 하나만 쓰고, 사람이 쓰는 동안 에이전트의 조작은 거절해 사람에게 화면을 넘긴다 | backend, frontend, hermes | Accepted. [ADR-20261007 / user-browser](../../browser-image/docs/adr/ADR-20261007-user-browser.md) 의 중계 위에 잠금을 더하고, [ADR-20261111 / connector-handoff](../../browser-image/docs/adr/ADR-20261111-connector-handoff.md) 의 넘기기 어휘에 `human_browser` 와 탭 없는 넘기기를 더한다. 쥔 탭, 사람이 쥔 동안의 바로 거절, 10분 풀림은 [ADR-20261208 / browser-owner](ADR-20261208-browser-owner.md) 가 개정한다 |
| [ADR-20261116 / run-steer](ADR-20261116-run-steer.md) | 도는 답에 글을 끼워 넣을 때는 먼저 저장하고, 전달되지 않은 글은 대기열로 되돌린다 | backend, frontend | Accepted |
| [ADR-20261117 / native-delegation-wake](ADR-20261117-native-delegation-wake.md) | Hermes 안에서 맡긴 하위 작업의 끝은 plugin 이 알리고 Control Plane 이 다음 답을 연다 | backend, frontend, hermes | Accepted |
| [ADR-20261119 / file-space-put](ADR-20261119-file-space-put.md) | 에이전트는 경로만 넘기고 Control Plane 이 파일을 읽어 "내 파일" 에 넣는다 | backend, frontend | Accepted |
| [ADR-20261119 / generated-image](ADR-20261119-generated-image.md) | 비서가 만든 그림은 fos-ctx 가 Control Plane 에 올려 대화의 결과물로 만든다 | backend, frontend, hermes | Accepted |
| [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) | 플러그인 OAuth 는 대시보드 plugin 이 아는 제공자만 쓰고, 플러그인은 지금 유효한 access token 을 Control Plane 에서 받는다 | backend, hermes | Accepted. OAuth 제공자 주소와 호출은 대시보드 plugin 이 맡는다. 공통 연결 흐름은 [ADR-20261204 / connector-generic-connection](../../backend/docs/adr/ADR-20261204-connector-generic-connection.md) 이 정한다. refresh token 의 자리는 [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) 가 대체했다 |
| [ADR-20261120 / generated-image-draft](ADR-20261120-generated-image-draft.md) | 만든 그림은 사진 첨부 사본을 만들어 원고에 넣는다 | backend, hermes | Accepted |
| [ADR-20261120 / image-source](ADR-20261120-image-source.md) | 모델은 바탕 사진을 가리키기만 하고 fos-ctx 가 Control Plane 에서 받아 온다 | backend, hermes | Accepted |
| [ADR-20261120 / link-image-source](ADR-20261120-link-image-source.md) | 링크의 사진은 대화에 나온 주소인지 확인하고 공개 주소에서만 받는다 | backend, hermes | Accepted |
| [ADR-20261120 / no-local-shell](ADR-20261120-no-local-shell.md) | 셸 계열 도구는 local 로 켜지 않고, 정책 밖 profile 의 셸은 끈다 | backend, hermes | Accepted. ADR-086 의 「정책에 없는 profile 은 local 로 둔다」 를 대체한다 |
| [ADR-20261120 / server-secret](ADR-20261120-server-secret.md) | 서버 비밀값은 KEK 로 감싸 데이터베이스에 두고 관리자 화면에서 바꾼다 | backend, frontend, hermes | Accepted. [ADR-20261008 / data-encryption](../../backend/docs/adr/ADR-20261008-data-encryption.md) 의 KEK 교체 대상에 `server_secret` 을 더한다 |
| [ADR-20261120 / web-push](ADR-20261120-web-push.md) | 저장된 알림을 등록한 기기로 그대로 웹 푸시하고, 암호화는 JDK 로 직접 한다 | backend, frontend | Accepted |
| [ADR-20261121 / acp-runtime](ADR-20261121-acp-runtime.md) | 실행을 부르는 코드는 어떤 실행 엔진인지 모르게 하고 다른 엔진은 ACP 로 붙인다 | backend, frontend | Accepted |
| [ADR-20261121 / found-link-image-source](ADR-20261121-found-link-image-source.md) | 비서가 찾은 사진 주소는 웹 도구의 결과에 실제로 있던 것만 받는다 | backend, hermes | Accepted |
| [ADR-20261129 / plugin-safety-boundary](ADR-20261129-plugin-safety-boundary.md) | 사이트 화면 탐색은 범용 "내 브라우저" 조작이 맡고, 플러그인 코드는 틀리면 안 되는 안전 경계만 맡는다 | backend, hermes | Accepted. 구매를 맡긴 탭에서의 승인 카드와 결제 직전 멈춤, 승인 금액 비교는 [ADR-20261214 / purchase-last-choice](ADR-20261214-purchase-last-choice.md)가 부분 대체한다 |
| [ADR-20261130 / plugin-routines](ADR-20261130-plugin-routines.md) | 플러그인이 정기 작업과 브리핑 줄 도구를 선언하면 Control Plane 이 서비스를 모른 채 작업을 만들고 그 줄을 브리핑에 꼭 넣는다 | backend, hermes | Accepted. 아직 구현하지 않았다. 서비스별 동작을 플러그인에 맡기는 [ADR-20261204 / connector-generic-connection](../../backend/docs/adr/ADR-20261204-connector-generic-connection.md) 의 원칙을 따른다 |
| [ADR-20261201 / connector-upstream-rejection](ADR-20261201-connector-upstream-rejection.md) | 승인 실행의 외부 오류 설명은 선언을 확인하고 외부 글로 전달한다 | backend, hermes | Accepted |
| [ADR-20261201 / connectors-root](ADR-20261201-connectors-root.md) | 플러그인은 모두 저장소 루트 `connectors/` 에 두고, 배포 묶음 안의 자리는 바꾸지 않는다 | backend, frontend, hermes | Accepted. [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 의 모듈에 `connectors/` 를 더한다 |
| [ADR-20261201 / feature-areas](ADR-20261201-feature-areas.md) | 기능 문서는 영역 폴더 아래 기능 폴더 하나에 두고 README 맨 위에 진행 상태를 적는다 | 공통 | Accepted. [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 의 기능 파일 자리와 [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 의 기능 폴더 자리를 대체한다. 기능 폴더의 `flow.md` 는 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 더한다 |
| [ADR-20261201 / financial-no-limits](ADR-20261201-financial-no-limits.md) | 금융 주문의 금액 상한을 없애고 주문마다 승인받는다 | backend, frontend, hermes | Accepted |
| [ADR-20261201 / memory-propose-only](ADR-20261201-memory-propose-only.md) | 기억 도구의 `propose_only` 는 바로 저장을 제안으로 낮추기만 하고, 맡긴 일이 남긴 기억 기록은 결과를 받은 비서 답 아래에 보인다 | backend, frontend, hermes | Accepted. 구현했다. 이 결정은 낮추기만 하는 인자와 맡긴 일의 기록 자리를 정한다. `propose_only` 를 없애는 개정은 [ADR-20261204 / memory-auto-save](ADR-20261204-memory-auto-save.md) 가 했다(기억 저장 기준 PR1a 가 구현했다). |
| [ADR-20261201 / message-pages](ADR-20261201-message-pages.md) | 긴 대화는 메시지 번호를 기준으로 30개씩 나눠 받고, 한 묶음은 자르지 않는다 | backend, frontend | Accepted |
| [ADR-20261201 / personal-subscription](ADR-20261201-personal-subscription.md) | 개인 구독 모델은 주인의 토큰으로, 주인의 비공개 에이전트에서만 돈다 | backend, frontend, hermes | Accepted |
| [ADR-20261201 / publish-images](ADR-20261201-publish-images.md) | 운영 이미지는 main 의 CI 를 통과한 커밋에서만 만들어 GHCR 에 올린다 | 공통 | Accepted |
| [ADR-20261201 / saved-login](ADR-20261201-saved-login.md) | 사이트 로그인 정보는 주인의 데이터 key 로 감싸 보관하고, 꺼낼 때마다 값 없이 기록한다 | backend, frontend | Accepted. 보관, 목록, 기록을 구현했다. 저장을 부르는 카드 로그인과 꺼내는 다시 로그인은 아직 구현하지 않았다. 칸에 값을 넣는 주체는 [ADR-20261209 / browser-service](../../browser-image/docs/adr/ADR-20261209-browser-service.md) 가 개정한다(아직 구현하지 않았다). 값을 넣는 로그인 탭은 [ADR-20261210 / browser-single-screen](../../browser-image/docs/adr/ADR-20261210-browser-single-screen.md) 이 개정한다(아직 구현하지 않았다) |
| [ADR-20261201 / service-timezone](ADR-20261201-service-timezone.md) | 모든 시각을 서버 설정 하나의 시간대로 해석하고, 작업마다 시간대를 저장하지 않는다 | backend, frontend | Accepted |
| [ADR-20261201 / specialist-sandbox](ADR-20261201-specialist-sandbox.md) | 셸 실행 공간을 선언한 플러그인의 전문 에이전트는 정책이 받을 때 셸, 파일, 코드 실행을 켜고 만든다 | backend, frontend, hermes | Accepted. [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) 의 "사용자가 만드는 에이전트는 쓰지 않는다" 에 예외를 둔다. 아직 구현하지 않았다 |
| [ADR-20261202 / attachment-inspect-tool](ADR-20261202-attachment-inspect-tool.md) | 사진 원본은 지금 실행에 묶인 plugin 도구가 이미지로 다시 보여 준다 | backend, hermes | Accepted |
| [ADR-20261202 / ci-job-selection](ADR-20261202-ci-job-selection.md) | PR CI 는 바뀐 경로로 돌릴 job 을 고르고, 판정 job 하나가 모든 검사의 결과와 건너뛴 까닭을 본다 | 공통 | Accepted |
| [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) | 사용자 연결 값은 주인의 데이터 key 로 데이터베이스에 두고, 주인의 실행 중 도구 호출에만 내준다 | backend, frontend, hermes | Accepted. 구현을 마쳤다. [ADR-20261120 / connector-oauth](ADR-20261120-connector-oauth.md) 의 refresh token 자리를 대체했다 |
| [ADR-20261202 / memory-supersede](ADR-20261202-memory-supersede.md) | 옛 기억은 지우지 않고 대체 표시 하나로 주입과 검색에서 빼며, 저장할 때 LLM 이 이웃 기억을 덮어쓰지 않는다 | backend, frontend | Accepted. 합치기의 옛 기억을 지우는 개정은 [ADR-20261204 / memory-topic-document](ADR-20261204-memory-topic-document.md) 가 한다(아직 구현하지 않았다). |
| [ADR-20261202 / repo-and-runtime-boundary](ADR-20261202-repo-and-runtime-boundary.md) | 저장소 하나에 백엔드와 웹을 두고 백엔드는 Java 로 만든다 | 공통 | Accepted |
| [ADR-20261203 / check-run-spot](ADR-20261203-check-run-spot.md) | 먼저 살펴보기는 한 번 쓰고 지우는 점검 자리에서 돌고 결과는 기본 대화의 요약 알림 줄로만 남긴다 | backend, frontend | Accepted. 점검 자리는 구현했다. 결과는 2026-12-04 개정으로 요약 알림 줄 대신 [살펴보기 결과 메시지](../features/proactive/check-result-message/README.md) 로 남는다. 점검 대화를 이어 쓰던 방식을 대체했다 |
| [ADR-20261203 / money-only-approval](ADR-20261203-money-only-approval.md) | 사람이 승인하는 것은 돈이 나가는 동작뿐이고, 나머지 쓰기는 묻지 않고 실행해 작업 기록에 남긴다 | backend, frontend, hermes | Accepted. 아직 구현하지 않았다. ADR-049 의 승인 필요 갈래, ADR-065 와 [ADR-20261012 / conversation-grant](ADR-20261012-conversation-grant.md) 의 허락, 옛 "내 브라우저" 도구의 쓰기 단계 카드를 대체한다 |
| [ADR-20261203 / open-tool-tiers](ADR-20261203-open-tool-tiers.md) | 격리된 도구는 주인 등급으로 내리고 모든 에이전트를 그 도구를 켠 채 만든다 | backend, frontend, hermes | Accepted. 등급과 기본 켜기, 주인 바꾸기는 구현했고 그룹 공개 전용 공간은 아직이다. ADR-029 의 등급 표, [ADR-20261008 / default-toolsets](ADR-20261008-default-toolsets.md) 의 기본 비서 한정, [ADR-20261201 / specialist-sandbox](ADR-20261201-specialist-sandbox.md) 의 예외, ADR-086 의 주인 바꾸기 금지를 대체한다. 주인 바꾸기는 [에이전트의 정한 규칙](../features/agent/agent-skill/README.md#정한-규칙)이 없앴다 |
| [ADR-20261203 / personal-knowledge](ADR-20261203-personal-knowledge.md) | 개인 지식 그래프는 기억 문서와 링크로 만들어 모든 에이전트가 받고, 모델이 쓰는 유일한 문서이며, 고치기는 새 문서의 대체로 받는다 | backend, frontend | Accepted. 아직 구현하지 않았다. ADR-057 과 ADR-012 에 `knowledge` 예외를 두고, ADR-053 과 [ADR-20261008 / agent-memory-grants-admin](ADR-20261008-agent-memory-grants-admin.md) 의 관리자 부여에 `knowledge` 예외를 둔다. 짐작한 지식의 제안과 처음 채우기는 [ADR-20261204 / memory-auto-save](ADR-20261204-memory-auto-save.md), 제목만 넣기는 [ADR-20261204 / memory-topic-document](ADR-20261204-memory-topic-document.md) 가 개정한다. |
| [ADR-20261203 / plugin-owned-sites](ADR-20261203-plugin-owned-sites.md) | 플러그인이 맡는 사이트는 선언으로 정하고, 그 사이트의 연결은 브라우저 대신 그 플러그인으로 보낸다 | backend, hermes | Accepted. [ADR-20261129 / plugin-safety-boundary](ADR-20261129-plugin-safety-boundary.md) 와 함께 읽는다 |
| [ADR-20261203 / result-block](ADR-20261203-result-block.md) | 결제 내역처럼 정리된 결과는 답 안의 태그로 받고, 화면이 카드로 그린다 | backend, frontend | Accepted |
| [ADR-20261203 / unattended-tools](ADR-20261203-unattended-tools.md) | 사용자가 없을 때 도는 실행은 바깥 서비스를 보기만 하고, 하려던 일은 할 일로 남긴다 | backend, frontend, hermes | Accepted |
| [ADR-20261203 / work-log](ADR-20261203-work-log.md) | 쓰기와 비밀값 꺼내기는 실행 전에 고칠 수 없는 작업 기록 한 줄을 남기고, 남기지 못하면 실행하지 않는다 | backend, frontend, hermes | Accepted. 기록 쓰기와 본인 조회를 제공한다. ADR-038 에 주인의 원문 보기 예외를 두고 [ADR-20261201 / saved-login](ADR-20261201-saved-login.md) 의 90일 보관과 [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md) 의 값 내주기 기록을 개정한다 |
| [ADR-20261204 / agent-boundary](ADR-20261204-agent-boundary.md) | 무엇을 할지는 Hermes 가 정하고 Control Plane 은 할 수 있는 범위를 정한다 | 공통 | Accepted |
| [ADR-20261204 / agent-delegate-tools](ADR-20261204-agent-delegate-tools.md) | 다른 에이전트는 Control Plane 의 MCP 도구로 부르고 한도는 서버가 센다 | backend, hermes | Accepted |
| [ADR-20261204 / api-contracts](ADR-20261204-api-contracts.md) | Control Plane API 는 저장소의 OpenAPI 계약이 원본이고 서버는 API 문서를 내지 않는다 | 공통 | Accepted |
| [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md) | 플러그인 설치는 공유 gateway 를 재시작하지 않고 MCP 설정 맞추기와 그 서버만 껐다 켜기로 반영하며, Control Plane 이 스스로 확인한다 | backend, frontend, hermes | Accepted |
| [ADR-20261204 / connector-binding](ADR-20261204-connector-binding.md) | 플러그인은 사용자가 한 번 연결하고 자기 에이전트에 여럿 붙여 그 에이전트가 도구를 직접 부른다 | 공통 | Accepted. ADR-029 의 연결용 에이전트 예외, ADR-049 의 연결용 profile 코드 실행 경로, 살펴보기의 "맡길 곳은 커넥터 에이전트뿐" 을 대체한다. 연결 값은 [ADR-20261202 / connector-secrets](ADR-20261202-connector-secrets.md), 반영은 [ADR-20261204 / connector-apply](ADR-20261204-connector-apply.md), 플러그인이 고르는 예외는 [ADR-20261008 / connector-binding-guards](ADR-20261008-connector-binding-guards.md) 가 갖는다 |
| [ADR-20261204 / memory-auto-save](ADR-20261204-memory-auto-save.md) | 에이전트가 남기고 지우는 기억은 사람 승인 없이 바로 반영한다 | backend, frontend, hermes | Accepted. 바로 저장, 출처 표시, 비밀값 막기, 먼저 살펴보기의 쓰기 막기는 구현했고 바로 지우기는 아직 구현하지 않았다. ADR-012, memory-propose-only, personal-knowledge 를 개정한다 |
| [ADR-20261204 / memory-job-runs](ADR-20261204-memory-job-runs.md) | 하루 기억 정리는 collection 마다 그 collection 만 기억 도구로 다루는 버리는 session 에서 돈다 | backend, hermes | Accepted. 아직 구현하지 않았다. ADR-053 에 예외를 둔다. collection 마다 따로 여는 실행은 [ADR-20261214 / memory-organize-all-areas](ADR-20261214-memory-organize-all-areas.md) 가 대체한다 |
| [ADR-20261204 / memory-topic-document](ADR-20261204-memory-topic-document.md) | 기억과 개인 지식 문서는 `memory` 테이블 위의 주제 문서 한 꼴로 본다 | backend, frontend | Accepted. 아직 구현하지 않았다. memory-facts, personal-knowledge, memory-supersede 를 개정한다 |
| [ADR-20261204 / task-knowledge](ADR-20261204-task-knowledge.md) | 작업 지식은 기억 안의 새 collection 과 서비스 공용 범위에 두고 Control Plane 도구로만 읽으며, 개인 작업 지식은 승인 없이 바로 쓴다 | backend, frontend, hermes | Accepted. 2026-12-24 에 사이트의 사실은 공용 하나, 개인은 overlay 로 개정했다. ADR-012 의 바로 저장 판정, ADR-053 의 collection 규칙, memory-encryption 의 암호화, ADR-092 의 복구 어휘를 개정한다 |
| [ADR-20261205 / admin-module-split](ADR-20261205-admin-module-split.md) | 관리자 코드는 서버 Gradle 모듈과 웹 pnpm 패키지로 나눠 사용자 기능이 부르지 못하게 한다 | 공통 | Accepted. 아직 구현하지 않았다. [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md) 의 `admin` 패키지 규칙을 컴파일 경계로 강화한다 |
| [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) | 흐름은 Mermaid 그림 중심의 흐름 문서로 나누고 기능 README 는 핵심만 둔다 | 공통 | Accepted. 예시 두 기능과 여정 하나만 옮겼고 나머지 기능은 영역마다 뒤 PR 로 옮긴다. [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md), [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md), [ADR-20261201 / feature-areas](ADR-20261201-feature-areas.md), [ADR-20261009 / docs-per-module](ADR-20261009-docs-per-module.md) 를 개정한다 |
| [ADR-20261207 / mid-turn-intent](ADR-20261207-mid-turn-intent.md) | 답이 도는 중 보낸 글의 뜻은 모델이 판단하고, 멈추는 일은 서버가 한다 | backend, frontend, hermes | Accepted |
| [ADR-20261207 / user-profile-source](ADR-20261207-user-profile-source.md) | 프로필 칸의 사실은 사용자 프로필 하나에서만 실행에 들어간다 | backend, frontend | Accepted. 아직 구현하지 않았다. memory-facts 와 memory-hybrid-selection 의 기억 읽기를 개정한다 |
| [ADR-20261208 / browser-owner](ADR-20261208-browser-owner.md) | 브라우저는 사람 차지와 차례 줄의 쥔 쪽으로 정한 주인 하나만 조작한다 | backend, frontend, hermes | Accepted. 주인 판정은 browser-lock PR1, PR2 로 구현했다. [ADR-20261116 / browser-lock](ADR-20261116-browser-lock.md) 의 쥔 탭, 사람이 쥔 동안의 바로 거절, 10분 풀림, [ADR-20261205 / browser-turn](../../browser-image/docs/adr/ADR-20261205-browser-turn.md) 의 로그인 5분, "사람은 줄 밖", 승인 실행이 차례를 청하지 않는 것을 개정한다. 맡아 둔 자리의 시간(30분 붙잡기)은 [ADR-20261210 / browser-single-screen](../../browser-image/docs/adr/ADR-20261210-browser-single-screen.md) 이 개정하고, 그 부분은 아직 구현하지 않았다 |
| [ADR-20261213 / api-plugins-browser-playbooks](ADR-20261213-api-plugins-browser-playbooks.md) | 플러그인은 공식 API를 연결하고 사이트 화면은 범용 브라우저와 작업 지식으로 다룬다 | 공통 | Accepted. [ADR-20261110 / naver-shopping-connector](ADR-20261110-naver-shopping-connector.md)의 네이버 전용 화면 플러그인 결정을 대체한다. 쇼핑부터 새 경로를 검증한 뒤 전환한다 |
| [ADR-20261214 / memory-organize-all-areas](ADR-20261214-memory-organize-all-areas.md) | 하루 기억 정리는 사용자마다 한 실행이 기본 비서가 받는 모든 개인 영역을 본다 | backend, hermes | Accepted. 아직 구현하지 않았다. [ADR-20261204 / memory-job-runs](ADR-20261204-memory-job-runs.md) 의 collection 마다 따로 여는 실행을 대체한다 |
| [ADR-20261214 / playbook-admin-managed](ADR-20261214-playbook-admin-managed.md) | 공용 playbook은 관리자 기능으로만 만들고 고친다 | 공통 | Accepted |
| [ADR-20261214 / purchase-last-choice](ADR-20261214-purchase-last-choice.md) | 구매의 마지막 선택을 한 주문의 결제 권한으로 쓴다 | backend, frontend, hermes | Accepted. 마지막 선택과 금액 안내, 인증 만료 때 한 번만 다시 누르는 조건을 두 경로에 적용한다. [ADR-20261128 / agent-browser](../../browser-image/docs/adr/ADR-20261128-agent-browser.md)의 구매 탭 조작 카드, [ADR-20261129 / plugin-safety-boundary](ADR-20261129-plugin-safety-boundary.md)의 구매 승인과 금액 대조, [ADR-20261213 / api-plugins-browser-playbooks](ADR-20261213-api-plugins-browser-playbooks.md)의 로그인과 결제 규칙을 부분 대체한다 |
| [ADR-20261224 / primary-uses-connections](ADR-20261224-primary-uses-connections.md) | 연결한 서비스는 기본 비서가 직접 쓰고, 독립 기능만 에이전트를 둔다 | backend, frontend | Accepted. 서버를 구현했다. 담당을 만드는 화면과 API 를 없애는 일이 남았다 |
| [ADR-20261225 / career-document-kinds](ADR-20261225-career-document-kinds.md) | 커리어 문서의 종류 여섯은 Control Plane 이 고정 목록으로 갖고 기억 줄에 평문으로 적는다 | 공통 | Accepted. 아직 구현하지 않음 |
| [ADR-20261225 / plugin-secret-arguments](ADR-20261225-plugin-secret-arguments.md) | 플러그인이 비밀로 선언한 도구 인자를 기록과 로그에서 가리고, 선언을 찾지 못한 실패는 인자를 통째로 가린다 | backend, hermes | Accepted |
| [ADR-20261226 / instructions-in-db](ADR-20261226-instructions-in-db.md) | 비서의 지시문은 DB 하나를 원본으로 하고 소스에 두지 않는다 | backend, frontend, hermes | Accepted. 아직 구현하지 않음 |
| [ADR-20261226 / remove-retired-adr](ADR-20261226-remove-retired-adr.md) | 전체가 대체되거나 퇴역한 ADR 은 보관하지 않고 지운다 | 공통 | Accepted |
