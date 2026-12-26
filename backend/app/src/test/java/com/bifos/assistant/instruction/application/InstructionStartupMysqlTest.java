package com.bifos.assistant.instruction.application;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link InstructionStartupTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 문서 key 의 유일 제약과 글 칸의 크기는 마이그레이션이 만든 스키마에만 있다. */
@MysqlIntegrationTest
class InstructionStartupMysqlTest extends InstructionStartupTest {

}
