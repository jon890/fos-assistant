package com.bifos.assistant.user.infra;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** {@link AppUserColumnLockTest} 의 {@code @MysqlCase} 사례를 MySQL 에서 함께 돌린다. 행 잠금은 InnoDB 에서 확인해야 한다. */
@MysqlIntegrationTest
class AppUserColumnLockMysqlTest extends AppUserColumnLockTest {

}
