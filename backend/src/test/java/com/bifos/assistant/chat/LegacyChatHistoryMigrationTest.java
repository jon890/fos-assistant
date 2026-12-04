package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.MysqlTestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("mysql")
class LegacyChatHistoryMigrationTest {

    @Test
    @DisplayName("옛 대화만 지운 시각을 넣고 관련 제안, 판단 피드백, 보고를 정리한다")
    void clearsLegacyConversationsAndPreservesCurrentData() throws SQLException {
        MysqlTestDatabase db = MysqlTestDatabase.create();
        migrate(db, "20261201234859");
        try (var connection = DriverManager.getConnection(db.url(), db.username(), db.password());
            Statement statement = connection.createStatement()) {
            seed(statement);
        }

        migrate(db, "20261201234860");

        try (var connection = DriverManager.getConnection(db.url(), db.username(), db.password());
            Statement statement = connection.createStatement()) {
            assertThat(ids(statement, "SELECT id FROM conversation WHERE deleted_at IS NULL ORDER BY id"))
                .containsExactly(13L, 14L, 15L);
            assertThat(ids(statement, "SELECT id FROM follow_up ORDER BY id")).containsExactly(23L, 24L);
            assertThat(ids(statement, "SELECT id FROM decision_feedback_event ORDER BY id")).containsExactly(34L, 35L, 37L);
            assertThat(ids(statement, "SELECT id FROM proactive_check WHERE report_json IS NOT NULL ORDER BY id"))
                .containsExactly(43L);
            assertThat(ids(statement, "SELECT id FROM proactive_check WHERE report_opened_at IS NOT NULL ORDER BY id"))
                .containsExactly(41L);
        }
    }


    private static void seed(Statement statement) throws SQLException {
        statement.executeUpdate("""
            INSERT INTO app_user (id, email, display_name, group_id, role, created_at, evaluation) VALUES
              (1, 'member@example.test', '사용자', 1, 'MEMBER', CURRENT_TIMESTAMP(6), FALSE),
              (2, 'eval@example.test', '평가', 1, 'MEMBER', CURRENT_TIMESTAMP(6), TRUE)
            """);
        statement.executeUpdate("""
            INSERT INTO agent (id, code, name, hermes_profile, api_base_url, cost_mode, credential_scope,
              visibility, owner_user_id, enabled, created_at) VALUES
              (1, 'tester', '비서', 'tester', 'http://runtime.test', 'SUBSCRIPTION',
               'SHARED_HOUSEHOLD', 'PRIVATE', 1, TRUE, CURRENT_TIMESTAMP(6))
            """);
        statement.executeUpdate("""
            INSERT INTO conversation (id, public_id, user_id, title, purpose, created_at, updated_at, deleted_at) VALUES
              (11, UNHEX(REPLACE(UUID(), '-', '')), 1, '옛 대화', 'CHAT', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), NULL),
              (12, UNHEX(REPLACE(UUID(), '-', '')), 1, '옛 점검', 'CHECK', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), NULL),
              (13, UNHEX(REPLACE(UUID(), '-', '')), 1, '기본 대화', 'ROOM', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), NULL),
              (14, UNHEX(REPLACE(UUID(), '-', '')), 1, '점검 자리', 'CHECK_RUN', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), NULL),
              (15, UNHEX(REPLACE(UUID(), '-', '')), 2, '평가 대화', 'CHAT', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), NULL),
              (16, UNHEX(REPLACE(UUID(), '-', '')), 1, '이미 지운 대화', 'CHAT',
               CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), '2026-01-01')
            """);
        seedRecords(statement);
    }


    private static void seedRecords(Statement statement) throws SQLException {
        statement.executeUpdate("""
            INSERT INTO follow_up (id, public_id, user_id, conversation_id, title, title_key, status,
              created_at, updated_at) VALUES
              (21, UNHEX(REPLACE(UUID(), '-', '')), 1, 11, '제안', 'proposal', 'PROPOSED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)),
              (22, UNHEX(REPLACE(UUID(), '-', '')), 1, 12, '거절', 'rejected', 'REJECTED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)),
              (23, UNHEX(REPLACE(UUID(), '-', '')), 1, 11, '수락', 'accepted', 'OPEN', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)),
              (24, UNHEX(REPLACE(UUID(), '-', '')), 2, 15, '평가', 'eval', 'PROPOSED', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
            """);
        statement.executeUpdate("""
            INSERT INTO decision_feedback_event (id, user_id, conversation_id, subject_type, subject_key, event_type,
              actor, contract_version, occurred_at) VALUES
              (31, 1, 11, 'FOLLOW_UP', 'shared', 'PROPOSED', 'AGENT', 1, CURRENT_TIMESTAMP(6)),
              (32, 1, 13, 'FOLLOW_UP', 'shared', 'ACCEPTED', 'USER', 1, CURRENT_TIMESTAMP(6)),
              (33, 1, 12, 'MEMORY', 'memory', 'MARKED_WRONG', 'USER', 1, CURRENT_TIMESTAMP(6)),
              (34, 1, 13, 'MEMORY', 'memory', 'PROPOSED', 'AGENT', 1, CURRENT_TIMESTAMP(6)),
              (35, 1, NULL, 'MEMORY', 'shared', 'MAINTENANCE_CONFIRMED', 'USER', 1, CURRENT_TIMESTAMP(6)),
              (36, 1, 11, 'MEMORY', 'direct', 'MAINTENANCE_CONFIRMED', 'USER', 1, CURRENT_TIMESTAMP(6)),
              (37, 2, 15, 'FOLLOW_UP', 'shared', 'PROPOSED', 'AGENT', 1, CURRENT_TIMESTAMP(6))
            """);
        statement.executeUpdate("""
            INSERT INTO proactive_check (id, user_id, agent_id, conversation_id, trigger_type, status, started_at, report_json) VALUES
              (41, 1, 1, 12, 'MANUAL', 'SUCCEEDED', CURRENT_TIMESTAMP(6), '{}'),
              (42, 1, 1, 12, 'SCHEDULED', 'SUCCEEDED', CURRENT_TIMESTAMP(6), NULL),
              (43, 1, 1, 14, 'MANUAL', 'SUCCEEDED', CURRENT_TIMESTAMP(6), '{}')
            """);
    }


    private static void migrate(MysqlTestDatabase db, String target) {
        Flyway.configure().dataSource(db.url(), db.username(), db.password())
            .locations("classpath:db/migration").outOfOrder(true).target(target).load().migrate();
    }


    private static List<Long> ids(Statement statement, String query) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (var rows = statement.executeQuery(query)) {
            while (rows.next()) {
                ids.add(rows.getLong(1));
            }
        }
        return ids;
    }
}
