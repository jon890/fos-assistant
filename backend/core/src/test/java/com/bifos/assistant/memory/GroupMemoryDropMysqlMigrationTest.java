package com.bifos.assistant.memory;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.Tag;

/** 그룹 기억 행이 있는 상태의 삭제를 실제 MySQL 에서도 돌린다. */
@Tag("mysql")
class GroupMemoryDropMysqlMigrationTest extends GroupMemoryDropMigrationTest {

    @Override
    String[] createDatabase() {
        var database = MysqlTestDatabase.create();
        return new String[] {database.url(), database.username(), database.password()};
    }


    @Override
    String inThisDatabase() {
        return " AND table_schema = DATABASE()";
    }
}
