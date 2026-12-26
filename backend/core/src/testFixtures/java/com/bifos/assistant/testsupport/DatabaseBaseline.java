package com.bifos.assistant.testsupport;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.sql.DataSource;

/**
 * 어느 순간의 DB 에 있던 줄이다. 그 뒤에 더하거나 지우거나 고친 줄을 {@link #restore} 가 되돌린다.
 *
 * <p>표의 목록은 DB 에서 읽는다. 그때 비어 있던 표는 줄이 생긴 것만 골라 비우고, 줄이 있던 표는 지금 줄과 견줘 달라진 줄만 고친다.
 * {@code TRUNCATE} 는 쓰지 않는다. 자동 번호가 처음으로 돌아가면 번호를 열쇠로 쥔 메모리 캐시가 다음 검사의 새 줄과 겹친다.
 */
final class DatabaseBaseline {

    private final String findFilled;
    private final List<FilledTable> filled;


    private DatabaseBaseline(String findFilled, List<FilledTable> filled) {
        this.findFilled = findFilled;
        this.filled = filled;
    }


    static DatabaseBaseline capture(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            List<String> tables = tables(connection);
            Set<String> withRows = new HashSet<>(filledAmong(connection, findFilled(connection, tables)));
            List<FilledTable> filled = new ArrayList<>();
            for (String table : tables) {
                if (withRows.contains(table)) {
                    filled.add(FilledTable.capture(connection, table));
                }
            }
            List<String> empty = tables.stream().filter(table -> !withRows.contains(table)).toList();
            return new DatabaseBaseline(findFilled(connection, empty), filled);
        }
    }


    /** 한 트랜잭션으로 되돌린다. 지우는 순서를 표의 관계에서 찾지 않으려고 그동안 외래 키 검사를 끈다. */
    void restore(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            List<String> added = filledAmong(connection, findFilled);
            Map<FilledTable, Map<List<Object>, List<Object>>> changed = new LinkedHashMap<>();
            for (FilledTable table : filled) {
                Map<List<Object>, List<Object>> now = table.read(connection);
                if (!now.equals(table.rows())) {
                    changed.put(table, now);
                }
            }
            if (added.isEmpty() && changed.isEmpty()) {
                return;
            }
            boolean autoCommit = connection.getAutoCommit();
            checkForeignKeys(connection, false);
            try {
                connection.setAutoCommit(false);
                for (String table : added) {
                    execute(connection, "DELETE FROM " + quoted(connection, table));
                }
                for (Map.Entry<FilledTable, Map<List<Object>, List<Object>>> entry : changed.entrySet()) {
                    entry.getKey().putBack(connection, entry.getValue());
                }
                connection.commit();
            } catch (SQLException | RuntimeException ex) {
                connection.rollback();
                throw ex;
            } finally {
                connection.setAutoCommit(autoCommit);
                checkForeignKeys(connection, true);
            }
        }
    }


    private static List<String> tables(Connection connection) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (ResultSet found = connection.getMetaData()
            .getTables(connection.getCatalog(), connection.getSchema(), "%", new String[] {"TABLE", "BASE TABLE"})) {
            while (found.next()) {
                tables.add(found.getString("TABLE_NAME"));
            }
        }
        if (tables.isEmpty()) {
            throw new IllegalStateException("검사 DB 에 표가 없다. 스키마를 만들기 전에 기준 상태를 떴다");
        }
        return tables;
    }


    /** 예약어와 겹치는 이름도 쓸 수 있게 그 DB 의 따옴표로 감싼다. */
    private static String quoted(Connection connection, String name) throws SQLException {
        String quote = connection.getMetaData().getIdentifierQuoteString();
        return quote + name + quote;
    }


    /** 줄이 있는 표의 이름을 고르는 질의다. 표마다 묻지 않고 한 번에 묻는다. */
    private static String findFilled(Connection connection, Collection<String> tables) throws SQLException {
        String quote = connection.getMetaData().getIdentifierQuoteString();
        return tables.stream()
            .map(table -> "SELECT '" + table + "' WHERE EXISTS (SELECT 1 FROM " + quote + table + quote + ")")
            .collect(Collectors.joining(" UNION ALL "));
    }


    private static List<String> filledAmong(Connection connection, String query) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet found = statement.executeQuery(query)) {
            while (found.next()) {
                names.add(found.getString(1));
            }
        }
        return names;
    }


    private static void checkForeignKeys(Connection connection, boolean on) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName();
        execute(connection, switch (product) {
            case "H2" -> "SET REFERENTIAL_INTEGRITY " + (on ? "TRUE" : "FALSE");
            case "MySQL" -> "SET FOREIGN_KEY_CHECKS = " + (on ? 1 : 0);
            default -> throw new IllegalStateException("외래 키 검사를 끄는 법을 모르는 DB 다: " + product);
        });
    }


    private static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }


    /**
     * 기준 상태에 줄이 있던 표다.
     *
     * @param name 따옴표로 감싼 표 이름이다
     * @param columns 따옴표로 감싼 칸 이름이다. 값을 넣을 수 있는 칸이다. DB 가 계산하는 칸은 뺀다
     * @param keys 줄을 가리키는 칸의 {@code columns} 안 자리다. 기본 키가 없으면 모든 칸이다
     * @param rows 열쇠 칸의 값마다 그 줄의 값이다
     */
    private record FilledTable(String name, List<String> columns, List<Integer> keys, Map<List<Object>, List<Object>> rows) {

        static FilledTable capture(Connection connection, String name) throws SQLException {
            DatabaseMetaData meta = connection.getMetaData();
            List<String> columns = new ArrayList<>();
            try (ResultSet found = meta.getColumns(connection.getCatalog(), connection.getSchema(), name, "%")) {
                while (found.next()) {
                    if (!"YES".equals(found.getString("IS_GENERATEDCOLUMN"))) {
                        columns.add(quoted(connection, found.getString("COLUMN_NAME")));
                    }
                }
            }
            List<Integer> keys = new ArrayList<>();
            try (ResultSet found = meta.getPrimaryKeys(connection.getCatalog(), connection.getSchema(), name)) {
                while (found.next()) {
                    keys.add(columns.indexOf(quoted(connection, found.getString("COLUMN_NAME"))));
                }
            }
            if (keys.isEmpty()) {
                for (int index = 0; index < columns.size(); index++) {
                    keys.add(index);
                }
            }
            FilledTable shape = new FilledTable(quoted(connection, name), List.copyOf(columns), List.copyOf(keys), Map.of());
            return new FilledTable(shape.name(), shape.columns(), shape.keys(), shape.read(connection));
        }


        Map<List<Object>, List<Object>> read(Connection connection) throws SQLException {
            Map<List<Object>, List<Object>> found = new LinkedHashMap<>();
            try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT " + String.join(", ", columns) + " FROM " + name)) {
                ResultSetMetaData meta = result.getMetaData();
                while (result.next()) {
                    List<Object> row = new ArrayList<>(columns.size());
                    for (int index = 1; index <= columns.size(); index++) {
                        row.add(value(result, index, meta.getColumnType(index)));
                    }
                    found.put(keyOf(row), row);
                }
            }
            return found;
        }


        /** 더한 줄은 지우고, 고친 줄은 지우고 다시 넣고, 지운 줄은 다시 넣는다. */
        void putBack(Connection connection, Map<List<Object>, List<Object>> now) throws SQLException {
            List<List<Object>> stale = now.entrySet().stream()
                .filter(entry -> !entry.getValue().equals(rows.get(entry.getKey())))
                .map(Map.Entry::getKey)
                .toList();
            List<List<Object>> missing = rows.entrySet().stream()
                .filter(entry -> !entry.getValue().equals(now.get(entry.getKey())))
                .map(Map.Entry::getValue)
                .toList();
            String sameKey = keys.stream().map(index -> columns.get(index) + " = ?").collect(Collectors.joining(" AND "));
            batch(connection, "DELETE FROM " + name + " WHERE " + sameKey, stale);
            batch(connection, "INSERT INTO " + name + " (" + String.join(", ", columns) + ") VALUES ("
                + columns.stream().map(column -> "?").collect(Collectors.joining(", ")) + ")", missing);
        }


        private List<Object> keyOf(List<Object> row) {
            return keys.stream().map(row::get).collect(Collectors.toCollection(ArrayList::new));
        }


        private static void batch(Connection connection, String sql, List<List<Object>> parameters) throws SQLException {
            if (parameters.isEmpty()) {
                return;
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (List<Object> values : parameters) {
                    for (int index = 0; index < values.size(); index++) {
                        Object value = values.get(index);
                        statement.setObject(index + 1, value instanceof ByteBuffer bytes ? bytes.array() : value);
                    }
                    statement.addBatch();
                }
                statement.executeBatch();
            }
        }


        /** 값으로 견줄 수 있고 그대로 다시 넣을 수 있는 모양으로 읽는다. 배열과 LOB 는 같은 내용이어도 같지 않다. */
        private static Object value(ResultSet result, int index, int type) throws SQLException {
            return switch (type) {
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> {
                    byte[] bytes = result.getBytes(index);
                    yield bytes == null ? null : ByteBuffer.wrap(bytes);
                }
                case Types.CLOB, Types.NCLOB, Types.LONGVARCHAR, Types.LONGNVARCHAR -> result.getString(index);
                default -> {
                    Object value = result.getObject(index);
                    yield value instanceof byte[] bytes ? ByteBuffer.wrap(bytes) : value;
                }
            };
        }
    }
}
