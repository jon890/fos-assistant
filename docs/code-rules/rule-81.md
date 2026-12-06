# rule-81

admin은 기능의 application과 application.dto만 쓴다.

검사: [ADMIN_USES_ONLY_FEATURE_APPLICATION](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

## 까닭

admin이 기능의 저장소와 엔티티와 컨트롤러 응답을 직접 쓰면 기능을 바꿀 때 admin이 함께 깨진다. 기능의 application이 내놓는 값만 쓴다.

## 예외와 검토 범위

기능의 `domain.type`은 허용한다. `shared`와 admin 안의 의존은 보지 않는다.
이 규칙에 얼린 줄은 없다.

## 이 저장소의 사례

[PackageLayoutRulesTest.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/PackageLayoutRulesTest.java)에서 확인한다.
PackageLayoutRulesTest의 fixture가 application과 dto와 domain.type은 통과시키고 infra와 domain과 presentation은 거절하는 것을 보인다.

결정과 근거는 [ADR-20261015 / package-layout](../../backend/docs/adr/ADR-20261015-package-layout.md)가, 책임과 실행 절차는 [code-architecture.md](../../backend/docs/code-architecture.md)가 갖는다.
