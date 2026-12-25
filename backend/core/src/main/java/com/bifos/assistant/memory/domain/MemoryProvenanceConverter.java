package com.bifos.assistant.memory.domain;

import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code memory.provenance} 의 JSON 과 {@link MemoryProvenance} 를 왕복시킨다. 모양은 {@code {"version":1,"marks":[...]}} 다.
 *
 * <p>빈 표시는 {@code NULL} 로 쓰고 {@code NULL} 은 빈 표시로 읽는다. 모양이 어긋나면 침묵하지 않고 실패한다.
 */
@Converter
public class MemoryProvenanceConverter implements AttributeConverter<MemoryProvenance, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int VERSION = 1;


    @JsonPropertyOrder({"version", "marks"})
    private record StoredMarks(int version, List<StoredMark> marks) {
    }

    @JsonPropertyOrder({"kind", "conversationId", "executionId", "at"})
    private record StoredMark(Kind kind, Long conversationId, Long executionId, String at) {
    }


    @Override
    public String convertToDatabaseColumn(MemoryProvenance provenance) {
        if (provenance == null || provenance.isEmpty()) {
            return null;
        }
        List<StoredMark> marks = provenance.marks().stream()
            .map(mark -> new StoredMark(mark.kind(), mark.conversationId(), mark.executionId(), mark.at().toString()))
            .toList();
        return JSON.writeValueAsString(new StoredMarks(VERSION, marks));
    }


    @Override
    public MemoryProvenance convertToEntityAttribute(String column) {
        if (column == null || column.isBlank()) {
            return MemoryProvenance.NONE;
        }
        JsonNode root = JSON.readTree(column);
        JsonNode marks = root.path("marks");
        if (root.path("version").asInt(0) != VERSION || !marks.isArray()) {
            throw shape();
        }
        List<Mark> result = new ArrayList<>();
        for (JsonNode node : marks) {
            if (!node.path("kind").isString() || !node.path("at").isString()) {
                throw shape();
            }
            result.add(new Mark(
                Kind.valueOf(node.path("kind").asString()),
                idOf(node.path("conversationId")),
                idOf(node.path("executionId")),
                Instant.parse(node.path("at").asString())));
        }
        return new MemoryProvenance(result);
    }


    private static Long idOf(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber()) {
            throw shape();
        }
        return node.longValue();
    }


    private static IllegalStateException shape() {
        return new IllegalStateException("memory.provenance has an unexpected shape");
    }
}
