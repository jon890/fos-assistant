package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.Tag;

/** {@link NaverBlogPlaybookRemovalMigrationTest} 의 검사를 실제 MySQL 에서 그대로 돌린다. */
@Tag("mysql")
class NaverBlogPlaybookRemovalMysqlMigrationTest extends NaverBlogPlaybookRemovalMigrationTest {

    @Override
    String[] createDatabase() {
        MysqlTestDatabase database = MysqlTestDatabase.create();
        return new String[] {database.url(), database.username(), database.password()};
    }
}
