package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** 사이트마다 저장한 본인 정보를 지우는 마이그레이션이 로그인 줄과 끈 뜻을 남기는지 본다. H2 와 MySQL 검사가 같은 줄로 부른다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class IdentityPerPersonCheck {

    private static final String FILE = "db/migration/V20261225122117__identity_per_person.sql";


    static void verify(JdbcTemplate jdbc) {
        long off = user(jdbc);
        long on = user(jdbc);
        try {
            insert(jdbc, off, "LOGIN", "a.example", true, false);
            insert(jdbc, off, "SIMPLE_AUTH", "a.example", false, false);
            insert(jdbc, off, "SIMPLE_AUTH", "b.example", true, false);
            insert(jdbc, on, "LOGIN", "a.example", false, false);
            insert(jdbc, on, "SIMPLE_AUTH", "a.example", true, false);
            insert(jdbc, on, "SIMPLE_AUTH", "c.example", true, true);

            new ResourceDatabasePopulator(new ClassPathResource(FILE)).execute(jdbc.getDataSource());

            assertThat(rows(jdbc, off)).containsExactlyInAnyOrder("LOGIN a.example on sealed", "SIMPLE_AUTH * off empty");
            assertThat(rows(jdbc, on)).containsExactlyInAnyOrder("LOGIN a.example off sealed", "SIMPLE_AUTH c.example on sealed");
        } finally {
            for (long id : List.of(off, on)) {
                jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", id);
                jdbc.update("DELETE FROM app_user WHERE id = ?", id);
            }
        }
    }


    private static long user(JdbcTemplate jdbc) {
        String email = "identity-migration-" + UUID.randomUUID() + "@example.com";
        jdbc.update("INSERT INTO app_user (email, display_name, group_id, role, created_at) VALUES (?, ?, 1, 'MEMBER', CURRENT_TIMESTAMP)", email, email);
        return jdbc.queryForObject("SELECT id FROM app_user WHERE email = ?", Long.class, email);
    }


    private static void insert(JdbcTemplate jdbc, long userId, String kind, String site, boolean enabled, boolean pending) {
        jdbc.update("""
            INSERT INTO browser_saved_login (user_id, site, login_host, status, enabled, saved_at, history, version, kind, cookie_clear_pending, identity_sealed)
            VALUES (?, ?, ?, 'READY', ?, CURRENT_TIMESTAMP, '{}', 0, ?, ?, 'sealed')
            """, userId, site, site, enabled, kind, pending);
    }


    private static List<String> rows(JdbcTemplate jdbc, long userId) {
        return jdbc.query("SELECT kind, site, enabled, identity_sealed FROM browser_saved_login WHERE user_id = ?", (row, index) -> row.getString("kind") + " "
            + row.getString("site") + (row.getBoolean("enabled") ? " on " : " off ") + (row.getString("identity_sealed") == null ? "empty" : "sealed"), userId);
    }
}
