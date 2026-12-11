# 코드 규칙 목록

번호는 고정하며 합치거나 폐지한 번호를 다시 쓰지 않는다. 그 번호는 아래 "넘긴 번호" 표와 한 문장 파일로 남아 옛 `[rule-N]` 참조가 지금 번호를 찾는다.
규칙의 까닭과 예외는 각 파일이, 정확한 실행 조건과 범위는 연결한 검사 코드가 갖는다.
`리뷰`는 자동 검사로 확인하지 못하는 조건을 사람이 판단한다는 뜻이다.
자동 검사가 연결돼 있어도 모든 예외와 권한을 증명하지는 않는다.
기존 위반 기준과 설계상 예외를 구별하고 기준 갱신 절차는 모듈 아키텍처 문서에서 찾는다.

소유권은 [ADR-20261016 / code-rules](../adr/ADR-20261016-code-rules.md)가 정한다.
새 규칙은 문서와 검사를 같은 PR에 넣고, 리뷰 전용 조건이면 그 한계를 밝힌다.
목록 자체는 `test/repo/rule-index.test.ts`가 파일, 번호, 문장, 검사 연결과 코드의 역참조를 확인한다.

## 채택 기준

- 규칙은 코드가 갖출 상태로 쓴다. 하지 말아야 할 행동의 나열로 쓰지 않는다.
- 겪은 것만 올린다. 일어날 법한 일을 미리 규칙으로 만들지 않는다.
- 검사 방법을 적을 수 없으면 규칙으로 만들지 않는다.
- 검사를 고치면 일부러 위반을 만들어 잡히는지 본다.

검사 칸에 도구와 `리뷰`가 함께 있는 규칙 파일은 `## 리뷰가 보는 것` 절에 도구가 보지 못하는 부분만 적는다.

| 번호 | 규칙 한 문장 | 검사 |
| --- | --- | --- |
| [rule-1](rule-1.md) | auditing은 허용된 필드와 기존 Clock provider만 쓴다. | [AUDITING_LISTENERS_AND_CLOCK](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-2](rule-2.md) | 최상위 기능 사이에 순환을 만들지 않는다. | [TOP_LEVEL_PACKAGES_FREE_OF_CYCLES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-3](rule-3.md) | 최상위 패키지는 정해진 층 순서의 아래쪽만 쓴다. | [TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-4](rule-4.md) | shared는 다른 기능에 의존하지 않는다. | [SHARED_DOES_NOT_DEPEND_ON_DOMAINS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-5](rule-5.md) | 기능 안의 층은 허용된 방향으로만 의존한다. | [LAYER_DIRECTION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-6](rule-6.md) | domain은 웹 타입에 의존하지 않는다. | [DOMAIN_DOES_NOT_DEPEND_ON_WEB](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-7](rule-7.md) | 관리자 서비스와 명령은 지정된 소유 경계에 둔다. | [AGENT_ADMIN_APPLICATION_PLACEMENT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-8](rule-8.md) | 관리자 HTTP 타입의 위치와 mapped 메서드 구성을 지킨다. | [AGENT_ADMIN_HTTP_CONTRACT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-9](rule-9.md) | 에이전트 정리 실행과 port와 결과는 소유 경계를 지킨다. | [AGENT_PURGE_CONTRACT_PLACEMENT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-10](rule-10.md) | orchestration은 mcp에 의존하지 않는다. | [ORCHESTRATION_DOES_NOT_DEPEND_ON_MCP](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-11](rule-11.md) | mcp는 Hermes 호출 타입과 런타임 실행 port를 직접 쓰지 않는다. | [MCP_DOES_NOT_CALL_HERMES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-12](rule-12.md) | orchestration은 ChatService에 의존하지 않는다. | [ORCHESTRATION_DOES_NOT_CALL_CHAT_SERVICE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-13](rule-13.md) | hermes는 people에 의존하지 않는다. | [HERMES_DOES_NOT_DEPEND_ON_PEOPLE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-14](rule-14.md) | Jackson 2 core와 databind를 쓰지 않는다. | [NO_JACKSON_2_DATABIND](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-15](rule-15.md) | 컨트롤러 안에 record를 두지 않는다. | [CONTROLLERS_HAVE_NO_NESTED_RECORDS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-16](rule-16.md) | 테스트 문장은 메서드의 DisplayName으로 쓴다. | [TEST_METHODS_HAVE_DISPLAY_NAME](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-17](rule-17.md) | 공유 테스트 기반 밖에서 Spring 컨텍스트를 나누지 않는다. | [TESTS_DO_NOT_SPLIT_CONTEXT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-18](rule-18.md) | 트랜잭션 경계는 application에 둔다. | [TRANSACTIONAL_ONLY_IN_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-19](rule-19.md) | Instant.now() 대신 주입된 Clock을 쓴다. | [NO_DIRECT_INSTANT_NOW](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-20](rule-20.md) | MessageDigest 생성은 Sha256만 맡는다. | [MESSAGE_DIGEST_ONLY_IN_SHA256](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-21](rule-21.md) | 요청 밖 가상 스레드는 BackgroundTasks로 시작한다. | [VIRTUAL_THREADS_ONLY_THROUGH_BACKGROUND_TASKS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-22](rule-22.md) | 관리되지 않는 가상 스레드 실행기를 직접 만들지 않는다. | [NO_UNMANAGED_VIRTUAL_THREAD_EXECUTORS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-23](rule-23.md) | 에이전트 설정 두 타입은 지정한 config 역할을 지킨다. | [FEATURE_CONFIG_PLACEMENT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-24](rule-24.md) | ConfigurationProperties에는 Validated를 단다. | [CONFIGURATION_PROPERTIES_ARE_VALIDATED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-25](rule-25.md) | 서비스와 infra의 중첩 구현 타입은 private으로 둔다. | [SERVICES_DO_NOT_EXPOSE_NESTED_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-26](rule-26.md) | 저장 enum은 domain.type에 둔다. | [ENUMERATED_FIELDS_USE_DOMAIN_TYPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-27](rule-27.md) | domain.type은 위 역할에 의존하지 않는다. | [DOMAIN_TYPE_DEPENDS_ON_NOTHING_ABOVE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-28](rule-28.md) | 실행 중 설정 record는 LiveProperties로 읽는다. | [LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-29](rule-29.md) | Hermes timeout 설정은 허용된 경로로만 읽는다. | [HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-30](rule-30.md) | 엔티티는 소유 domain.entity에 하나씩 둔다. | [ENTITIES_IN_OWNED_ENTITY_PACKAGE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-31](rule-31.md) | 실제 영속 ID는 엔티티와 함께 두고 entity의 역할을 섞지 않는다. | [EMBEDDED_IDS_WITH_ENTITIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-32](rule-32.md) | 빈 private utility 생성자는 Lombok으로 만든다. | [privateEmptyConstructor](../../backend/config/checkstyle/checkstyle.xml) |
| [rule-33](rule-33.md) | 엔티티 접근자는 Getter와 fluent Accessors로 통일한다. | [entityHandwrittenAccessor](../../backend/config/checkstyle/checkstyle.xml) |
| [rule-34](rule-34.md) | 단순한 생성자 주입은 RequiredArgsConstructor를 쓴다. | [requiredArgsConstructor](../../backend/config/checkstyle/checkstyle.xml), [리뷰](../../AGENTS.md) |
| [rule-35](rule-35.md) | Java 코드는 Checkstyle 표준 검사가 정한 import, 예외 표시, 표현, 이름, 중괄호 모양을 따른다. | [UnusedImports](../../backend/config/checkstyle/checkstyle.xml), [AvoidStarImport](../../backend/config/checkstyle/checkstyle.xml), [RedundantImport](../../backend/config/checkstyle/checkstyle.xml), [IllegalImport](../../backend/config/checkstyle/checkstyle.xml), [fullyQualifiedName](../../backend/config/checkstyle/checkstyle.xml), [EmptyCatchBlock](../../backend/config/checkstyle/checkstyle.xml), [EmptyStatement](../../backend/config/checkstyle/checkstyle.xml), [EqualsHashCode](../../backend/config/checkstyle/checkstyle.xml), [StringLiteralEquality](../../backend/config/checkstyle/checkstyle.xml), [FallThrough](../../backend/config/checkstyle/checkstyle.xml), [MissingOverride](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanExpression](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanReturn](../../backend/config/checkstyle/checkstyle.xml), [ModifierOrder](../../backend/config/checkstyle/checkstyle.xml), [UpperEll](../../backend/config/checkstyle/checkstyle.xml), [ArrayTypeStyle](../../backend/config/checkstyle/checkstyle.xml), [PackageName](../../backend/config/checkstyle/checkstyle.xml), [TypeName](../../backend/config/checkstyle/checkstyle.xml), [MethodName](../../backend/config/checkstyle/checkstyle.xml), [MemberName](../../backend/config/checkstyle/checkstyle.xml), [ParameterName](../../backend/config/checkstyle/checkstyle.xml), [LocalVariableName](../../backend/config/checkstyle/checkstyle.xml), [LocalFinalVariableName](../../backend/config/checkstyle/checkstyle.xml), [StaticVariableName](../../backend/config/checkstyle/checkstyle.xml), [LambdaParameterName](../../backend/config/checkstyle/checkstyle.xml), [RecordComponentName](../../backend/config/checkstyle/checkstyle.xml), [ClassTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [MethodTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [ConstantName](../../backend/config/checkstyle/checkstyle.xml), [EmptyLineSeparator](../../backend/config/checkstyle/checkstyle.xml), [OneStatementPerLine](../../backend/config/checkstyle/checkstyle.xml), [LeftCurly](../../backend/config/checkstyle/checkstyle.xml), [RightCurly](../../backend/config/checkstyle/checkstyle.xml), [NeedBraces](../../backend/config/checkstyle/checkstyle.xml) |
| [rule-36](rule-36.md) | 로거는 Slf4j로 선언한다. | [lombokLogger](../../backend/config/checkstyle/checkstyle.xml) |
| [rule-42](rule-42.md) | 긴 함수는 분리 후보로 표시한다. | [MethodLength](../../backend/config/checkstyle/checkstyle.xml), [max-lines-per-function](../../oxlint.config.ts) |
| [rule-43](rule-43.md) | 고정된 formatter로 Java는 바뀐 파일을, JavaScript와 TypeScript는 저장소 전체를 검사한다. | [spotlessCheck](../../backend/build.gradle.kts), [format:check](../../web/package.json), [포맷 회귀](../../test/spotless-jdt.test.ts) |
| [rule-44](rule-44.md) | 파일 길이 상한과 기존 위반 기준을 지킨다. | [파일 길이](../../scripts/checks/check-file-length.mjs) |
| [rule-45](rule-45.md) | 기준 파일은 기존 위반을 줄이는 목록으로만 쓴다. | [기준 파일 관리](../../scripts/checks/quality.ts), [리뷰](../../AGENTS.md) |
| [rule-46](rule-46.md) | 공개 저장소에는 환경 운영값과 비밀을 꺼내는 방법을 적지 않는다. | [공개 정보](../../scripts/checks/check-public-safe.ts), [리뷰](../../AGENTS.md) |
| [rule-47](rule-47.md) | 실행 profile은 요청자의 바인딩에서만 고른다. | [요청자 바인딩](../../test/e2e/scenarios/binding.ts), [대화의 profile 유지](../../test/e2e/scenarios/chat.ts), [리뷰](../../AGENTS.md) |
| [rule-48](rule-48.md) | Memory 권한은 Control Plane이 정하고 비밀 원문은 DB에 두지 않는다. | [기억 비밀값 회귀](../../web/test/unit/memory-secrecy.test.ts), [리뷰](../../AGENTS.md) |
| [rule-49](rule-49.md) | 남의 자료는 없는 것과 같은 응답을 주며 실패 실행도 남긴다. | [남의 대화 접근 거절](../../test/e2e/scenarios/chat.ts), [리뷰](../../AGENTS.md) |
| [rule-50](rule-50.md) | 엔티티와 Flyway를 같이 바꾸고 적용된 마이그레이션은 수정하지 않는다. | [MySQL 마이그레이션](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java), [적용 파일 불변](../../test/repo/migration-immutable.test.ts), [마이그레이션 버전](../../scripts/checks/check-migration-versions.mjs), [리뷰](../../AGENTS.md) |
| [rule-51](rule-51.md) | 저장소 쿼리는 실제 MySQL에서도 실행한다. | [MySQL 저장소 쿼리](../../backend/app/src/test/java/com/bifos/assistant/RepositoryQueryMysqlTest.java), [리뷰](../../AGENTS.md) |
| [rule-52](rule-52.md) | 주석·문서·도메인 용어는 저장소 언어 규칙을 따른다. | [문서 참조](../../test/repo/doc-code-references.test.ts), [리뷰](../../AGENTS.md) |
| [rule-53](rule-53.md) | 기능·ADR·구현 계획은 지정한 자리에 두고 끝난 계획은 지운다. | [문서 배치](../../test/repo/doc-files.test.ts), [ADR 목록](../../test/repo/adr-index.test.ts), [리뷰](../../AGENTS.md) |
| [rule-54](rule-54.md) | 서버 HTTP 클라이언트는 timeout을 정하고 테스트 설정 파일 이름을 분리한다. | [리뷰](../../AGENTS.md) |
| [rule-55](rule-55.md) | 브라우저의 API 호출은 서버 라우트와 lib 도우미를 거친다. | [no-restricted-globals](../../oxlint.config.ts), [fos/no-restricted-syntax](../../oxlint.config.ts), [리뷰](../../AGENTS.md) |
| [rule-56](rule-56.md) | 색·간격·움직임은 테마 토큰을 쓰고 예외 inline에는 이유를 단다. | [테마 토큰](../../web/test/unit/design-tokens.test.ts), [리뷰](../../AGENTS.md) |
| [rule-57](rule-57.md) | 외부 글은 신뢰하지 않는 Markdown으로 그린다. | [리뷰](../../AGENTS.md) |
| [rule-58](rule-58.md) | 사용자 문구는 해요체와 제품 용어를 쓰고 내부 값은 관리자 영역에서만 보인다. | [리뷰](../../AGENTS.md) |
| [rule-59](rule-59.md) | web import는 별칭을 쓰되 Node 테스트가 읽는 런타임 모듈은 상대 import를 쓴다. | [no-restricted-imports](../../oxlint.config.ts), [리뷰](../../AGENTS.md) |
| [rule-60](rule-60.md) | 브라우저 테스트는 빌드·실행 환경을 분리하고 타이밍 가정을 두지 않는다. | [리뷰](../../AGENTS.md) |
| [rule-61](rule-61.md) | 수가 정해지지 않은 목록과 비용 큰 탭은 자동 prefetch를 끈다. | [사용량 탭](../../web/test/browser/usage.spec.ts), [리뷰](../../AGENTS.md) |
| [rule-62](rule-62.md) | 운영 코드에 테스트 전용 인증·상태 우회를 만들지 않는다. | [리뷰](../../AGENTS.md) |
| [rule-63](rule-63.md) | Hermes core를 고치기 전에 plugin·profile·API 경계를 쓴다. | [리뷰](../../AGENTS.md) |
| [rule-64](rule-64.md) | 새 Hermes 내부 의존은 같은 변경에 계약 테스트로 선언한다. | [Hermes 계약](../../hermes/tests/hermes_contract.py), [리뷰](../../AGENTS.md) |
| [rule-65](rule-65.md) | plugin은 서비스 이름을 모르고 connector만 서비스별 동작을 갖는다. | [서비스 중립](../../test/repo/connector-neutral.test.ts) |
| [rule-66](rule-66.md) | plugin은 전환 배포 동안 이전 Control Plane 호출을 받는다. | [리뷰](../../AGENTS.md) |
| [rule-67](rule-67.md) | 운영값은 설치 묶음과 환경에서 받고 코드에 고정하지 않는다. | [공개 정보](../../scripts/checks/check-public-safe.ts), [리뷰](../../AGENTS.md) |
| [rule-68](rule-68.md) | 동시 변경은 조건부 갱신으로 보호하고 오래된 엔티티를 통째로 덮어쓰지 않는다. | [위임 경합 회귀](../../backend/core/src/test/java/com/bifos/assistant/orchestration/AgentDelegationServiceRaceTest.java), [리뷰](../../AGENTS.md) |
| [rule-69](rule-69.md) | 화면 갱신은 입력 상태와 레이아웃을 불필요하게 다시 만들지 않는다. | [입력 상태 회귀](../../web/test/browser/composer-send-flow.spec.ts), [리뷰](../../AGENTS.md) |
| [rule-70](rule-70.md) | application 직하에는 Spring 빈만 둔다. | [APPLICATION_ROOT_HOLDS_ONLY_BEANS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-71](rule-71.md) | application 아래 하위 패키지는 dto와 port뿐이다. | [APPLICATION_SUBPACKAGES_ARE_DTO_AND_PORT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-72](rule-72.md) | port 패키지에는 인터페이스와 그 예외만 둔다. | [PORT_PACKAGE_HOLDS_ONLY_INTERFACES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-73](rule-73.md) | dto 패키지에는 값만 둔다. | [DTO_PACKAGE_HOLDS_ONLY_VALUES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-74](rule-74.md) | ConfigurationProperties는 config 패키지에 둔다. | [CONFIGURATION_PROPERTIES_IN_CONFIG](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-75](rule-75.md) | application 직하의 클래스는 상한을 넘지 않는다. | [APPLICATION_PACKAGE_SIZE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-76](rule-76.md) | 하위 기능은 같은 기능의 아래 하위 기능만 쓴다. | [SUB_FEATURES_FOLLOW_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-77](rule-77.md) | 하위 기능으로 나눈 기능은 루트에 역할 패키지를 두지 않는다. | [SPLIT_FEATURES_HAVE_NO_ROOT_ROLES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-78](rule-78.md) | 운영 클래스의 단순 이름은 겹치지 않는다. | [SIMPLE_CLASS_NAMES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-79](rule-79.md) | admin은 하위 기능 아래에 application, application.dto, presentation만 둔다. | [ADMIN_PACKAGE_SHAPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-80](rule-80.md) | 기능은 admin을 쓰지 않는다. | [FEATURES_DO_NOT_DEPEND_ON_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-81](rule-81.md) | admin은 기능의 application과 application.dto만 쓴다. | [ADMIN_USES_ONLY_FEATURE_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-82](rule-82.md) | admin의 엔드포인트는 requireAdmin을 부른다. | [ADMIN_ENDPOINTS_REQUIRE_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-83](rule-83.md) | requireAdmin은 admin 안에서만 부른다. | [REQUIRE_ADMIN_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-84](rule-84.md) | 하위 기능과 admin의 경계, dto와 도우미의 소속은 리뷰가 판단한다. | [리뷰](../../AGENTS.md) |
| [rule-85](rule-85.md) | DB 테이블과 컬럼 이름은 lower_snake_case로 쓴다. | [스키마 이름 검사](../../backend/core/src/test/java/com/bifos/assistant/SchemaIdentifiersMysqlTest.java) |
| [rule-86](rule-86.md) | 운영 코드에 필드 주입을 두지 않는다. | [소스 선언 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRules.java) |
| [rule-87](rule-87.md) | 엔티티에 Lombok @Data, @Setter, @EqualsAndHashCode, @ToString을 붙이지 않는다. | [소스 선언 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRules.java) |
| [rule-88](rule-88.md) | runtime은 hermes에 의존하지 않는다. | [RUNTIME_DOES_NOT_KNOW_HERMES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-89](rule-89.md) | hermes 밖은 Hermes의 실행 port와 실행 타입에 의존하지 않는다. | [ONLY_HERMES_USES_HERMES_RUN_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-90](rule-90.md) | acp 밖은 ACP 구현에 의존하지 않는다. | [ONLY_ACP_USES_ACP](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java) |
| [rule-91](rule-91.md) | 지금 동작 문서와 에이전트 지침은 프레임워크와 런타임 버전을 적지 않고 빌드 파일을 가리킨다. | [문서 버전 표기](../../test/repo/doc-versions.test.ts), [리뷰](../../AGENTS.md) |

## 넘긴 번호

합친 번호의 파일은 제목과 `[rule-N](rule-N.md)로 합쳤다.` 한 문장만, 폐지한 번호의 파일은 `폐지했다. <까닭>.` 한 문장만 갖는다.
합친 곳은 위 목록에 있는 번호여야 한다. 넘긴 번호를 다시 넘기지 않는다.
코드 주석과 리뷰의 옛 번호는 이 파일을 거쳐 찾으므로 한꺼번에 고치지 않고, 그 파일을 고칠 때 바꾼다. 루트 `AGENTS.md` 의 리뷰 규칙 표만 지금 번호를 써야 한다.

| 번호 | 넘긴 곳 |
| --- | --- |
| [rule-37](rule-37.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-38](rule-38.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-39](rule-39.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-40](rule-40.md) | [rule-35](rule-35.md)로 합쳤다. |
| [rule-41](rule-41.md) | [rule-35](rule-35.md)로 합쳤다. |

## 정리 계획

사용자 결정(2026-12-10, 2026-12-11)에 따라 91개 규칙을 관심사로 묶고 겹치는 규칙을 폐지해 30개로 줄인다.
묶음은 가장 낮은 번호를 남긴다. 단계가 끝날 때마다 해당 줄을 지우고, 모두 끝나면 이 절을 지운다.
2026-12-11 에 전체 규칙을 다시 읽어 확인했다. 도구로만 지키는 규칙 64개, 도구와 리뷰가 함께 보는 규칙 19개, 리뷰로만 보는 규칙 8개다.

### 묶음

| 남길 번호 | 합칠 번호 | 관심사 |
| --- | --- | --- |
| rule-1 | rule-19 | 시각은 주입한 Clock 에서 얻는다 |
| rule-3 | rule-4 | 최상위 패키지 의존 방향 |
| rule-5 | rule-6, rule-18 | 기능 안 층의 방향과 책임 |
| rule-11 | rule-12, rule-89, rule-90 | 실행 호출은 runtime port 를 거친다 |
| rule-14 | rule-20 | 쓰지 않거나 한곳에서만 쓰는 라이브러리 API |
| rule-15 | rule-25 | 공개 타입은 파일로 나눈다 |
| rule-16 | rule-17 | 테스트 이름과 공유 테스트 기반 |
| rule-21 | rule-22 | 요청 밖 가상 스레드 |
| rule-24 | rule-28, rule-29, rule-74 | 설정 record 의 위치, 검증, 읽는 경로 |
| rule-26 | rule-30, rule-31 | 엔티티와 저장 타입은 `domain.entity`, `domain.type` 에 둔다 |
| rule-32 | rule-33, rule-34, rule-36, rule-86, rule-87 | Lombok 선언과 생성자 주입 |
| rule-35 | (완료) | Checkstyle 표준 검사 |
| rule-42 | rule-44 | 함수와 파일 길이 |
| rule-45 | rule-78 | 기준 파일 |
| rule-46 | rule-67 | 공개 저장소의 운영값 |
| rule-47 | rule-48, rule-49, rule-62 | 권한 경계 |
| rule-50 | rule-51, rule-85 | 스키마와 MySQL |
| rule-52 | rule-53, rule-91 | 문서 언어, 자리, 버전 표기 |
| rule-55 | rule-57 | 브라우저 보안 경계 |
| rule-59 | rule-60 | web 테스트 실행 환경 |
| rule-61 | rule-69 | 화면 갱신이 불필요한 요청과 재생성을 만들지 않는다 |
| rule-63 | rule-64, rule-66 | Hermes 확장 경계와 호환성 |
| rule-70 | rule-71, rule-72, rule-73, rule-75 | application 패키지 모양 |
| rule-76 | rule-77 | 하위 기능 |
| rule-79 | rule-81, rule-82, rule-83, rule-84 | admin 경계 |

묶지 않고 그대로 두는 번호는 rule-43, rule-54, rule-56, rule-65, rule-68 이다.

요약과 다르게 정한 곳은 아래와 같다.

- 감사 요약은 68개를 22개 묶음으로 잡았다. 다시 읽어 50개를 25개 묶음에 합치고 11개를 폐지한다. 남는 번호는 30개다.
- rule-30, rule-31 은 사용자 결정대로 폐지하지 않는다. 엔티티 묶음(rule-26)에 넣고, 엔티티를 `domain.entity` 로 옮기는 작업이 끝나면 검사 범위를 모든 기능으로 넓힌다.
- rule-4 는 rule-3 이 막지 않는다. `shared` 가 층 순서표에 없어 따로 검사하므로 폐지하지 않고 rule-3 에 합친다.
- rule-87 은 엔티티 묶음이 아니라 Lombok 묶음에 둔다. 검사가 Lombok annotation 을 소스에서 읽는 같은 도구이기 때문이다.

### 폐지

| 번호 | 까닭 | 코드 참조 수 |
| --- | --- | --- |
| rule-2 | rule-3 의 순서표가 한 방향이라 순환이 생길 수 없다 | 8 |
| rule-10 | 순서표에서 mcp 가 orchestration 위에 있다 | 6 |
| rule-13 | 순서표에서 people 이 hermes 위에 있다 | 2 |
| rule-80 | 순서표에서 admin 이 맨 위다 | 3 |
| rule-88 | 순서표에서 runtime 이 hermes 아래에 있다 | 4 |
| rule-27 | rule-5 의 층 방향이 domain 에서 위 층으로 가는 의존을 막는다 | 2 |
| rule-7, rule-8, rule-9, rule-23 | 클래스 이름을 고정해 한 번의 패키지 이동만 지켰다. 위치는 rule-70, rule-72, rule-74, rule-79 가, 관리자 확인은 rule-82 가 모든 기능에 같은 규칙으로 지킨다 | 각 2 |
| rule-58 | 패키지 구조와 상관없는 화면 문구 지침이다. web 문서로 옮긴다 | 3 |

코드 참조 수는 `docs/code-rules/` 밖에서 번호를 쓴 줄 수다.
rule-2, 10, 13, 80, 88 을 폐지하는 PR 은 rule-3 의 기준 파일에 얼린 줄이 없는지 먼저 확인한다. 얼린 줄이 있으면 그 간선이 순환을 만들 수 있다.

### 자동화

| 번호 | 지금 | 옮길 도구 |
| --- | --- | --- |
| rule-54 | 리뷰 | 저장소 테스트로 테스트 자원의 `application.yml` 을 막고, ArchUnit 으로 `RestClient.Builder` 를 만드는 곳에 timeout 설정을 요구한다 |
| rule-56 | 토큰 검사와 리뷰 | oxlint 로 화면 코드의 `#` 색과 `bg-white`, `bg-black` 을 막는다 |
| rule-57 | 리뷰 | 저장소 테스트로 Markdown 렌더러의 HTML 허용 설정을 막는다 |
| rule-60 | 리뷰 | oxlint 로 브라우저 테스트의 고정 대기(`waitForTimeout`)를 막는다. 지금 8곳이 있다 |
| rule-62 | 리뷰 | 저장소 테스트로 운영 코드의 테스트 환경 인증 분기를 막는다 |

rule-61 과 rule-63 은 자동화 방법을 찾지 못해 리뷰로 둔다.

### PR 단계

1. 번호 넘김 장치와 이 계획, Checkstyle 묶음(rule-35). 이 PR 이다.
2. rule-3 이 막는 폐지(rule-2, 10, 13, 80, 88)와 rule-27. ArchRule 과 그 테스트를 지운다. rule-27 은 rule-5 의 기준 파일에 domain 줄이 없는지 먼저 확인한다.
3. 클래스 이름을 고정한 폐지(rule-7, 8, 9, 23). 관련 테스트 코드 약 1,600줄을 지운다.
4. rule-58 을 web 문서로 옮기고 폐지한다.
5. backend 구조 묶음(rule-3, 5, 11, 26, 70, 76, 79). ArchRule 의 `/** rule-N: */` 주석을 남길 번호로 바꾼다.
6. backend 코드 모양 묶음(rule-1, 14, 15, 16, 21, 24, 32, 42, 45, 50).
7. 리뷰가 함께 보는 묶음(rule-46, 47, 52, 55, 59, 61, 63). 루트 `AGENTS.md` 의 리뷰 규칙 표를 남길 번호로 바꾼다.
8. 자동화(rule-54, 56, 57, 60, 62). 도구를 더하면 검사 칸에서 `리뷰` 를 줄인다.
9. 엔티티 이동이 끝난 뒤 rule-26 묶음의 검사 범위를 모든 기능으로 넓힌다.

합치는 PR 은 묶음의 검사 링크를 남길 번호의 행으로 모으고, 그 검사 소스가 남길 번호를 참조하게 고친다. 모듈 `AGENTS.md` 의 규칙 표는 넘긴 파일로 이어지므로 그 묶음 PR 에서 함께 맞춘다.
