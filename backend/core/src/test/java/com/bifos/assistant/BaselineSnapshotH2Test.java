package com.bifos.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 기준 스냅샷이 H2 MySQL 모드에서도 돌고 옛 사슬과 같은 테이블, 칸, 공용 playbook 을 만드는지 본다.
 *
 * <p>옛 파일을 지운 뒤에는 Flyway 를 H2 에서 직접 돌리는 테스트도 스냅샷으로 시작한다. 칸 타입과 제약의 세부는 두 DB 가 다르게 적으므로 실제 MySQL 의
 * {@code BaselineSnapshotMysqlTest} 가 본다.
 */
class BaselineSnapshotH2Test {

    @TempDir
    private Path directory;


    @Test
    @DisplayName("H2 에서 스냅샷으로 만든 DB 와 옛 사슬로 만든 DB 의 테이블과 칸, 공용 playbook 줄이 같다")
    void matchesLegacyChainOnH2() throws Exception {
        Path pinned = BaselineSnapshot.pinnedLocation(Files.createDirectory(directory.resolve("pinned")));
        JdbcTemplate legacy = database();
        JdbcTemplate snapshot = database();
        try {
            Flyway.configure().dataSource(legacy.getDataSource()).locations("classpath:db/migration").outOfOrder(true).load().migrate();
            Flyway.configure().dataSource(snapshot.getDataSource()).locations("filesystem:" + pinned).outOfOrder(true).load().migrate();

            assertThat(columns(snapshot)).containsExactlyElementsOf(columns(legacy));
            assertThat(playbooks(snapshot)).containsExactlyElementsOf(playbooks(legacy));
            assertThat(revisions(snapshot)).containsExactlyElementsOf(revisions(legacy));
        } finally {
            legacy.execute("SHUTDOWN");
            snapshot.execute("SHUTDOWN");
        }
    }


    private static JdbcTemplate database() {
        String url = "jdbc:h2:mem:baseline_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
        return new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
    }


    private static List<String> columns(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
            SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns
            WHERE table_schema = 'public' AND table_name NOT LIKE 'flyway\\_schema\\_history%'
            ORDER BY table_name, column_name
            """, String.class);
    }


    private static List<String> playbooks(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
            SELECT CONCAT(scope, '|', collection, '|', document_key, '|', status, '|', retrieval, '|', revision, '|', title, '|', content)
            FROM memory ORDER BY document_key
            """, String.class);
    }


    private static List<String> revisions(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
            SELECT CONCAT(m.document_key, '|', r.revision, '|', r.change_type, '|', r.status, '|', r.title, '|', r.content)
            FROM memory_revision r JOIN memory m ON m.id = r.memory_id ORDER BY m.document_key, r.revision
            """, String.class);
    }
}
