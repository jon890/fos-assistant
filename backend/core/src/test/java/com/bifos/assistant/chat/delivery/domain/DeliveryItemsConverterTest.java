package com.bifos.assistant.chat.delivery.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DeliveryItemsConverterTest {

    private static final String STORED = "{\"version\":1,\"items\":[{\"source\":\"DELEGATION\",\"resultKey\":\"31\"},"
        + "{\"source\":\"WORK\",\"resultKey\":\"work-7\"}]}";

    private final DeliveryItemsConverter converter = new DeliveryItemsConverter();


    @Test
    @DisplayName("저장된 항목을 넣은 순서로 읽고 다시 쓰면 같은 글이다")
    void rewritesStoredText() {
        DeliveryItems read = converter.convertToEntityAttribute(STORED);
        List<DeliveryItem> items = List.of(new DeliveryItem("DELEGATION", "31"), new DeliveryItem("WORK", "work-7"));

        assertThat(read.items()).isEqualTo(items);
        assertThat(read.earlierRuns()).isEmpty();
        assertThat(converter.convertToDatabaseColumn(read)).isEqualTo(STORED);
        assertThat(DeliveryItems.of(items)).isEqualTo(read);
        assertThat(DeliveryItems.of(List.of()).json()).isEqualTo("{\"version\":1,\"items\":[]}");
    }


    @Test
    @DisplayName("다시 전달하면 앞선 시도의 실행 번호를 차례로 더하고 항목은 그대로다")
    void addsEarlierRuns() {
        DeliveryItems again = converter.convertToEntityAttribute(STORED).withEarlierRun(5L).withEarlierRun(9L);

        assertThat(again.json()).isEqualTo(STORED.substring(0, STORED.length() - 1) + ",\"earlierRuns\":[5,9]}");
        assertThat(converter.convertToEntityAttribute(again.json())).isEqualTo(again);
        assertThat(again.withEarlierRun(null)).isEqualTo(again);
    }


    @Test
    @DisplayName("모르는 칸은 넘기고 출처나 이름이 없는 항목은 뺀다")
    void skipsUnknownFieldsAndIncompleteItems() {
        assertThat(converter.convertToEntityAttribute("{\"version\":1,\"later\":true,\"items\":[{\"source\":\"WORK\",\"resultKey\":\"1\",\"later\":2},"
            + "{\"source\":\"WORK\"},{\"resultKey\":\"2\"},null]}").items()).containsExactly(new DeliveryItem("WORK", "1"));
    }


    @Test
    @DisplayName("다른 버전, 없는 항목, 깨진 글은 빈 목록으로 읽고, 다시 전달해도 저장된 글을 바꾸지 않는다")
    void keepsUnreadableText() {
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        for (String broken : List.of("", "{", "null", "[]", "{\"version\":1}", "{\"version\":2,\"items\":[{\"source\":\"WORK\",\"resultKey\":\"1\"}]}")) {
            DeliveryItems read = converter.convertToEntityAttribute(broken);

            assertThat(read.items()).as(broken).isEmpty();
            assertThat(converter.convertToDatabaseColumn(read.withEarlierRun(5L))).isEqualTo(broken);
        }
    }
}
