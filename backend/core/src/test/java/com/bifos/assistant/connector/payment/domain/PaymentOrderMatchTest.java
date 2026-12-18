package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Line;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 내역 대조에서 서버가 맡는 몫(판정 없이 정해지는 결과와 판정에 줄 기대값)을 본다. 같은 주문인지는 판정 모델이 정한다. */
class PaymentOrderMatchTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    /** 한국 시각 2026-12-13 14:00. */
    private static final Instant SINCE = Instant.parse("2026-12-13T05:00:00Z");
    private static final PaymentFlow.Scope SCOPE = new PaymentFlow.Scope(null, 7L);
    private static final PaymentFlow AUTH = PaymentFlow.authentication(SCOPE, SINCE, 11L);
    private static final PaymentApproval FIRST = new PaymentApproval("제주 삼다수 2L x12", List.of(), 1, 39_000, 42_000);
    private static final PaymentApproval REPRICED = new PaymentApproval("제주 삼다수 2L x12", List.of(), 1, 36_000, 39_000);
    private static final Line LINE = new Line("삼다수 2L 12개", 39_000L, 1, SINCE.plusSeconds(60), null, Source.ORDERS, "주문접수");


    private static PaymentOrderReport report(Line... lines) {
        return new PaymentOrderReport(true, List.of(lines));
    }


    @Test
    @DisplayName("인증 넘기기: 내역을 읽지 못했거나 승인값을 하나도 열지 못하면 판정 없이 읽지 못함이다")
    void unreadableWithoutJudging() {
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), new PaymentOrderReport(false, List.of(LINE)))).contains(Result.UNREADABLE);
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(), report(LINE))).contains(Result.UNREADABLE);
    }


    @Test
    @DisplayName("인증 넘기기: 읽은 내역에 줄이 하나도 없으면 판정 없이 없음이고, 줄이 있으면 표기가 달라도 판정 모델에 묻는다")
    void emptyHistoryIsNoneAndLinesGoToJudge() {
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), report())).contains(Result.NONE);
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), report(LINE))).as("표기가 다른 같은 주문을 서버가 없음으로 정하지 않는다").isEmpty();
    }


    @Test
    @DisplayName("주문서 넘기기: 요약 없이 생긴 묶음은 비교할 상품이 없어 판정 없이 애매다")
    void orderSheetWithoutSummaryIsAmbiguous() {
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, null);

        assertThat(PaymentOrderMatch.settled(flow, List.of(), report())).contains(Result.AMBIGUOUS);
        assertThat(PaymentOrderMatch.settled(flow, List.of(), report(LINE))).contains(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("판정 모델의 있음, 없음, 애매는 그대로 받는다. 인증과 주문서 넘기기는 결제 내역 표시가 없어도 없음을 받는다")
    void acceptsJudgedResult() {
        var sheet = PaymentFlow.orderSheet(SCOPE, SINCE, new PaymentSheet("가게", "삼다수", List.of(), 1, 39_000L));
        for (Result judged : List.of(Result.FOUND, Result.NONE, Result.AMBIGUOUS)) {
            assertThat(PaymentOrderMatch.accepted(AUTH, List.of(FIRST), report(LINE), judged, 39_000L)).isEqualTo(judged);
            assertThat(PaymentOrderMatch.accepted(sheet, List.of(), report(LINE), judged, null)).as("주문서 묶음은 금액을 보지 않는다").isEqualTo(judged);
        }
    }


    @Test
    @DisplayName("인증 넘기기의 있음은 고른 줄의 금액이 어느 승인액도 넘지 않을 때만 완료다. 할인은 받고, 넘거나 안 보이거나 보고에 없는 금액은 애매다")
    void foundNeedsAmountWithinApproval() {
        assertThat(found(30_000L, 30_000L)).as("할인").isEqualTo(Result.FOUND);
        assertThat(found(42_000L, 42_000L)).as("주문 금액까지").isEqualTo(Result.FOUND);
        assertThat(found(42_001L, 42_001L)).as("승인액 초과").isEqualTo(Result.AMBIGUOUS);
        assertThat(found(null, null)).as("금액이 보이지 않음").isEqualTo(Result.AMBIGUOUS);
        assertThat(found(99_000L, 39_000L)).as("모델이 보고한 줄에 없는 금액을 답함").isEqualTo(Result.AMBIGUOUS);
    }


    private static Result found(Long lineAmount, Long matched) {
        var line = new Line("삼다수 2L 12개", lineAmount, 1, SINCE.plusSeconds(60), null, Source.ORDERS, "주문접수");
        return PaymentOrderMatch.accepted(AUTH, List.of(FIRST, REPRICED), report(line), Result.FOUND, matched);
    }


    @Test
    @DisplayName("인증 넘기기의 기대값은 가격이 바뀐 승인까지 승인값마다 상품, 수량, 청구액, 주문 금액을 담고 첫 제출 시각을 한국 시각으로 적는다")
    void authExpectedListsEveryApproval() {
        Map<String, Object> expected = PaymentOrderMatch.expected(AUTH, List.of(FIRST, REPRICED), ZONE);

        assertThat(expected).containsEntry("kind", "AUTH").containsEntry("since", "2026-12-13T14:00+09:00");
        assertThat((List<?>)expected.get("orders")).hasSize(2);
        assertThat(((List<?>)expected.get("orders")).getLast()).isEqualTo(Map.of("product", "제주 삼다수 2L x12", "options", List.of(), "quantity", 1,
            "chargeKrw", 36_000L, "orderTotalKrw", 39_000L));
    }


    @Test
    @DisplayName("주문서 넘기기의 기대값은 처음 요약과 다시 연 요약을 담고 같은 요약은 한 번만 담는다")
    void orderSheetExpectedListsSheets() {
        var first = new PaymentSheet("가게", "삼다수", List.of(), 1, 39_000L);
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, first);

        assertThat((List<?>)PaymentOrderMatch.expected(flow, List.of(), ZONE).get("orders")).hasSize(1);
        assertThat(PaymentOrderMatch.settled(flow, List.of(), report(LINE))).isEqualTo(Optional.empty());
    }


    @Test
    @DisplayName("상품 같음: 새 승인 카드를 묶음에 붙일 때는 정규화한 글이 같을 때만 같다고 본다")
    void productNormalization() {
        assertThat(PaymentOrderMatch.sameProductStrict("[특가] 무선 키보드 K-10", "무선키보드 k10")).isFalse();
        assertThat(PaymentOrderMatch.sameProductStrict("무선 키보드 K-10", "무선키보드 k10")).isTrue();
        assertThat(PaymentOrderMatch.sameProductStrict("", "")).isFalse();
    }
}
