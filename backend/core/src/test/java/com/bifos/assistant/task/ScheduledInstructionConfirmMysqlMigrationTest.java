package com.bifos.assistant.task;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.Tag;

/** 같은 줄을 실제 MySQL 에서 본다. */
@Tag("mysql")
class ScheduledInstructionConfirmMysqlMigrationTest extends ScheduledInstructionConfirmMigrationTest {

    @Override
    String[] createDatabase() {
        var database = MysqlTestDatabase.create();
        return new String[] {database.url(), database.username(), database.password()};
    }
}
