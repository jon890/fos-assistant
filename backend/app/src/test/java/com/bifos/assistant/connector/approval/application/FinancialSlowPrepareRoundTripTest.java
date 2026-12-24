package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link UntimedPrepareTestBase} 가 준비 제한 두 곳을 모두 늘렸는지 본다. 하나라도 제품 값으로 돌아가면 실패한다. */
class FinancialSlowPrepareRoundTripTest extends UntimedPrepareTestBase {
    @Override
    String pluginScript() {
        return untimed("untimed_slow_producer_plugin.py");
    }


    @Test
    @DisplayName("시간과 관계없는 왕복 검사는 준비가 2.2초 늦어도 승인을 거쳐 금융 요청을 한 번 보낸다")
    void slowPrepareRoundTripsOnce() {
        var requested = request();
        assertThat(approval.approve(user, requested.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(counters().path("prepare").intValue()).isEqualTo(1);
        assertThat(counters().path("financial").intValue()).isEqualTo(1);
    }
}
