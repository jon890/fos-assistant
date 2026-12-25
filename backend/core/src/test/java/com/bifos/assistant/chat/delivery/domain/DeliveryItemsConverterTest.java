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
        List<DeliveryItem> items = converter.convertToEntityAttribute(STORED);

        assertThat(items).containsExactly(new DeliveryItem("DELEGATION", "31"), new DeliveryItem("WORK", "work-7"));
        assertThat(converter.convertToDatabaseColumn(items)).isEqualTo(STORED);
        assertThat(converter.convertToDatabaseColumn(List.of())).isEqualTo("{\"version\":1,\"items\":[]}");
    }


    @Test
    @DisplayName("모르는 칸은 넘기고 출처나 이름이 없는 항목은 뺀다")
    void skipsUnknownFieldsAndIncompleteItems() {
        assertThat(converter.convertToEntityAttribute("{\"version\":1,\"later\":true,\"items\":[{\"source\":\"WORK\",\"resultKey\":\"1\",\"later\":2},"
            + "{\"source\":\"WORK\"},{\"resultKey\":\"2\"},null]}")).containsExactly(new DeliveryItem("WORK", "1"));
    }


    @Test
    @DisplayName("NULL, 다른 버전, 없는 항목, 깨진 글은 빈 목록으로 읽는다")
    void readsUnreadableAsEmpty() {
        assertThat(converter.convertToEntityAttribute(null)).isEmpty();
        for (String broken : List.of("", "{", "null", "[]", "{\"version\":1}", "{\"version\":2,\"items\":[{\"source\":\"WORK\",\"resultKey\":\"1\"}]}")) {
            assertThat(converter.convertToEntityAttribute(broken)).as(broken).isEmpty();
        }
    }
}
