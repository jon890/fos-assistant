package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FinancialLimitRemovalMigrationTest {

    @Test
    @DisplayName("상한 변경 대기 줄의 기한만 당긴 뒤 상한 컬럼을 지운다")
    void expiresOnlyPendingLimitChangesBeforeRemovingColumns() throws Exception {
        String url = "jdbc:h2:mem:financial-limit-removal-" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url, "sa", "");
            var statements = connection.createStatement()) {
            var config = Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration");
            config.target("20261201223402").load().migrate();
            statements.executeUpdate("""
                INSERT INTO app_user (id, email, display_name, group_id, role, created_at)
                VALUES (900001, 'limits@example.test', '상한 이전', 1, 'MEMBER', CURRENT_TIMESTAMP)
                """);
            statements.executeUpdate("""
                INSERT INTO connector_action (public_id, user_id, connector_id, hermes_tool, decision, passed, status,
                    origin_execution_id, dedupe_key, args_sha256, created_at, expires_at, limit_kind)
                VALUES
                    (X'00000000000000000000000000000001', 900001, 'tossinvest', 'fos_order_limit_change',
                     'NEEDS_APPROVAL', FALSE, 'PENDING', 0, 'pending-limit', 'hash', '2026-11-01', '2026-11-02', 'ORDER_AMOUNT_USD'),
                    (X'00000000000000000000000000000002', 900001, 'tossinvest', 'fos_order_limit_change',
                     'NEEDS_APPROVAL', FALSE, 'REJECTED', 0, 'rejected-limit', 'hash', '2026-11-01', '2026-11-02', 'ORDER_AMOUNT_USD'),
                    (X'00000000000000000000000000000003', 900001, 'tossinvest', 'mcp__tossinvest__create_order',
                     'NEEDS_APPROVAL', FALSE, 'PENDING', 0, 'pending-order', 'hash', '2026-11-01', '2026-11-02', NULL)
                """);

            config.target("latest").load().migrate();

            try (var rows = statements.executeQuery("""
                SELECT dedupe_key FROM connector_action
                WHERE user_id = 900001 AND expires_at = created_at
                """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("pending-limit");
                assertThat(rows.next()).isFalse();
            }
            for (String table : new String[] {"APP_USER", "CONNECTOR_ACTION"}) {
                try (var columns = connection.getMetaData().getColumns(null, null, table, "LIMIT_%")) {
                    assertThat(columns.next()).as(table).isFalse();
                }
            }
        }
    }
}
