# rule-5

기능 안의 층은 허용된 방향으로만 의존하고, domain은 웹 타입을 쓰지 않으며, 트랜잭션 경계는 application에 둔다.

검사: [LAYER_DIRECTION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [DOMAIN_DOES_NOT_DEPEND_ON_WEB](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [TRANSACTIONAL_ONLY_IN_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

컨트롤러가 저장소를 바로 부르면 서비스의 권한 확인과 트랜잭션 경계를 건너뛴다. 트랜잭션 경계는 유스케이스를 아는 층이 정하고, 도메인 정책은 HTTP와 Servlet의 수명에서 분리한다.

- 층은 presentation, application의 빈, application.port, application.dto, infra, domain, config 일곱이다. 쓸 수 있는 방향의 표는 [code-architecture.md](../../backend/docs/code-architecture.md)가, 결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가 갖는다.
- infra는 port와 dto를 쓸 수 있고 application의 빈은 쓰지 않는다. 막힌 의존은 application.port에 인터페이스를 두고 구현을 infra에 두어 끊는다.
- 기능 사이 조인까지 금지하는 규칙은 아니다.
- Transactional은 Spring과 Jakarta의 것을 모두 검사한다.
