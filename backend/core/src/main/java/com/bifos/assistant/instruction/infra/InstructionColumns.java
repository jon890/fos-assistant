package com.bifos.assistant.instruction.infra;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 지시문을 읽는 표와 칸이 DB 에 있는지 본다. 마이그레이션을 돌리지 않는 배포 전 확인이 처음 배포할 때를 가린다. */
@Component
@RequiredArgsConstructor
public class InstructionColumns {

    /** {@link InstructionRepository} 의 읽기 쿼리가 쓰는 칸이다. */
    private static final Map<String, List<String>> READ = new TreeMap<>(Map.of(
        "memory", List.of("id", "service_document_key", "document_key", "revision", "content"),
        "memory_revision", List.of("memory_id", "reason")));

    private final JdbcTemplate jdbc;


    /** 아직 없는 칸을 {@code 표.칸} 으로 준다. 모두 있으면 빈 목록이다. */
    public List<String> missing() {
        return READ.entrySet().stream().flatMap(table -> {
            Set<String> found = columnsOf(table.getKey());
            return table.getValue().stream().filter(column -> !found.contains(column)).map(column -> table.getKey() + "." + column);
        }).toList();
    }


    private Set<String> columnsOf(String table) {
        Set<String> columns = new HashSet<>();
        jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = SCHEMA() AND LOWER(table_name) = ?", String.class, table)
            .forEach(column -> columns.add(column.toLowerCase(Locale.ROOT)));
        return columns;
    }
}
