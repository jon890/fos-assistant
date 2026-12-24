# rule-26

엔티티와 영속 ID는 소유 기능의 domain.entity에, 저장 enum은 domain.type에 둔다.

검사: [ENUMERATED_FIELDS_USE_DOMAIN_TYPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ENTITIES_IN_OWNED_ENTITY_PACKAGE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [EMBEDDED_IDS_WITH_ENTITIES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

저장 타입을 정책과 분리해 기능이 소유한 위치에서 찾고, 저장되는 값을 바꿀 때 마이그레이션을 함께 판단하게 한다.

- domain.entity의 강제 범위는 지금 crypto와 memory다. 소유 목록의 누락·중복도 검사한다. 다른 기능의 기존 엔티티까지 옮겼다고 해석하지 않는다.
- 영속 ID는 EmbeddedId의 필드와 getter, IdClass의 실제 타입으로 확인한다. 참조되지 않은 Embeddable은 영속 ID가 아니다. entity에는 다른 역할을 섞지 않고 private 비영속 구현 값만 허용한다.
- 비저장 enum은 application.dto에, ErrorCode는 shared.error에 둔다. 이 두 조건은 리뷰로 확인한다.

책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)에서 이어 읽는다.
