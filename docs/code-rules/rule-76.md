# rule-76

하위 기능은 같은 기능의 아래 하위 기능만 쓰고, 나눈 기능은 루트에 역할 패키지를 두지 않는다.

검사: [SUB_FEATURES_FOLLOW_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SPLIT_FEATURES_HAVE_NO_ROOT_ROLES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

하위 기능 사이의 의존이 한 방향이어야 하나씩 떼어 읽을 수 있다. 루트에 application이 남으면 어느 클래스가 어느 하위 기능인지 다시 흐려진다.

- 대상 기능과 순서는 [SubFeatureOrder.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/SubFeatureOrder.java)가 아래에서 위로 적어 갖는다. 목록에 없는 하위 기능 패키지도 위반이다.
- 거꾸로 써야 하면 아래 하위 기능의 port에 인터페이스를 두고 위에서 구현한다. 이동이 끝난 뒤에도 남는 줄은 기준 파일에서 줄여 간다.
- 어느 하위 기능에 둘지는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)의 하위 기능 표를 따르고, 경계가 업무에 맞는지는 리뷰가 본다([rule-79](rule-79.md)).

책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
