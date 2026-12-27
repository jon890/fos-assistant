package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** 결제 보내기와 비서의 멈추기가 겹칠 때의 잠금을 실제 MySQL 에서 본다. {@code @MysqlCase} 를 단 검사만 돈다. */
@MysqlIntegrationTest
class ChoiceSubmissionMysqlTest extends ChoiceSubmissionTest {
}
