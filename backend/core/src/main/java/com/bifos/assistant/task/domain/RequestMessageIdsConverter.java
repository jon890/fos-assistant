package com.bifos.assistant.task.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.List;
import tools.jackson.core.type.TypeReference;

/** {@code task.request_message_ids} 의 JSON 배열과 메시지 번호 목록을 왕복시킨다. 빈 목록은 {@code NULL} 이다. 모양이 어긋나면 실패한다. */
@Converter
public class RequestMessageIdsConverter extends JsonColumnConverter<List<Long>> {

    private static final TypeReference<List<Long>> IDS = new TypeReference<>() {
    };


    @Override
    protected String write(List<Long> ids) {
        return ids.isEmpty() ? null : super.write(ids);
    }


    @Override
    protected List<Long> read(String column) {
        return List.copyOf(JSON.readValue(column, IDS));
    }


    @Override
    protected List<Long> absent() {
        return List.of();
    }
}
