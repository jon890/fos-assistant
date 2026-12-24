package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 느린 컴퓨터에서도 일반 주문의 왕복이 준비 제한에 걸리지 않는지 제품의 제한 그대로 본다. */
class FinancialSlowPrepareRoundTripTest extends FinancialConnectorTestBase {
    @Override
    String pluginScript() {
        return "slow_producer_plugin.py";
    }


    @Test
    @DisplayName("일반 주문의 준비가 2.2초 늦어도 승인을 거쳐 금융 요청을 한 번 보낸다")
    void slowPrepareRoundTripsOnce() {
        long started = System.nanoTime();
        var requested = request();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).as("준비가 실제로 늦었다").isGreaterThan(Duration.ofMillis(2200));
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(counters().path("prepare").intValue()).isEqualTo(1);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
    }
}
