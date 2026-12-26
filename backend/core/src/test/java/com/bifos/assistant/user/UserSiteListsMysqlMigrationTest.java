package com.bifos.assistant.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 같은 옮기기를 실제 MySQL 에서 돌리고, 정렬 규칙이 같은 글로 보는 값을 더 본다. */
@Tag("mysql")
class UserSiteListsMysqlMigrationTest extends UserSiteListsMigrationTest {

    @Override
    String[] createDatabase() {
        var database = MysqlTestDatabase.create();
        return new String[] {database.url(), database.username(), database.password()};
    }


    @Override
    String inThisDatabase() {
        return " and table_schema = database()";
    }


    @Test
    @DisplayName("대소문자만 다른 사이트가 겹쳐 있으면 멈추지 않고 한 줄만 옮기며, 구매 단계는 뒤 단계를 남긴다")
    void movesCollationDuplicatesOnce() {
        user(101, "{\"keep\":[\"coupang.com\",\"Coupang.com\"]}",
            "{\"example.com\":{\"stage\":\"ITEM\",\"at\":\"2026-12-01T00:00:00Z\"},\"Example.com\":{\"stage\":\"PAID\",\"at\":\"2026-12-02T00:00:00Z\"}}");

        assertThat(migrate()).isEqualTo("사용자의 사이트 목록을 표로 옮겼다 notices=1 reaches=1 unreadable=0");

        assertThat(notices()).containsExactly("101:KEEP:coupang.com");
        assertThat(reaches()).containsExactly("101:Example.com:PAID");
    }
}
