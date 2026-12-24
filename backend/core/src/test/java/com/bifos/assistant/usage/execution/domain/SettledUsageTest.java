package com.bifos.assistant.usage.execution.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.usage.execution.domain.type.CostBasis;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 끝난 실행의 금액을 어느 사용량으로 셀지 고르는 표를 본다(하루 한도 설계 「금액 정산」). */
class SettledUsageTest {

    private static final TokenUsage FIRST = new TokenUsage(1_000L, 0L, 100L, null);
    private static final TokenUsage SECOND = new TokenUsage(2_000L, 1_800L, 50L, null);
    private static final TokenUsage TOTAL = new TokenUsage(3_000L, null, 150L, 3_150L);


    @Test
    @DisplayName("왕복이 완전하고 합이 전체 사용량보다 적지 않으면 호출마다 센다")
    void choosesCallsWhenTheyCoverTheTotal() {
        SettledUsage settled = SettledUsage.choose(TOTAL, List.of(FIRST, SECOND), true);

        assertThat(settled.basis()).isEqualTo(CostBasis.COMPLETE_CALLS);
        assertThat(settled.calls()).containsExactly(FIRST, SECOND);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
    }


    @Test
    @DisplayName("왕복이 없거나 일부거나 합이 전체보다 적으면 전체 사용량으로 센다")
    void choosesTotalWhenCallsAreMissing() {
        SettledUsage expected = new SettledUsage(CostBasis.TOTAL_USAGE, TOTAL, List.of(TOTAL));

        assertThat(SettledUsage.choose(TOTAL, List.of(), false)).isEqualTo(expected);
        assertThat(SettledUsage.choose(TOTAL, List.of(FIRST, SECOND), false)).isEqualTo(expected);
        // 턴이 둘인데 한 턴의 기록이 모두 빠지면 남은 턴은 완전해 보인다
        assertThat(SettledUsage.choose(TOTAL, List.of(FIRST), true)).isEqualTo(expected);
        assertThat(SettledUsage.choose(new TokenUsage(1_000L, null, 101L, null), List.of(FIRST), true).basis())
            .isEqualTo(CostBasis.TOTAL_USAGE);
    }


    @Test
    @DisplayName("턴 종료 표식이 없어도 받은 왕복의 합이 입력이나 출력에서 전체를 넘으면 받은 왕복으로 센다")
    void choosesCallsWhenTheyExceedTheTotal() {
        SettledUsage settled = SettledUsage.choose(new TokenUsage(1_000L, null, 100L, 1_100L), List.of(FIRST, SECOND), false);

        assertThat(settled.basis()).isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(settled.calls()).containsExactly(FIRST, SECOND);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
        // 한쪽만 넘어도 전체 사용량에 빠진 호출이 있다
        assertThat(SettledUsage.choose(new TokenUsage(2_999L, null, 150L, null), List.of(FIRST, SECOND), false).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(SettledUsage.choose(new TokenUsage(3_000L, null, 149L, null), List.of(FIRST, SECOND), false).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
    }


    @Test
    @DisplayName("전체 사용량이 없으면 왕복이 완전해 보여도 일부 왕복으로 세고 토큰도 그 합이다")
    void neverClosesWithoutTotal() {
        SettledUsage settled = SettledUsage.choose(null, List.of(FIRST, SECOND), true);

        assertThat(settled.basis()).isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
        // 입력이나 출력이 빠진 전체 사용량도 없는 것과 같다
        assertThat(SettledUsage.choose(new TokenUsage(120L, 20L, null, 160L), List.of(FIRST), true).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
    }


    @Test
    @DisplayName("전체 사용량도 셀 왕복도 없으면 받은 토큰은 그대로 두고 금액을 세지 않는다")
    void keepsPartialTokensWithoutAmount() {
        TokenUsage partial = new TokenUsage(120L, 20L, null, 160L);
        TokenUsage silent = new TokenUsage(null, null, null, null);

        assertThat(SettledUsage.choose(partial, List.of(silent), true))
            .isEqualTo(new SettledUsage(CostBasis.NO_USAGE, partial, List.of()));
        assertThat(SettledUsage.choose(null, List.of(), false))
            .isEqualTo(new SettledUsage(CostBasis.NO_USAGE, TokenUsage.empty(), List.of()));
    }
}
