# rule-16

테스트 문장은 메서드의 DisplayName으로 쓰고, 공유 테스트 기반 밖에서 Spring 컨텍스트를 나누지 않는다.

검사: [TEST_METHODS_HAVE_DISPLAY_NAME](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [TESTS_DO_NOT_SPLIT_CONTEXT](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

보고서는 한국어 문장으로 읽고 코드의 메서드 이름은 동작으로 찾는다. 서로 다른 Spring 컨텍스트가 늘면 검사 시간과 남은 힙이 늘어난다.

- DisplayName은 Test와 ParameterizedTest에 단다. 준비·정리 메서드는 setUp, tearDown 관례를 쓰고 보조 메서드와 클래스에는 달지 않는다. 메서드 이름은 동사로 시작한다.
- `@Tag("mysql")`을 직접 달았거나 상속한 클래스와 그 중첩 클래스는 DB를 직접 만들어 별도 기동하므로 컨텍스트 검사에서 뺀다. `@MysqlIntegrationTest`를 단 검사는 컨텍스트와 DB를 함께 쓰므로 빼지 않는다. 이름에 Mysql만 붙여서는 예외가 되지 않는다.
