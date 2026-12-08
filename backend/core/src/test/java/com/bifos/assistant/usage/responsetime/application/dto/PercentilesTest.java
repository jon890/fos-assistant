package com.bifos.assistant.usage.responsetime.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 묶음 지표의 중앙값과 90번째 백분위 계산을 고정한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」). */
class PercentilesTest {

    @Test
    @DisplayName("짝수 개의 중앙값은 가운데 둘의 평균이다")
    void evenMedianIsMeanOfMiddle() {
        assertThat(Percentiles.of(List.of(40L, 10L, 30L, 20L)).median()).isEqualTo(25L);
    }


    @Test
    @DisplayName("90번째는 올림 순위 값이다. 20건이면 18번째, 3건이면 3번째다")
    void p90UsesCeilingRank() {
        List<Long> twenty = LongStream.rangeClosed(1, 20).boxed().toList();

        assertThat(Percentiles.of(twenty).p90()).isEqualTo(18L);
        assertThat(Percentiles.of(List.of(5L, 1L, 3L)).p90()).isEqualTo(5L);
    }


    @Test
    @DisplayName("시각이 없는 값은 세지 않고, 값이 없으면 둘 다 비고 0 으로 채우지 않는다")
    void nullValuesAreNotCounted() {
        Percentiles some = Percentiles.of(Arrays.asList(null, 7L, null));
        Percentiles none = Percentiles.of(Arrays.asList((Long)null));

        assertThat(some.count()).isEqualTo(1);
        assertThat(some.median()).isEqualTo(7L);
        assertThat(none.median()).isNull();
        assertThat(none.p90()).isNull();
    }
}
