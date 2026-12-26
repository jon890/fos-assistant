package com.bifos.assistant.instruction;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link InstructionDocumentsTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 판 번호 문서의 잠금 순서와 이력 표의 스키마는 MySQL 에서만 운영과 같다. */
@MysqlIntegrationTest
class InstructionDocumentsMysqlTest extends InstructionDocumentsTest {

}
