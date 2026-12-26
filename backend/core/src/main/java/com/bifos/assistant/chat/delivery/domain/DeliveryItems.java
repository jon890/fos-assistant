package com.bifos.assistant.chat.delivery.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.stream.Stream;

/**
 * 묶음에 든 결과들과 다시 전달하기 전 시도들의 실행 번호다. {@code result_delivery.items_json} 의 모양
 * {@code {"version":1,"items":[{"source":..,"resultKey":..}],"earlierRuns":[..]}} 그대로다.
 *
 * @param version 모양의 버전. 지금은 {@link #VERSION} 이다
 * @param items 묶음에 든 결과들이다. 넣은 순서다
 * @param earlierRuns 앞선 시도들의 실행 번호다. 다시 전달한 적이 없으면 비어 있고 저장하지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeliveryItems(int version, List<DeliveryItem> items, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Long> earlierRuns) {


    private static final int VERSION = 1;

    public DeliveryItems {
        items = List.copyOf(items);
        earlierRuns = earlierRuns == null ? List.of() : List.copyOf(earlierRuns);
    }


    static DeliveryItems of(List<DeliveryItem> items) {
        return new DeliveryItems(VERSION, items, List.of());
    }


    /** 그 실행 번호를 앞선 시도로 더한다. 실행 줄이 없는 시도면 그대로다. */
    DeliveryItems withEarlierRun(Long executionId) {
        return executionId == null ? this
            : new DeliveryItems(version, items, Stream.concat(earlierRuns.stream(), Stream.of(executionId)).toList());
    }
}
