package com.bifos.assistant.admin.instruction;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/**
 * {@link SharedInstructionAdminTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다.
 *
 * <p>64KB 를 넘는 줄은 마이그레이션이 넓힌 {@code MEDIUMTEXT} 컬럼에서만 의미가 있다. H2 검사는 엔티티로 스키마를 만든다. 줄이 없는 절의 첫 저장 경합은
 * MySQL 의 빈 자리 잠금 때문에 중복 key 보다 deadlock 으로 먼저 실패하기 쉽다.
 */
@MysqlIntegrationTest
class SharedInstructionAdminMysqlTest extends SharedInstructionAdminTest {

}
