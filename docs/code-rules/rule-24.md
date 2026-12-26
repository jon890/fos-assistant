# rule-24

설정은 prefix마다 한 타입으로 config 패키지에 두고 Validated를 달며, 기본값은 application.yml 한 곳에만 적고, 실행 중 바뀌는 값은 LiveProperties로 읽는다.

검사: [CONFIGURATION_PROPERTIES_ARE_VALIDATED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [LIVE_SETTINGS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [HERMES_TIMEOUTS_ONLY_THROUGH_LIVE_PROPERTIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PROPERTIES_IN_CONFIG](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIG_HOLDS_ONLY_CONFIGURATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PREFIXES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [설정 기본값 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/SettingDefaultRules.java)

설정의 소유자와 읽는 쪽을 한 곳에서 찾고, 잘못된 설정을 기동 때 발견하며, 오래된 설정 참조 때문에 실행 중 변경이 무시되지 않게 한다.

- config에는 `@ConfigurationProperties` 타입과 `@Configuration` 클래스, 그 안에 중첩한 값만 둔다. 중첩 타입도 빈이나 엔티티면 위반이다. `@Configuration` 클래스가 config 밖에 있는 것은 판정하지 않고, 위치와 역할 검사는 shared를 보지 않는다.
- prefix는 적힌 값이 똑같을 때만 겹친 것으로 본다. 아래 단계의 prefix와 `@Bean` 메서드의 선언은 보지 않고, shared는 본다. `assistant.browser`를 두 타입이 함께 쓰는 것은 운영 설정의 이름을 유지하려고 정한 예외다. 다른 타입이 더해지면 위반이다.
- 기본값이 yml과 코드에 함께 있으면 어느 값이 쓰이는지 두 곳을 견줘야 하고, 빠지거나 틀린 값이 조용히 바뀐다. 코드는 검사만 한다. 비면 기능이 꺼지는 칸도 yml에 빈 값으로 드러내고 뜻을 주석으로 적는다.
  - 설정 타입의 `@DefaultValue`, 생성자와 static 메서드가 넣는 값, `@Value("${이름:기본값}")`이 위반이다. 앞뒤 공백 지우기, 칸 사이의 조건, 빈 글을 `null`로 바꾸기는 허용한다.
  - 빠진 맵을 `Map.of()`로 받는 것은 예외다. YAML의 빈 맵은 값으로 남지 않는다.
  - 값이 아니라 늘 지키는 조건으로 칸을 채우는 것(기본 도구의 셸 계열)은 기본값으로 보지 않는다.
  - 아직 옮기지 않은 타입과 남은 수는 `SettingDefaultRulesTest`의 목록이 갖는다. 옮기면 줄이고 늘리지 않는다. `@Scheduled`의 자리표시자는 보지 않는다.
- 값을 설정에 둘지 코드에 둘지는 바꿀 사람과 바꿨을 때의 결과로 나눈다. 검사가 가리지 못해 리뷰가 본다.
  - 운영하며 바꿀 수 있는 대기 시간, 상한, 보관 기간은 설정에 둔다. 다른 값보다 짧아야 하는 것 같은 조건은 설정 타입이 기동할 때 검사한다.
  - 아래는 이름 있는 상수로 코드에 둔다.
    - 규격이나 바깥 서비스가 정한 값
    - 다른 코드와 맞물려 혼자 바꾸면 틀리는 값
    - 사용자가 정한 제품 규칙과 안전 한도
- 실행 중 설정 record와 Hermes timeout은 `current()`로 읽는다. LivePropertiesConfig와 quality 모듈의 QualityLivePropertiesConfig, 기동 때 설정을 견주는 RunTimeoutCheck, 한 번 읽는 Hermes HTTP 클라이언트 두 타입만 예외이고 정확한 목록은 검사 코드가 갖는다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
