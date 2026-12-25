package com.bifos.assistant.memory.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * {@code memory_capture.replaced_memory_ids} 의 JSON 배열 텍스트와 번호 목록을 왕복시킨다.
 *
 * <p>빈 목록은 {@code NULL} 로 쓰고 {@code NULL} 은 빈 목록으로 읽는다. 합치기가 아닌 기록이 칸을 채우지 않게 한다. 모양이 어긋나면 침묵하지 않고
 * 실패한다.
 */
@Converter
public class ReplacedMemoryIdsConverter extends JsonColumnConverter<List<Long>> {

    @Override
    protected String write(List<Long> ids) {
        return ids.isEmpty() ? null : super.write(ids);
    }


    @Override
    protected List<Long> absent() {
        return List.of();
    }


    @Override
    protected List<Long> read(String column) {
        if (column.isBlank()) {
            return List.of();
        }
        JsonNode root = JSON.readTree(column);
        if (!root.isArray()) {
            throw new IllegalStateException("memory_capture.replaced_memory_ids has an unexpected shape");
        }
        List<Long> ids = new ArrayList<>();
        for (JsonNode node : root) {
            if (!node.isIntegralNumber()) {
                throw new IllegalStateException("memory_capture.replaced_memory_ids has an unexpected shape");
            }
            ids.add(node.longValue());
        }
        return List.copyOf(ids);
    }
}
