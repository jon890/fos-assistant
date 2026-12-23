# rule-50

엔티티와 Flyway를 같이 바꾸고 적용된 마이그레이션은 수정하지 않는다.

검사: [MySQL 마이그레이션](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java), [적용 파일 불변](../../test/repo/migration-immutable.test.ts), [마이그레이션 버전](../../scripts/checks/check-migration-versions.mjs), [리뷰](../../docs/code-review.md)

## 까닭

엔티티 테스트만 통과하고 실제 Flyway 스키마 검증에서 기동이 실패하는 일을 막는다.

## 예외와 검토 범위

이미 적용된 파일은 주석도 고치지 않는다. 기준 스냅샷 두 파일도 같다.
SQL 과 Java 를 가리지 않고, 작업 트리와 기준 브랜치를 합쳐 같은 버전의 다른 파일이 없어야 한다. 겹치면 새로 더한 쪽의 번호를 다시 예약한다.
새 마이그레이션의 버전은 기준 버전보다 커야 한다. 기준 버전은 data-schema 의 "기준 스냅샷" 절이 갖는다.
H2에 없는 함수는 Java 마이그레이션으로 처리한다.
Lob 문자열의 길이는 columnDefinition으로 정한다.
버전과 DDL·DML 분리는 data-schema가 갖는다.

## 이 저장소의 사례

[MysqlMigrationTest.java](../../backend/app/src/test/java/com/bifos/assistant/MysqlMigrationTest.java)에서 확인한다.
MysqlMigrationTest가 Flyway 스키마와 엔티티를 실제 MySQL에서 대조한다.

책임과 실행 절차는 [data-schema.md](../../backend/docs/data-schema.md)에서 이어 읽는다.

## 리뷰가 보는 것

도구는 스키마와 엔티티의 일치, 적용 파일의 불변, 버전 형식을 확인한다.
리뷰는 기존 행에 새 칸이 NOT NULL 로 들어가 운영 기동이 실패하지 않는지, H2 에만 있는 함수에 기대지 않는지, DDL 과 DML 분리가 data-schema 와 맞는지 본다.
