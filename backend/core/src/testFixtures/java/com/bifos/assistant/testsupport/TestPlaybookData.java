package com.bifos.assistant.testsupport;

import db.migration.V20261206142728__SeedServicePlaybooks;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 엔티티로 스키마를 만든 검사에 운영과 같은 공용 원문을 채운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestPlaybookData {

    public static void seed(JdbcTemplate jdbc) {
        jdbc.execute((ConnectionCallback<Void>)connection -> {
            V20261206142728__SeedServicePlaybooks.seed(connection);
            return null;
        });
    }
}
