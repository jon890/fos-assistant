package com.bifos.assistant.usage.responsetime.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.EnumMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * {@code agent_execution.response_prep_json} 을 {@link PrepBreakdown} 으로 읽는다. 쓰는 모양은 {@link PrepBreakdown#json} 이 갖는다.
 *
 * <p>글에 없는 칸은 {@link PrepBreakdown#parts} 에도 넣지 않는다. 그 칸을 남기기 전의 실행과 0 을 구별한다. 읽지 못하면 경고를 남기고 null 이다.
 */
@Slf4j
@Converter
public class PrepBreakdownConverter extends JsonColumnConverter<PrepBreakdown> {

    @Override
    protected String write(PrepBreakdown value) {
        return value.json();
    }


    @Override
    protected PrepBreakdown read(String column) {
        try {
            JsonNode node = JSON.readTree(column);
            Map<PrepPart, Long> parts = new EnumMap<>(PrepPart.class);
            for (PrepPart part : PrepPart.values()) {
                JsonNode value = node.get(part.key());
                if (value != null) {
                    parts.put(part, value.asLong());
                }
            }
            return new PrepBreakdown(parts, node.path("other").asLong(), node.path("total").asLong());
        } catch (RuntimeException ex) {
            log.warn("준비 내역을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }
}
