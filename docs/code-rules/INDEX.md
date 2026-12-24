# 코드 규칙 목록

번호는 고정하며 합치거나 폐지한 번호를 다시 쓰지 않는다. 그 번호는 아래 "넘긴 번호" 표와 한 문장 파일로 남아 옛 `[rule-N]` 참조가 지금 번호를 찾는다.
규칙의 까닭과 예외는 각 파일이, 정확한 실행 조건과 범위는 연결한 검사 코드가 갖는다.
`리뷰`는 자동 검사로 확인하지 못하는 조건을 사람이 판단한다는 뜻이다.
자동 검사가 연결돼 있어도 모든 예외와 권한을 증명하지는 않는다.
기존 위반 기준과 설계상 예외를 구별하고 기준 갱신 절차는 모듈 아키텍처 문서에서 찾는다.

소유권은 [ADR-20261016 / code-rules](../adr/ADR-20261016-code-rules.md)가 정한다.
새 규칙은 문서와 검사를 같은 PR에 넣는다.
목록 자체는 `test/repo/rule-index.test.ts`가 파일, 번호, 문장, 검사 연결과 코드의 역참조를 확인한다.

## 채택 기준

- 규칙은 코드가 갖출 상태로 쓴다. 하지 말아야 할 행동의 나열로 쓰지 않는다.
- 겪은 것만 올린다. 일어날 법한 일을 미리 규칙으로 만들지 않는다.
- 검사 방법을 적을 수 없으면 규칙으로 만들지 않는다.
- 새 조건은 먼저 있는 규칙에 합친다. 규칙 수의 상한은 `test/repo/rule-index.test.ts`의 `RULE_LIMIT`가 갖는다. 정적 검사로 지킬 수 없는 것은 규칙이 아니라 그 모듈 문서에 둔다. 검사 칸이 `리뷰`뿐인 규칙은 `test/repo/rule-index.test.ts`가 정한 번호만 둔다.
- 검사를 고치면 일부러 위반을 만들어 잡히는지 본다.

검사 칸에 도구와 `리뷰`가 함께 있는 규칙 파일은 `## 리뷰가 보는 것` 절에 도구가 보지 못하는 부분만 적는다.
도구만 연결한 규칙 파일은 절을 나누지 않는다. 까닭 한두 줄과 검사 코드에 드러나지 않는 예외만 적고, 정확한 조건은 검사를 가리킨다.

| 번호 | 규칙 한 문장 | 검사 |
| --- | --- | --- |
| [rule-1](rule-1.md) | 시각은 주입한 Clock에서 얻고, auditing은 허용된 필드와 기존 Clock provider만 쓴다. | [AUDITING_LISTENERS_AND_CLOCK](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [NO_DIRECT_INSTANT_NOW](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-3](rule-3.md) | 최상위 패키지는 정해진 층 순서의 아래쪽만 쓰고, shared는 다른 기능에 의존하지 않는다. | [TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SHARED_DOES_NOT_DEPEND_ON_DOMAINS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-5](rule-5.md) | 기능 안의 층은 허용된 방향으로만 의존하고, domain은 웹 타입을 쓰지 않으며, 트랜잭션 경계는 application에 둔다. | [LAYER_DIRECTION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [DOMAIN_DOES_NOT_DEPEND_ON_WEB](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [TRANSACTIONAL_ONLY_IN_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-11](rule-11.md) | mcp는 실행을 직접 부르지 않고, 다른 기능은 Hermes와 ACP의 실행 구현에, orchestration은 ChatService에 의존하지 않는다. | [MCP_DOES_NOT_CALL_HERMES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ORCHESTRATION_DOES_NOT_CALL_CHAT_SERVICE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ONLY_HERMES_USES_HERMES_RUN_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ONLY_ACP_USES_ACP](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-14](rule-14.md) | Jackson 2 core와 databind를 쓰지 않고, MessageDigest는 Sha256에서만 만든다. | [NO_JACKSON_2_DATABIND](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [MESSAGE_DIGEST_ONLY_IN_SHA256](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-15](rule-15.md) | 컨트롤러 안에 record를 두지 않고, 서비스와 infra의 중첩 구현 타입은 private으로 둔다. | [CONTROLLERS_HAVE_NO_NESTED_RECORDS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SERVICES_DO_NOT_EXPOSE_NESTED_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-16](rule-16.md) | 테스트 문장은 메서드의 DisplayName으로 쓰고, 공유 테스트 기반 밖에서 Spring 컨텍스트를 나누지 않는다. | [TEST_METHODS_HAVE_DISPLAY_NAME](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [TESTS_DO_NOT_SPLIT_CONTEXT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-21](rule-21.md) | 요청 밖 가상 스레드는 BackgroundTasks로 시작하고, 가상 스레드 실행기를 직접 만들지 않는다. | [VIRTUAL_THREADS_ONLY_THROUGH_BACKGROUND_TASKS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [NO_UNMANAGED_VIRTUAL_THREAD_EXECUTORS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-24](rule-24.md) | 설정은 prefix마다 한 타입으로 config 패키지에 두고 Validated를 달며, 실행 중 바뀌는 값은 LiveProperties로 읽는다. | [CONFIGURATION_PROPERTIES_ARE_VALIDATED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PROPERTIES_IN_CONFIG](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIG_HOLDS_ONLY_CONFIGURATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PREFIXES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-26](rule-26.md) | 엔티티와 영속 ID는 소유 기능의 domain.entity에, 저장 enum은 domain.type에 둔다. | [ENUMERATED_FIELDS_USE_DOMAIN_TYPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ENTITIES_IN_OWNED_ENTITY_PACKAGE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [EMBEDDED_IDS_WITH_ENTITIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-32](rule-32.md) | 생성자와 접근자, 로거는 정한 Lombok 선언으로 만들고, 필드 주입과 엔티티의 자동 변경·동등성 메서드를 두지 않는다. | [privateEmptyConstructor](../../backend/config/checkstyle/checkstyle.xml), [entityHandwrittenAccessor](../../backend/config/checkstyle/checkstyle.xml), [requiredArgsConstructor](../../backend/config/checkstyle/checkstyle.xml), [lombokLogger](../../backend/config/checkstyle/checkstyle.xml), [소스 선언 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRules.java), [리뷰](../../docs/code-review.md) |
| [rule-35](rule-35.md) | Java 코드는 Checkstyle 표준 검사가 정한 import, 예외 표시, 표현, 이름, 중괄호 모양을 따른다. | [UnusedImports](../../backend/config/checkstyle/checkstyle.xml), [AvoidStarImport](../../backend/config/checkstyle/checkstyle.xml), [RedundantImport](../../backend/config/checkstyle/checkstyle.xml), [IllegalImport](../../backend/config/checkstyle/checkstyle.xml), [fullyQualifiedName](../../backend/config/checkstyle/checkstyle.xml), [EmptyCatchBlock](../../backend/config/checkstyle/checkstyle.xml), [EmptyStatement](../../backend/config/checkstyle/checkstyle.xml), [EqualsHashCode](../../backend/config/checkstyle/checkstyle.xml), [StringLiteralEquality](../../backend/config/checkstyle/checkstyle.xml), [FallThrough](../../backend/config/checkstyle/checkstyle.xml), [MissingOverride](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanExpression](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanReturn](../../backend/config/checkstyle/checkstyle.xml), [ModifierOrder](../../backend/config/checkstyle/checkstyle.xml), [UpperEll](../../backend/config/checkstyle/checkstyle.xml), [ArrayTypeStyle](../../backend/config/checkstyle/checkstyle.xml), [PackageName](../../backend/config/checkstyle/checkstyle.xml), [TypeName](../../backend/config/checkstyle/checkstyle.xml), [MethodName](../../backend/config/checkstyle/checkstyle.xml), [MemberName](../../backend/config/checkstyle/checkstyle.xml), [ParameterName](../../backend/config/checkstyle/checkstyle.xml), [LocalVariableName](../../backend/config/checkstyle/checkstyle.xml), [LocalFinalVariableName](../../backend/config/checkstyle/checkstyle.xml), [StaticVariableName](../../backend/config/checkstyle/checkstyle.xml), [LambdaParameterName](../../backend/config/checkstyle/checkstyle.xml), [RecordComponentName](../../backend/config/checkstyle/checkstyle.xml), [ClassTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [MethodTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [ConstantName](../../backend/config/checkstyle/checkstyle.xml), [EmptyLineSeparator](../../backend/config/checkstyle/checkstyle.xml), [OneStatementPerLine](../../backend/config/checkstyle/checkstyle.xml), [LeftCurly](../../backend/config/checkstyle/checkstyle.xml), [RightCurly](../../backend/config/checkstyle/checkstyle.xml), [NeedBraces](../../backend/config/checkstyle/checkstyle.xml) |
| [rule-42](rule-42.md) | 긴 함수는 분리 후보로 표시한다. | [MethodLength](../../backend/config/checkstyle/checkstyle.xml), [max-lines-per-function](../../oxlint.config.ts) |
| [rule-43](rule-43.md) | 고정된 formatter로 Java는 바뀐 파일을, JavaScript와 TypeScript는 저장소 전체를 검사한다. | [spotlessCheck](../../backend/build.gradle.kts), [format:check](../../web/package.json), [포맷 회귀](../../test/spotless-jdt.test.ts) |
| [rule-45](rule-45.md) | 기준 파일은 기존 위반을 줄이는 목록으로만 쓰고, 대조가 기대는 운영 클래스의 단순 이름은 겹치지 않는다. | [기준 파일 관리](../../scripts/checks/quality.ts), [SIMPLE_CLASS_NAMES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md) |
| [rule-46](rule-46.md) | 공개 저장소에는 환경 운영값과 비밀을 꺼내는 방법을 적지 않고, 운영값은 설치 묶음과 환경에서 받아 코드에 고정하지 않는다. | [공개 정보](../../scripts/checks/check-public-safe.ts), [리뷰](../../docs/code-review.md) |
| [rule-47](rule-47.md) | 실행 대상은 요청자의 바인딩에서, Memory와 자료의 접근 권한은 Control Plane에서 정하고, 비밀 원문 저장과 테스트용 우회를 두지 않으며 실패 실행도 남긴다. | [요청자 바인딩](../../test/e2e/scenarios/binding.ts), [대화의 profile 유지](../../test/e2e/scenarios/chat.ts), [기억 비밀값 회귀](../../web/test/unit/memory-secrecy.test.ts), [남의 대화 접근 거절](../../test/e2e/scenarios/chat.ts), [테스트 환경 분기](../../test/repo/test-only-branches.test.ts), [리뷰](../../docs/code-review.md) |
| [rule-50](rule-50.md) | 엔티티와 Flyway를 같이 바꾸고 적용된 마이그레이션은 고치지 않으며, 이름은 lower_snake_case로 쓰고 쿼리는 실제 MySQL에서도 실행한다. | [MySQL 마이그레이션](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java), [적용 파일 불변](../../test/repo/migration-immutable.test.ts), [마이그레이션 버전](../../scripts/checks/check-migration-versions.mjs), [MySQL 저장소 쿼리](../../backend/app/src/test/java/com/bifos/assistant/RepositoryQueryMysqlTest.java), [스키마 이름 검사](../../backend/core/src/test/java/com/bifos/assistant/SchemaIdentifiersMysqlTest.java), [리뷰](../../docs/code-review.md) |
| [rule-52](rule-52.md) | 문서와 주석은 저장소 언어 규칙을 따르고, 지정한 자리에 두며, 버전은 적지 않고 빌드 파일을 가리킨다. | [문서 참조](../../test/repo/doc-code-references.test.ts), [문서 배치](../../test/repo/doc-files.test.ts), [ADR 목록](../../test/repo/adr-index.test.ts), [문서 버전 표기](../../test/repo/doc-versions.test.ts), [리뷰](../../docs/code-review.md) |
| [rule-54](rule-54.md) | 서버 HTTP 클라이언트는 timeout을 정하고, 테스트는 설정 파일 이름을 분리하며 HTTP 클라이언트를 요청마다 닫지 않는다. | [테스트 HttpClient 닫기](../../test/repo/test-http-client.test.ts), [테스트 설정 이름](../../test/repo/test-config-name.test.ts), [HTTP_CLIENTS_SET_TIMEOUTS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md) |
| [rule-55](rule-55.md) | 브라우저의 API 호출은 서버 라우트와 lib 도우미를 거치고, 외부 글은 신뢰하지 않는 Markdown으로 그린다. | [no-restricted-globals](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [외부 글 렌더러](../../web/test/unit/external-markdown.test.ts), [리뷰](../../docs/code-review.md) |
| [rule-56](rule-56.md) | 색·간격·움직임은 테마 토큰을 쓰고 예외 inline에는 이유를 단다. | [fos/theme-colors](../../oxlint.config.ts), [테마 토큰](../../web/test/unit/design-tokens.test.ts), [테마 팩](../../web/test/unit/theme-packs.test.ts), [리뷰](../../docs/code-review.md) |
| [rule-59](rule-59.md) | web import는 별칭을 쓰되 Node 테스트가 읽는 런타임 모듈은 상대 import를 쓰고, 브라우저 테스트는 빌드·실행 환경을 분리하며 타이밍 가정을 두지 않는다. | [no-restricted-imports](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [리뷰](../../docs/code-review.md) |
| [rule-61](rule-61.md) | 화면 갱신은 자동 prefetch로 불필요한 요청을 만들거나 입력 상태와 레이아웃을 다시 만들지 않는다. | [사용량 탭](../../web/test/browser/usage.spec.ts), [입력 상태 회귀](../../web/test/browser/composer-send-flow.spec.ts), [리뷰](../../docs/code-review.md) |
| [rule-63](rule-63.md) | Hermes core를 고치기 전에 plugin·profile·API 경계를 쓰고, 새 Hermes 내부 의존은 같은 변경에 계약 테스트로 선언한다. | [Hermes 계약](../../hermes/tests/hermes_contract.py), [리뷰](../../docs/code-review.md) |
| [rule-65](rule-65.md) | plugin은 서비스 이름을 모르고 connector만 서비스별 동작을 갖는다. | [서비스 중립](../../test/repo/connector-neutral.test.ts) |
| [rule-66](rule-66.md) | plugin과 Control Plane은 짝을 맞춰 배포하고 이전 호출을 위한 길을 남기지 않는다. | [리뷰](../../docs/code-review.md) |
| [rule-68](rule-68.md) | 동시 변경은 조건부 갱신으로 보호하고 오래된 엔티티를 통째로 덮어쓰지 않는다. | [위임 경합 회귀](../../backend/core/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceRaceTest.java), [리뷰](../../docs/code-review.md) |
| [rule-70](rule-70.md) | application 직하에는 상한 안의 Spring 빈만 두고, 하위 패키지는 인터페이스를 두는 port와 값을 두는 dto뿐이다. | [APPLICATION_ROOT_HOLDS_ONLY_BEANS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [APPLICATION_SUBPACKAGES_ARE_DTO_AND_PORT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [PORT_PACKAGE_HOLDS_ONLY_INTERFACES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [DTO_PACKAGE_HOLDS_ONLY_VALUES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [APPLICATION_PACKAGE_SIZE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-76](rule-76.md) | 하위 기능은 같은 기능의 아래 하위 기능만 쓰고, 나눈 기능은 루트에 역할 패키지를 두지 않는다. | [SUB_FEATURES_FOLLOW_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SPLIT_FEATURES_HAVE_NO_ROOT_ROLES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-79](rule-79.md) | admin은 기능의 application만 부르는 얇은 층으로 두고, 관리자 경로와 requireAdmin은 admin에만 둔다. | [ADMIN_PACKAGE_SHAPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_USES_ONLY_FEATURE_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_ENDPOINTS_REQUIRE_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_PATHS_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [REQUIRE_ADMIN_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md) |

## 넘긴 번호

합친 번호의 파일은 제목과 `[rule-N](rule-N.md)로 합쳤다.` 한 문장만, 폐지한 번호의 파일은 `폐지했다. <까닭>.` 한 문장만 갖는다.
합친 곳은 위 목록에 있는 번호여야 한다. 넘긴 번호를 다시 넘기지 않는다.
코드 주석과 리뷰의 옛 번호는 이 파일을 거쳐 찾으므로 한꺼번에 고치지 않고, 그 파일을 고칠 때 바꾼다. 검사 소스도 합친 옛 번호를 적고 있어도 되고, 목록 검사가 지금 번호로 이어 본다. 루트와 모듈의 `AGENTS.md` 는 지금 번호를 써야 한다.

| 번호 | 넘긴 곳 |
| --- | --- |
| [rule-2](rule-2.md) | 폐지했다. rule-3 의 순서표가 한 방향이라 순환이 생길 수 없다. |
| [rule-4](rule-4.md) | [rule-3](rule-3.md)로 합쳤다. |
| [rule-6](rule-6.md) | [rule-5](rule-5.md)로 합쳤다. |
| [rule-7](rule-7.md) | 폐지했다. 클래스 이름을 고정해 한 번의 패키지 이동만 지켰다. admin 의 모양과 의존 방향은 rule-79 와 rule-3 이 모든 기능에 같은 기준으로 본다. |
| [rule-8](rule-8.md) | 폐지했다. 클래스 이름을 고정해 한 번의 패키지 이동만 지켰다. 관리자 경로를 두는 곳과 관리자 확인은 rule-79 가 모든 기능에 같은 기준으로 본다. |
| [rule-9](rule-9.md) | 폐지했다. 클래스 이름을 고정해 한 번의 패키지 이동만 지켰다. 정리 실행이 참여 기능을 모르는 것은 rule-3 이, port 와 dto 의 역할은 rule-70 이 본다. |
| [rule-10](rule-10.md) | 폐지했다. rule-3 의 순서표에서 mcp 가 orchestration 위에 있다. |
| [rule-12](rule-12.md) | [rule-11](rule-11.md)로 합쳤다. |
| [rule-13](rule-13.md) | 폐지했다. rule-3 의 순서표에서 people 이 hermes 위에 있다. |
| [rule-17](rule-17.md) | [rule-16](rule-16.md)로 합쳤다. |
| [rule-18](rule-18.md) | [rule-5](rule-5.md)로 합쳤다. |
| [rule-19](rule-19.md) | [rule-1](rule-1.md)로 합쳤다. |
| [rule-20](rule-20.md) | [rule-14](rule-14.md)로 합쳤다. |
| [rule-22](rule-22.md) | [rule-21](rule-21.md)로 합쳤다. |
| [rule-23](rule-23.md) | 폐지했다. 에이전트 설정 두 타입의 이름만 지켰다. 설정을 두는 곳과 config 의 역할, prefix 의 중복은 rule-24 가 모든 기능에 같은 기준으로 본다. |
| [rule-25](rule-25.md) | [rule-15](rule-15.md)로 합쳤다. |
| [rule-27](rule-27.md) | 폐지했다. rule-5 의 층 방향이 domain 에서 위 층으로 가는 의존을 막는다. |
| [rule-28](rule-28.md) | [rule-24](rule-24.md)로 합쳤다. |
| [rule-29](rule-29.md) | [rule-24](rule-24.md)로 합쳤다. |
| [rule-30](rule-30.md) | [rule-26](rule-26.md)로 합쳤다. |
| [rule-31](rule-31.md) | [rule-26](rule-26.md)로 합쳤다. |
| [rule-33](rule-33.md) | [rule-32](rule-32.md)로 합쳤다. |
| [rule-34](rule-34.md) | [rule-32](rule-32.md)로 합쳤다. |
| [rule-36](rule-36.md) | [rule-32](rule-32.md)로 합쳤다. |
| [rule-37](rule-37.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-38](rule-38.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-39](rule-39.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-40](rule-40.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-41](rule-41.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-44](rule-44.md) | 폐지했다. 상한 바로 아래로 맞추려고 파일을 떼면 같은 가변 상태를 나눠 쓰는 얕은 모듈이 생겨, 파일 크기는 모듈 구조로 다루고 함수 길이만 rule-42 가 본다. |
| [rule-48](rule-48.md) | [rule-47](rule-47.md)로 합쳤다. |
| [rule-49](rule-49.md) | [rule-47](rule-47.md)로 합쳤다. |
| [rule-51](rule-51.md) | [rule-50](rule-50.md)로 합쳤다. |
| [rule-53](rule-53.md) | [rule-52](rule-52.md)로 합쳤다. |
| [rule-57](rule-57.md) | [rule-55](rule-55.md)로 합쳤다. |
| [rule-58](rule-58.md) | 폐지했다. 화면 문구 지침이라 web/docs/code-architecture.md 의 "화면 문구와 제품 용어" 절로 옮겼다. |
| [rule-60](rule-60.md) | [rule-59](rule-59.md)로 합쳤다. |
| [rule-62](rule-62.md) | [rule-47](rule-47.md)로 합쳤다. |
| [rule-64](rule-64.md) | [rule-63](rule-63.md)로 합쳤다. |
| [rule-67](rule-67.md) | [rule-46](rule-46.md)로 합쳤다. |
| [rule-69](rule-69.md) | [rule-61](rule-61.md)로 합쳤다. |
| [rule-71](rule-71.md) | [rule-70](rule-70.md)로 합쳤다. |
| [rule-72](rule-72.md) | [rule-70](rule-70.md)로 합쳤다. |
| [rule-73](rule-73.md) | [rule-70](rule-70.md)로 합쳤다. |
| [rule-74](rule-74.md) | [rule-24](rule-24.md)로 합쳤다. |
| [rule-75](rule-75.md) | [rule-70](rule-70.md)로 합쳤다. |
| [rule-77](rule-77.md) | [rule-76](rule-76.md)로 합쳤다. |
| [rule-78](rule-78.md) | [rule-45](rule-45.md)로 합쳤다. |
| [rule-80](rule-80.md) | 폐지했다. rule-3 의 순서표에서 admin 이 맨 위다. |
| [rule-81](rule-81.md) | [rule-79](rule-79.md)로 합쳤다. |
| [rule-82](rule-82.md) | [rule-79](rule-79.md)로 합쳤다. |
| [rule-83](rule-83.md) | [rule-79](rule-79.md)로 합쳤다. |
| [rule-84](rule-84.md) | [rule-79](rule-79.md)로 합쳤다. |
| [rule-85](rule-85.md) | [rule-50](rule-50.md)로 합쳤다. |
| [rule-86](rule-86.md) | [rule-32](rule-32.md)로 합쳤다. |
| [rule-87](rule-87.md) | [rule-32](rule-32.md)로 합쳤다. |
| [rule-88](rule-88.md) | 폐지했다. rule-3 의 순서표에서 runtime 이 hermes 아래에 있다. |
| [rule-89](rule-89.md) | [rule-11](rule-11.md)로 합쳤다. |
| [rule-90](rule-90.md) | [rule-11](rule-11.md)로 합쳤다. |
| [rule-91](rule-91.md) | [rule-52](rule-52.md)로 합쳤다. |

## 정리 계획

사용자 결정(2026-12-10, 2026-12-11)에 따라 91개 규칙을 관심사로 묶어 30개로 줄이려 했고, 지금은 31개다.
rule-66 은 합치지 않는다. 배포의 짝과 옛 호출의 길을 다뤄, Hermes core 의 경계와 내부 의존을 다루는 rule-63 과 막는 결함이 다르다.
묶음은 가장 낮은 번호를 남긴다. 남은 일은 아래와 같고, 모두 끝나면 이 절을 지운다.

1. rule-46 에 rule-67 을, rule-63 에 rule-64 를 합쳤다. `hermes/AGENTS.md`, `connectors/AGENTS.md`, `docs/code-review.md` 의 번호와 검사 소스의 주석을 지금 번호로 고친다. `test/repo/rule-index.test.ts` 의 `RULE_LIMIT` 는 31 로 줄이고 `REVIEW_ONLY` 에서 63 을 뺀다.
2. 코드 주석과 검사 소스에 남은 합친 번호를 지금 번호로 바꾼다. ArchRule 의 `/** rule-N: */` 주석, `checkstyle.xml`, `SourceCodeRules` 의 실패 메시지가 든다.
3. 엔티티를 `domain.entity` 로 옮기는 작업이 끝나면 rule-26 의 검사 범위를 모든 기능으로 넓힌다.

합치는 PR 은 묶음의 검사 링크를 남길 번호의 행으로 모은다. `AGENTS.md` 와 `docs/code-review.md` 의 규칙 표도 그 PR 에서 맞춘다.
