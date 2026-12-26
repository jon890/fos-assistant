# rule-70

application은 밖에서 부르는 service, 안에서만 쓰는 support, 값을 두는 dto, 인터페이스를 두는 port로 나누고 직하에 새 타입을 두지 않으며, service와 support를 더한 수는 상한을 넘지 않는다.

검사: [APPLICATION_ROOT_HOLDS_ONLY_BEANS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [APPLICATION_ROOT_TAKES_NO_NEW_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SUPPORT_STAYS_IN_ITS_SUB_FEATURE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [APPLICATION_SUBPACKAGES_ARE_KNOWN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [INFRA_SUBPACKAGES_ARE_KNOWN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [PORT_PACKAGE_HOLDS_ONLY_INTERFACES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [DTO_PACKAGE_HOLDS_ONLY_VALUES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [APPLICATION_PACKAGE_SIZE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [MCP_ROOT_LAYERS_TAKE_NO_NEW_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [MCP_TOOL_BEANS_PASS_NO_MAPS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

서비스와 값과 인터페이스가 한 패키지에 섞이면 어느 클래스가 서비스의 일을 하는지 이름으로만 찾아야 한다. 자리의 이름을 고정하면 모든 기능에서 같은 곳을 본다. 무엇을 어디로 옮길지는 검사의 실패 메시지가 알린다.

- **service**: 하위 기능 밖에서 시작하는 빈을 둔다. 컨트롤러나 다른 패키지가 부르는 서비스, 다른 기능의 port를 구현한 빈, 스케줄러와 사건 리스너다.
- **support**: 같은 하위 기능의 application만 쓴다. public 도우미 클래스도 둘 수 있고, 인터페이스와 record, enum은 port와 dto로 간다. 다른 하위 기능이 불러야 하면 service로 옮긴다.
- **직하**: 비워 가는 자리다. 지금 있는 타입의 이름은 `backend/app/config/archunit/application-root.txt`가 갖고, 옮기면 같은 커밋에서 그 줄을 지운다. 지운 타입의 줄은 남아도 실패하지 않는다. `admin`은 보지 않는다.
- **직하와 service의 타입**: package-private 클래스와 중첩 타입은 보지 않는다. 빈이 소유한 package-private 도우미는 허용한다. `@ConfigurationProperties` 타입은 [rule-24](rule-24.md)가 맡는다. 정책이나 값 함수인 public 클래스는 domain으로 옮기는 것이 원칙이고, 남은 줄은 기준 파일에서 줄여 간다.
- **하위 패키지**: application 아래 네 이름과 infra 아래 `repository`, `projection`, `client`만 쓰고, 그 아래 더 깊은 패키지도 허용하지 않는다. infra의 세 폴더는 같은 종류가 둘 이상일 때 만든다.
- **port**: 최상위 타입이 인터페이스이거나 Throwable의 하위 클래스인지만 본다. infra가 구현하는 인터페이스와 위 기능의 application이 구현하는 인터페이스를 함께 둔다.
- **dto**: Spring 빈, 엔티티, sealed가 아닌 인터페이스를 거절한다. sealed 인터페이스는 값의 합 타입이라 허용한다. 타입이 정말 서비스의 입출력인지는 리뷰가 본다([rule-79](rule-79.md)).
- **`mcp`**: `mcp` 바로 아래의 층 패키지는 비워 간다. 새 타입은 `mcp.server`, `mcp.registry`, `mcp.tool.<주제>` 에 둔다. 남은 파일은 기준 파일이 갖고, 옮길 때마다 줄인다. 도구 bean(`@McpToolBean`)의 메서드는 `Map` 을 주고받지 않고 입력과 결과를 record 와 enum 으로 만든다.
- **크기**: 상한은 30개이며 직하와 service, support의 최상위 타입을 더해 센다. 패키지 하나가 15개를 넘으면 [package-size.ts](../../scripts/checks/package-size.ts)가 CI 요약에 알리고 실패시키지는 않는다. 그때 하위 기능으로 나눈다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
