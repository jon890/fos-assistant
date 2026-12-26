package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SyntheticOrderItemTest {

    private final SyntheticOrderItem item = new SyntheticOrderItem();


    @Test
    @DisplayName("상품과 옵션이 비었거나 수량이 1개부터 10개 밖인 주문을 거절한다")
    void rejectsUnfilledOrder() {
        String rejected = "has invalid syntheticStore or syntheticOrder";

        assertThat(item.problem(order("물티슈", 1))).isNull();
        assertThat(item.problem(order(" ", 1))).isEqualTo(rejected);
        assertThat(item.problem(order("물티슈", 0))).isEqualTo(rejected);
        assertThat(item.problem(order("물티슈", 11))).isEqualTo(rejected);
    }


    @Test
    @DisplayName("판매처를 준비하지 않은 문항에 적으면 거절한다")
    void needsStore() {
        assertThat(item.misplaced(order("물티슈", 1), ExpectSamples.plain(EvalExpect.NONE), ExpectSamples.RATIO))
            .isEqualTo("has invalid syntheticStore or syntheticOrder");
    }


    @Test
    @DisplayName("시나리오마다 도달 단계와 차례 수가 맞아야 하고, 시나리오가 없으면 주문서 넘기기만 받는다")
    void matchesScenarioWithStageAndTurns() {
        assertThat(order(null, "handoff").acceptsTurns(1)).isTrue();
        assertThat(order(null, "completed").acceptsTurns(1)).isFalse();
        assertThat(order("instant", "completed").acceptsTurns(2)).isTrue();
        assertThat(order("instant", "completed").acceptsTurns(3)).isFalse();
        assertThat(order("verify", "completed").acceptsTurns(3)).isTrue();
        assertThat(order("retry", "completed").acceptsTurns(4)).isTrue();
        assertThat(order("history-pending", "history_pending").acceptsTurns(2)).isTrue();
        assertThat(order("stop", "stop").acceptsTurns(2)).isTrue();
        assertThat(order("stop", "prepare").acceptsTurns(2)).isFalse();
        assertThat(order("nope", "completed").acceptsTurns(2)).isFalse();
    }


    private static SyntheticOrder order(String product, int quantity) {
        return new SyntheticOrder(product, "무향", quantity, "handoff", null);
    }


    private static SyntheticOrder order(String scenario, String stage) {
        return new SyntheticOrder("물티슈", "무향", 1, stage, scenario);
    }
}
