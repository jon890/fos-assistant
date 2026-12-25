package com.bifos.assistant.chat.delivery.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.Converter;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;

/**
 * {@link DeliveryItems} 를 {@code result_delivery.items_json} 에 원문 그대로 왕복시킨다. 모양은 버전 1 의
 * {@code {"version":1,"items":[{"source":..,"resultKey":..}],"earlierRuns":[..]}} 이고 항목은 넣은 순서다. {@code earlierRuns} 는
 * 다시 전달한 묶음에만 있다.
 *
 * <p>버전이 다르거나 모양이 깨졌으면 경고를 남기고 빈 목록으로 읽는다. 묶음 하나 때문에 그 대화의 이력을 읽지 못하면 안 된다. 다시 전달은 남은 항목이 없어
 * 거절한다. 출처나 이름이 없는 항목은 뺀다.
 */
@Slf4j
@Converter
public class DeliveryItemsConverter extends JsonColumnConverter<DeliveryItems> {

    private static final int VERSION = 1;


    /** 새로 적을 값이다. */
    static DeliveryItems written(List<DeliveryItem> items, List<Long> earlierRuns) {
        String json = JSON.writeValueAsString(new Stored(VERSION, items, earlierRuns.isEmpty() ? null : earlierRuns));
        return new DeliveryItems(List.copyOf(items), earlierRuns, json, true);
    }


    @Override
    protected String write(DeliveryItems value) {
        return value.json();
    }


    @Override
    protected DeliveryItems read(String column) {
        try {
            Stored stored = JSON.readValue(column, Stored.class);
            if (stored != null && stored.version() == VERSION && stored.items() != null) {
                List<DeliveryItem> items = stored.items().stream()
                    .filter(item -> item != null && item.source() != null && item.resultKey() != null)
                    .toList();
                return new DeliveryItems(items, stored.earlierRuns() == null ? List.of() : stored.earlierRuns(), column, true);
            }
            log.warn("result_delivery.items_json 의 버전이나 항목이 없어 빈 목록으로 읽는다");
        } catch (JacksonException ex) {
            log.warn("result_delivery.items_json 을 읽지 못해 빈 목록으로 읽는다 kind={}", ex.getClass().getSimpleName());
        }
        return new DeliveryItems(List.of(), List.of(), column, false);
    }


    /** 저장 모양이다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record Stored(int version, List<DeliveryItem> items, List<Long> earlierRuns) {
    }
}
