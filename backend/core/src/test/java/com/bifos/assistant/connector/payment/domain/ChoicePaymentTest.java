package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChoicePaymentTest {
    private static final Instant NOW = Instant.parse("2026-12-14T04:00:00Z");


    private static PaymentFlow submitted() {
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, NOW, "컵", "가게", List.of("색 흰색"), 1, 2000, "카드 •••• 1234", "집", 18900, 16900);
        return PaymentFlow.submitting(new PaymentFlow.Scope(1L, 2L), attempt);
    }


    @Test
    @DisplayName("인증과 조회 상태를 봉인해 다시 읽어도 첫 전송 시각과 주문 조건, 청구액을 잃지 않는다")
    void preservesChoice() {
        var flow = submitted();
        var saved = PaymentFlow.read(flow.handed(null).checking(PaymentEntry.OPEN).finishedWhileChecking().write());
        assertThat(saved.choice()).isEqualTo(flow.choice());
        assertThat(saved.orderSince()).isEqualTo(NOW);
        assertThat(saved.choice().current().chargeKrw()).isEqualTo(16900);
        assertThat(saved.checkFrom()).isEqualTo(PaymentEntry.FINISH);
    }
}
