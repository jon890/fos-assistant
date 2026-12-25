package com.bifos.assistant.chat.delivery.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;

/**
 * 묶음에 든 결과들을 {@code result_delivery.items_json} 에 왕복시킨다. 모양은 버전 1 의
 * {@code {"version":1,"items":[{"source":..,"resultKey":..}]}} 이고 항목은 넣은 순서다.
 *
 * <p>버전이 다르거나 모양이 깨졌으면 경고를 남기고 빈 목록으로 읽는다. 묶음 하나 때문에 그 대화의 이력을 읽지 못하면 안 된다. 다시 전달은 남은 항목이 없어
 * 거절한다. 출처나 이름이 없는 항목은 뺀다.
 */
@Slf4j
@Converter
public class DeliveryItemsConverter extends JsonColumnConverter<List<DeliveryItem>> {

    private static final int VERSION = 1;


    @Override
    protected String write(List<DeliveryItem> items) {
        return JSON.writeValueAsString(new Stored(VERSION, items));
    }


    @Override
    protected List<DeliveryItem> read(String column) {
        try {
            Stored stored = JSON.readValue(column, Stored.class);
            if (stored != null && stored.version() == VERSION && stored.items() != null) {
                return stored.items().stream()
                    .filter(item -> item != null && item.source() != null && item.resultKey() != null)
                    .toList();
            }
            log.warn("result_delivery.items_json 의 버전이나 항목이 없어 빈 목록으로 읽는다");
        } catch (JacksonException ex) {
            log.warn("result_delivery.items_json 을 읽지 못해 빈 목록으로 읽는다 kind={}", ex.getClass().getSimpleName());
        }
        return List.of();
    }


    @Override
    protected List<DeliveryItem> absent() {
        return List.of();
    }


    /** 저장 모양이다. */
    private record Stored(int version, List<DeliveryItem> items) {
    }
}
