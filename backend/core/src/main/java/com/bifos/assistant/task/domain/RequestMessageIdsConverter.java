package com.bifos.assistant.task.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.List;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** {@code task.request_message_ids} 의 JSON 배열과 메시지 번호 목록을 왕복시킨다. 빈 목록은 {@code NULL} 이다. 모양이 어긋나면 실패한다. */
@Converter
public class RequestMessageIdsConverter implements AttributeConverter<List<Long>, String> {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<Long>> IDS = new TypeReference<>() {
    };


    @Override
    public String convertToDatabaseColumn(List<Long> ids) {
        return ids == null || ids.isEmpty() ? null : JSON.writeValueAsString(ids);
    }


    @Override
    public List<Long> convertToEntityAttribute(String column) {
        return column == null ? List.of() : List.copyOf(JSON.readValue(column, IDS));
    }
}
