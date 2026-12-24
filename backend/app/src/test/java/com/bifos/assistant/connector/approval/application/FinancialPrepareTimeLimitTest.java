package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대시보드 plugin 의 준비 2초 제한을 제품 값 그대로 본다. Control Plane 쪽 읽기 제한은 늘려 plugin 의 제한만 걸리게 한다. */
class FinancialPrepareTimeLimitTest extends FinancialConnectorTestBase {
    @Override
    String pluginScript() {
        return "conditional_plugin_http.py";
    }


    @Test
    @DisplayName("준비가 2.5초 걸리면 대시보드 plugin 이 2초 제한에서 끊어 승인과 알림을 남기지 않는다")
    void pluginStopsSlowPrepare() {
        UntimedPrepareTestBase.liftReadTimeout(client);
        String sha = client.readCatalog().getFirst().executionGuardManifestSha256();
        control("configure", Map.of("profile", profile, "mode", "slow-prepare", "guard", Map.of("v", 1,
            "protocol", "approval-claim-v2", "bindingId", bindingId.toString(), "connectionId", connectionId.toString(),
            "connectionUpdatedAt", connectionRevision.toString(), "manifestSha256", sha)));

        // plugin 의 제한이 없으면 대역 SDK 의 요청 제한이 뒤늦게 걸려 PREPARE_TOOL 로 끝난다. 단계로 어느 제한인지 가린다.
        assertThatThrownBy(() -> producer.request(profile, session, session, UUID.randomUUID().toString(),
            "mcp__tossinvest__create_conditional_order", "create_conditional_order", FinancialConditionalProducerRoundTripTest.create("abc")))
                .isInstanceOfSatisfying(FinancialPrepareRejected.class,
                    rejected -> assertThat(rejected.stage()).isEqualTo(FinancialPrepareStage.PREPARE_HTTP));

        assertThat(jdbc.queryForObject("select count(*) from connector_action where user_id = ?", Long.class, user.id())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from notification where user_id = ?", Long.class, user.id())).isZero();
        assertThat(counters().path("prepare").intValue()).isEqualTo(1);
        assertThat(counters().path("financial").intValue()).isZero();
    }
}
