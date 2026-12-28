# rule-32

생성자와 접근자, 로거는 정한 Lombok 선언으로 만들고, 필드 주입과 엔티티의 자동 변경·동등성 메서드를 두지 않는다.

검사: [emptyConstructor](../../backend/config/checkstyle/checkstyle.xml), [entityHandwrittenAccessor](../../backend/config/checkstyle/checkstyle.xml), [requiredArgsConstructor](../../backend/config/checkstyle/checkstyle.xml), [lombokLogger](../../backend/config/checkstyle/checkstyle.xml), [소스 선언 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRules.java), [리뷰](../../docs/code-review.md)

## 까닭

같은 뜻의 생성자, 접근자, 로거를 손으로 반복하지 않고 선언만 보고 의도를 읽게 한다.
생성자에 필요한 의존성이 드러나면 불완전한 객체를 만들기 어렵고 Spring 없이도 테스트할 수 있다.
엔티티의 상태 변경은 뜻이 드러나는 메서드를 거친다. 자동으로 만든 동등성·문자열 메서드는 지연 로딩과 양방향 참조를 건드릴 수 있다.

## 예외와 검토 범위

- **빈 private, protected 생성자**는 `NoArgsConstructor`로 만든다. 앞은 utility, 뒤는 JPA 엔티티의 기본 생성자다. 인자가 있거나 초기화 동작이 있는 생성자는 다르다.
- **엔티티 접근자**는 Getter와 fluent Accessors로 통일한다. 모든 칸을 내면 클래스 위에 한 번만 붙이고, 감출 칸이 있을 때만 필드마다 붙인다. 필드를 그대로 돌려주는 단순 getter가 대상이고 계산 메서드는 구별한다.
- **단순한 생성자 주입**은 `RequiredArgsConstructor`를 쓴다. warning은 실패가 아니며 생성자를 무조건 지우지 않는다.
- **로거**는 Slf4j로 선언한다. 테스트가 로그를 붙잡으려고 LoggerFactory에서 cast로 조회하는 것은 허용한다.
- **필드 주입**은 운영 Java 소스의 필드에 붙은 Spring `@Autowired`·`@Value`와 Jakarta·javax `@Inject`를 금지한다. 생성자와 메서드, 파라미터의 annotation과 테스트 코드는 범위 밖이다.
- **엔티티의 Lombok**은 Jakarta `@Entity` 타입과 그 필드에 붙은 `@Data`, `@Setter`, `@EqualsAndHashCode`, `@ToString`을 금지한다. `@Getter`·`@RequiredArgsConstructor`·보호 기본 생성자는 허용하며 일반 DTO는 범위 밖이다.

필드 주입과 엔티티의 Lombok 검사는 기준 파일 없이 모든 대상에 적용한다. Lombok이 소스 처리 중 annotation을 지울 수 있으므로 바이트코드 대신 소스 AST를 읽는다.

## 이 저장소의 사례

[Sha256.java](../../backend/shared/src/main/java/com/bifos/assistant/shared/util/Sha256.java)는 NoArgsConstructor로 인스턴스 생성을 닫는 utility다.
[InstallationSetting.java](../../backend/user/src/main/java/com/bifos/assistant/user/domain/entity/InstallationSetting.java)는 필드 접근자를 Getter와 fluent Accessors로 제공한다.
[HttpHermesRunsClient.java](../../backend/core/src/main/java/com/bifos/assistant/hermes/infra/client/HttpHermesRunsClient.java)처럼 클라이언트를 구성하는 생성자는 계산 없는 단순 주입과 구별한다.
[SourceCodeRulesTest.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/SourceCodeRulesTest.java)의 fixture가 필드 주입과 엔티티의 금지 annotation을 거절하고, 생성자·파라미터·메서드 주입과 엔티티의 Getter·생성자를 허용한다.

## 리뷰가 보는 것

checkstyle 은 단순 주입 생성자를 경고로 알릴 뿐 계산이 있는지는 모른다.
리뷰는 생성자에 계산, HTTP 클라이언트 구성, 테스트 전용 용도가 있어 `RequiredArgsConstructor` 로 바꾸면 안 되는 경우를 가려 본다.
