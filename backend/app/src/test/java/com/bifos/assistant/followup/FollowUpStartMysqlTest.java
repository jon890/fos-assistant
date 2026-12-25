package com.bifos.assistant.followup;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** 「지금 하기」 를 동시에 누르는 경합과 처음 만든 할 일 하나를 가르는 잠금을 Flyway 스키마의 실제 MySQL(REPEATABLE_READ)에서도 검사한다. */
@MysqlIntegrationTest
class FollowUpStartMysqlTest extends FollowUpStartTest {

}
