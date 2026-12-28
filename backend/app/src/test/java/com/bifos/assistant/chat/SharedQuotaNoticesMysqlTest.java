package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link SharedQuotaNoticesLockTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 행 잠금은 InnoDB 에서 확인해야 한다. */
@MysqlIntegrationTest
class SharedQuotaNoticesMysqlTest extends SharedQuotaNoticesLockTest {
}
