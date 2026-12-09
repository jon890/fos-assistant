package com.bifos.assistant.followup;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** 확인 카드의 저장, 잠금 순서, 나란한 호출 계약을 Flyway 스키마의 실제 MySQL(REPEATABLE_READ)에서도 검사한다. */
@MysqlIntegrationTest
class FollowUpConfirmCardsMysqlTest extends FollowUpConfirmCardsTest {

}
