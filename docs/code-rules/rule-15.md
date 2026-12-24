# rule-15

컨트롤러 안에 record를 두지 않고, 서비스와 infra의 중첩 구현 타입은 private으로 둔다.

검사: [CONTROLLERS_HAVE_NO_NESTED_RECORDS](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [SERVICES_DO_NOT_EXPOSE_NESTED_TYPES](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

HTTP 데이터나 서비스가 돌려주는 값을 쓰려고 컨트롤러나 서비스 자체를 import하지 않게 한다. 밖에서 쓰는 타입은 파일로 분리한다.

- presentation 패키지의 요청과 응답은 `*Dtos.java` 하나에 모은다. 패키지당 하나인지는 리뷰로 확인한다.
- `ModelPrice.ContextTier`처럼 바깥 타입 밖에서 쓰지 않는 값은 안에 둘 수 있다. 익명·지역 클래스는 자동 검사 대상이 아니다.
