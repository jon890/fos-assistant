# rule-74

설정은 prefix마다 한 타입으로 config 패키지에 두고, config에는 설정과 Configuration만 둔다.

검사: [CONFIGURATION_PROPERTIES_IN_CONFIG](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIG_HOLDS_ONLY_CONFIGURATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [CONFIGURATION_PREFIXES_ARE_UNIQUE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

## 까닭

설정 값이 application이나 infra에 흩어지면 설정의 소유자와 읽는 쪽을 찾기 어렵다.
config에 빈이나 엔티티가 섞이거나 한 prefix를 여러 타입이 읽으면 어느 값이 어디에 쓰이는지 한 곳에서 볼 수 없다.

## 예외와 검토 범위

shared 패키지는 보지 않는다. 마지막 패키지 이름이 config가 아니면 위반이다.
config에는 `@ConfigurationProperties` 타입과 `@Configuration` 클래스, 그 안에 중첩한 값만 둔다. 중첩 타입도 빈이나 엔티티면 위반이다.
`@Configuration` 클래스가 config 밖에 있는 것은 판정하지 않는다.
prefix는 `prefix`와 `value` 가운데 적힌 값이 똑같을 때만 겹친 것으로 본다. 아래 단계의 prefix와 `@Bean` 메서드의 선언은 보지 않는다. 이 검사는 shared도 본다.
`assistant.browser`는 `BrowserProperties`와 `SavedLoginProperties`가 함께 쓴다. 운영 설정의 이름을 유지하려고 정한 예외이고, 다른 타입이 더해지면 위반이다.

## 이 저장소의 사례

[PackageLayoutRulesTest.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRulesTest.java)에서 확인한다.
PackageLayoutRulesTest의 fixture가 config 안의 설정은 통과시키고, 밖의 설정과 config 안의 다른 역할, 겹친 prefix는 거절하는 것을 보인다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
