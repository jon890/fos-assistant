package com.bifos.assistant.user;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.Tag;

/** 설정 줄을 옮기는 마이그레이션을 실제 MySQL 에서도 돌린다. */
@Tag("mysql")
class InstallationSettingMysqlMigrationTest extends InstallationSettingMigrationTest {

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
