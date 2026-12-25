package com.bifos.assistant.usage.responsetime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrepBreakdownConverterTest {

    private final PrepBreakdownConverter converter = new PrepBreakdownConverter();


    @Test
    @DisplayName("저장된 준비 내역은 요약 칸이 있든 없든 읽어 다시 쓰면 같은 글이다")
    void rewritesStoredText() {
        for (String stored : List.of("{\"wait\":0,\"summary\":70,\"save\":1,\"context\":2,\"memory\":3,\"tier\":4,\"other\":20,\"total\":100}",
            "{\"wait\":0,\"save\":12,\"context\":30,\"memory\":40,\"tier\":5,\"other\":13,\"total\":100}")) {
            assertThat(converter.convertToDatabaseColumn(converter.convertToEntityAttribute(stored))).isEqualTo(stored);
        }
    }


    @Test
    @DisplayName("없는 칸은 0 으로 읽되 없었다는 것을 구별하고 모르는 칸은 넘긴다")
    void distinguishesMissingPart() {
        PrepBreakdown read = converter.convertToEntityAttribute("{\"wait\":5,\"later\":9,\"total\":20}");

        assertThat(read).isEqualTo(new PrepBreakdown(Map.of(PrepPart.WAIT, 5L), 0, 20));
        assertThat(read.part(PrepPart.SUMMARY)).isZero();
        assertThat(read.parts()).doesNotContainKey(PrepPart.SUMMARY);
    }


    @Test
    @DisplayName("NULL 과 깨진 글은 null 이다")
    void readsNullAndBrokenAsNull() {
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToEntityAttribute("{\"wait\":")).isNull();
        assertThat(converter.convertToEntityAttribute("{\"wait\":\"길다\"}")).isNull();
    }
}
