package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 9시간 늦게 저장된 응답 시간 완료 시각을 당기는 마이그레이션을 본다.
 *
 * <p>테스트 DB 는 엔티티로 스키마를 만들므로 운영과 같은 Flyway 스키마를 여기서 따로 만든다.
 */
class ResponseDoneAtShiftMigrationTest {

    /** 당기는 마이그레이션 바로 앞 버전이다. */
    private static final String BEFORE = "20261206142810";

    /** 완료 시각을 당기는 마이그레이션이다. */
    private static final String SHIFTED = "20261206142812";


    /** 같은 검사를 실제 MySQL 에서 돌리는 하위 클래스가 바꿔 끼운다. */
    Database createDatabase() {
        return new Database(
            "jdbc:h2:mem:response-done-at-shift-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
    }


    @Test
    @DisplayName("시작보다 8시간 넘게 늦은 완료 시각만 9시간 당기고 맞게 저장된 줄과 비어 있는 줄은 그대로 둔다")
    void shiftsOnlyDoneAtStoredNineHoursLate() throws SQLException {
        Database database = createDatabase();
        migrate(database, BEFORE);
        try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO agent_execution (id, user_id, conversation_id, profile_name, cost_mode, status, latency_ms,
                        started_at, finished_at, response_started_at, response_done_at) VALUES
                        (1, 1, 1, 'shift-test', 'SUBSCRIPTION', 'SUCCEEDED', 0,
                            '2026-12-08 01:00:00', '2026-12-08 01:00:30', '2026-12-08 01:00:00', '2026-12-08 10:00:30.500000'),
                        (2, 1, 1, 'shift-test', 'SUBSCRIPTION', 'SUCCEEDED', 0,
                            '2026-12-08 02:00:00', '2026-12-08 02:00:30', '2026-12-08 02:00:00', '2026-12-08 02:00:30'),
                        (3, 1, 1, 'shift-test', 'SUBSCRIPTION', 'SUCCEEDED', 0,
                            '2026-12-08 03:00:00', '2026-12-08 03:00:30', '2026-12-08 03:00:00', NULL),
                        (4, 1, 1, 'shift-test', 'SUBSCRIPTION', 'SUCCEEDED', 0,
                            '2026-12-08 04:00:00', '2026-12-08 04:00:30', NULL, NULL)
                    """);
        }

        migrate(database, SHIFTED);

        try (Connection connection = connect(database); Statement statement = connection.createStatement()) {
            assertThat(times(statement, "SELECT response_done_at FROM agent_execution ORDER BY id"))
                .as("밀린 줄만 9시간 당기고 소수 초는 그대로 둔다. 맞게 저장된 줄과 재지 않은 줄은 그대로다")
                .containsExactly(
                    LocalDateTime.parse("2026-12-08T01:00:30.5"), LocalDateTime.parse("2026-12-08T02:00:30"), null, null);
        }
    }


    private static void migrate(Database database, String target) {
        Flyway.configure()
            .dataSource(database.url(), database.username(), database.password())
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate();
    }


    private static List<LocalDateTime> times(Statement statement, String query) throws SQLException {
        List<LocalDateTime> values = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery(query)) {
            while (rows.next()) {
                values.add(rows.getObject(1, LocalDateTime.class));
            }
        }
        return values;
    }


    private static Connection connect(Database database) throws SQLException {
        return DriverManager.getConnection(database.url(), database.username(), database.password());
    }


    record Database(String url, String username, String password) {
    }
}
