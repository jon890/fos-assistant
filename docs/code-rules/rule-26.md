# rule-26

엔티티와 영속 ID는 소유 기능의 domain.entity에, 저장 enum은 domain.type에 두고, JSON 칸은 글자가 아닌 타입으로 두며, 저장소와 projection은 infra의 하위 패키지로 나누고 infra의 패키지는 상한을 넘지 않는다.

검사: [ENUMERATED_FIELDS_USE_DOMAIN_TYPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ENTITIES_IN_OWNED_ENTITY_PACKAGE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [EMBEDDED_IDS_WITH_ENTITIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [REPOSITORIES_IN_INFRA_REPOSITORY](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [PROJECTIONS_IN_INFRA_PROJECTION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [INFRA_PACKAGE_SIZE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [엔티티 JSON 칸 검사](../../backend/app/src/test/java/com/bifos/assistant/architecture/EntityJsonColumnTest.java)

저장 타입을 정책과 분리해 기능이 소유한 위치에서 찾고, 저장되는 값을 바꿀 때 마이그레이션을 함께 판단하게 한다.

- domain.entity의 강제 범위는 [ArchitectureRules](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)의 `OWNED_PERSISTENT_TYPES`에 적은 기능이다. 소유 목록의 누락·중복도 검사한다. 목록에 없는 기능의 기존 엔티티까지 옮겼다고 해석하지 않는다. 남은 기능은 [정리 계획](INDEX.md#정리-계획)이 갖는다.
- 영속 ID는 EmbeddedId의 필드와 getter, IdClass의 실제 타입으로 확인한다. 참조되지 않은 Embeddable은 영속 ID가 아니다. entity에는 다른 역할을 섞지 않고 private 비영속 구현 값만 허용한다.
- JSON 칸은 Hibernate 의 JSON 매핑(`@JdbcTypeCode(SqlTypes.JSON)`)과 record, enum, 목록을 쓴다. 직접 만든 변환기는 JSON 이 아닌 글이나 까닭을 적은 예외에만 둔다.
- 변환기와 그 까닭의 목록은 검사 코드가 갖는다. 목록에 없는 `AttributeConverter`가 생기면 검사가 실패한다.
- JSON 매핑이 읽지 못하는 글이 든 줄은 줄 전체를 읽지 못한다. 저장 모양을 바꾸면 마이그레이션이 저장된 글도 바꾼다. 모르는 칸을 넘기는 record 에는 `@JsonIgnoreProperties(ignoreUnknown = true)`를 붙인다.
- MySQL 은 JSON 매핑으로 쓴 글에 빈칸을 넣고 칸 순서를 바꾼다. 글자 그대로 대조하는 칸에는 쓰지 않는다.
- 해시로 대조하는 승인 본문이나 줄의 종류마다 모양이 다른 칸은 원문을 쥐는 값 타입과 변환기로 둔다. 변환기는 암호문을 풀지 않는다.
- 아직 글자로 남은 칸과 까닭은 검사 코드의 예외 목록이 갖는다. 이름과 칸 타입에 JSON이 드러나지 않는 칸은 검사가 찾지 못해 리뷰로 확인한다.
- 비저장 enum은 application.dto에, ErrorCode는 shared.error에 둔다. 이 두 조건은 리뷰로 확인한다.

저장소, 쿼리 결과, 외부 호출이 한 폴더에 섞이면 파일이 늘어도 나눌 때를 알지 못한다. 자리를 고정하고, 무엇을 어디로 옮길지는 검사의 실패 메시지가 알린다.

| 패키지 | 두는 것 |
| --- | --- |
| `infra.repository` | Spring Data 저장소, `@Repository` 클래스, 저장소가 이어받는 infra 의 쿼리 인터페이스와 그 구현 |
| `infra.projection` | 쿼리 결과를 받는 인터페이스와 record |
| `infra.client` | 외부 호출 클라이언트와 그 인터페이스, 호출의 응답 값 |
| `infra` 직하 | 변환기와 그 밖의 어댑터 |

- **projection**: 저장소의 메서드가 돌려주는 타입으로 찾는다. `domain` 의 값이나 `application.dto` 를 쿼리가 바로 만들면 그 타입은 원래 층에 두고 검사하지 않는다.
- **client**: 외부 호출인지는 타입으로 판정할 수 없어 자리를 검사하지 않는다.
- **크기**: `infra` 와 그 하위 패키지마다 최상위 타입을 따로 센다. 상한은 application 과 같은 30개다. 넘은 패키지는 클래스마다 한 줄로 알려, 기준 파일에 든 패키지에 파일이 더 늘어도 실패한다.
- 옮기지 않은 파일은 기준 파일이 갖고, 옮길 때마다 같은 커밋에서 줄인다.
- package-private 타입은 옮긴 뒤 다른 패키지에서 꼭 써야 하는 것만 public 으로 연다.

책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)에서 이어 읽는다.
