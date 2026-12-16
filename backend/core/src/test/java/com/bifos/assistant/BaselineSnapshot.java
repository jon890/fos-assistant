package com.bifos.assistant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.flywaydb.core.api.MigrationVersion;

/**
 * 옛 마이그레이션 사슬을 기준 스냅샷 두 파일(스키마와 공용 playbook 데이터)로 옮기고, 두 DB 의 스키마와 줄이 같은지 비교한다.
 *
 * <p>스냅샷은 {@link #BASELINE_DIR} 에 있고 지금은 Flyway 위치에 들지 않는다. 결정과 순서는
 * backend/docs/adr/ADR-20261216-migration-baseline.md 가 갖는다. 출력은 같은 사슬에서 다시 만들어도 바이트가 같아야 한다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BaselineSnapshot {

    /** 작업 디렉터리는 backend 다(build.gradle.kts 의 테스트 설정). */
    static final Path BASELINE_DIR = Path.of("core/src/main/resources/db/baseline");
    static final Path MIGRATION_DIR = Path.of("core/src/main/resources/db/migration");
    static final Path JAVA_MIGRATION_DIR = Path.of("core/src/main/java/db/migration");
    static final String HISTORY = "flyway_schema_history";

    /** 지금 이력과 이름을 바꿔 남긴 옛 이력을 함께 뺀다. 둘 다 Flyway 가 만든 테이블이다. */
    private static final String HISTORY_PATTERN = "flyway\\_schema\\_history%";

    /** 옛 사슬이 빈 DB 에 줄을 남기는 테이블이다. 다른 테이블에 줄이 생기면 스냅샷에 옮길지 먼저 정해야 하므로 실패한다. */
    static final Set<String> DATA_TABLES = Set.of("memory", "memory_revision");

    private static final Pattern VERSION = Pattern.compile("^V([0-9][0-9._]*)__.+\\.(sql|java)$");
    private static final Pattern FOREIGN_KEY = Pattern.compile("^\\s*CONSTRAINT `[^`]+` FOREIGN KEY .+?,?$");
    private static final Pattern AUTO_INCREMENT = Pattern.compile(" AUTO_INCREMENT=\\d+");
    /** MySQL 이 식 안의 글자 앞에 붙여 보여 주는 문자 집합 표시다. 접속 문자 집합이 같아 빼도 같은 식으로 저장되고, H2 는 받지 않는다. */
    private static final Pattern CHARSET_INTRODUCER = Pattern.compile("(?<=[\\s(=,])_utf8mb4'");
    private static final Pattern GENERATED_KIND = Pattern.compile("^(\\s*`[^`]+` .+ GENERATED ALWAYS AS \\(.+\\)) (VIRTUAL|STORED)( .*)?$");
    private static final Set<String> TIME_TYPES = Set.of("date", "datetime", "time", "timestamp");

    private static final String SCHEMA_HEADER = """
        -- 기준 스냅샷의 스키마다. 직접 고치지 않는다.
        -- 옛 마이그레이션을 이 파일 버전까지 빈 MySQL 에 돌린 결과를 BaselineSnapshotMysqlTest 가 만들었다.
        -- 다시 만드는 방법과 까닭은 backend/docs/adr/ADR-20261216-migration-baseline.md 를 본다.
        -- 외래 키는 테이블 순서에 기대지 않게 모든 테이블을 만든 뒤 맨 끝에서 더한다.

        """;
    private static final String DATA_HEADER = """
        -- 기준 스냅샷의 공용 playbook 이다. 직접 고치지 않는다.
        -- 옛 playbook 시드 마이그레이션이 빈 DB 에 넣은 줄을 그대로 옮겼다. 시각 칸은 적용한 시각으로 채운다.
        -- 공용 playbook 의 추가와 수정은 관리자 기능이 맡는다(루트 AGENTS.md 의 지켜야 할 것 절).

        """;


    /** 스냅샷 파일 이름 두 개를 버전 순서로 준다. 스키마가 먼저다. */
    static List<Path> snapshotFiles() {
        try (Stream<Path> files = Files.list(BASELINE_DIR)) {
            List<Path> sorted = files.filter(file -> VERSION.matcher(file.getFileName().toString()).matches())
                .sorted((left, right) -> version(left).compareTo(version(right))).toList();
            if (sorted.size() != 2) {
                throw new IllegalStateException("기준 스냅샷은 스키마와 데이터 두 파일이어야 한다: " + sorted);
            }
            return sorted;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }


    /** 운영 이력을 새로 시작할 때 쓰는 기준 버전이다. 스냅샷 데이터 파일의 버전과 같다. */
    static MigrationVersion baselineVersion() {
        return version(snapshotFiles().get(1));
    }


    /** 기준 버전보다 큰 SQL 마이그레이션이다. 스냅샷 뒤에 그대로 이어 돈다. */
    static List<Path> laterMigrations() {
        return migrationsAbove(MIGRATION_DIR);
    }


    /** 기준 버전보다 큰 Java 마이그레이션이다. 스냅샷 경로는 Java 를 옮기지 못하므로 비어 있어야 한다. */
    static List<Path> laterJavaMigrations() {
        return migrationsAbove(JAVA_MIGRATION_DIR);
    }


    /** 기준 버전 이하에서 가장 높은 옛 마이그레이션 버전이다. Flyway 의 target 은 있는 버전이어야 한다. */
    static String legacyTarget() {
        MigrationVersion baseline = baselineVersion();
        return Stream.of(MIGRATION_DIR, JAVA_MIGRATION_DIR).flatMap(BaselineSnapshot::list)
            .map(BaselineSnapshot::version).filter(version -> !version.isNewerThan(baseline.getVersion()))
            .max(MigrationVersion::compareTo).orElseThrow().getVersion();
    }


    private static Stream<Path> list(Path directory) {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> VERSION.matcher(file.getFileName().toString()).matches()).toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }


    /** 스냅샷과 기준 버전보다 큰 SQL 만 담은 폴더를 만든다. 옛 파일을 지운 뒤의 Flyway 위치와 같다. */
    static Path pinnedLocation(Path directory) throws IOException {
        for (Path file : Stream.concat(snapshotFiles().stream(), laterMigrations().stream()).toList()) {
            Files.copy(file, directory.resolve(file.getFileName()));
        }
        return directory;
    }


    static MigrationVersion version(Path file) {
        Matcher matcher = VERSION.matcher(file.getFileName().toString());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("마이그레이션 이름이 아니다: " + file);
        }
        return MigrationVersion.fromVersion(matcher.group(1).replace('_', '.'));
    }


    private static List<Path> migrationsAbove(Path directory) {
        MigrationVersion baseline = baselineVersion();
        return list(directory).filter(file -> version(file).isNewerThan(baseline.getVersion()))
            .sorted((left, right) -> version(left).compareTo(version(right))).toList();
    }


    /** 스키마 파일을 쓴다. 테이블은 이름 순이고 외래 키는 끝에 모은다. */
    static String renderSchema(Connection connection) throws SQLException {
        requireOnlyTables(connection);
        StringBuilder out = new StringBuilder(SCHEMA_HEADER);
        Map<String, List<String>> foreignKeys = new TreeMap<>();
        for (String table : tables(connection)) {
            String create = showCreate(connection, table);
            List<String> kept = new ArrayList<>();
            for (String line : AUTO_INCREMENT.matcher(create).replaceAll("").split("\n")) {
                line = portable(line);
                if (FOREIGN_KEY.matcher(line).matches()) {
                    foreignKeys.computeIfAbsent(table, key -> new ArrayList<>()).add(line.strip().replaceAll(",$", ""));
                } else {
                    kept.add(line);
                }
            }
            // 외래 키 줄을 빼면 닫는 괄호 바로 앞 줄에 쉼표가 남을 수 있다.
            int closing = kept.size() - 1;
            kept.set(closing - 1, kept.get(closing - 1).replaceAll(",$", ""));
            out.append(String.join("\n", kept)).append(";\n\n");
        }
        // H2 는 ALTER TABLE 하나에 ADD 를 여럿 받지 않는다.
        foreignKeys.forEach((table, keys) -> keys.forEach(key -> out.append("ALTER TABLE `").append(table).append("` ADD ")
            .append(key).append(";\n")));
        return out.toString().stripTrailing() + "\n";
    }


    /**
     * MySQL 의 {@code SHOW CREATE TABLE} 한 줄을 H2 MySQL 모드도 읽는 꼴로 바꾼다. 실제 MySQL 에서 같은 스키마가 되는지는 지문 비교가 본다.
     *
     * <p>생성 칸의 VIRTUAL 은 MySQL 의 기본값이라 뺀다. STORED 는 MySQL 만 실행하는 버전 주석으로 감싼다. H2 는 그 주석을 건너뛰고 생성 칸으로
     * 만든다. mysqldump 가 쓰는 방식이다.
     */
    static String portable(String line) {
        String result = CHARSET_INTRODUCER.matcher(line).replaceAll("'");
        Matcher generated = GENERATED_KIND.matcher(result);
        if (generated.matches()) {
            String rest = generated.group(3) == null ? "" : generated.group(3);
            String kind = "STORED".equals(generated.group(2)) ? " /*!50700 STORED */" : "";
            result = generated.group(1) + kind + rest;
        }
        return result;
    }


    /** 데이터 파일을 쓴다. 자동 번호는 적지 않고, 기억 이력은 문서 key 로 본문 줄을 찾는다. */
    static String renderData(Connection connection) throws SQLException {
        requireOnlyDataTables(connection);
        StringBuilder out = new StringBuilder(DATA_HEADER);
        Map<Long, String> memoryKeys = memoryKeys(connection);
        for (String table : List.of("memory", "memory_revision")) {
            Map<String, String> types = columnTypes(connection, table);
            Set<String> generated = generatedColumns(connection, table);
            String order = "memory".equals(table) ? "id" : "memory_id, revision";
            try (var statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT * FROM `" + table + "` ORDER BY " + order)) {
                ResultSetMetaData meta = rows.getMetaData();
                while (rows.next()) {
                    List<String> columns = new ArrayList<>();
                    List<String> values = new ArrayList<>();
                    for (int index = 1; index <= meta.getColumnCount(); index++) {
                        String column = meta.getColumnLabel(index);
                        if ("id".equals(column) || generated.contains(column)) {
                            continue;
                        }
                        columns.add("`" + column + "`");
                        Object value = rows.getObject(index);
                        if ("memory_revision".equals(table) && "memory_id".equals(column)) {
                            values.add(memoryLookup(memoryKeys.get(((Number)value).longValue())));
                        } else if (column.endsWith("memory_id") && value != null) {
                            throw new IllegalStateException("다른 기억을 번호로 가리키는 줄은 옮기지 못한다: " + table + "." + column);
                        } else if (value != null && TIME_TYPES.contains(types.get(column))) {
                            values.add("CURRENT_TIMESTAMP(6)");
                        } else {
                            values.add(literal(value, table + "." + column));
                        }
                    }
                    out.append("INSERT INTO `").append(table).append("` (").append(String.join(", ", columns))
                        .append(")\nVALUES (").append(String.join(", ", values)).append(");\n\n");
                }
            }
        }
        return out.toString().stripTrailing() + "\n";
    }


    /** 두 DB 의 스키마를 비교할 정렬된 지문이다. 자동 번호의 다음 값과 시각처럼 만드는 순간에 따라 달라지는 값은 넣지 않는다. */
    static List<String> fingerprint(Connection connection) throws SQLException {
        List<String> lines = new ArrayList<>();
        lines.addAll(query(connection, """
            SELECT CONCAT_WS('|', 'table', table_name, table_type, engine, row_format, table_collation, table_comment)
            FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name NOT LIKE ?
            ORDER BY table_name
            """, HISTORY_PATTERN));
        lines.addAll(query(connection, """
            SELECT CONCAT_WS('|', 'column', table_name, ordinal_position, column_name, column_type, is_nullable,
                IFNULL(column_default, '<null>'), extra, generation_expression,
                IFNULL(character_set_name, '-'), IFNULL(collation_name, '-'), column_comment)
            FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name NOT LIKE ?
            ORDER BY table_name, ordinal_position
            """, HISTORY_PATTERN));
        lines.addAll(query(connection, """
            SELECT CONCAT_WS('|', 'index', table_name, index_name, non_unique, seq_in_index, IFNULL(column_name, '-'),
                IFNULL(expression, '-'), IFNULL(sub_part, '-'), IFNULL(collation, '-'), index_type, is_visible, index_comment)
            FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name NOT LIKE ?
            ORDER BY table_name, index_name, seq_in_index
            """, HISTORY_PATTERN));
        lines.addAll(query(connection, """
            SELECT CONCAT_WS('|', 'foreign-key', k.table_name, k.constraint_name, k.ordinal_position, k.column_name,
                k.referenced_table_name, k.referenced_column_name, r.update_rule, r.delete_rule)
            FROM information_schema.key_column_usage k
            JOIN information_schema.referential_constraints r
              ON r.constraint_schema = k.constraint_schema AND r.constraint_name = k.constraint_name
             AND r.table_name = k.table_name
            WHERE k.table_schema = DATABASE() AND k.referenced_table_name IS NOT NULL
            ORDER BY k.table_name, k.constraint_name, k.ordinal_position
            """));
        lines.addAll(query(connection, """
            SELECT CONCAT_WS('|', 'check', t.table_name, t.constraint_name, c.check_clause, t.enforced)
            FROM information_schema.table_constraints t
            JOIN information_schema.check_constraints c
              ON c.constraint_schema = t.constraint_schema AND c.constraint_name = t.constraint_name
            WHERE t.table_schema = DATABASE() AND t.constraint_type = 'CHECK'
            ORDER BY t.table_name, t.constraint_name
            """));
        lines.addAll(otherObjects(connection));
        return lines;
    }


    /**
     * 기록 테이블을 뺀 모든 테이블의 줄을 정렬해 준다. 자동 번호와 시각은 빼고, 기억 이력의 본문 번호는 문서 key 로 바꾼다.
     */
    static List<String> rows(Connection connection) throws SQLException {
        Map<Long, String> memoryKeys = memoryKeys(connection);
        List<String> lines = new ArrayList<>();
        for (String table : tables(connection)) {
            Map<String, String> types = columnTypes(connection, table);
            try (var statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT * FROM `" + table + "`")) {
                ResultSetMetaData meta = rows.getMetaData();
                List<String> tableLines = new ArrayList<>();
                while (rows.next()) {
                    Map<String, String> values = new LinkedHashMap<>();
                    for (int index = 1; index <= meta.getColumnCount(); index++) {
                        String column = meta.getColumnLabel(index);
                        Object value = rows.getObject(index);
                        if ("id".equals(column)) {
                            continue;
                        }
                        if (TIME_TYPES.contains(types.get(column))) {
                            values.put(column, value == null ? "<null>" : "<time>");
                        } else if ("memory_revision".equals(table) && "memory_id".equals(column)) {
                            values.put(column, memoryKeys.get(((Number)value).longValue()));
                        } else {
                            values.put(column, value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : String.valueOf(value));
                        }
                    }
                    tableLines.add(table + "|" + values);
                }
                tableLines.sort(null);
                lines.addAll(tableLines);
            }
        }
        return lines;
    }


    static List<String> tables(Connection connection) throws SQLException {
        return query(connection, """
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND table_name NOT LIKE ?
            ORDER BY table_name
            """, HISTORY_PATTERN);
    }


    /** 줄이 있는 테이블이다. */
    static List<String> filledTables(Connection connection) throws SQLException {
        List<String> filled = new ArrayList<>();
        for (String table : tables(connection)) {
            if (!query(connection, "SELECT 1 FROM `" + table + "` LIMIT 1").isEmpty()) {
                filled.add(table);
            }
        }
        return filled;
    }


    private static void requireOnlyTables(Connection connection) throws SQLException {
        List<String> others = otherObjects(connection);
        if (!others.isEmpty()) {
            throw new IllegalStateException("스냅샷 생성기는 테이블만 옮긴다. 뷰, 트리거, 루틴, 이벤트를 옮기는 규칙을 먼저 더한다: " + others);
        }
    }


    private static void requireOnlyDataTables(Connection connection) throws SQLException {
        List<String> unexpected = filledTables(connection).stream().filter(table -> !DATA_TABLES.contains(table)).toList();
        if (!unexpected.isEmpty()) {
            throw new IllegalStateException("옛 사슬이 공용 playbook 말고도 줄을 남겼다. 스냅샷에 옮길지 정한다: " + unexpected);
        }
    }


    private static List<String> otherObjects(Connection connection) throws SQLException {
        List<String> lines = new ArrayList<>();
        lines.addAll(query(connection, """
            SELECT CONCAT('view|', table_name) FROM information_schema.views WHERE table_schema = DATABASE()
            """));
        lines.addAll(query(connection, """
            SELECT CONCAT('trigger|', trigger_name) FROM information_schema.triggers WHERE trigger_schema = DATABASE()
            """));
        lines.addAll(query(connection, """
            SELECT CONCAT('routine|', routine_name) FROM information_schema.routines WHERE routine_schema = DATABASE()
            """));
        lines.addAll(query(connection, """
            SELECT CONCAT('event|', event_name) FROM information_schema.events WHERE event_schema = DATABASE()
            """));
        lines.sort(null);
        return lines;
    }


    private static Map<Long, String> memoryKeys(Connection connection) throws SQLException {
        Map<Long, String> keys = new TreeMap<>();
        try (var statement = connection.createStatement();
            ResultSet rows = statement.executeQuery("SELECT id, scope, document_key FROM memory WHERE document_key IS NOT NULL")) {
            while (rows.next()) {
                keys.put(rows.getLong(1), rows.getString(2) + "|" + rows.getString(3));
            }
        }
        return keys;
    }


    private static String memoryLookup(String scopeAndKey) {
        if (scopeAndKey == null) {
            throw new IllegalStateException("문서 key 가 없는 기억에 이력이 있다. 스냅샷은 문서 key 로 본문 줄을 찾는다");
        }
        String[] parts = scopeAndKey.split("\\|", 2);
        return "(SELECT `id` FROM `memory` WHERE `scope` = " + literal(parts[0], "memory.scope")
            + " AND `document_key` = " + literal(parts[1], "memory.document_key") + ")";
    }


    /** 생성 칸은 넣을 수 없으므로 INSERT 에서 뺀다. 값은 MySQL 이 다시 계산한다. */
    private static Set<String> generatedColumns(Connection connection, String table) throws SQLException {
        try (var statement = connection.prepareStatement("""
            SELECT column_name FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = ? AND generation_expression <> ''
            """)) {
            statement.setString(1, table);
            Set<String> columns = new HashSet<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    columns.add(rows.getString(1));
                }
            }
            return columns;
        }
    }


    private static Map<String, String> columnTypes(Connection connection, String table) throws SQLException {
        Map<String, String> types = new LinkedHashMap<>();
        try (var statement = connection.prepareStatement("""
            SELECT column_name, data_type FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = ? ORDER BY ordinal_position
            """)) {
            statement.setString(1, table);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    types.put(rows.getString(1), rows.getString(2).toLowerCase());
                }
            }
        }
        return types;
    }


    /**
     * 값을 MySQL 과 H2 가 같게 읽는 SQL 글자로 바꾼다. 역슬래시는 두 DB 가 다르게 읽고, `${` 는 Flyway 가 자리 값으로 바꾸려 하므로 거절한다.
     */
    private static String literal(Object value, String subject) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean flag) {
            return flag ? "1" : "0";
        }
        if (value instanceof Number number) {
            return number.toString();
        }
        if (value instanceof byte[] bytes) {
            return "X'" + HexFormat.of().formatHex(bytes) + "'";
        }
        String text = value.toString();
        if (text.contains("\\") || text.contains("${")) {
            throw new IllegalStateException("두 DB 가 다르게 읽는 글자가 있다. 생성기에 규칙을 먼저 더한다: " + subject);
        }
        return "'" + text.replace("'", "''") + "'";
    }


    private static String showCreate(Connection connection, String table) throws SQLException {
        try (var statement = connection.createStatement();
            ResultSet rows = statement.executeQuery("SHOW CREATE TABLE `" + table + "`")) {
            rows.next();
            return rows.getString(2);
        }
    }


    private static List<String> query(Connection connection, String sql, String... parameters) throws SQLException {
        List<String> values = new ArrayList<>();
        try (var statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setString(index + 1, parameters[index]);
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    values.add(rows.getString(1));
                }
            }
        }
        return values;
    }


    static void write(Path file, String content) throws IOException {
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
