package com.bifos.assistant.task.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.List;
import tools.jackson.core.type.TypeReference;

/** {@code task_run.directed_writes} 의 JSON 배열과 도구 등록 이름 목록을 왕복시킨다. 빈 목록은 {@code NULL} 이다. 모양이 어긋나면 실패한다. */
@Converter
public class DirectedWritesConverter extends JsonColumnConverter<List<String>> {

    private static final TypeReference<List<String>> NAMES = new TypeReference<>() {
    };


    @Override
    protected String write(List<String> names) {
        return names.isEmpty() ? null : super.write(names);
    }


    @Override
    protected List<String> read(String column) {
        return List.copyOf(JSON.readValue(column, NAMES));
    }


    @Override
    protected List<String> absent() {
        return List.of();
    }
}
