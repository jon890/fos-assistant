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
        SettledUsage settled = SettledUsage.choose(TOTAL, List.of(FIRST, SECOND), true, true);

        assertThat(settled.basis()).isEqualTo(CostBasis.COMPLETE_CALLS);
        assertThat(settled.calls()).containsExactly(FIRST, SECOND);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
    }


    @Test
    @DisplayName("합이 전체 사용량과 똑같으면 턴 종료 표식을 잃었어도 호출마다 센다")
    void choosesCallsWhenTheyEqualTheTotalWithoutEndMark() {
        assertThat(SettledUsage.choose(TOTAL, List.of(FIRST, SECOND), false, false).basis()).isEqualTo(CostBasis.COMPLETE_CALLS);
    }


    @Test
    @DisplayName("왕복이 더 올 수 있으면 캐시 양을 모르는 전체 사용량으로 세지 않고, 받은 왕복만 세며 전체 토큰을 남긴다")
    void waitsWhileCallsAreExpected() {
        assertThat(SettledUsage.choose(TOTAL, List.of(FIRST), false, true))
            .isEqualTo(new SettledUsage(CostBasis.AWAITING_CALLS, TOTAL, List.of(FIRST)));
        assertThat(SettledUsage.choose(TOTAL, List.of(), false, true))
            .isEqualTo(new SettledUsage(CostBasis.AWAITING_CALLS, TOTAL, List.of()));
    }


    @Test
    @DisplayName("캐시 양을 알거나 입력이 0 이면 할인 전 금액이 될 수 없어 기다리지 않는다")
    void doesNotWaitWhenTotalCannotBeInflated() {
        TokenUsage known = new TokenUsage(3_000L, 1_800L, 150L, 3_150L);
        TokenUsage unused = new TokenUsage(0L, null, 0L, 0L);

        assertThat(SettledUsage.choose(known, List.of(), false, true).basis()).isEqualTo(CostBasis.TOTAL_USAGE);
        assertThat(SettledUsage.choose(unused, List.of(), false, true).basis()).isEqualTo(CostBasis.TOTAL_USAGE);
    }


    @Test
    @DisplayName("더 올 왕복이 없는데 받은 왕복이 하나도 없으면 전체 사용량으로 센다")
    void choosesTotalWithoutCalls() {
        assertThat(SettledUsage.choose(TOTAL, List.of(), false, false))
            .isEqualTo(new SettledUsage(CostBasis.TOTAL_USAGE, TOTAL, List.of(TOTAL)));
    }


    @Test
    @DisplayName("더 올 왕복이 없는데 일부만 받았으면 받은 왕복은 그대로 세고 전체에서 모자란 토큰만 정가로 센다")
    void countsOnlyMissingTokensAtListPrice() {
        assertThat(SettledUsage.choose(TOTAL, List.of(SECOND), false, false))
            .isEqualTo(new SettledUsage(CostBasis.TOTAL_USAGE, TOTAL, List.of(SECOND, new TokenUsage(1_000L, null, 100L, null))));
        // 턴이 둘인데 한 턴의 기록이 모두 빠지면 남은 턴은 완전해 보인다
        assertThat(SettledUsage.choose(TOTAL, List.of(FIRST), true, false))
            .isEqualTo(new SettledUsage(CostBasis.TOTAL_USAGE, TOTAL, List.of(FIRST, new TokenUsage(2_000L, null, 50L, null))));
        // 한쪽만 모자라면 다른 쪽은 더하지 않는다
        assertThat(SettledUsage.choose(new TokenUsage(1_000L, null, 101L, null), List.of(FIRST), true, false).calls())
            .containsExactly(FIRST, new TokenUsage(0L, null, 1L, null));
    }


    @Test
    @DisplayName("전체 사용량이 캐시 양을 주면 모자란 토큰에서도 아직 세지 않은 캐시만큼은 캐시로 센다")
    void keepsKnownCacheOfMissingTokens() {
        TokenUsage known = new TokenUsage(5_000L, 2_500L, 200L, 5_200L);

        assertThat(SettledUsage.choose(known, List.of(SECOND), false, true))
            .isEqualTo(new SettledUsage(CostBasis.TOTAL_USAGE, known, List.of(SECOND, new TokenUsage(3_000L, 700L, 150L, null))));
        assertThat(SettledUsage.choose(new TokenUsage(5_000L, 1_000L, 200L, 5_200L), List.of(SECOND), false, true).calls())
            .as("받은 캐시가 더 많아도 음수가 되지 않는다")
            .containsExactly(SECOND, new TokenUsage(3_000L, 0L, 150L, null));
    }


    @Test
    @DisplayName("받은 왕복의 합이 입력은 전체를 넘고 출력은 모자라면, 넘은 쪽은 받은 만큼만 세고 모자란 쪽만 더한다")
    void countsShortSideWhenOtherSideExceeds() {
        TokenUsage total = new TokenUsage(1_000L, null, 200L, 1_200L);
        SettledUsage settled = SettledUsage.choose(total, List.of(SECOND), false, false);

        assertThat(settled).isEqualTo(new SettledUsage(CostBasis.TOTAL_USAGE, new TokenUsage(2_000L, null, 200L, 2_200L),
            List.of(SECOND, new TokenUsage(0L, null, 150L, null))));
        // 적은 토큰으로 다시 골라도 같은 값이다
        assertThat(SettledUsage.choose(settled.tokens(), List.of(SECOND), false, false)).isEqualTo(settled);
    }


    @Test
    @DisplayName("턴 종료 표식이 없어도 받은 왕복의 합이 입력이나 출력에서 전체를 넘으면 받은 왕복으로 센다")
    void choosesCallsWhenTheyExceedTheTotal() {
        SettledUsage settled = SettledUsage.choose(new TokenUsage(1_000L, null, 100L, 1_100L), List.of(FIRST, SECOND), false, false);

        assertThat(settled.basis()).isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(settled.calls()).containsExactly(FIRST, SECOND);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
        // 한쪽만 넘어도 전체 사용량에 빠진 호출이 있다
        assertThat(SettledUsage.choose(new TokenUsage(2_999L, null, 150L, null), List.of(FIRST, SECOND), false, false).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(SettledUsage.choose(new TokenUsage(3_000L, null, 149L, null), List.of(FIRST, SECOND), false, false).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
    }


    @Test
    @DisplayName("전체 사용량이 없으면 왕복이 완전해 보여도 일부 왕복으로 세고 토큰도 그 합이다")
    void neverClosesWithoutTotal() {
        SettledUsage settled = SettledUsage.choose(null, List.of(FIRST, SECOND), true, false);

        assertThat(settled.basis()).isEqualTo(CostBasis.PARTIAL_CALLS);
        assertThat(settled.tokens()).isEqualTo(new TokenUsage(3_000L, 1_800L, 150L, 3_150L));
        // 입력이나 출력이 빠진 전체 사용량도 없는 것과 같다
        assertThat(SettledUsage.choose(new TokenUsage(120L, 20L, null, 160L), List.of(FIRST), true, false).basis())
            .isEqualTo(CostBasis.PARTIAL_CALLS);
    }


    @Test
    @DisplayName("전체 사용량도 셀 왕복도 없으면 받은 토큰은 그대로 두고 금액을 세지 않는다")
    void keepsPartialTokensWithoutAmount() {
        TokenUsage partial = new TokenUsage(120L, 20L, null, 160L);
        TokenUsage silent = new TokenUsage(null, null, null, null);

        assertThat(SettledUsage.choose(partial, List.of(silent), true, false))
            .isEqualTo(new SettledUsage(CostBasis.NO_USAGE, partial, List.of()));
        assertThat(SettledUsage.choose(null, List.of(), false, false))
            .isEqualTo(new SettledUsage(CostBasis.NO_USAGE, TokenUsage.empty(), List.of()));
    }
}
