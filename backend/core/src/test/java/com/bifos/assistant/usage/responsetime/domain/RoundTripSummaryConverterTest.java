package com.bifos.assistant.usage.responsetime.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RoundTripSummaryConverterTest {

    private static final String STORED = "{\"perRunMedian\":3,\"durationMedianMs\":null,\"cacheReadTokens\":10,\"cacheInputTokens\":40,"
        + "\"missingRuns\":1,\"cacheUnknownCalls\":2,\"toolTimeMedianMs\":1200,\"toolTimeUnknownCalls\":0,\"describeRoundTrips\":null}";

    private final RoundTripSummaryConverter converter = new RoundTripSummaryConverter();


    @Test
    @DisplayName("저장된 왕복 집계를 읽어 다시 쓰면 같은 글이다")
    void rewritesStoredText() {
        RoundTripSummary read = converter.convertToEntityAttribute(STORED);

        assertThat(read).isEqualTo(new RoundTripSummary(3L, null, 10, 40, 1, 2, 1200L, 0, null));
        assertThat(converter.convertToDatabaseColumn(read)).isEqualTo(STORED);
    }


    @Test
    @DisplayName("도구 시간을 더하기 전의 집계는 뒤 세 칸이 null 이고 모르는 칸은 넘긴다")
    void readsOldSummary() {
        assertThat(converter.convertToEntityAttribute("{\"perRunMedian\":3,\"cacheReadTokens\":10,\"later\":1}"))
            .isEqualTo(new RoundTripSummary(3L, null, 10, 0, 0, 0, null, null, null));
    }


    @Test
    @DisplayName("NULL 과 깨진 글은 null 이다")
    void readsNullAndBrokenAsNull() {
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToEntityAttribute("{")).isNull();
    }
}
