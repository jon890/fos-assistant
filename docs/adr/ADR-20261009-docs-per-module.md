## ADR-20261009 / docs-per-module: 문서는 모듈마다 정해진 파일 몇 개로 두고, 코드가 가진 값은 옮겨 적지 않는다

- **status**: `accepted`
- Date: 2026-10-09
- 개정 2026-12-01: 기능 문서와 기능 폴더는 `docs/features/<영역>/<id>/` 에 둔다([ADR-20261201 / feature-areas](ADR-20261201-feature-areas.md)). 「결정」 표의 `docs/features/<id>/` 줄은 옛 자리의 기록이다.
- 개정 2026-12-06: 여러 기능을 거치는 여정은 루트 `docs/flows/` 에 흐름 하나에 파일 하나로 둔다. "대안 기각" 의 `flow/` 아래 주제별 파일과 달리 기능 하나의 흐름은 기능 폴더가 갖고 이 폴더는 기능 셋 이상을 거치는 여정만 갖는다. 근거는 [ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md) 가 갖는다.
- 개정 2026-12-12: 파일 길이 검사를 폐지하면서 문서 길이 알림만 `scripts/checks/check-doc-length.mjs` 로 옮겼다. 아래의 `check-file-length.mjs` 는 옛 이름이고, 한도와 알림 동작은 그대로다.
- [ADR-20261009 / adr-per-module](ADR-20261009-adr-per-module.md) 이 ADR 의 자리를 정한 것을 문서 전체로 넓힌다.
- 개정 2026-12-01: 플러그인 모듈 루트 `connectors/` 를 더한다. 이 모듈은 `docs/` 를 두지 않고 입구 `AGENTS.md` 와 코드 옆 `README.md` 만 둔다. 근거는 [ADR-20261201 / connectors-root](../../connectors/docs/adr/ADR-20261201-connectors-root.md) 가 갖는다. 예외 표의 「`hermes/connectors/` 의 README」 는 `connectors/` 의 README 로 읽는다.
- 개정 2026-12-03: 플러그인 폴더(`connectors/<id>/`, 커리어는 `connectors/career/`)에 그 플러그인 하나의 결정만 담는 `docs/adr/` 를 둘 수 있다. 다른 문서는 여전히 두지 않는다. 근거는 [ADR-20261201 / connectors-root](../../connectors/docs/adr/ADR-20261201-connectors-root.md) 의 개정 줄이 갖는다.
- 개정 2026-12-10: "결정" 절의 "`##` 하나가 기능이나 화면 하나다" 는 코드 구조 문서(`code-architecture.md`)에 적용하지 않는다. 코드 구조 문서는 디렉터리와 패키지 배치, 모듈 경계, 층 순서, 여러 기능에 걸친 공통 규약만 갖고, 기능 하나의 동작과 API, 설정, 흐름은 그 기능 폴더의 `flow.md` 가 갖는다([ADR-20261206 / flow-docs](ADR-20261206-flow-docs.md)). 이때 기능 절을 기능 폴더로 옮겼다(사용자 결정).
- 개정 2026-12-10: 용어 표는 루트 `docs/glossary.md` 에 둔다. 에이전트가 매번 읽는 `AGENTS.md` 를 짧게 두려고 표만 분리한다(사용자 결정 2026-12-10). 예외 까닭은 `test/repo/doc-files.test.ts` 의 예외 목록이 갖는다.

### 결정

**대체된 부분**: 모듈의 `prd.md` 와 `flow.md` 를 두는 부분과, 「대안 기각」 의 「`flow/` 처럼 디렉터리 아래에 주제별 파일을 둔다」 는 [ADR-20261009 / feature-docs](ADR-20261009-feature-docs.md) 가 대체한다.

모듈(`backend/`, `web/`, `hermes/`)마다 `docs/` 에 아래 파일만 둔다.
여러 모듈에 걸친 것은 루트 `docs/` 의 같은 이름 파일이 갖는다.

| 파일 | 갖는 것 |
| --- | --- |
| `prd.md` | 무엇을 하고 무엇을 하지 않는가, 무엇으로 확인하는가 |
| `flow.md` | 하는 일마다 주고받는 순서와 실패, 빈 상태, 동시 요청에서 갈리는 지점 |
| `code-architecture.md` | 무엇을 어디에 두고 어느 쪽이 어느 쪽을 부르는가 |
| `data-schema.md` | 저장 모델. 저장하는 모듈만 둔다 |
| `adr/` | 결정과 근거. 자리는 adr-per-module 이 정한다 |

새 주제가 생겨도 새 파일을 만들지 않고 위 파일의 `##` 절로 더한다. `##` 하나가 기능이나 화면 하나다.

예외는 아래만 둔다.

| 예외 | 까닭 |
| --- | --- |
| `docs/code-rules/INDEX.md`, `docs/code-rules/rule-N.md` | 고정 번호로 규범·까닭·예외와 기존 검사를 잇는다. 루트의 이 두 이름 형식만 허용하며 소유권은 [ADR-20261016 / code-rules](ADR-20261016-code-rules.md)가 정한다 |
| `docs/features/<id>/` 의 `spec.md`, `design.md`, `tasks/<계획>/index.json`, `tasks/<계획>/phase-NN.md` | 합의한 변경의 요구사항과 인수 조건(스펙), 기술 설계, PR 하나의 구현 계획이다. 같은 이름의 기능 파일이 있을 때 그 기능 폴더에 이 파일만 둔다. 자리와 역할은 [ADR-20261102 / feature-loop](ADR-20261102-feature-loop.md) 가 정한다 |
| `docs/privacy.md` | 바깥 주소가 고정이다. Google OAuth 동의 화면이 이 경로를 가리킨다 |
| [Hermes 계약 목록](../../hermes/docs/contract/INDEX.md)과 같은 폴더의 주제별 문서 | upstream Hermes 의 동작을 기록한다. `hermes/tests/hermes_contract.py` 와 대조하며, 새 항목은 해당 주제의 절에 추가한다 |
| 코드 옆 README(`hermes/README.md`, plugin 의 README, `hermes/connectors/` 의 README 등) | 그 디렉터리를 고치는 PR 의 diff 에 함께 보인다 |
| `docs/self-hosting.md` | 정리 전이다. 구현 전인 계획서가 이 파일의 환경 변수 표를 고친다. 그 계획이 끝나면 README 와 설정 파일 주석으로 옮긴다 |
| `README.md`, `README.en.md`, `AGENTS.md` | 문서가 아니라 입구와 규칙이다 |

세 검사가 이 결정을 지킨다.

- `test/repo/doc-files.test.ts`: 정해진 이름과 위 예외 밖에 `.md` 가 생기면 실패한다. 예외는 그 파일의 목록에 까닭과 함께 더한다.
- `scripts/checks/check-file-length.mjs`: 루트와 모듈 `docs/` 바로 아래 문서와 Hermes 계약 문서가 한 파일 1,000줄을 넘으면 `알림:` 을 낸다. 새 내용은 해당 문서의 절로 더한다. ADR 은 보지 않는다.
- `test/repo/doc-code-references.test.ts`: 문서가 백틱으로 적은 저장소 경로, `/api/v1/` 경로, `assistant.` 설정 키, `클래스.멤버`, `ASSISTANT_` 환경 변수가 코드에 있는지 본다. 그 밖의 대문자 값과 클래스 이름 단독은 `알림:` 으로만 알린다. 일부러 옛 이름을 적는 줄은 줄 끝에 `<!-- ref-ignore: 까닭 -->` 을 단다.

**코드와 설정이 이미 가진 값을 문서에 옮겨 적지 않는다.**
API 경로와 응답 칸의 목록, 설정 키 표, enum 값 목록, 마이그레이션의 칸 표, 상수와 클래스 값이 여기 든다.
문서는 코드만 읽어서는 알 수 없는 것을 적는다. 왜 그렇게 했는지, 어느 분기에서 무엇이 갈리는지, 지울 때 무엇이 함께 지워지는지다.
화면 문구처럼 확인 기준이 되는 값은 시험이 문서를 읽어 코드와 맞춰 볼 때만 남긴다.

이 결정으로 `docs/frontend/` 의 여섯 파일을 `web/docs/` 의 셋으로, `docs/hermes/` 와 커넥터 문서를 hermes 모듈의 계약 문서와 코드 옆 README 로 옮겼다. backend 는 저장 모델과 패키지 문서를 `data-schema.md` 와 `code-architecture.md` 로, 기능 문서와 모델 단계 문서를 `flow.md` 로 옮겼다. 루트 문서는 같은 방식으로 이어 정리한다.

### 맥락

ADR 을 뺀 문서가 9월 22일 2,473줄에서 10월 9일 15,637줄, 71개 파일로 늘었다.
처음에는 모듈마다 정해진 파일 몇 개만 두려 했는데, 기능마다 파일이 하나씩 생기며 큰 `docs/` 디렉터리가 됐다.

backend 문서를 절 단위로 코드와 대조하니, 낡은 대목 15건이 모두 코드에서 옮겨 적은 상수, 오류 코드, enum 값, 색인 목록에서 나왔다.
흐름과 까닭을 적은 문장에서는 낡은 것을 찾지 못했다.
문서가 낡는 원인은 파일 수보다 코드 값의 복사본이고, 파일이 많으면 같은 복사본이 여러 곳에 생긴다.
web 문서에서도 관리자 메뉴 다섯(코드는 일곱), 지금 화면의 카드 넷(코드는 다섯), 이미 지운 `brain` 출처 표시가 같은 원인으로 낡아 있었다.

### 대안 기각

- 주제별 파일을 그대로 두고 색인만 다듬는다: 파일 수가 계속 늘고, 같은 값이 여러 파일에 복사되는 원인이 남는다.
- `flow/` 처럼 디렉터리 아래에 주제별 파일을 둔다: 지금의 30여 개 구조가 한 단 아래에 다시 생긴다.
- 문서를 모두 루트 `docs/` 하나에 둔다: 모듈을 고치는 사람이 자기 모듈의 문서를 찾기 어렵고, 지금 상태와 다르지 않다.

### 감당할 것

`backend/docs/flow.md` 는 코드 값의 복사본을 지운 뒤에도 약 5,900줄이다. 파일 머리의 절 목차와 기능 이름 절로 찾게 한다.
더 줄이는 것은 이후 그 기능을 고치는 PR 이 맡는다. 파일 길이 검사는 한도를 넘는 동안 알림을 내 리뷰에서 보이게 한다.
여러 문서를 한 파일로 합치면 같은 이름의 절이 생긴다. 하위 절은 「API(알림)」 처럼 괄호에 기능 이름을 붙여 나눈다. 헤딩 중복 검사가 모듈 `docs/` 를 본다.
옮기는 동안 열린 브랜치가 옛 경로의 문서를 고치면 합칠 때 새 파일의 절로 옮겨 적어야 한다. 그래서 그 모듈을 고치는 브랜치가 머지된 뒤에 옮긴다.
