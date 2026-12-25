package com.bifos.assistant.chat.delivery.domain;

import java.util.List;
import java.util.stream.Stream;

/**
 * 묶음에 든 결과들과 다시 전달하기 전 시도들의 실행 번호다. 저장된 글을 함께 쥔다.
 *
 * <p>글을 쥐는 까닭은 다시 전달이 이 칸도 함께 쓰기 때문이다. 읽지 못한 글을 빈 목록으로 다시 쓰면 저장된 내용이 지워진다.
 *
 * @param items 묶음에 든 결과들이다. 넣은 순서다. 읽지 못하면 비어 있다
 * @param earlierRuns 앞선 시도들의 실행 번호다. 다시 전달한 적이 없으면 비어 있다
 * @param json 저장된 글
 * @param readable 저장된 글을 읽었는가
 */
public record DeliveryItems(List<DeliveryItem> items, List<Long> earlierRuns, String json, boolean readable) {

    static DeliveryItems of(List<DeliveryItem> items) {
        return DeliveryItemsConverter.written(items, List.of());
    }


    /** 그 실행 번호를 앞선 시도로 더한다. 실행 줄이 없는 시도거나 읽지 못한 글이면 그대로다. */
    DeliveryItems withEarlierRun(Long executionId) {
        return executionId == null || !readable ? this
            : DeliveryItemsConverter.written(items, Stream.concat(earlierRuns.stream(), Stream.of(executionId)).toList());
    }
}
