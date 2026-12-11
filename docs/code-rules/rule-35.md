# rule-35

Java 코드는 Checkstyle 표준 검사가 정한 import, 예외 표시, 표현, 이름, 중괄호 모양을 따른다.

검사: [UnusedImports](../../backend/config/checkstyle/checkstyle.xml), [AvoidStarImport](../../backend/config/checkstyle/checkstyle.xml), [RedundantImport](../../backend/config/checkstyle/checkstyle.xml), [IllegalImport](../../backend/config/checkstyle/checkstyle.xml), [fullyQualifiedName](../../backend/config/checkstyle/checkstyle.xml), [EmptyCatchBlock](../../backend/config/checkstyle/checkstyle.xml), [EmptyStatement](../../backend/config/checkstyle/checkstyle.xml), [EqualsHashCode](../../backend/config/checkstyle/checkstyle.xml), [StringLiteralEquality](../../backend/config/checkstyle/checkstyle.xml), [FallThrough](../../backend/config/checkstyle/checkstyle.xml), [MissingOverride](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanExpression](../../backend/config/checkstyle/checkstyle.xml), [SimplifyBooleanReturn](../../backend/config/checkstyle/checkstyle.xml), [ModifierOrder](../../backend/config/checkstyle/checkstyle.xml), [UpperEll](../../backend/config/checkstyle/checkstyle.xml), [ArrayTypeStyle](../../backend/config/checkstyle/checkstyle.xml), [PackageName](../../backend/config/checkstyle/checkstyle.xml), [TypeName](../../backend/config/checkstyle/checkstyle.xml), [MethodName](../../backend/config/checkstyle/checkstyle.xml), [MemberName](../../backend/config/checkstyle/checkstyle.xml), [ParameterName](../../backend/config/checkstyle/checkstyle.xml), [LocalVariableName](../../backend/config/checkstyle/checkstyle.xml), [LocalFinalVariableName](../../backend/config/checkstyle/checkstyle.xml), [StaticVariableName](../../backend/config/checkstyle/checkstyle.xml), [LambdaParameterName](../../backend/config/checkstyle/checkstyle.xml), [RecordComponentName](../../backend/config/checkstyle/checkstyle.xml), [ClassTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [MethodTypeParameterName](../../backend/config/checkstyle/checkstyle.xml), [ConstantName](../../backend/config/checkstyle/checkstyle.xml), [EmptyLineSeparator](../../backend/config/checkstyle/checkstyle.xml), [OneStatementPerLine](../../backend/config/checkstyle/checkstyle.xml), [LeftCurly](../../backend/config/checkstyle/checkstyle.xml), [RightCurly](../../backend/config/checkstyle/checkstyle.xml), [NeedBraces](../../backend/config/checkstyle/checkstyle.xml)

## 까닭

실제 의존을 import 줄에서 바로 확인하고, 이름만 보고 타입과 메서드, 상수를 구별하게 한다.
컴파일을 통과해도 결함으로 이어지는 표현을 일찍 발견하고, 뜻이 같은 표현의 불필요한 차이를 줄인다.
예외를 삼키는 자리는 의도한 것인지 코드에서 보이게 한다.
포맷과 검사기가 서로 다른 모양을 요구하지 않게 한다.

## 예외와 검토 범위

구체적인 token, 패턴, 조건은 Checkstyle 설정이 갖고 문서에 복제하지 않는다.
같은 단순 이름의 타입을 함께 쓰는 줄에만 전체 이름 허용 주석과 까닭을 단다. import 와 package 선언, 문자열은 전체 이름 검사에서 뺀다.
삼키는 예외의 `ignored`, `expected` 이름은 표기 계약일 뿐이다. 삼켜도 되는 실패인지는 리뷰에서 확인한다.
자동으로 단순화할 수 있어도 평가 순서와 부작용이 바뀌지 않는지 확인한다.
`log` 는 Slf4j 가 만드는 이름이므로 ConstantName 에서 허용한다.
한 줄 람다는 LeftCurly 에서 제외하고, 닫는 중괄호와 제어문의 설정은 formatter 와 맞춘 것이다.

## 이 저장소의 사례

[checkstyle.xml](../../backend/config/checkstyle/checkstyle.xml)에서 확인한다.
EmptyCatchBlock 은 예외 변수 이름으로 의도적인 무시를 표시하게 하고, ConstantName 은 Lombok 이 만드는 `log` 이름을 따로 허용한다.
[ArchitectureRules.java](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)는 이름이 같은 Spring 과 Jakarta Transactional 을 함께 써 전체 이름 허용 주석을 단다.
