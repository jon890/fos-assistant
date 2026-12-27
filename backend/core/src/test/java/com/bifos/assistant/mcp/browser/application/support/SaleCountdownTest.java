package com.bifos.assistant.mcp.browser.application.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SaleCountdownTest {
    private static final Duration LEAST = Duration.ofMillis(2_400);
    private static final Duration MOST = Duration.ofMillis(3_100);


    @ParameterizedTest(name = "{0} 에서 {1} 로, 시계는 {2}")
    @CsvSource({"마감 01:20:00 남음, 마감 01:19:57 남음, 01:20:00", "마감 23:45, 마감 23:42, 23:45", "마감 1시간 20분 05초, 마감 1시간 20분 02초, 1시간 20분 05초",
        "마감 2일 01:20:00, 마감 2일 01:19:58, 2일 01:20:00", "14:30 회차 마감 23:45, 14:30 회차 마감 23:42, 23:45", "그대로, 그대로, 01:20:00"})
    @DisplayName("시계 자리만 실제로 지난 만큼 줄었으면 같은 화면이다")
    void sameWhenOnlyCountedDown(String before, String after, String clock) {
        assertThat(SaleCountdown.same(before, after, clock, LEAST, MOST)).isTrue();
    }


    @ParameterizedTest(name = "{0} 에서 {1} 로, 시계는 {2}")
    @CsvSource(value = {"마감 23:45|마감 23:48|23:45", "마감 23:45|마감 23:39|23:45", "마감 23:45|마감 23:45 전|23:45", "26000원 마감 23:45|19900원 마감 23:42|23:45",
        "14:30 회차 마감 23:45|16:30 회차 마감 23:42|23:45", "수량 3 마감 23:45|수량 2 마감 23:42|23:45", "마감 23:45|마감 23:42|''", "마감 23:45|마감 23:42|11:11",
        "23:45 회차 마감 23:45|23:45 회차 마감 23:42|23:45", "합계 26,005원|합계 26,002원|26,005", "합계 26,005원|합계 26,002원|26,005원", "남은 수량 5|남은 수량 2|5",
        "마감 01:23:45|마감 01:23:42|23:45", "마감 1:00:01|마감 59:58|1:00:01", "마감 23:45|마감 끝|23:45"}, delimiter = '|')
    @DisplayName("시계가 늘거나 지난 시간보다 많이 줄었거나, 다른 글이 바뀌었거나, 자리를 하나로 찾지 못하거나, 금액과 수량이면 다른 화면이다")
    void differentOtherwise(String before, String after, String clock) {
        assertThat(SaleCountdown.same(before, after, clock, LEAST, MOST)).isFalse();
    }
}
