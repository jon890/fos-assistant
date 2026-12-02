package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BriefingColumnsMigrationTest {

    @Test
    @DisplayName("배포 전에 저장한 연결은 켜지고 살펴보기의 맡길 곳 기록은 비어 있다")
    void migratesExistingRows() throws Exception {
        String url = "jdbc:h2:mem:briefing-migration-" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url, "sa", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE connector_connection (id BIGINT PRIMARY KEY)");
            statement.execute("CREATE TABLE proactive_check (id BIGINT PRIMARY KEY)");
            statement.executeUpdate("INSERT INTO connector_connection (id) VALUES (1)");
            statement.executeUpdate("INSERT INTO proactive_check (id) VALUES (1)");

            apply(statement, "V20261201234807__connector_briefing_enabled.sql");
            apply(statement, "V20261201234808__briefing_delegate_agent_ids.sql");

            try (var row = statement.executeQuery("SELECT briefing_enabled FROM connector_connection WHERE id = 1")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getBoolean(1)).isTrue();
            }
            try (var row = statement.executeQuery("SELECT delegate_agent_ids FROM proactive_check WHERE id = 1")) {
                assertThat(row.next()).isTrue();
                assertThat(row.getObject(1)).isNull();
            }
        }
    }


    private static void apply(Statement statement, String migration) throws Exception {
        try (var resource = Objects.requireNonNull(BriefingColumnsMigrationTest.class.getResourceAsStream("/db/migration/" + migration))) {
            statement.execute(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
