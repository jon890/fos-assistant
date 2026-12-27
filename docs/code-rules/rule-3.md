# rule-3

최상위 패키지는 정해진 층 순서의 아래쪽만 쓰고, shared는 다른 기능에, user는 shared 밖의 기능에 의존하지 않는다.

검사: [TOP_LEVEL_PACKAGES_FOLLOW_LAYER_ORDER](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SHARED_DOES_NOT_DEPEND_ON_DOMAINS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [USER_USES_ONLY_SHARED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [USER_MODULE_USES_ONLY_USER_AND_SHARED](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

패키지를 늘릴 때 호출 방향이 뒤집히거나 기반 코드가 특정 기능을 끌어들이는 것을 막는다.

- 정확한 순서와 미등록 패키지 판정은 [TopLevelPackageOrder.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/TopLevelPackageOrder.java)가, 순서의 까닭은 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
- 순서가 한 방향이라 최상위 패키지 사이에 순환이 생기지 않는다. admin은 맨 위라서 어느 패키지도 admin을 쓰지 못한다.
- user는 거의 모든 기능이 부르는 맨 아래 기능이라 기준 파일 없이 따로도 검사한다. 위 기능의 일은 user.application.port에 port를 두고 그 기능이 구현한다.
- user 모듈에 두면서 패키지 이름은 user 가 아닌 클래스도 같은 경계다. `USER_MODULE_USES_ONLY_USER_AND_SHARED` 가 클래스 파일 위치로 고른다. 같은 모듈 안의 클래스는 서로 부를 수 있다.
- shared는 층 순서표에 없어 따로 검사한다. 기준 파일은 예외 허용 목록이 아니다. 처리 방법은 [rule-45](rule-45.md)를 따른다.
