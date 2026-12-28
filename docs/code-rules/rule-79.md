# rule-79

admin은 기능의 application만 부르는 얇은 층으로 두고, 관리자 경로와 requireAdmin은 admin에만 둔다.

검사: [ADMIN_PACKAGE_SHAPE](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_USES_ONLY_FEATURE_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_ENDPOINTS_REQUIRE_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [ADMIN_PATHS_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [REQUIRE_ADMIN_ONLY_IN_ADMIN](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [리뷰](../../docs/code-review.md)

## 까닭

admin이 엔티티와 저장소와 설정을 갖거나 기능의 안쪽을 직접 쓰면 기능과 다름없어 따로 뗄 수 없고, 기능을 바꿀 때 함께 깨진다.
관리자 API가 일반 사용자 권한으로 실행되지 않게 한다. 호출 검사는 admin의 presentation만 보므로, 관리자 경로를 다른 패키지에서 선언하면 확인이 빠져도 드러나지 않는다.
관리자 전용 API가 사용자 기능 안에 섞이면 어느 엔드포인트가 관리자 전용인지 admin을 훑어서는 알 수 없다.
패키지 배치 규칙은 위치와 방향만 판정한다. 경계가 업무에 맞는지는 클래스의 일을 읽어야 안다.

## 예외와 검토 범위

- **모양**: 허용하는 패키지는 `admin.<하위 기능>.application`, `application.dto`, `presentation`이다. 하위 기능 이름의 목록은 ADR이 갖고 이 규칙은 이름을 고정하지 않는다.
- **의존**: 기능의 application과 application.dto만 쓴다. 기능의 `domain.type`은 허용한다. `shared`와 admin 안의 의존은 보지 않는다. 얼린 줄은 없다.
- **경로**: `/api/v1/admin`과 그 아래 경로는 admin의 presentation에서만 선언한다. 클래스와 메서드에 나눠 적은 경로는 합쳐서 본다. 다른 이름의 경로로 관리자 기능을 여는 것은 이 규칙이 알지 못한다. 경로는 계약과 비교하는 `ContractPathsTest`가 본다.
- **호출 확인**: admin의 presentation에서 `@RequestMapping` 계열이 붙은 메서드는 requireAdmin을 부른다. 같은 클래스의 도우미를 거쳐 부르는 것도 인정한다. 첫 줄에서 부르는지는 보지 않고 호출이 있는지만 본다. 서비스의 권한 확인을 생략해도 된다는 뜻은 아니다.
- **호출 자리**: `CurrentUserProvider.requireAdmin`은 admin과 `shared.auth` 안에서만 부른다. 사용자 기능 안에서 권한에 따라 범위만 다르면 `CurrentUser`의 역할로 판정한다. 서비스가 요청자의 역할을 다시 확인하는 방어적 도우미는 이 호출을 쓰지 않으므로 대상이 아니다.

## 이 저장소의 사례

[PackageLayoutRulesTest.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRulesTest.java)의 fixture가 허용하는 패키지와 의존, 호출을 통과시키고 위반을 거절하는 것을 보인다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다. ADR의 admin 절이 관리자 전용과 권한 범위만 다른 경우를 가르는 기준을 갖는다.

## 리뷰가 보는 것

하위 기능과 admin의 경계, dto와 도우미의 소속은 리뷰가 판단한다. 보는 것은 넷이다.

- 하위 기능을 나누는 경계가 업무에 맞는지, 새 하위 기능의 이름이 적절한지 본다.
- 한 서비스의 일이 관리자 전용인지, 권한에 따라 보이는 범위만 다른 것인지 본다. 앞의 것은 admin에, 뒤의 것은 기능에 둔다.
- dto의 타입이 정말 서비스의 입출력인지 본다.
- package-private 도우미가 빈 하나나 같은 패키지의 빈들에 딸려 있는지 본다.
