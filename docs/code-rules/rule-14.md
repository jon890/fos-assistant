# rule-14

Jackson 2 core와 databind를 쓰지 않고, MessageDigest는 Sha256에서만 만든다.

검사: [NO_JACKSON_2_DATABIND](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java), [MESSAGE_DIGEST_ONLY_IN_SHA256](../../backend/app/src/test/java/com/bifos/assistant/architecture/ArchitectureRules.java)

Spring Boot가 쓰는 Jackson 3과 Jackson 2를 섞지 않고, 해시의 알고리즘과 오류 처리를 한 곳에 모은다.
`com.fasterxml.jackson.annotation`은 Jackson 3에서도 쓰므로 허용한다.
