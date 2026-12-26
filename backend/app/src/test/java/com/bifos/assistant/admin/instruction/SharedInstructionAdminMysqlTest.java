package com.bifos.assistant.admin.instruction;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/**
 * {@link SharedInstructionAdminTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다.
 *
 * <p>64KB 를 넘는 줄은 마이그레이션이 넓힌 {@code MEDIUMTEXT} 컬럼에서만 의미가 있다. H2 검사는 엔티티로 스키마를 만든다. 줄이 없는 절의 첫 저장 경합은
 * 실제 유일 key 로 하나만 남는지 본다.
 */
@MysqlIntegrationTest
class SharedInstructionAdminMysqlTest extends SharedInstructionAdminTest {

}
