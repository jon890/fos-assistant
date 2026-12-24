# rule-24

설정은 prefix마다 한 타입으로 config 패키지에 두고 Validated를 달며, 실행 중 바뀌는 값은 LiveProperties로 읽는다.

검사: [CONFIGURATION_PROPERTIES_ARE_VALIDATED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PROPERTIES_IN_CONFIG](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIG_HOLDS_ONLY_CONFIGURATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PREFIXES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

설정의 소유자와 읽는 쪽을 한 곳에서 찾고, 잘못된 설정을 기동 때 발견하며, 오래된 설정 참조 때문에 실행 중 변경이 무시되지 않게 한다.

- config에는 `@ConfigurationProperties` 타입과 `@Configuration` 클래스, 그 안에 중첩한 값만 둔다. 중첩 타입도 빈이나 엔티티면 위반이다. `@Configuration` 클래스가 config 밖에 있는 것은 판정하지 않고, 위치와 역할 검사는 shared를 보지 않는다.
- prefix는 적힌 값이 똑같을 때만 겹친 것으로 본다. 아래 단계의 prefix와 `@Bean` 메서드의 선언은 보지 않고, shared는 본다. `assistant.browser`를 두 타입이 함께 쓰는 것은 운영 설정의 이름을 유지하려고 정한 예외다. 다른 타입이 더해지면 위반이다.
- 실행 중 설정 record와 Hermes timeout은 `current()`로 읽는다. LivePropertiesConfig, 기동 때 설정을 견주는 RunTimeoutCheck, 한 번 읽는 Hermes HTTP 클라이언트 두 타입만 예외이고 정확한 목록은 검사 코드가 갖는다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
