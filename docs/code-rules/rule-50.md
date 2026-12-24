# rule-50

엔티티와 Flyway를 같이 바꾸고 적용된 마이그레이션은 고치지 않으며, 이름은 lower_snake_case로 쓰고 쿼리는 실제 MySQL에서도 실행한다.

검사: [MySQL 마이그레이션](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java), [적용 파일 불변](../../test/repo/migration-immutable.test.ts), [마이그레이션 버전](../../scripts/checks/check-migration-versions.mjs), [MySQL 저장소 쿼리](../../backend/app/src/test/java/com/bifos/assistant/RepositoryQueryMysqlTest.java), [스키마 이름 검사](../../backend/core/src/test/java/com/bifos/assistant/SchemaIdentifiersMysqlTest.java), [리뷰](../../docs/code-review.md)

## 까닭

엔티티 테스트만 통과하고 실제 Flyway 스키마 검증에서 기동이 실패하는 일을 막는다.
H2가 통과시킨 쿼리가 MySQL에서 실패하는 것을 발견한다.
Java 필드 이름과 DB 식별자의 대응을 예측할 수 있고 쿼리마다 이름 모양을 다시 확인하지 않아도 된다.

## 예외와 검토 범위

### 마이그레이션

이미 적용된 파일은 주석도 고치지 않는다. 기준 스냅샷 두 파일도 같다.
SQL 과 Java 를 가리지 않고, 작업 트리와 기준 브랜치를 합쳐 같은 버전의 다른 파일이 없어야 한다. 겹치면 새로 더한 쪽의 번호를 다시 예약한다.
새 마이그레이션의 버전은 기준 버전보다 커야 한다. 기준 버전은 data-schema 의 "기준 스냅샷" 절이 갖는다.
H2에 없는 함수는 Java 마이그레이션으로 처리한다.
Lob 문자열의 길이는 columnDefinition으로 정한다.
버전과 DDL·DML 분리는 data-schema가 갖는다.

### 저장소 쿼리

저장소 메서드는 자동 수집한다.
지원하지 않는 인자는 RepositoryQuerySweep에 추가한다.
Specification·EntityManager·JdbcTemplate 등 동적 쿼리는 RepositoryQueryMysqlTest에 직접 더한다.

### 테이블과 컬럼 이름

Flyway를 끝까지 적용한 현재 스키마의 테이블과 컬럼을 검사한다. 첫 글자는 영문 소문자이며 이후 소문자·숫자를 밑줄 하나로 구분한다.
인덱스와 제약 이름은 범위 밖이다. 기존 기본 키 이름을 id로 바꾸라는 규칙이 아니다.
기준 파일 없이 모든 대상에 적용한다.

## 이 저장소의 사례

### 마이그레이션

[MysqlMigrationTest.java](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java)에서 확인한다.
MysqlMigrationTest가 Flyway 스키마와 엔티티를 실제 MySQL에서 대조한다.

책임과 실행 절차는 [data-schema.md](../../backend/docs/data-schema.md)에서 이어 읽는다.

### 저장소 쿼리

[RepositoryQuerySweep.java](../../backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/RepositoryQuerySweep.java)에서 확인한다.
RepositoryQuerySweep는 저장소 메서드를 실행할 인자를 준비한다.

책임과 실행 절차는 [data-schema.md](../../backend/docs/data-schema.md)에서 이어 읽는다.

### 테이블과 컬럼 이름

[스키마 검사 fixture는 실제 MySQL에 정상·위반 테이블과 컬럼을 만들고 같은 INFORMATION_SCHEMA 검사로 판정한다.](../../backend/core/src/test/java/com/bifos/assistant/SchemaIdentifiersMysqlTest.java)

## 리뷰가 보는 것

### 마이그레이션

도구는 스키마와 엔티티의 일치, 적용 파일의 불변, 버전 형식을 확인한다.
리뷰는 기존 행에 새 칸이 NOT NULL 로 들어가 운영 기동이 실패하지 않는지, H2 에만 있는 함수에 기대지 않는지, DDL 과 DML 분리가 data-schema 와 맞는지 본다.

### 저장소 쿼리

자동 수집은 지원하는 인자의 저장소 메서드만 실행한다.
리뷰는 새 쿼리가 Specification, EntityManager, JdbcTemplate 처럼 수집되지 않는 방식인데 `RepositoryQueryMysqlTest` 에 더해지지 않았는지 본다.
