package com.bifos.assistant;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.Tag;

/** {@link BaselineSnapshotTest} 의 검사를 실제 MySQL 에서 그대로 돌린다. */
@Tag("mysql")
class BaselineSnapshotMysqlTest extends BaselineSnapshotTest {

    @Override
    String[] createDatabase() {
        MysqlTestDatabase database = MysqlTestDatabase.create();
        return new String[] {database.url(), database.username(), database.password()};
    }


    @Override
    void shutdown() {
        // 테스트마다 새 DB 를 만들므로 닫을 것이 없다.
    }


    @Override
    void renameHistory() {
        jdbc.execute("RENAME TABLE " + HISTORY + " TO flyway_schema_history_legacy");
    }
}
