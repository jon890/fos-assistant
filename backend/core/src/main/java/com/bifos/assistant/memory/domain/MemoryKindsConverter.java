package com.bifos.assistant.memory.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code memory.kinds} 의 JSON 배열 텍스트와 종류를 왕복시킨다. 종류가 없으면 {@code NULL} 로 쓴다.
 *
 * <p>읽을 때 모르는 key 는 그 key 만 버린다. 표시 하나 때문에 그 사용자의 기억 전체를 읽지 못하면 안 된다. 배열이 아니면 실패한다.
 */
@Converter
public class MemoryKindsConverter implements AttributeConverter<MemoryKinds, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Override
    public String convertToDatabaseColumn(MemoryKinds kinds) {
        return kinds == null || kinds.isEmpty() ? null : JSON.writeValueAsString(kinds.keys());
    }


    @Override
    public MemoryKinds convertToEntityAttribute(String column) {
        if (column == null || column.isBlank()) {
            return MemoryKinds.NONE;
        }
        JsonNode root = JSON.readTree(column);
        if (!root.isArray()) {
            throw new IllegalStateException("memory.kinds has an unexpected shape");
        }
        List<String> keys = new ArrayList<>();
        root.forEach(node -> keys.add(node.asString("")));
        return MemoryKinds.ofKnownKeys(keys);
    }
}
