package com.bifos.assistant.chat.conversation.application.service;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link EvaluationSessionsTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 줄 잠금과 스냅샷은 InnoDB 에서 확인해야 한다. */
@MysqlIntegrationTest
class EvaluationSessionsMysqlTest extends EvaluationSessionsTest {

}
