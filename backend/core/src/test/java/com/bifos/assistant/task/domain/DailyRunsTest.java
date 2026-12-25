package com.bifos.assistant.task.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 되풀이 작업의 하루 횟수 계산이다. */
class DailyRunsTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-02T09:00:00Z"), SEOUL);


    @Test
    @DisplayName("하루 종일 1시간마다는 24번, 낮 12시간 15분마다는 48번이고 지금 시각이 하루 중간이어도 같다")
    void countsFullDay() {
        assertThat(DailyRuns.busiest(List.of("0 * * * *"), SEOUL, CLOCK)).isEqualTo(24);
        assertThat(DailyRuns.busiest(List.of("*/15 9-20 * * *"), SEOUL, CLOCK)).isEqualTo(48);
        assertThat(DailyRuns.busiest(List.of(), SEOUL, CLOCK)).isZero();
    }


    @Test
    @DisplayName("요일이 다른 작업은 같은 날에 겹칠 때만 더하고 가장 많은 하루를 준다")
    void takesBusiestDay() {
        assertThat(DailyRuns.busiest(List.of("0 * * * 1", "0 * * * 2"), SEOUL, CLOCK)).isEqualTo(24);
        assertThat(DailyRuns.busiest(List.of("0 * * * 1", "0 9 * * 1-5"), SEOUL, CLOCK)).isEqualTo(25);
    }
}
