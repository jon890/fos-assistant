package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentSettlement.Payer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentSettlementTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** 서울 시각으로 2026-12-28 09:00:30 이다. */
    private static final Instant HANDED = Instant.parse("2026-12-28T00:00:30Z");


    @Test
    @DisplayName("사람에게 넘긴 주문서의 주문이 넘긴 뒤에 들어간 것이 분명하면 사람이 냈다고 적고, 확인한 금액을 함께 적는다")
    void personPaidAfterHanding() {
        assertThat(payer(Instant.parse("2026-12-28T00:00:00Z"), null)).as("넘긴 분과 같은 분").isEqualTo(Payer.PERSON);
        assertThat(payer(HANDED.plusSeconds(600), null)).as("10분 뒤").isEqualTo(Payer.PERSON);
        assertThat(payer(null, LocalDate.of(2026, 12, 29))).as("다음 날의 날짜").isEqualTo(Payer.PERSON);
        assertThat(PaymentSettlement.ofSheet(line(HANDED, null), HANDED, SEOUL).fact()).contains("사람이 넘겨받은 화면에서 낸 결제", "18,900원");
    }


    @Test
    @DisplayName("주문이 넘기기 전에 들어갔거나 시각이 보이지 않으면 넘긴 화면에서 비서가 결제하지 않았다고만 적고, 이번 결제인지 전부터 있던 주문인지는 모른다고 적는다")
    void unknownWhenOrderTimeDoesNotTell() {
        assertThat(payer(HANDED.minusSeconds(120), null)).as("넘기기 2분 전").isEqualTo(Payer.NOT_ASSISTANT);
        assertThat(payer(null, null)).as("시각이 보이지 않음").isEqualTo(Payer.NOT_ASSISTANT);
        assertThat(payer(null, LocalDate.of(2026, 12, 28))).as("넘긴 날의 날짜만 보임").isEqualTo(Payer.NOT_ASSISTANT);
        assertThat(PaymentSettlement.ofSheet(null, HANDED, SEOUL).payer()).as("내역으로 확인하지 않음").isEqualTo(Payer.NOT_ASSISTANT);
        assertThat(PaymentSettlement.ofSheet(line(null, null), HANDED, SEOUL).fact()).contains("이번에 넘긴 화면에서 비서가 결제를 제출한 기록은 없다", "이번에 넘긴 화면에서는 비서가 대신 결제하지 않았다", "넘기기 전부터 있던 주문일 수도", "기록으로 알 수 없다", "18,900원")
            .doesNotContain("사람이 넘겨받은", "제출한 기록은 있지만", "비서가 냈는지 사람이 냈는지");
    }


    private static Payer payer(Instant at, LocalDate on) {
        return PaymentSettlement.ofSheet(line(at, on), HANDED, SEOUL).payer();
    }


    private static PaymentOrderReport.Line line(Instant at, LocalDate on) {
        return new PaymentOrderReport.Line("두유", 18900L, 1, at, on, PaymentOrderReport.Source.ORDERS, "CONFIRMED");
    }
}
