# rule-82

관리자 경로는 admin에서만 선언하고 admin의 엔드포인트는 requireAdmin을 부른다.

검사: [ADMIN_ENDPOINTS_REQUIRE_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_PATHS_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

## 까닭

관리자 API가 일반 사용자 권한으로 실행되지 않게 한다.
호출 검사는 admin의 presentation만 보므로, 관리자 경로를 다른 패키지에서 선언하면 확인이 빠져도 드러나지 않는다.

## 예외와 검토 범위

`/api/v1/admin`과 그 아래 경로는 admin의 presentation에서만 선언한다. 클래스와 메서드에 나눠 적은 경로는 합쳐서 본다.
다른 이름의 경로로 관리자 기능을 여는 것은 이 규칙이 알지 못한다. 경로는 계약과 비교하는 `ContractPathsTest`가 본다.
호출 검사는 admin의 presentation에서 `@RequestMapping` 계열이 붙은 메서드가 대상이다. 같은 클래스의 도우미를 거쳐 부르는 것도 인정한다.
첫 줄에서 부르는지는 보지 않고 호출이 있는지만 본다. 서비스의 권한 확인을 생략해도 된다는 뜻은 아니다.

## 이 저장소의 사례

[PackageLayoutRulesTest.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRulesTest.java)에서 확인한다.
PackageLayoutRulesTest의 fixture가 직접 호출과 도우미를 거친 호출은 통과시키고 호출이 없는 메서드와 admin 밖의 관리자 경로를 거절하는 것을 보인다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
