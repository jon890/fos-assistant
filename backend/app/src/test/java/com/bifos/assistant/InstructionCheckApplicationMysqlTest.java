package com.bifos.assistant;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link InstructionCheckApplicationTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 칸을 찾는 쿼리와 읽기 전용 연결은 MySQL 에서 다르게 동작한다. */
@MysqlIntegrationTest
class InstructionCheckApplicationMysqlTest extends InstructionCheckApplicationTest {

}
