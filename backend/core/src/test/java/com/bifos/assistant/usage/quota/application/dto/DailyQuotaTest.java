package com.bifos.assistant.usage.quota.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.usage.quota.domain.type.DailyQuotaStatus;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 쓴 금액과 한도로 상태와 남은 비율을 정하는 경계를 확인한다. */
class DailyQuotaTest {

    @ParameterizedTest(name = "한도 {1} 가운데 {0} 을 쓰면 {2}, 남은 비율 {3}%")
    @DisplayName("80% 부터 얼마 안 남음, 한도 이상이면 다 씀이고, 남은 비율은 올림해 다 썼을 때만 0 이다")
    @CsvSource({
        "0, 50000000, AVAILABLE, 100",
        "39999999, 50000000, AVAILABLE, 21",
        "40000000, 50000000, LOW, 20",
        "49999999, 50000000, LOW, 1",
        "50000000, 50000000, EXHAUSTED, 0",
        "60000000, 50000000, EXHAUSTED, 0",
        "0, 0, EXHAUSTED, 0",
        "0, 9223372036854775807, AVAILABLE, 100"
    })
    void decidesStatusAndRemaining(long used, long limit, DailyQuotaStatus status, int remaining) {
        DailyQuota quota = new DailyQuota(used, limit, false, 0L, Instant.EPOCH);

        assertThat(quota.status()).isEqualTo(status);
        assertThat(quota.remainingPercent()).isEqualTo(remaining);
    }
}
