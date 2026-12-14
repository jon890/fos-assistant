package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Line;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 내역 보고를 승인값이나 주문서 요약과 대조하는 규칙을 본다. 판단이 갈리면 애매 쪽으로 가야 한다. */
class PaymentOrderMatchTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    /** 한국 시각 2026-12-13 14:00. */
    private static final Instant SINCE = Instant.parse("2026-12-13T05:00:00Z");
    private static final PaymentFlow.Scope SCOPE = new PaymentFlow.Scope(null, 7L);
    private static final PaymentFlow AUTH = PaymentFlow.authentication(SCOPE, SINCE, 11L);
    private static final PaymentApproval FIRST = new PaymentApproval("무선 키보드 K10", List.of("블랙"), 1, 39_000, 42_000);
    private static final PaymentApproval REPRICED = new PaymentApproval("무선 키보드 K10", List.of("블랙"), 1, 36_000, 39_000);


    private static Line timed(String product, Long amount, Integer quantity, Instant at) {
        return new Line(product, amount, quantity, at, null, Source.PAYMENTS, "결제완료");
    }


    private static Line dated(String product, Long amount, LocalDate on) {
        return new Line(product, amount, null, null, on, Source.ORDERS, "주문접수");
    }


    private static PaymentOrderReport report(Line... lines) {
        return new PaymentOrderReport(true, List.of(lines));
    }


    @Test
    @DisplayName("인증 넘기기: 가격이 바뀐 새 승인이 있어도 옛 승인 금액과 같은 하한 뒤 주문은 있음이다")
    void foundByEarlierApprovalAmount() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST, REPRICED),
            report(timed("[무료배송] 무선 키보드 K10 블랙", 39_000L, 1, SINCE.plusSeconds(60))), ZONE);

        assertThat(result).isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("인증 넘기기: 청구액 대신 주문 금액이 보여도 있음이다")
    void foundByOrderTotal() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(timed("무선키보드k10", 42_000L, null, SINCE)), ZONE);

        assertThat(result).isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("인증 넘기기: 하한과 같은 날의 날짜만 보이는 같은 상품은 뒤인지 정할 수 없어 애매다")
    void sameDayDateOnlyIsAmbiguous() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(dated("무선 키보드 K10", 39_000L, LocalDate.of(2026, 12, 13))), ZONE);

        assertThat(result).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("인증 넘기기: 하한 다음 날짜의 같은 상품과 금액은 있음, 앞 날짜는 대조에서 빠져 없음이다")
    void dateOnlyAfterAndBefore() {
        assertThat(PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(dated("무선 키보드 K10", 39_000L, LocalDate.of(2026, 12, 14))), ZONE))
            .isEqualTo(Result.FOUND);
        assertThat(PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(dated("무선 키보드 K10", 39_000L, LocalDate.of(2026, 12, 12))), ZONE))
            .isEqualTo(Result.NONE);
    }


    @Test
    @DisplayName("인증 넘기기: 하한 뒤 같은 상품인데 어느 승인 금액과도 맞지 않으면 애매다")
    void amountMismatchIsAmbiguous() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST, REPRICED), report(timed("무선 키보드 K10", 45_000L, 1, SINCE.plusSeconds(5))), ZONE);

        assertThat(result).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("인증 넘기기: 하한 앞 주문과 다른 상품만 있으면 없음이다")
    void noneWhenOnlyOtherOrders() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(
            timed("무선 키보드 K10", 39_000L, 1, SINCE.minusSeconds(60)),
            timed("마우스 패드", 9_000L, 1, SINCE.plusSeconds(60))), ZONE);

        assertThat(result).isEqualTo(Result.NONE);
    }


    @Test
    @DisplayName("수량이 보이고 승인과 다르면 대조에서 빠진다")
    void differentQuantityIsExcluded() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(timed("무선 키보드 K10", 39_000L, 2, SINCE.plusSeconds(60))), ZONE);

        assertThat(result).isEqualTo(Result.NONE);
    }


    @Test
    @DisplayName("상품 이름을 읽지 못한 하한 뒤 주문은 같은 상품일 수 있어 애매다")
    void blankProductIsAmbiguous() {
        var result = PaymentOrderMatch.decide(AUTH, List.of(FIRST), report(timed(" ", 39_000L, 1, SINCE.plusSeconds(60))), ZONE);

        assertThat(result).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("내역을 하나라도 읽지 못했거나 승인값을 하나도 열지 못하면 읽지 못함이다")
    void unreadable() {
        assertThat(PaymentOrderMatch.decide(AUTH, List.of(FIRST), new PaymentOrderReport(false, List.of()), ZONE)).isEqualTo(Result.UNREADABLE);
        assertThat(PaymentOrderMatch.decide(AUTH, List.of(), report(), ZONE)).isEqualTo(Result.UNREADABLE);
    }


    @Test
    @DisplayName("주문서 넘기기: 금액이 달라도 같은 상품의 하한 뒤 주문이면 있음이다")
    void orderSheetIgnoresAmount() {
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, new PaymentSheet("가게", "무선 키보드 K10", List.of(), 1, 39_000L));

        var order = new Line("무선 키보드 K10", 41_000L, 1, SINCE.plusSeconds(60), null, Source.ORDERS, "주문접수");
        var result = PaymentOrderMatch.decide(flow, List.of(), report(order), ZONE);

        assertThat(PaymentOrderMatch.decide(flow, List.of(), report(timed("무선 키보드 K10", 41_000L, 1, SINCE.plusSeconds(60))), ZONE))
            .as("사람이 결제한 주문은 결제 내역만으로 완료로 보지 않는다").isEqualTo(Result.AMBIGUOUS);

        assertThat(result).isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("주문서 넘기기에서 이전 결제나 상품과 수량이 다른 결제만 있으면 일치하는 주문이 없다")
    void unrelatedPaymentsDoNotObscureMissingOrder() {
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, new PaymentSheet("가게", "무선 키보드 K10", List.of(), 1, 39_000L));
        var history = report(timed("무선 키보드 K10", 39_000L, 1, SINCE.minusSeconds(1)),
            timed("마우스", 39_000L, 1, SINCE), timed("무선 키보드 K10", 78_000L, 2, SINCE));

        assertThat(PaymentOrderMatch.decide(flow, List.of(), history, ZONE)).isEqualTo(Result.NONE);
    }


    @Test
    @DisplayName("주문서 넘기기: 요약 없이 생긴 묶음은 상품을 대조하지 못해 애매다")
    void orderSheetWithoutSummaryIsAmbiguous() {
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, null);

        assertThat(PaymentOrderMatch.decide(flow, List.of(), report(), ZONE)).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("상품 같음: 내역 대조는 포함 관계면 같다고 보고, 묶음 붙이기는 글이 같을 때만 같다고 본다")
    void productNormalization() {
        assertThat(PaymentOrderMatch.sameProductLoose("[특가] 무선 키보드 K-10", "무선키보드 k10")).isTrue();
        assertThat(PaymentOrderMatch.sameProductStrict("[특가] 무선 키보드 K-10", "무선키보드 k10")).isFalse();
        assertThat(PaymentOrderMatch.sameProductStrict("무선 키보드 K-10", "무선키보드 k10")).isTrue();
        assertThat(PaymentOrderMatch.sameProductStrict("", "")).isFalse();
    }
}
