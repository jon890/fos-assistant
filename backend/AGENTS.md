# backend

Control Plane 이다. Spring Boot 와 MySQL 을 쓴다. 버전은 `gradle/libs.versions.toml` 과 루트 `.tool-versions` 가 갖는다.

저장소 전체에 걸리는 규칙은 루트 [`AGENTS.md`](../AGENTS.md) 가 갖는다.
공개 저장소에 무엇을 적지 않는지도 그 문서가 정한다.

- 패키지와 경계: [`backend/docs/code-architecture.md`](docs/code-architecture.md)
- API 의 경로와 요청, 응답: [`contracts/README.md`](../contracts/README.md). 컨트롤러보다 계약을 먼저 고친다. 계약과 경로가 다르면 `ContractPathsTest` 가 실패한다
- 기능의 흐름: [`docs/features/`](../docs/features/)
- 표와 칸: [`backend/docs/data-schema.md`](docs/data-schema.md)
- Hermes 호출: [`hermes/docs/contract/INDEX.md`](../hermes/docs/contract/INDEX.md)

## 변경 전에 고를 규칙

| 변경 대상 | 규칙 |
| --- | --- |
| 패키지와 의존 방향 | [rule-3](../docs/code-rules/rule-3.md), [rule-5](../docs/code-rules/rule-5.md), [rule-11](../docs/code-rules/rule-11.md) |
| 패키지 배치(하위 기능, 역할, `admin`) | [rule-5](../docs/code-rules/rule-5.md), [rule-24](../docs/code-rules/rule-24.md), [rule-45](../docs/code-rules/rule-45.md), [rule-70](../docs/code-rules/rule-70.md), [rule-76](../docs/code-rules/rule-76.md), [rule-79](../docs/code-rules/rule-79.md) |
| 데이터 클래스와 저장 타입 | [rule-15](../docs/code-rules/rule-15.md), [rule-26](../docs/code-rules/rule-26.md), [rule-32](../docs/code-rules/rule-32.md) |
| 설정과 검증 | [rule-24](../docs/code-rules/rule-24.md), [rule-32](../docs/code-rules/rule-32.md) |
| auditing과 시각 | [rule-1](../docs/code-rules/rule-1.md) |
| 트랜잭션과 백그라운드 작업 | [rule-5](../docs/code-rules/rule-5.md), [rule-14](../docs/code-rules/rule-14.md), [rule-21](../docs/code-rules/rule-21.md), [rule-68](../docs/code-rules/rule-68.md) |
| Jackson과 HTTP 및 테스트 설정 | [rule-14](../docs/code-rules/rule-14.md), [rule-54](../docs/code-rules/rule-54.md) |
| 코드 모양과 경고 | [rule-32](../docs/code-rules/rule-32.md), [rule-35](../docs/code-rules/rule-35.md), [rule-42](../docs/code-rules/rule-42.md) |
| 마이그레이션과 MySQL 쿼리 | [rule-50](../docs/code-rules/rule-50.md) |
| 테스트 이름과 공유 컨텍스트 | [rule-16](../docs/code-rules/rule-16.md) |
| 한국어 주석과 문서 | [rule-52](../docs/code-rules/rule-52.md) |

## 패키지 배치

기능은 `<기능>[.<하위 기능>].<역할>` 로 나누고 관리자 전용 화면은 `admin` 으로 모은다.

- 결정과 근거는 [ADR-20261015 / package-layout](docs/adr/ADR-20261015-package-layout.md), 층 방향과 하위 기능의 순서는 [`code-architecture.md`](docs/code-architecture.md) 의 「패키지 배치 규칙」 이 갖는다.
- 새 빈은 `application` 직하가 아니라 `application.service` 나 `application.support` 에 둔다([rule-70](../docs/code-rules/rule-70.md)).
- 하위 기능의 경계와 한 서비스의 일이 관리자 전용인지는 규칙이 판정하지 못한다. 리뷰가 본다([rule-79](../docs/code-rules/rule-79.md)).

### `mcp` 의 패키지

비서가 부르는 도구는 하는 일마다 한 패키지에 모은다.

| 패키지 | 두는 것 |
| --- | --- |
| `mcp.server` | 요청 처리와 JSON-RPC, 토큰 인증, 요청자 판정 |
| `mcp.registry` | 도구의 정의와 등록 |
| `mcp.tool.<주제>` | 도구 하나하나. 입력, 결과, 구현, port 를 함께 둔다. 안의 층은 다른 기능과 같다 |

지금은 `mcp.registry` 와 `mcp.tool`, 공식 MCP SDK 를 부르는 `mcp.server` 의 `McpSdkServer` 만 있고, 나머지 파일은 `mcp` 바로 아래의 층 패키지와 `mcp.browser` 같은 옛 하위 기능에 있다. 주제마다 PR 하나로 옮긴다.

도구를 더할 때는 `McpToolName` 에 이름 하나를 더하고 `mcp.tool.<주제>` 에 아래 셋만 만든다. 카탈로그와 컨트롤러는 고치지 않는다([ADR-20261225 / mcp-tool-registry](docs/adr/ADR-20261225-mcp-tool-registry.md)).

1. `application.service` 의 도구 클래스. 도구마다 클래스 하나로 `McpTool<인자 record>` 를 구현하고 `@Component` 를 붙인다. 이름(`McpToolName`), 순서, 조건을 메서드로 돌려주고, `call` 이 `McpCaller` 와 인자 record 를 받아 `McpToolResult` 를 돌려준다. 여러 도구가 함께 쓰는 처리는 같은 패키지의 서비스로 둔다.
2. `application.dto` 의 인자 record. 필수가 아닌 칸에 `@Nullable` 이나 기본값(`@ToolField(defaults)`), 설명과 한도가 있는 칸에 `@ToolField` 를 붙인다. 칸 사이의 조건은 생성자가 `McpArgumentsRejected` 로 거절한다. 틀린 값을 인자 오류가 아니라 도구의 결과로 거절해야 하면 그 칸에 `asGiven` 을 준다. 본문을 읽고 검사하는 클래스가 따로 있는 칸은 `JsonNode` 로 받고 `@ToolField(schema)` 로 `resources/mcp/schemas/` 의 JSON Schema 를 가리킨다. 칸을 빼는 것과 `null` 의 뜻이 다르면 record 에 `@ToolBody` 를 붙여 인자 전체를 받고 생성자가 모양을 본다. 인자가 없으면 만들지 않고 `NoArguments` 를 쓴다.
3. 설명. `ToolInstructions` 에 선언을 더하고 `instructions/changes/tool-<도구 이름의 _ 를 - 로 바꾼 것>/1.md` 에 한국어 설명과 영어 요지(`lead:`)를 적는다. 줄을 잇는 규칙과 파일의 꼴은 [`instructions/README.md`](../instructions/README.md) 가 갖는다. 옛 도구의 설명은 옮길 때까지 `resources/mcp/tools/<도구 이름>.md` 와 도구 클래스의 `lead()` 에 있다.

설정에 따라 설명이나 스키마가 달라지는 도구는 도구 클래스가 `variant()` 를 다시 정의해, 지금 설정에서 이을 지시문 파일과 스키마 파일, 자리에 넣을 값을 준다. 설명을 DB 로 옮긴 도구는 이을 파일과 요지를 주지 못하고 스키마 파일과 자리에 넣을 값(`fills`), 다른 도구와 함께 싣는 지시문(`shared`), 지시문 안에서 이을 문장의 이름(`parts`)과 요지로 쓸 문장(`leadPart`)만 준다(예: `McpAgentDelegateStepsTool`). 그 설정이 꺼졌을 때 받지 않을 인자는 `call` 이 거절한다.

메서드에 `@McpToolMethod` 표시를 붙인 도구는 옛 방식이다. 새로 만들지 않고 묶음마다 PR 하나로 옮긴다. 옮길 때 지운 표시 줄을 `McpToolMoveTest` 의 `Before` 에 가져와, 비서가 받는 목록이 옮기기 전과 같은지 본다.

결과는 record 와 상태 enum 으로 만든다. `Map` 은 컴파일되지 않거나 구조 규칙이 거절한다.

옮기기가 끝나면 `mcp` 를 별도 Gradle 모듈로 뗀다(사용자 결정 2026-12-25). 그래서 다른 기능은 `mcp` 의 `port` 와 `dto` 만 쓰게 한다. `connector` 처럼 port 를 구현하는 기능이 `mcp` 를 보고, `mcp` 는 구현한 쪽을 모른다.

새 파일은 `mcp` 바로 아래의 `application`, `domain`, `infra`, `presentation` 에 두지 않는다. 구조 규칙([rule-70](../docs/code-rules/rule-70.md))이 거절한다. 그 자리의 파일을 옮기면 기준 파일도 같은 커밋에서 줄인다.

## 품질 검사

저장소 root 에서 `mise install`(또는 `asdf install`)로 Java 버전을 맞춘 뒤 Gradle 을 돌린다.

코드 규칙과 포맷은 `./gradlew qualityCheck` 하나가 묶어 검사한다. 파일을 바꾸지 않는다.
`node scripts/checks/repo/quality.ts check` 끝의 「경고 목록(실패 아님)」 은 실패시키지 않지만 모두 고칠 후보다.

기준 파일을 갱신하거나 규칙을 뺄 때는 [`backend/docs/code-architecture.md`](docs/code-architecture.md) 를 읽는다.

## 구조 규칙

실행 조건은 `app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java`가 갖는다.
까닭과 예외는 [코드 규칙 목록](../docs/code-rules/INDEX.md)에서 번호로 찾는다.
`./gradlew test`가 다른 테스트와 함께 검사하고 `./gradlew archTest`는 구조 규칙만 검사한다.

## 코드 규칙

코드 모양 규칙은 Gradle 내장 `checkstyle` 플러그인의 Checkstyle 이 확인한다. 실행 조건은 `config/checkstyle/checkstyle.xml`이, 까닭과 예외는 [rule-32](../docs/code-rules/rule-32.md), [rule-35](../docs/code-rules/rule-35.md), [rule-42](../docs/code-rules/rule-42.md)가 갖는다.
`./gradlew test` 에는 걸리지 않으므로 위의 `qualityCheck` 로 돌린다.

### 자동으로 고치기

자동으로 고칠 수 있는 Checkstyle 위반은 OpenRewrite 레시피와 포매터가 이 순서로 고친다.

```bash
# cwd: backend/
./gradlew rewriteChanged
./gradlew spotlessApply
```

메서드 사이의 빈 줄은 마지막 Eclipse JDT 포맷 단계가 프로젝트 설정에 맞춘다.
`rewriteChanged` 는 `origin/main` 과의 공통 조상 뒤에 바뀐 파일만 고치므로 `git fetch origin` 뒤에 돌린다.
daemon 이 `rewriteRun` 도중 멈추면 범위 밖 파일을 되돌리는 단계도 돌지 못한다. 바꾸기 전 내용을 떠 둔 디렉터리는 `rewriteChanged:` 로 시작하는 로그 줄에 있다.

## 포맷

Java 포맷은 Spotless의 Eclipse JDT 통합과 `config/spotless/eclipse-formatter.xml`이 정한다.

```bash
# cwd: backend/
./gradlew spotlessCheck
./gradlew spotlessApply
```

기본은 `origin/main`과의 공통 조상 뒤 바뀐 파일만 검사하고 포맷한다. `git fetch origin` 뒤에 돌린다.
main/test Java 전체를 확인하거나 적용할 때는 위 명령에 `-PformatAll=true`를 더한다.
설정 대응과 IntelliJ 차이, IDE에서 실행하는 방법은 [`backend/docs/code-architecture.md`](docs/code-architecture.md)의 「Eclipse JDT와 Spotless의 Java 포맷」이 갖는다.

포맷 범위와 커밋 분리는 [rule-43](../docs/code-rules/rule-43.md), 기존 위반 기준은 [rule-45](../docs/code-rules/rule-45.md)를 따른다.

## JPA auditing 범위

계약과 검사는 [`code-architecture.md` 의 "JPA 생성 시각"](docs/code-architecture.md#jpa-생성-시각) 이 갖는다. 저장 callback 은 H2 에서만 돌고 칸의 정밀도는 `MysqlMigrationTest` 가 본다.

## MySQL 검사

마이그레이션이나 저장소 쿼리를 바꾸면 [rule-50](../docs/code-rules/rule-50.md)을 읽는다.
실제 MySQL 검사는 Docker가 있어야 돈다.
버전 규칙과 DDL·DML 분리, 실행 방법은 [`data-schema.md`](docs/data-schema.md)의 「마이그레이션 작성 규칙」이 갖는다.

## 실행 기록

실행 기록의 보존은 [rule-47](../docs/code-rules/rule-47.md)을 따른다.
실행 상태와 비용 합계의 의미는 [ADR-011](docs/adr/ADR-011-실행은-시작할-때-기록하고-끝날-때-갱신한다.md)과 [모델과 사용량의 「정한 규칙」](../docs/features/admin/model-usage/README.md#정한-규칙)이 갖는다.
