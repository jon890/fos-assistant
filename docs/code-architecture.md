# 구조

## 디렉터리 배치

| 폴더 | 넣는 것 | 넣지 않는 것 |
| --- | --- | --- |
| `backend/` | Control Plane. Gradle 모듈 `shared`, `user`, `core`, `quality`, `admin`, `app` 과 그 문서 | 서비스마다의 기능 |
| `web/` | Next.js 화면과 서버 라우트, 공용과 관리자 패키지, 웹 테스트 | 서비스마다의 기능 |
| `hermes/` | Hermes 에 설치하는 plugin 과 profile 틀, 모델 provider 선언 | 플러그인, Hermes core 의 수정 |
| `connectors/` | 플러그인과 그 배포 묶음. 여러 플러그인이 함께 쓰는 코드는 `core/`, 플러그인의 바뀐 점 조각은 `changes/` 에 둔다 | Control Plane 과 웹, Hermes plugin 의 공통 장치 |
| `browser/` | 사용자마다 하나씩 띄우는 브라우저의 이미지와 그 안의 서비스 | |
| `contracts/` | Control Plane API 의 OpenAPI 계약 | 구현 |
| `docs/` | 여러 모듈에 걸친 문서와 기능 문서. 모듈 하나의 문서는 그 모듈의 `docs/` 에 둔다 | 운영 절차와 운영 값 |
| `infra/local/` | 로컬 검증 스택 | 운영 설정 |
| `backend/core/src/main/resources/db/instructions/` | DB 가 원본인 비서 지시문의 사본과, 코드와 함께 바뀌는 글의 변경 파일. 서버가 빈 DB 를 처음 채울 때만 사본을 읽는다 | 문구를 고치려고 바꾼 글 |
| `playbook/` | 공용 작업 지식의 Git 이력 사본. 실행은 데이터베이스의 원문을 읽는다 | 직접 고친 내용 |
| `scripts/` | 검사, CI, 문서, 개발 도구 스크립트와 그 테스트. 하위 폴더는 [`scripts/README.md`](../scripts/README.md) 의 「새 파일의 자리」 가 갖는다 | 운영 코드 |
| `test/` | 여러 모듈에 걸친 테스트와 함께 쓰는 자료 | 모듈 하나만 보는 테스트 |

모듈 안의 폴더는 하위 문서가 갖는다: [Control Plane](../backend/docs/code-architecture.md), [웹](../web/docs/code-architecture.md), [Hermes](../hermes/docs/code-architecture.md), [플러그인](../connectors/README.md).

## 새 파일을 둘 자리

1. 서비스 하나에만 쓰는 도구, 스킬, 선언은 `connectors/` 의 그 플러그인에 둔다. 여러 플러그인이 함께 쓰는 코드는 `connectors/core/` 에 두고, 실행 파일에 묶이면 `runtime/`, 빌드와 검사에만 쓰면 `bundle/` 로 나눈다. 공통 장치는 `backend/`, `web/`, `hermes/plugins/` 에 둔다. 가르는 기준은 아래 「Control Plane 과 플러그인이 맡는 것」 이다.
2. 한 모듈만 쓰는 파일은 그 모듈에 둔다. 모듈 안의 자리는 위 하위 문서가 정한다.
3. 테스트는 확인하는 대상의 모듈에 두고, 여러 모듈의 파일을 읽으면 `test/repo/` 에 둔다. 아래 「화면을 검증하는 방법」 의 표를 본다.
4. 문서는 아래 「문서를 둘 자리」 를 따른다.

### 문서를 둘 자리

허용하는 이름과 자리, 예외와 그 까닭은 [문서 배치 검사](../test/repo/doc-files.test.ts) 가 갖는다. 검사가 말해 주지 않는 것만 아래에 적는다.

| 적을 것 | 둘 곳 |
| --- | --- |
| 기능 하나의 요구와 흐름, 정한 규칙 | 루트 `docs/features/` 의 기능 폴더. 기능은 여러 모듈을 가로질러 모듈 아래에 두지 않는다. 양식은 [기능 문서](features/README.md#기능-readme-의-양식) 가 갖는다 |
| 기능 셋 이상을 거치는 여정 | [`docs/flows/`](flows/INDEX.md) |
| 디렉터리와 패키지 배치, 모듈 경계, 여러 기능에 걸친 공통 규약 | 이 문서와 모듈의 `code-architecture.md` |
| 되돌리기 어려운 기술 결정의 까닭 | [ADR](adr/INDEX.md) |
| 플러그인 하나의 개발 내용 | `docs/features/connectors/<id>-connector/`. 플러그인의 `README.md` 는 연결 화면이 여는 사용자 안내라 개발 내용을 두지 않는다 |

- **코드와 설정이 이미 가진 값을 문서에 옮겨 적지 않는다.** API 경로와 응답 칸, 설정 키, enum 값, 테이블의 칸 목록이 여기 든다. 낡은 문서를 조사했을 때 낡은 대목은 모두 옮겨 적은 값이었다.
- 새 주제가 생기면 새 파일보다 있는 문서의 절로 더한다.
- `connectors/` 와 `browser/` 의 `docs/` 에는 ADR 만 둔다.

### Control Plane 과 플러그인이 맡는 것

**Control Plane 은 에이전트를 쓰고 관리하는 공통 장치만 갖고, 서비스마다의 구체적인 기능은 플러그인에 드러난다**(사용자 결정 2026-12-01).
새 서비스를 붙일 때 Control Plane 과 웹을 고치지 않고 플러그인 하나를 더하는 것으로 끝나게 하려는 것이다.

| 쪽 | 맡는 것 | 두는 곳 |
| --- | --- | --- |
| Control Plane 과 웹 | 사용자, 에이전트, 실행, 승인, 비밀값, 로그인 같은 공통 장치. 서비스 이름을 모른다. 로그인도 대화 안에서 Control Plane 이 맡는다 | `backend/`, `web/` |
| Hermes plugin | 위 장치를 Hermes 에 잇는 범용 통로. 서비스 이름을 모른다 | `hermes/plugins/` |
| 플러그인 | 서비스마다의 도구와 스킬, 그 사이트를 더 잘 쓰는 법(화면 다루는 법), 안전 경계 선언(`assistant.json` 의 위험도, 승인, 보호 선언) | `connectors/` |

`test/repo/connector-neutral.test.ts` 가 Control Plane, 웹, Hermes plugin 의 운영 코드에 서비스 이름이 들어오지 않는지 본다([rule-65](code-rules/rule-65.md)).

#### 런타임에 도구를 둘 기준

2026-12-29 결정([#3772](https://github.com/jon890/fos-assistant/issues/3772)): **데이터와 권한은 Control Plane, 런타임 표현만 Hermes plugin** 이 맡는다. 위 표의 서비스별 플러그인(`connectors/`)과 런타임에 붙이는 Hermes plugin(`hermes/plugins/`)은 다른 자리다.

| 도구의 자리 | 선택 기준 |
| --- | --- |
| 런타임의 기본 도구 | 파일·셸·웹 검색처럼 이미 런타임에 있는 범용 능력은 먼저 그 도구를 쓰고 같은 도구를 만들지 않는다. 실행 공간과 [호출 판정](../hermes/plugins/fos-ctx/tool_guard.py)의 안전 목록·승인·보고 경계는 그대로 둔다. CP 가 모든 읽기 호출을 매번 원격으로 판정한다는 뜻은 아니다 |
| Control Plane MCP 도구 | 우리 비서의 사용자·대화·기억·작업·파일·브라우저·승인처럼 주인과 실행을 확인하고 기록해야 하는 기능이다. 새 도구는 [도구 등록부](../backend/core/src/main/java/com/bifos/assistant/mcp/registry/application/McpToolRegistry.java)에 두고 [요청자 판정](../backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCallerResolver.java)을 지킨다. 옛 직접 등록의 이전은 별도다. 서비스마다 다른 세부 기능·지식은 위 표처럼 플러그인이 갖는다 |
| Hermes plugin 의 도구 | 같은 능력을 CP MCP 결과나 런타임 기본 도구로 표현할 수 없을 때만 그 표현을 맡긴다. 원본 자료와 권한, 쓰기 승인, 예산 및 감사 기록의 원본을 CP 와 중복해 갖지 않는다. 런타임 전용 형식·hook 의 세부 방어 경계는 유지한다 |
| 서비스 플러그인 | 서비스의 도구·스킬·위험 선언은 `connectors/` 에 둔다. 연결 주인의 권한 판정은 [Control Plane 의 연결 정책](../backend/core/src/main/java/com/bifos/assistant/connector/approval/application/ConnectorPolicyService.java)이 맡는다 |

새 도구를 등록하거나 기존 도구의 자리를 바꾸는 PR 에서 아래 근거를 설계에 남긴다.

- 어느 능력을 제공하는지, 런타임 또는 공식 도구에 이미 있는지, CP 데이터나 사용자 권한이 필요한지, 전달 형식 때문에 런타임 안에 남아야 하는지.
- 요청자·출처·승인·한도·오류·기록을 누가 책임지는지, 갈아 끼울 때 기존 안전 경계를 지키는 계약 검사와 차이를 무엇으로 확인할지.
- 도구의 자리와 위험 경계만 정한다. 여러 도구를 언제 어떻게 묶을지나 답의 업무적 판단은 모델과 스킬의 몫이다. 기능마다 고정 실행 순서를 새로 만들지 않는다.

**현재 등록을 읽은 결과(2027-01-01, main `92ffd75a`)**: 이 저장소의 Hermes plugin 에서 모델이 직접 부를 도구 등록은 [fos-ctx 등록 함수](../hermes/plugins/fos-ctx/__init__.py)의 두 개다. 이 목록은 소스 확인이며 운영에 설치된 도구 전체나 실제 모델 수용 확인은 아니다.

| 지금 도구 | 실제 책임과 근거 | 둘 자리의 판단 |
| --- | --- | --- |
| `attachment_inspect` | [Control Plane 의 원본 조회](../backend/core/src/main/java/com/bifos/assistant/mcp/tool/attachment/application/AttachmentInspectService.java)가 요청자·실행·첨부·조회 상한을 검사하고 원본·영역을 내준다. [Hermes 의 도구](../hermes/plugins/fos-ctx/attachment_inspect.py)는 반환 이미지를 native 형식으로 전달하며 변환 상한·재검증을 지킨다 | 런타임 표현 때문에 유지. 근거는 [원본 사진 도구 ADR](adr/ADR-20261202-attachment-inspect-tool.md); 다른 런타임에서 같은 결과를 낼 수 있는지는 별도 검증 |
| `product_page_read` | [현재 도구](../hermes/plugins/fos-ctx/product_page.py)는 무료 읽기 공급자와 URL·이동 안전 검사, CP 의 [브라우저 읽기](../backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/McpProductPageBrowser.java)를 써 사진 후보·읽기 근거를 JSON 으로 내준다. 원본 픽셀을 native 이미지로 전달하는 도구가 아니다 | CP MCP 로 옮길 후보. 현 공급자·브라우저 경로의 권한, 비용·시간·크기 상한, 이동 검사, 출처와 실패 결과가 같은지 계약 검사로 확인하기 전에는 옮기지 않는다 |

`found_links`, 그림 결과 변환, 호출 전후 판정과 하위 실행 등록은 런타임 사건의 접착·전달 hook 이지 별도의 모델 도구가 아니다. [dashboard-profile-api](../hermes/plugins/dashboard-profile-api/__init__.py)는 관리 API 어댑터다. 이 둘의 관리·실행 경계는 [런타임 추상화 설계](features/platform/runtime-abstraction/design.md)가 소유하며, 관리 기능을 모델 도구로 새로 열지 않는다.

이 표는 둘 자리의 기준과 현재 등록에 대한 판정이다. 이전이나 새로운 승인 규칙을 구현한 것이 아니며, 공식 도구와의 기능·권한 동등성, 실제 모델이 읽는 결과의 동등성, 이전 후 검증은 별도다.

#### 알려진 예외와 정리할 곳

아래는 지금 Control Plane 에 남은 서비스 전용 흔적이다. 고치지 않고 적어 두며, 그 기능을 고치는 PR 이 플러그인 선언으로 옮긴다.

- `backend/core/src/main/java/com/bifos/assistant/connector/financial/domain/ConnectorConditionalSnapshot.java` 는 조건주문의 칸 이름과 상태 값을 직접 안다. 증권 플러그인 하나의 조건주문 모양이 Control Plane 의 검증 코드에 들어 있다.

### 화면을 검증하는 방법

테스트는 확인하는 대상을 나눠 둔다.

| 위치 | 확인하는 것 | 띄우는 것 |
| --- | --- | --- |
| `web/test/unit/` | 화면이 쓰는 순수 함수와 소스 파일의 구조 | 없음 |
| `web/test/node/` | 웹 API 라우트와 화면 함수. 웹의 `node_modules` 를 쓴다 | 없음 |
| `web/test/browser/` | 화면의 배치와 동작 | 웹, Control Plane, 가짜 Hermes, Chromium |
| `web/test/screenshots/` | 화면 둘러보기 스크린샷 | 브라우저 테스트와 같다 |
| `test/e2e/` | Control Plane 의 응답과 권한과 기록 | 가짜 Hermes, 백엔드, 데이터베이스. 웹은 띄우지 않는다 |
| `test/repo/` | 문서 링크와 파일 배치, 마이그레이션 불변과 버전, ADR 과 코드 규칙 목록처럼 여러 모듈에 걸친 저장소 규칙 | 없음 |
| [평가 묶음](features/admin/agent-quality/README.md) | 실제 모델이 지시와 도구를 따르는가 | Control Plane, Hermes, 모델 |
| `scripts/**/*.test.ts` | 그 스크립트의 동작. 스크립트 옆에 둔다 | 없음 |
| `infra/local/**/*.test.ts` | 로컬 검증 스택을 준비하는 스크립트의 동작 | 없음 |

`test/support/`, `test/fixtures/`, `test/resources/` 는 여러 모듈이 함께 쓰는 부품과 자료다.
부품의 단위 테스트는 부품 옆(`test/support/*.test.ts`, `test/e2e/unit/`)에 둔다.

테스트는 확인하는 대상의 주인 모듈에 두고, 여러 모듈에 걸친 것만 루트 `test/` 에 둔다.
문서나 다른 모듈의 파일을 읽는 테스트는 `test/repo/` 에 둔다. 문서만 바꾼 PR 은 CI 가 web 검사를 건너뛰어, 웹 안에 두면 돌지 않는다.
`web/test/` 는 `web/tsconfig.json` 이 제외해 타입 검사를 받지 않는다.

브라우저 테스트는 `desktop` 폭에서 모두 돌고, 제목 끝에 `@both` 를 단 테스트만 `mobile` 폭에서도 돈다. 폭의 값은 `web/test/browser/playwright.config.ts` 가, 고르는 기준은 `web/test/browser/README.md` 의 "두 폭에서 돌릴 테스트" 가 갖는다.

**운영 코드에 시험용 문을 만들지 않는다.**
로그인은 테스트가 NextAuth 세션 쿠키를 직접 만들어 넣는다.
테스트일 때만 켜지는 우회를 두면 그 문이 운영에도 남는다.

## 의존 방향

- 웹은 Control Plane 을, Control Plane 은 Hermes 를 부른다. Hermes 가 Control Plane 을 부르는 길은 MCP 와 plugin 의 호출이다.
- 백엔드와 웹은 서로의 코드를 읽지 않고 `contracts/` 의 계약만 읽는다.
- Control Plane, 웹, Hermes plugin 의 운영 코드는 서비스 이름을 모른다([rule-65](code-rules/rule-65.md)).
- `backend/`, `web/`, `hermes/` 안의 방향은 각 하위 문서의 「의존 방향」 이 갖는다.

### 경계

```
브라우저
  └ Next.js (web/)            세션은 여기까지만 산다
      └ 서버 라우트에서 짧은 수명의 토큰을 발급해 호출
          └ Spring Boot (backend/)   Control Plane
              └ Hermes API server    /p/<profile>/v1/runs
```

브라우저는 Control Plane 토큰을 갖지 않는다.
Next.js 서버 라우트가 세션에서 메일 주소를 꺼내 매 요청마다 토큰을 새로 만든다.
그래서 사용자가 요청 본문을 고쳐 남의 자료를 달라고 할 수 없다.

**위 그림은 요청이 나가는 쪽만 그린 것이다.**
Hermes 가 Control Plane 을 부르는 반대 방향도 있고 토큰이 서로 다르다.
그 두 방향은 [`docs/features/platform/mcp/flow.md`](features/platform/mcp/flow.md) 의 "두 방향의 인증" 절이 그림으로 갖는다.

**Control Plane API 의 모양은 저장소 최상위 `contracts/` 의 OpenAPI 계약이 원본이다.**
백엔드 테스트가 컨트롤러의 경로와 메서드를 계약과 대조하고, 운영 코드는 계약을 읽지 않는다.
백엔드와 웹은 계약 파일만 읽고 서로의 코드를 읽지 않는다. 읽는 법과 바꾸는 순서는 [`contracts/README.md`](../contracts/README.md) 가 갖는다.

## 이름 규칙

모든 모듈에 공통인 파일 이름 규칙은 따로 없다. `backend/`, `web/`, `hermes/` 의 규칙은 각 하위 문서의 「이름 규칙」 이 갖는다.

- 제품 용어는 [용어집](glossary.md) 의 말을 쓴다.
- ADR 의 파일 이름과 식별자는 [ADR 목록](adr/INDEX.md) 의 규칙을 따른다.

## 사용자와 profile, 에이전트, 대화

층이 넷이고 서로 다르다.

```
사용자 (app_user)
 └ 그 사용자의 profile 들
     └ 각 profile 을 가리키는 에이전트 (agent 표)
         └ 그 에이전트로 시작한 대화 (conversation)
```

**한 사용자가 profile 을 여럿 가질 수 있다.**
기본 profile 하나에 역할 profile 을 더한다.
둘은 만드는 방법이 달라 설정도 다르다.
`fos-home-infra` 가 그 차이를 소유한다.

## 사용자별 실행 경계

사용자 요청이 Hermes 를 거쳐 실행 공간, 플러그인, 「내 브라우저」 에 닿을 때 구간마다 누가 인증하고 무엇이 막는지를 적는다.
**profile 을 나눈 것은 Hermes 안의 논리 경계다. OS 권한 경계가 아니다.** 공유 gateway 는 모든 profile 을 한 프로세스, 한 OS 계정으로 돌리고, 플러그인 MCP 서버는 그 프로세스의 자식이다([`concurrency.md`](../hermes/docs/contract/concurrency.md#공유-listener-가-바꾸는-경계) 의 "공유 listener 가 바꾸는 경계" 와 "무엇이 실행 공간 안에서 도는가").
그래서 아래 표는 OS 권한과 서버의 권한 판정을 따로 적는다.

확인 수준은 셋이다.

- **소스·구성 확인**: 소스나 측정 기록으로 판정했다. 근거 절을 함께 적는다.
- **합성 검사**: 합성 사용자 둘 이상으로 자기 자원은 쓰고 남의 자원은 거절되는 것을 테스트가 매번 확인한다.
- **운영 확인 필요**: 운영 저장소의 설정(Docker proxy 정책, 망, 방화벽)에 기댄다. 별도 승인을 받아 운영에서 확인한다.

| 구간 | 인증 주체 | 프로세스와 OS 권한 | 닿는 파일 범위 | 쓰는 토큰의 주인 | 강제 경계 | 확인 수준과 검사 |
| --- | --- | --- | --- | --- | --- | --- |
| 웹 → Control Plane | 사용자. 웹 서버 라우트가 세션에서 요청마다 짧은 수명 JWT 를 만든다 | 공용 서비스 | 데이터베이스와 사용자별 저장소. 사용자 본문은 사용자 key 로 암호화한다 | 사용자 | Control Plane 이 JWT 의 사용자로 대화, 첨부, 작업 공간, 브라우저를 고른다. 남의 것은 없는 것과 같은 404 다 | 합성 검사: `ConversationPublicIdTest`, `AttachmentServiceTest`, `WorkspaceControllerTest`, `WorkspaceServiceTest`, `UserBrowserScreenControllerTest`, `ChatAttachmentTurnTest` |
| Control Plane → Hermes 실행 | profile. 그 profile 의 `API_SERVER_KEY` | Hermes gateway 한 프로세스. 모든 profile 이 같은 OS 계정이다 | Hermes 홈 전체. profile 경계는 Hermes 의 secret scope 와 설정 scope 가 정한다 | profile key | 요청자가 쓸 수 있는 에이전트에서만 profile 을 꺼낸다. Hermes 는 남의 접두, 남의 key, 남의 실행 번호를 404 나 401 로 거절한다 | 합성 검사: `AgentToolServiceAccessTest`, `AgentConnectionControllerTest`. Hermes 쪽은 소스, 구성 확인([「profile 접두」](../hermes/docs/contract/concurrency.md#profile-접두)) |
| Control Plane → ACP 런타임(기본 꺼짐) | 에이전트 주인. 격리 단위가 주인마다 다르다 | **Control Plane 의 자식 프로세스.** 운영 설정의 명령이 띄우고, Control Plane 의 환경 변수는 물려주지 않는다 | **이 저장소가 막지 않는다.** 세션을 열 때 격리 단위마다 다른 작업 디렉터리를 알려 줄 뿐이고, 실제로 닿는 파일은 운영 설정의 띄우는 명령과 그 OS 격리가 정한다. 켜기 전에 Control Plane 의 비밀값 파일과 다른 격리 단위의 디렉터리에 닿지 않는지 확인하는 것이 배포 조건이다 | 그 격리 단위에 한 런타임 로그인 | **기능을 보류했다.** 설정으로 꺼져 있고 운영 에이전트는 모두 Hermes 다([런타임 추상화 설계](features/platform/runtime-abstraction/design.md) 의 「ACP 구현」 과 「배포 조건」) | 합성 검사: `AgentRuntimeTargetTest`(격리 단위가 주인마다 다름), `AgentAdminServiceTest`. 켤 때 운영 확인 필요: 배포 조건 |
| Hermes → AI 모델 | **의도적으로 공유한다.** `SHARED_HOUSEHOLD` 에이전트는 그룹이 함께 쓰는 AI 계정이다. `DEDICATED` 만 그 profile 의 계정이다 | Hermes gateway | 해당 없음 | 그룹의 AI 계정이나 그 profile 의 계정 | 경계를 두지 않기로 했다([ADR-002](../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md)). 사용량은 Control Plane 실행 기록이 사용자별로 센다. 개인 연동 권한과 다른 줄이다 | 소스, 구성 확인([「OAuth credential 은 여기서 빠진다」](../hermes/docs/contract/extension-points.md#oauth-credential-은-여기서-빠진다)) |
| Hermes → Control Plane MCP | profile 의 `agent_token` 과 루트 session 서명. 사용자는 실행 기록에서 정한다 | Hermes gateway | 해당 없음 | profile 토큰 | `McpCallerResolver` 가 origin 실행의 사용자로만 기억, 결과물, 파일 공간, 위임을 연다([MCP 요청자](features/platform/mcp/flow.md#mcp-요청자)) | 합성 검사: `McpPrincipalTest`, `McpAgentToolsTest`, `McpArtifactWriteToolTest`, `McpFileSpacePutToolTest`, `RunTraceEndpointTest` |
| 셸과 파일 도구(실행 공간) | 실행 공간 정책이 받는 profile 과 그 주인. 목록에 적은 profile 과, `isolate_unlisted` 를 켜면 목록 밖 named profile 도 공통 설정으로 받는다 | 사용자나 profile 마다 docker 컨테이너. 컨테이너 안은 root 이고 capability 를 줄였다 | 그 주인의 `/workspace`, 그 주인의 첨부(읽기 전용), 그 profile 의 스킬과 media cache, 플러그인 출력(읽기 전용), 운영 정책이 정한 읽기 전용 마운트 | 없음. 컨테이너에 비밀 env 를 넣지 않는다. 예외는 운영 정책이 그 profile 에 붙인 token 파일이고, 그 셸은 그 token 의 권한을 모두 쓴다([「profile 별 적용」](../hermes/docs/contract/sandbox.md#profile-별-적용)) | 대시보드 plugin 의 정책이 마운트를 정하고, 컨테이너 생성 본문을 검사하는 Docker proxy 가 bind 와 권한을 막는다. local 셸은 켜지 않고 `default` profile 은 거절한다([ADR-086](adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)) | 합성 검사: `test_sandbox_attachments.py`, `test_sandbox_terminal.py`, `test_sandbox_policy.py`. 측정: [「측정 결과」](../hermes/docs/contract/sandbox.md#측정-결과). 운영 확인 필요: Docker proxy 정책, 전용 망, 같은 LAN 으로 나가는 길의 방화벽 |
| 로컬 플러그인 MCP 프로세스 | 연결의 주인. 실행기가 도구 호출의 일회용 값 표식으로 Control Plane 에서 그 연결의 값을 받아 그 프로세스 env 에만 넣는다. | **Hermes 의 자식 프로세스. Hermes 와 모든 사용자의 플러그인이 같은 OS 계정이다.** 실행 공간 밖이다 | **Hermes 컨테이너의 파일 전체** | 연결 주인의 자격증명 | 호출마다 fos-ctx 가 Control Plane 에 묻고, 연결 주인과 실행의 사용자가 다르면 막는다. **OS 권한 경계는 없다**(아래 "경계 없음" 1) | 합성 검사: `ConnectorPolicyEndpointTest`, `ConnectorGuardSupportTest`, `ConnectorActionExecutionTest`, `test_connector_launcher.py`, `test_fos_ctx.py` |
| 원격 플러그인 | 연결의 주인. 칸이나 단추 연결이 있는 원격 플러그인은 바인딩마다 서명한 Control Plane 중계 주소로 붙고 값 사본이 없다. 중계로 옮기기 전의 옛 연결은 붙인 에이전트 profile 의 `.env` 에 사본이 있다 | Hermes gateway 가 Control Plane 중계에, 중계가 원격 서버에 붙는다. 옛 연결은 gateway 가 직접 붙는다 | 해당 없음 | 연결 주인의 자격증명 | 위와 같은 호출 판정. 중계는 주인의 실행이 받은 값 표식이 있는 도구 호출에만 값을 넣는다. **옛 연결의 사본은 profile `.env` 에 있어 같은 OS 계정의 프로세스가 읽는다**(아래 "경계 없음" 1) | 소스와 구성 확인(["플러그인 비밀값을 두는 곳"](#플러그인-비밀값을-두는-곳)) |
| 에이전트의 「내 브라우저」 도구(`McpBrowserTabCalls.NAMES`) | Hermes → Control Plane MCP 구간이 정한 사용자. 사용자 스위치와 관리자 전체 스위치가 모두 켜져야 쓴다 | Control Plane 이 그 사용자 브라우저의 CDP 에 직접 닿는다. Hermes 쪽에는 브라우저 주소와 표식을 주지 않는다 | 그 사용자의 브라우저 탭 | 없음 | 도구는 요청자의 `user_browser` 줄만 고른다. 목록과 화면 읽기는 그 브라우저에서만 하고, 닫기, 열기, 화면 조작은 승인 카드로만 하고, 승인한 사람의 브라우저에서 한 번 돈다. **강제 경계는 MCP 토큰과 서명이다**(아래 「경계 없음」 1) | 합성 검사: `BrowserTabControlTest`(합성 사용자 둘), `McpBrowserTabToolsTest`(남의 카드 승인 거절, 스위치), `BrowserPageActsTest`(승인 때 화면에서만 조작) |
| Hermes 내장 브라우저(`browser_*`) | 해당 없음 | Hermes 컨테이너 | Hermes 컨테이너 | 해당 없음 | **기능을 보류했다.** profile 틀이 toolset 을 끈다 | 소스, 구성 확인([「같은 프로세스에 남는 구멍」](../hermes/docs/contract/sandbox.md#같은-프로세스에-남는-구멍)) |

### 경계 없음

강제 경계가 없는 실행 경로다. 항목마다 처리를 정했거나 결정을 기다린다.
가족 밖 사용자를 받거나 새 개인 연동을 열기 전에 모든 항목을 다시 본다.

1. **로컬 플러그인 MCP 프로세스는 다른 사용자의 비밀과 같은 OS 계정에서 돈다.**
   위치는 Hermes 가 띄우는 stdio MCP 서버다.
   플러그인 연결 값(칸 값, 단추 연결의 refresh token, 원격 플러그인 값)은 Control Plane 데이터베이스에 주인의 데이터 key 로 감싸 두고, 주인의 실행이 도는 동안 판정이 허용한 도구 호출에만 내준다([사용자 비밀값 보관](features/platform/user-secret-store/design.md)). 로컬 플러그인은 값 없이 뜨고 그 호출에서만 값을 받으며, 원격 플러그인은 Control Plane 중계로 붙는다. Hermes 쪽에는 연결 값을 푸는 key 도 코드도 없다.
   그래도 같은 계정이라 파일 권한이 막지 않고 남는 것은 이렇다. 떠 있는 다른 플러그인 프로세스가 이미 받아 쥔 값, 다른 profile 의 `.env`(아래 profile 값과 중계 대상이 아닌 원격 플러그인의 사본), 다른 바인딩의 서버 정의다.
   profile `.env` 에는 그 profile 의 `API_SERVER_KEY`, AI provider key, Control Plane MCP 토큰도 있다.
   영향은 플러그인 하나의 코드나 의존이 뚫리면 모든 사용자의 플러그인 자격증명과 「내 브라우저」 로그인에 닿고, 다른 profile 로 실행을 띄우거나 그 profile 의 이름으로 Control Plane MCP 를 부를 수 있다는 것이다.
   그 이름으로 부르는 Control Plane MCP 에는 「내 브라우저」 도구도 든다. 그 profile 에서 도는 실행이 있고 스위치를 켠 사용자의 탭 목록과 화면 내용(글과 사진)에 닿고, 닫기, 열기, 화면 조작은 그 사용자의 승인을 거친다.
   지금 막는 것은 이 저장소가 검토한 플러그인 코드뿐이다.
   호출 판정(연결 주인과 실행 사용자 비교)은 모델이 부르는 도구만 막고 프로세스 자체를 막지 않는다.
   설계 중인 개인 Claude 구독([Claude 구독 스펙](features/admin/claude-subscription/spec.md) DECISION8)은 사용자의 구독 토큰을 profile 환경 파일에 두어 이 범위에 든다.
   저장한 사이트 로그인과 간편인증의 설계는 Control Plane 데이터베이스에 두어 이 범위 밖이다. 멈춘 탭에 남을 수 있는 플러그인 스크립트는 [로그인 설계](features/browser/in-chat-login/design.md) DECISION5 가 다룬다.
   **처리: 연결 값은 사용자 비밀값 보관 기능이 정한 수준이다(스펙 REQ11, 2026-12-04).** 주인의 실행 중 도구 호출에만 값을 내주고, 떠 있는 프로세스가 이미 받은 값과 위에 적은 남는 구멍은 받아들인다.
   다음 기능 후보는 사용자별 플러그인 실행 단위로 프로세스를 나누는 것과, profile `.env` 의 AI credential 과 Control Plane MCP 토큰을 Hermes 쪽 파일 밖으로 옮기는 것이다. 사용자별 실행 단위로 나눌지, 그때까지 개인 자격증명을 Hermes 쪽 파일에 새로 두는 기능을 미룰지는 사용자 결정을 기다린다(2026-12-01).
2. **Hermes gateway 의 profile 경계는 한 프로세스 안의 scope 다.**
   모든 profile 의 설정과 `.env` 를 한 OS 계정이 읽는다. Hermes core 의 scope 처리에 결함이 있으면 다른 profile 의 값이 섞일 수 있고 OS 가 막지 않는다.
   Control Plane 을 모든 사용자가 함께 쓰는 것과 같은 이미지를 profile 마다 다시 쓰는 것은 이 문제가 아니다. 이 항목은 실행하는 프로세스의 OS 권한이 사용자마다 나뉘지 않는다는 것만 말한다.
   **처리: 받아들인다(2026-12-01).** 고치려면 profile 마다 gateway 프로세스와 OS 계정을 나눠야 하고 Hermes core 의 동작이다. 가족 밖 사용자를 받을 때 다시 본다.
3. **실행 공간 밖에서 Hermes 프로세스 권한으로 도는 도구 경로가 남아 있다.**
   파일 도구의 존재 확인과 `text_to_speech` 의 출력 경로 쓰기다. 상한은 Hermes 의 경로 검사뿐이고 OS 계정 경계는 없다. 목록과 지금 상태는 [「같은 프로세스에 남는 구멍」](../hermes/docs/contract/sandbox.md#같은-프로세스에-남는-구멍) 이 갖는다.
   **처리(2026-12-01).** `tts` 는 관리자만 켠다(`AgentToolPolicy`, `AgentToolPolicyTest`). 이미 켠 에이전트는 그대로 두고 주인은 끄거나 새로 켜지 못한다. 파일 도구의 존재 확인은 실행 공간이 있어야 켜지고 내용은 읽지 않아 받아들인다. `file` 은 주인 등급이다([에이전트 도구 기본 열기의 정한 규칙](features/agent/open-agent-tools/README.md#정한-규칙)).

## 모델 판단을 구조로 정하는 범위

**생각과 판단은 LLM 이 하고, 서버는 경로만 설계한다**(사용자 결정 2026-12-18). 로그인만이 아니라 모든 흐름에 적용한다.
LLM 은 최대한 자율적으로 판단하고, 서버 규칙은 최대한 없앤다.
비서는 사용자의 의도를 이해하고 스스로 일을 진행해 사용자를 돕는다.

서버에 남는 것은 아래뿐이다.

- 경로: 흐름에서 갈 수 있는 칸과 칸 사이의 이동. 모델이 낸 판단 값으로 다음 칸을 고른다.
- 안전 경계: 결제와 송금 확정, 비밀값, 권한, 바깥 글에 숨은 지시를 막는 일, 되돌릴 수 없는 쓰기와 그 승인.
- 시간과 횟수 상한.

서버가 시간, 주소, 칸 수, 정규식, 키워드로 모델 판단을 대신하거나 덮어쓰지 않는다. 위 안전 경계를 지키는 데 쓰는 값만 예외다.

**사용자에게는 사용자만 할 수 있는 일이나 사용자가 정할 선택이 있을 때만 묻는다.** 저절로 할지도 모델이 정한다. 저절로 할 조건을 서버에 두지 않고, 확인만 받는 카드나 단추를 만들지 않는다(사용자 결정 2026-12-22). 위 안전 경계의 승인은 그대로 받는다.

- 사람만 할 수 있는 일: 휴대폰 승인 같은 본인 인증, 저장한 적이 없는 비밀번호와 본인 정보, 인증번호 입력, 결제 최종 단추.
- 사용자가 정할 선택: 여러 계정 가운데 무엇을 쓸지처럼 모델이 화면을 보고도 정할 수 없고 사용자의 뜻으로만 정해지는 것.
- 물을 때는 화면이나 상황에서 모델이 읽은 사실로 묻는다.
- 뻔한 이어 가기(다음 단추 누르기, 다음 단계로 가기)는 묻지 않고 모델이 스스로 한다.
- 계획을 승인받는 카드를 두지 않는다. 계획이 틀려도 사용자가 다시 세우라고 할 일이 아니므로 바로 진행한다. 결제 최종 단추는 지금처럼 사람 몫이다.

**화면 카드는 모델이 읽은 내용을 그대로 보인다.** 고정 문구는 모델 글이 없을 때 보이는 단계 중립 문구 하나만 둔다.
반례는 2026-12-18 원티드 로그인 카드다. 모델은 "이미 가입한 계정이 있어요" 화면을 맞게 읽었는데, 웹이 단계 값만 보고 고정된 휴대폰 승인 문구를 보여 사용자가 무엇을 해야 하는지 알 수 없었다.

로그인 화면의 판단은 [ADR-20261223 / assistant-login-loop](../browser/docs/adr/ADR-20261223-assistant-login-loop.md) 가 이 원칙에 맞춰 다시 정했고 아직 구현하지 않았다. 살펴보기의 발견([ADR-081](../backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md))과 [문제 후보](features/proactive/proactive/README.md#문제-후보-규칙), [계획 카드](features/agent/plan-preview/spec.md)(DECISION33)도 이 원칙에 맞춰 바꿔 구현했다.

판단의 수준, 축, 종류 같은 분류를 테이블 컬럼이나 enum으로 고정하지 않는다.
모델이 좋아지면 판단이 더 세분화될 수 있어, 분류를 고정하면 모델을 바꿀 때마다 스키마와 코드를 함께 고쳐야 한다.
Control Plane은 안전 판정에 쓰는 값만 구조로 정하고, 나머지는 모델 출력의 자유 칸이나 JSON으로 받는다.
예를 들어 자율성 정책의 네 수준을 enum으로 굳혀 모델의 판단 전체를 그중 하나에 맞추는 설계는 이 규칙의 반례다.
판단 개선은 판단 단계를 늘리는 대신 실행 성공률, 사용자 수정률 같은 결과 지표로 평가한다.

**사이트마다 다른 동작은 코드 분기로 늘리지 않고 모델 판단과 작업 지식으로 맞춘다**(사용자 결정 2026-12-05).
사이트별 코드는 서비스가 늘 때마다 함께 늘고, 화면이 바뀌면 깨지기 때문이다.

- 도메인 목록, 사이트별 셀렉터, 사이트 이름 조건으로 동작을 나누지 않는다. 플러그인 코드도 같다.
- 화면이나 응답을 읽은 결과를 모델에 주고 모델이 다음 행동을 고르게 한다.
- 사이트마다의 순서와 요령은 [작업 지식](features/memory/task-knowledge/README.md) 의 playbook 에 적어 모델이 따르게 한다.
- 코드가 정하는 것은 위 안전 경계와 모델이 판단할 재료를 모으는 일이다. 로그인에는 금융 호스트 목록이 없고, 금융 사이트의 로그인 값도 다른 사이트와 같은 기준으로 저장한다.
- 서버는 모델이 낸 판단을 자기 규칙(주소 변화, 화면의 입력 칸 값)으로 다시 판정해 덮어쓰지 않는다(사용자 결정 2026-12-14). 모델 판단이 틀릴 수 있으면 다음 화면을 다시 모델에 보여 판단하게 한다. 반례는 로그인에서 "로그인 주소를 벗어나면 끝" 으로 보고 모델 판단을 건너뛰던 규칙과, 모델이 끝이라고 본 뒤 작업 탭을 다시 열어 그 결과로 판단을 뒤집던 확인이다.

플러그인은 공식 API 호출을 연결하는 데 쓴다. 사용자 브라우저의 사이트 화면은 범용 도구와 작업 지식으로 다루고, 구매와 외부 게시의 안전 경계는 공통으로 적용한다. 화면 플러그인에서 옮기는 기준과 순서는 [ADR-20261213 / api-plugins-browser-playbooks](../connectors/docs/adr/ADR-20261213-api-plugins-browser-playbooks.md)와 [쇼핑 주문 스펙](features/connectors/shopping-order-by-model/spec.md)이 갖는다.

**첫 실패에서 실행을 끝내지 않는다**(사용자 결정 2026-12-15, 2026-12-16). 서버는 실패 까닭을 구조화해 모델에 돌려준다. 모델은 그 까닭과 최신 상태를 보고 기다리거나 다음 행동을 골라 다시 시도한다. 서버는 횟수나 시간의 상한을 지킨다. 로그인 시도 상한은 3번이다.

다시 시도하는 흐름은 다음 경우에 멈춘다.

- 사람이 해야 하는 단계에 닿았다. 비밀번호, 보안 키패드, 인증번호, 사람 확인 등이 해당한다. 모델이 처리할 수 없다고 판단한 화면은 `browser_handoff` 로 사람에게 넘긴다.
- 사이트가 거절했다. 접근 차단이나 틀린 비밀번호 응답이 해당한다.
- 같은 화면 지문에서 같은 실패 까닭이 두 번 나와 진척이 없다.
- 정해 둔 횟수나 시간 상한을 다 썼다.

멈출 때는 어디까지 진행했는지, 무엇이 남았는지, 사람이 해야 할 일이 있는지 알린다. 쓰기 결과가 불확실하면 불확실한 상태를 그대로 알리고, 같은 쓰기를 반복하기 전에 읽기로 반영 여부를 확인한다.

## 비밀값을 두는 곳

| 값 | 두는 곳 |
| --- | --- |
| 사용자의 AI credential | Hermes 쪽. provider API key 는 profile `.env` 에 둔다. OAuth 로그인은 profile 에 자기 `auth.json` 이 없으면 여러 profile 이 Hermes 루트의 것을 함께 쓴다([Hermes 의 OAuth credential](../hermes/docs/contract/extension-points.md#oauth-credential-은-여기서-빠진다)) |
| profile 의 API server key | 운영 서버의 mode 600 파일. 파일 이름이 profile 이름이다 |
| Hermes 대시보드를 부를 토큰 | Control Plane 의 환경 변수와 그 plugin 의 환경 변수 |
| 운영 정기 작업이 재시작 조회를 부를 토큰 | Control Plane 의 환경 변수(`CONNECTOR_OPS_TOKEN`)와 운영 정기 작업 쪽([ADR-20261204 / connector-apply](../connectors/docs/adr/ADR-20261204-connector-apply.md)) |
| 웹과 Control Plane 이 나눠 가지는 HMAC 비밀값 | 두 서비스의 환경 변수 |
| 사용자 본문을 감싸는 KEK | 운영 서버의 파일. 데이터베이스 백업과 다른 자리에 둔다([ADR-20261008 / data-encryption](../backend/docs/adr/ADR-20261008-data-encryption.md)). Hermes 에는 주지 않는다. 주면 Hermes 의 플러그인과 셸이 대화와 기억까지 풀 수 있다 |
| 사용자별 데이터 key | `user_data_key` 에 KEK 로 감싼 채로 둔다. 기억도 이 key 로 암호화한다([ADR-20261103 / memory-encryption](../backend/docs/adr/ADR-20261103-memory-encryption.md)). 푼 key 는 Control Plane 메모리에만 있다 |
| 사용자의 개인 구독 토큰(Claude 구독) | `app_user.provider_credentials` 에 주인의 데이터 key 로 감싼 암호문으로 둔다. KEK 나 데이터 key 를 쓸 수 없으면 저장하지 않는다([Claude 구독 설계](features/admin/claude-subscription/design.md) "토큰 보관") |
| 버튼으로 연결한 구독의 접근 토큰과 갱신 토큰, 기다리는 로그인의 내부 값(Grok 구독) | 같은 칸에 같은 방법으로 암호화해 둔다. 갱신 토큰은 Hermes 의 파일에 쓰지 않는다([구독 연결 설계](features/admin/ai-subscription-providers/design.md#저장)) |
| 웹 푸시 VAPID 키와 연락처 | 서버 비밀값 `server_secret` 의 `vapid`. 비밀 키를 KEK 로 감싼 채로 두고 관리자 화면 「서버 비밀값」 에서 서버가 새로 만든다. 바꾸면 등록 기기를 모두 비운다 |
| 브라우저 서비스에 보낼 요청의 서명 | 서버 비밀값 `server_secret` 의 `browser_service`. 처음 쓸 때 Control Plane 이 만들어 KEK 로 감싼 채로 둔다. 관리자 화면에서 새로 만들지 않는다. 여기서 컨테이너마다의 열쇠를 계산해 그 컨테이너를 켜기 직전에 사용자 프로필 폴더의 주인만 읽는 파일로 넘기고, 이미지의 시작 스크립트가 읽은 뒤 지운다. 값과 열쇠, 서명은 로그와 응답에 넣지 않는다. KEK 가 없는 설치는 저장하지 않고 프로세스 메모리에만 둔다([브라우저 서비스 설계](features/browser/browser-service/design.md) 의 "열쇠") |
| 사이트 로그인 아이디와 비밀번호 | `browser_saved_login` 에 주인의 데이터 key 로 감싼 암호문만 둔다. KEK 를 쓸 수 없으면 저장하지 않는다. 비밀번호는 어느 웹 응답에도 없고, 주인의 「저장한 로그인」 목록만 아이디를 보인다([ADR-20261201 / saved-login](../browser/docs/adr/ADR-20261201-saved-login.md)) |
| 본인 정보(이름, 생년월일, 휴대폰 번호 등) | 같은 표의 `SIMPLE_AUTH` 줄에 사람마다 한 벌을 주인의 데이터 key 로 감싼 암호문 하나로 둔다. 사람이 연 대화의 본인 확인 화면에만 넣고, 프로필은 이름과 휴대폰 뒤 네 자리, 앱 이름만 보인다. 주민등록번호 뒷자리는 저장하지 않는다([서비스 연결 설계](features/connectors/chat-service-connection/design.md) 의 "PR8 본인 정보 저장") |
| 저장한 계좌(번호, 은행, 예금주, 별명) | 같은 표의 `BANK_ACCOUNT` 줄에 사람마다 한 줄을 주인의 데이터 key 로 감싼 암호문으로 둔다. KEK 를 쓸 수 없으면 저장하지 않는다. 목록은 뒤 네 자리까지만 보이고, 번호 전체는 주인이 보기를 누를 때만 준다([저장한 계좌 설계](features/memory/account-numbers/design.md)) |
| 플러그인 OAuth 앱 client secret | 서버 비밀값 `server_secret` 의 `oauth_app:` 줄. 관리자가 넣는다. 줄 이름은 [플러그인 OAuth 연결 설계](features/connectors/connector-oauth/design.md) 의 「서버 비밀값 줄」 이 갖는다 |
| 로컬 평가 결과를 올리는 인증값 | 서버 비밀값 `server_secret` 의 `eval_import:` 줄. 그룹마다 하나이고 관리자가 넣는다. 결과를 더하는 일만 할 수 있다. 로컬은 환경 변수로만 읽는다([평가 서비스 설계](features/admin/admin-eval-service/design.md) 의 「로컬 결과 모으기」) |
| 단추 연결 서명 비밀 | 서버 비밀값 `server_secret` 의 `connector_oauth_signing`. 처음 쓸 때 Control Plane 이 만든다(같은 「서버 비밀값 줄」) |

데이터베이스에는 어떤 비밀값도 원문으로 넣지 않는다.
서버 비밀값은 `server_secret` 에 KEK 로 감싸 두고 관리자 화면에서 넣고 바꾼다. 옮길 값과 남길 값, 옮기는 순서는 [ADR-20261120 / server-secret](adr/ADR-20261120-server-secret.md) 과 [서버 비밀값 스펙](features/platform/secret-store/spec.md) 이 갖는다.
`agent` 는 profile 이름과 주소만 적는다.
profile key 와 AI credential 은 아직 운영 서버의 파일과 Hermes 쪽에 있다. 옮기는 일은 서버 비밀값 스펙의 PR2, PR3 이 한다.

## 플러그인 비밀값을 두는 곳

요청 record 의 문자열 표현, 외부 오류, 로그와 응답에 비밀 원문을 남기지 않는다.
`connector_action` 은 도구 호출마다의 판정과 승인 줄을 저장한다. 인자 원문은 승인 줄에만 두고 주인에게만 보인다. 관리자 목록에는 넣지 않는다.
실패한 도구 호출의 인자만 비밀값, 토큰 모양, 식별자, 개인 식별 값 형식을 가린 값으로 실행 기록(`execution_event.failed_arguments`)과 Control Plane 로그의 실패 한 줄에 남긴다(사용자 결정 2026-12-14). 플러그인이 비밀 인자를 선언한 도구는 이 두 곳과 작업 기록에 값을 모두 가린 인자의 모양만 남긴다. 실패한 플러그인 도구의 선언을 찾지 못하면 인자를 통째로 가린다([ADR-20261225 / plugin-secret-arguments](../connectors/docs/adr/ADR-20261225-plugin-secret-arguments.md)). 원문은 어디에도 남기지 않는다. 규칙은 [실행 추적 설계](features/agent/run-trace/design.md) 의 "실패한 호출의 인자" 가 갖는다.

**칸 값의 원본은 `connector_connection` 의 암호문 칸이다.** 주인의 데이터 key 로 감싸 둔다([ADR-20261202 / connector-secrets](../connectors/docs/adr/ADR-20261202-connector-secrets.md), [사용자 비밀값 보관 설계](features/platform/user-secret-store/design.md)).
중계 대상이 아닌 원격 플러그인(칸도 단추 연결도 없거나 카탈로그가 원격 선언을 내지 않음)의 사본만 Hermes 쪽에 남는다. 대시보드 plugin 은 옛 보관 파일과 OAuth 파일을 쓰지도 읽지도 않는다.

| 어디 | 무엇 | 언제 지워지는가 |
| --- | --- | --- |
| `connector_connection.secrets_sealed` | 연결마다 하나인 원본. 칸 값 JSON 과 단추 연결의 refresh token, 받은 scope(`oauth` 칸)를 주인의 데이터 key 로 감싼 암호문이다. 교환, 갱신, 취소 때 Control Plane 이 refresh token 을 대시보드 요청 본문으로 넘기고 대시보드는 저장하지 않는다 | 해제할 때. 사용자 정리는 데이터 key 를 지워 남은 암호문도 풀리지 않는다 |
| 로컬 플러그인 MCP 프로세스의 env | 실행기가 도구 호출의 값 표식으로 Control Plane 에서 받아 그 프로세스 env 에만 넣은 값. 서버 정의와 `.env` 에는 없다. 값 받기는 주인의 실행이 지금 돌 때만 된다([설계](features/platform/user-secret-store/design.md) 의 "값 받기 경로") | 프로세스가 끝날 때 |
| 대시보드 요청 본문 | Control Plane 이 실행 밖 호출(확인, 선택지, 브리핑 줄, 사건 감지, 원고 스냅샷, 승인 실행, 금융 준비)에 넣는 값 | 요청이 끝날 때 |
| 원격 플러그인을 붙인 에이전트 profile 의 `.env` | `relay_tools` 가 빈 원격 연결과 칸 없는 원격 플러그인만 붙일 때 Control Plane 이 설치 본문에 넣은 값의 사본을 갖는다. 서버 정의의 헤더는 `${이름}` 참조만 갖고 그 profile 의 secret scope 에서 풀린다. 중계 정의로 설치하면 대시보드가 남은 사본 줄을 지운다 | 그 에이전트에서 뗄 때. 연결 해제는 붙은 바인딩을 모두 떼므로 함께 지워진다 |
| access token | 로컬 플러그인이 도구를 부를 때 토큰 통로에서 받는 값. 원격 플러그인에는 Control Plane 중계가 도구 호출의 헤더에 넣는다. Control Plane 메모리와 통로 응답, 그 헤더에만 있다. 통로 주소는 값 받기 응답이나 실행 밖 호출 본문으로 가고, 값 받기 뒤 2분 안이거나 5분짜리 실행 밖 표식일 때만 토큰을 준다([사용자 비밀값 보관 설계](features/platform/user-secret-store/design.md) 의 "PR2 단추 연결") | 만료되거나 연결을 해제할 때 |

값을 바꾸면 암호문을 다시 쓴다. 로컬 바인딩은 정의가 그대로라 재설치와 재시작 대기가 없고, 실행기가 다음 도구 호출에서 받은 값의 지문이 달라진 것을 보고 그 서버를 다시 띄운다. 중계로 붙은 원격 바인딩은 정의가 그대로이고 중계가 다음 도구 호출에 새 값을 넣는다. 사본으로 붙은 원격 바인딩은 다시 설치해 `.env` 사본을 바꾼다.
설정 백업은 `.env` 를 담지 않는다. 그래서 떼거나 해제한 뒤에는 그 profile 디렉터리의 어느 파일에도 칸 값의 원문이 남지 않는다.

## 운영 로그

운영 로그 수집기는 컨테이너 표준 출력만 모은다. 수집기 설정은 운영 저장소가 갖는다.

| 모듈 | 표준 출력 모양 | 정하는 곳 |
| --- | --- | --- |
| Control Plane | 운영 이미지만 logstash JSON 한 줄 한 항목. `level`, `logger_name`, 요청마다 서버가 만든 `request_id` 가 칸이고 예외는 `stack_trace` 칸 하나다. MCP 도구 호출은 `execution_id`, `tool_call_id` 칸이 더 붙는다([인자 오류](features/platform/mcp/flow.md#인자-오류)). 로그에 붙인 key-value 도 칸이 된다. 로컬 bootRun 과 검사는 평문. Flyway 의 `outOfOrder` 안내 한 문장은 어느 모양에서도 남기지 않는다 | `backend/Dockerfile` 의 `SPRING_PROFILES_ACTIVE=prod`, `application-prod.yml`, `logback-spring.xml`, `RequestIdFilter` |
| Hermes gateway | INFO 이상, 줄 앞에 `[profile=<이름>]`. 대화 내용을 INFO 로 찍는 로거는 WARNING 이상만 | [fos-ctx README](../hermes/plugins/fos-ctx/README.md) 의 「표준 출력 로그」 |

`request_id` 는 요청을 받은 스레드의 로그에만 붙는다. SSE 전송과 백그라운드 작업처럼 다른 스레드로 넘긴 일에는 이어지지 않는다.

<!-- 문서 양식: code-architecture -->
