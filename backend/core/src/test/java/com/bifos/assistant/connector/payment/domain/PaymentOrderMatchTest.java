package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.EmptyHistory;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Line;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport.Source;
import com.bifos.assistant.testsupport.PaymentReports;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
        return PaymentReports.read(true, List.of(lines));
    }


    @Test
    @DisplayName("인증 넘기기: 내역을 읽지 못했거나 승인값을 하나도 열지 못하면 판정 없이 읽지 못함이다")
    void unreadableWithoutJudging() {
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), new PaymentOrderReport(false, List.of(LINE)))).contains(Result.UNREADABLE);
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(), report(LINE))).contains(Result.UNREADABLE);
    }


    @Test
    @DisplayName("주문 내역만 읽으라고 한 보고는 주문 내역의 읽기 표시로 읽었는지 정하고, 표시가 없으면 그대로다. 두 내역이 필요한 인증 넘기기는 한쪽을 못 읽으면 여전히 읽지 못함이다")
    void ordersOnlyFollowsOrdersReadable() {
        var ordersRead = new PaymentOrderReport(false, List.of(LINE), true, false);

        assertThat(ordersRead.ordersOnly()).isEqualTo(new PaymentOrderReport(true, List.of(LINE), null, null, List.of(), EnumSet.of(Source.ORDERS)));
        assertThat(new PaymentOrderReport(false, List.of(LINE), false, true).ordersOnly().readable()).isFalse();
        assertThat(new PaymentOrderReport(false, List.of(LINE)).ordersOnly().readable()).isFalse();
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), ordersRead)).contains(Result.UNREADABLE);
    }


    @Test
    @DisplayName("비었다고 본 근거 없이 줄이 하나도 없는 보고는 없음이 아니라 읽지 못함이고, 줄이 있으면 표기가 달라도 판정 모델에 묻는다")
    void emptyHistoryWithoutGroundIsUnreadable() {
        for (var flow : List.of(AUTH, sheet(39_000L), choice())) {
            for (var grounds : List.of(List.<EmptyHistory>of(), List.of(new EmptyHistory(Source.ORDERS, null, "전체 기간"), PaymentReports.GROUNDS.getLast()),
                List.of(new EmptyHistory(Source.ORDERS, "내역이 없습니다", " "), PaymentReports.GROUNDS.getLast()))) {
                assertThat(PaymentOrderMatch.settled(flow, List.of(FIRST), new PaymentOrderReport(true, List.of(), true, true, grounds))).as(flow.kind() + " " + grounds)
                    .contains(Result.UNREADABLE);
            }
            assertThat(PaymentOrderMatch.settled(flow, List.of(FIRST), PaymentReports.read(true, List.of(), true, true))).as("근거가 맞는지는 판정 모델이 정한다").isEmpty();
        }
        assertThat(PaymentOrderMatch.settled(AUTH, List.of(FIRST), report(LINE))).as("표기가 다른 같은 주문을 서버가 없음으로 정하지 않는다").isEmpty();
    }


    @Test
    @DisplayName("읽으라고 한 내역 가운데 하나라도 줄도 근거도 없으면 다른 내역에 줄이 있어도 없음을 받지 않는다. 주문 내역만 읽으라고 했으면 결제 내역의 근거는 없어도 된다")
    void noneNeedsGroundForEachAskedHistory() {
        var other = priced(5000L);
        var ordersGround = List.of(PaymentReports.GROUNDS.getFirst());

        assertThat(judgedNone(AUTH, new PaymentOrderReport(true, List.of(other)))).as("결제 내역에 줄도 근거도 없다").isEqualTo(Result.UNREADABLE);
        assertThat(judgedNone(AUTH, PaymentReports.read(true, List.of(other)))).isEqualTo(Result.NONE);
        assertThat(judgedNone(AUTH, new PaymentOrderReport(true, List.of(), null, null, ordersGround))).isEqualTo(Result.UNREADABLE);
        assertThat(judgedNone(sheet(39_000L), new PaymentOrderReport(true, List.of(), null, null, ordersGround).ordersOnly())).isEqualTo(Result.NONE);
        assertThat(PaymentOrderMatch.accepted(AUTH, List.of(FIRST), new PaymentOrderReport(true, List.of(LINE)), Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE))
            .as("찾은 주문은 다른 내역의 근거를 기다리지 않는다").isEqualTo(Result.FOUND);
    }


    private static Result judgedNone(PaymentFlow flow, PaymentOrderReport report) {
        return PaymentOrderMatch.accepted(flow, List.of(FIRST), report, Result.NONE, null, null, SINCE.plusSeconds(120), ZONE);
    }


    @Test
    @DisplayName("시간대 표시가 없던 줄은 한국 시각으로 읽어 결제를 보낸 때와 맞을 때만 완료로 받고, 어긋나면 애매다. 표시가 있던 줄은 판정 모델의 있음을 그대로 받는다")
    void unmarkedTimeMustFitSubmission() {
        // 결제를 보낸 분부터 보고를 받은 분(가게 시계가 몇 초 빠른 때)까지 맞고, 9시간 앞서거나 보고를 받은 뒤의 시각이면 어긋난다
        var seen = Map.of(SINCE, true, SINCE.plusSeconds(90), true, SINCE.plusSeconds(125), true, SINCE.minus(Duration.ofHours(9)), false, SINCE.minusSeconds(60), false,
            SINCE.plus(Duration.ofHours(3)), false);
        for (var flow : List.of(AUTH, sheet(39_000L), choice())) {
            seen.forEach((at, fits) -> {
                assertThat(foundAt(flow, at, false)).as(flow.kind() + " 표시 없음 " + at).isEqualTo(fits ? Result.FOUND : Result.AMBIGUOUS);
                assertThat(foundAt(flow, at, true)).as(flow.kind() + " 표시 있음 " + at).isEqualTo(Result.FOUND);
            });
        }
    }


    @Test
    @DisplayName("시간대 표시 없이 결제보다 앞서 보이는 같은 상품의 줄은 금액이 달라도 하루 넘게 앞서야 없음을 받는다. 표시가 있거나 다른 상품이면 금액만 달라도 받는다")
    void unmarkedTimeOfSameProductIsNotEarlierOrder() {
        Instant shifted = SINCE.minus(Duration.ofHours(9));
        Instant longAgo = SINCE.minus(Duration.ofHours(25));
        for (var entry : Map.of(AUTH, "[제주] 삼다수 2L x12", sheet(39_000L), "삼다수", choice(), "[합성] 상품").entrySet()) {
            var flow = entry.getKey();
            assertThat(none(flow, dated(entry.getValue(), shifted, false))).as(flow.kind() + " 표시 없음").isEqualTo(Result.AMBIGUOUS);
            assertThat(none(flow, dated(entry.getValue(), shifted, true))).as(flow.kind() + " 표시 있음").isEqualTo(Result.NONE);
            assertThat(none(flow, dated(entry.getValue(), longAgo, false))).as(flow.kind() + " 하루 넘게 앞섬").isEqualTo(Result.NONE);
            assertThat(none(flow, dated("무선 마우스", shifted, false))).as(flow.kind() + " 다른 상품").isEqualTo(Result.NONE);
        }
    }


    @Test
    @DisplayName("다른 주문이라고 답한 줄을 모두 뺀 내역은 줄을 읽은 것이라 비었다고 본 근거를 묻지 않는다. 처음부터 줄이 없던 내역은 답을 받았어도 근거가 있어야 한다")
    void answeredLinesDoNotMakeEmptyHistory() {
        var answers = OrderAnswers.NONE.asking(1L, List.of(LINE), List.of(LINE), SINCE, ZONE).differentOrders(2L);
        var bothAsked = new PaymentOrderReport(true, List.of(LINE), null, null, List.of());
        var grounded = new PaymentOrderReport(true, List.of(LINE), null, null, PaymentReports.GROUNDS);

        assertThat(judgedNone(sheet(39_000L), answers.without(bothAsked.ordersOnly()))).isEqualTo(Result.NONE);
        assertThat(answers.without(bothAsked.ordersOnly()).otherOrders()).as("답한 줄을 뺀 수").isEqualTo(1);
        assertThat(answers.without(new PaymentOrderReport(true, List.of()).ordersOnly()).otherOrders()).as("읽은 줄이 없다").isZero();
        assertThat(judgedNone(AUTH, answers.without(bothAsked))).as("결제 내역은 줄도 근거도 없다").isEqualTo(Result.UNREADABLE);
        assertThat(judgedNone(AUTH, answers.without(grounded))).isEqualTo(Result.NONE);
        assertThat(judgedNone(sheet(39_000L), answers.without(new PaymentOrderReport(true, List.of()).ordersOnly()))).as("답한 줄이 보고에서 빠졌다").isEqualTo(Result.UNREADABLE);
        assertThat(judgedNone(sheet(39_000L), answers.without(new PaymentOrderReport(true, List.of(LINE, LINE)).ordersOnly()))).as("같은 줄이 하나 더 생겼다").isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("줄의 가장 늦은 시각은 화면이 보인 단위까지만 넓힌다. 보낸 때와 같은 초나 분의 줄은 앞서지 않고, 앞 초나 앞 분의 줄은 지금처럼 앞선 주문이다")
    void latestTimeStaysWithinShownUnit() {
        Instant sent = SINCE.plusSeconds(15).plusMillis(198);

        assertThat(dated("삼다수", SINCE.plusSeconds(15), true).latestAt()).as("같은 초").isAfter(sent);
        assertThat(dated("삼다수", SINCE, true).latestAt()).as("같은 분").isAfter(sent);
        assertThat(dated("삼다수", SINCE.plusSeconds(14), true).latestAt()).as("앞 초").isBefore(sent);
        assertThat(dated("삼다수", SINCE.minusSeconds(60), true).latestAt()).as("앞 분").isBefore(sent);
        assertThat(dated("삼다수", SINCE.plusSeconds(15).plusMillis(50), true).latestAt()).as("초보다 잘게 보인 줄은 그대로 견준다").isBefore(sent);
    }


    @Test
    @DisplayName("고른 줄과 같은 때에 상품과 금액이 같은 다른 주문이 있으면 판정 모델이 있음으로 답해도 확정하지 않는다. 한 주문이 두 번 보였거나 때나 금액이 다르면 확정한다")
    void twinInSameUnitIsNotConfirmed() {
        Instant at = SINCE.plusSeconds(15);
        for (var flow : List.of(AUTH, sheet(39_000L), choice())) {
            assertThat(foundWith(flow, at, twin(at, "two", 16_900L))).as(flow.kind() + " 같은 초의 다른 주문").isEqualTo(Result.AMBIGUOUS);
            assertThat(foundWith(flow, at, twin(at, null, 16_900L))).as(flow.kind() + " 주문 번호를 모르는 줄").isEqualTo(Result.AMBIGUOUS);
            assertThat(foundWith(flow, at, twin(SINCE, "two", 16_900L))).as(flow.kind() + " 분까지만 보인 같은 분의 줄").isEqualTo(Result.AMBIGUOUS);
            assertThat(foundWith(flow, at, twin(at, "one", 16_900L))).as(flow.kind() + " 같은 주문이 두 번 보임").isEqualTo(Result.FOUND);
            assertThat(foundWith(flow, at, twin(at.plusSeconds(1), "two", 16_900L))).as(flow.kind() + " 다른 초는 판정 모델이 정한다").isEqualTo(Result.FOUND);
            assertThat(foundWith(flow, at, twin(at, "two", 5_000L))).as(flow.kind() + " 다른 금액").isEqualTo(Result.FOUND);
        }
    }


    @Test
    @DisplayName("같은 때 같은 금액의 다른 줄은 승인한 옵션이나 수량과 분명히 다르고 고른 줄은 승인과 맞을 때만 가린다. 표기만 다르거나 한쪽이 보이지 않으면 가릴 수 없다")
    void twinIsDistinguishedOnlyByApprovedOptions() {
        Instant at = SINCE.plusSeconds(15);
        var approved = List.of("검정", "L");
        var other = new LinkedHashMap<Line, Result>();
        other.put(option(at, "two", List.of("흰색", "L"), 1), Result.FOUND);
        other.put(option(at, null, List.of("흰색", "L"), 1), Result.FOUND);
        other.put(option(at, "two", List.of("색상: 흰색 / 사이즈: L"), 1), Result.FOUND);
        other.put(option(at, "two", List.of("검정", "XL"), 1), Result.FOUND);
        other.put(option(at, "two", approved, 2), Result.FOUND);
        other.put(option(at, "two", List.of("L", "검정"), 1), Result.AMBIGUOUS);
        other.put(option(at, "two", List.of("색상: 검정", "사이즈 : L"), 1), Result.AMBIGUOUS);
        other.put(option(at, "two", List.of("검정색/L"), 1), Result.AMBIGUOUS);
        other.put(option(at, "two", List.of("검 정"), 1), Result.AMBIGUOUS);
        other.put(option(at, "two", List.of(), 1), Result.AMBIGUOUS);
        other.put(option(at, "two", null, 1), Result.AMBIGUOUS);
        other.put(option(at, "two", approved, null), Result.AMBIGUOUS);
        for (var shown : List.of(approved, List.of("색상: 검정", "사이즈: L"))) {
            other.forEach((line, expected) -> assertThat(foundOption(approved, option(at, "one", shown, 1), line)).as(shown + " 과 " + line).isEqualTo(expected));
        }
    }


    @Test
    @DisplayName("고른 줄이 승인한 옵션이나 수량과 다르거나 승인한 옵션을 모르면, 같은 때 같은 금액의 다른 줄이 있을 때 확정하지 않는다")
    void twinIsNotConfirmedWhenMatchedLineDiffersFromApproval() {
        Instant at = SINCE.plusSeconds(15);
        var approved = List.of("검정", "L");
        var black = option(at, "one", approved, 1);
        var white = option(at, "two", List.of("흰색", "L"), 1);

        assertThat(foundOption(approved, white, black)).as("승인한 옵션은 다른 줄").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, white, option(at, "three", List.of("파랑", "L"), 1))).as("둘 다 승인과 다름").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, option(at, "two", approved, 2), black)).as("고른 줄의 수량이 다름").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(List.of(), black, white)).as("승인한 옵션이 없음").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, white)).as("다른 줄이 없으면 판정 모델이 정한다").isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("같은 때 같은 금액의 다른 줄은 두 줄에 보이는 값이 분명히 다를 때만 가리고, 확실하지 않으면 확정하지 않는다")
    void twinIsNotConfirmedWhenMatchedLineHidesTheDifference() {
        Instant at = SINCE.plusSeconds(15);
        var approved = List.of("검정", "L");
        var black = option(at, "two", List.of("블랙", "L"), 1);
        var two = option(at, "two", approved, 2);

        assertThat(foundOption(approved, option(at, "one", null, 1), black)).as("고른 줄의 옵션이 보이지 않음").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, option(at, "one", List.of(), 1), black)).as("고른 줄의 옵션이 비었음").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, option(at, "one", approved, null), two)).as("고른 줄의 수량이 보이지 않음").isEqualTo(Result.AMBIGUOUS);
        assertThat(foundOption(approved, option(at, "one", null, 1), two)).as("보이는 수량으로 가림").isEqualTo(Result.FOUND);
        assertThat(foundOption(approved, option(at, "one", approved, null), option(at, "two", List.of("흰색", "L"), 1))).as("보이는 옵션으로 가림").isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("같은 때 같은 주문이라도 취소가 끝난 줄은 중복으로 세지 않고, 취소를 청했거나 처리하는 중인 줄은 센다")
    void canceledLineIsNotTwin() {
        Instant at = SINCE.plusSeconds(15);
        var expected = new LinkedHashMap<String, Result>();
        List.of("취소", "취소 완료", "주문취소", "결제 취소 완료", "취소됨", "CANCELED", "Cancelled").forEach(status -> expected.put(status, Result.FOUND));
        List.of("취소 요청", "취소 처리 중", "취소 불가", "결제 완료", "CONFIRMED").forEach(status -> expected.put(status, Result.AMBIGUOUS));

        expected.forEach((status, result) -> assertThat(foundOption(List.of(), option(at, "one", List.of(), 1),
            new Line("삼다수 2L 12개", 16_900L, 1, at, null, Source.ORDERS, status, "two", List.of(), "ORDER_TOTAL", true))).as(status).isEqualTo(result));
    }


    /** 첫 줄을 고른 판정이다. */
    private static Result foundOption(List<String> approved, Line... lines) {
        return PaymentOrderMatch.accepted(AUTH, List.of(new PaymentApproval("제주 삼다수 2L x12", approved, 1, 39_000, 42_000)),
            PaymentReports.read(true, List.of(lines), true, true), Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE);
    }


    @Test
    @DisplayName("같은 때 똑같은 주문이 둘이어도 사용자가 하나를 다른 주문이라고 답했으면 남은 주문으로 확정하고, 답을 받기 전에는 확정하지 않는다")
    void answeredTwinIsNotCounted() {
        Instant at = SINCE.plusSeconds(15);
        var one = twin(at, "one", 16_900L);
        var report = PaymentReports.read(true, List.of(one, twin(at, "two", 16_900L)), true, true);
        var answers = OrderAnswers.NONE.asking(1L, List.of(one), List.of(one), SINCE, ZONE).differentOrders(2L);

        assertThat(judgedFound(report)).as("답을 받기 전").isEqualTo(Result.AMBIGUOUS);
        assertThat(judgedFound(answers.without(report))).as("하나를 다른 주문이라고 답함").isEqualTo(Result.FOUND);
    }


    private static Result judgedFound(PaymentOrderReport report) {
        return PaymentOrderMatch.accepted(AUTH, List.of(FIRST), report, Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE);
    }


    @Test
    @DisplayName("결제 내역만 읽었을 때도 같은 때에 똑같은 결제가 둘이면 결제 확인으로 받지 않는다")
    void twinPaymentsAreNotConfirmed() {
        Instant at = SINCE.plusSeconds(15);
        var one = new Line("합성 상품", 16_900L, 1, at, null, Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE", true);
        var two = new Line("합성 상품", 16_900L, 1, at, null, Source.PAYMENTS, "CONFIRMED", "two", List.of(), "CHARGE", true);
        for (var entry : Map.of(List.of(one), Result.PAYMENT_FOUND, List.of(one, two), Result.AMBIGUOUS).entrySet()) {
            assertThat(PaymentOrderMatch.accepted(choice(), List.of(), new PaymentOrderReport(false, entry.getKey(), false, true), Result.PAYMENT_FOUND, 1, 1,
                SINCE.plusSeconds(120), ZONE)).as(entry.getKey().size() + "건").isEqualTo(entry.getValue());
        }
    }


    private static Line option(Instant at, String orderKey, List<String> options, Integer quantity) {
        return new Line("삼다수 2L 12개", 16_900L, quantity, at, null, Source.ORDERS, "CONFIRMED", orderKey, options, "ORDER_TOTAL", true);
    }


    private static Line twin(Instant at, String orderKey, long amount) {
        return new Line("삼다수 2L 12개", amount, 1, at, null, Source.ORDERS, "CONFIRMED", orderKey, List.of(), "ORDER_TOTAL", true);
    }


    private static Result foundWith(PaymentFlow flow, Instant at, Line other) {
        return PaymentOrderMatch.accepted(flow, List.of(FIRST), PaymentReports.read(true, List.of(twin(at, "one", 16_900L), other), true, true), Result.FOUND, 1, 1,
            SINCE.plusSeconds(120), ZONE);
    }


    private static Line dated(String product, Instant at, boolean zoneShown) {
        return new Line(product, 5_000L, 1, at, null, Source.ORDERS, "CONFIRMED", "one", List.of(), "ORDER_TOTAL", zoneShown);
    }


    private static Result foundAt(PaymentFlow flow, Instant at, boolean zoneShown) {
        var line = new Line("삼다수 2L 12개", 16_900L, 1, at, null, Source.ORDERS, "CONFIRMED", "one", List.of(), "ORDER_TOTAL", zoneShown);
        return PaymentOrderMatch.accepted(flow, List.of(FIRST), PaymentReports.read(true, List.of(line), true, true), Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE);
    }


    @Test
    @DisplayName("주문서 넘기기: 요약 없이 생긴 묶음은 비교할 상품이 없어 판정 없이 애매다")
    void orderSheetWithoutSummaryIsAmbiguous() {
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, null);

        assertThat(PaymentOrderMatch.settled(flow, List.of(), report())).contains(Result.AMBIGUOUS);
        assertThat(PaymentOrderMatch.settled(flow, List.of(), report(LINE))).contains(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("이번 결제일 수 있는 줄이 없으면 판정 모델의 있음, 없음, 애매를 그대로 받는다. 인증과 주문서 넘기기는 결제 내역 표시가 없어도 없음을 받는다")
    void acceptsJudgedResult() {
        var sheet = PaymentFlow.orderSheet(SCOPE, SINCE, new PaymentSheet("가게", "삼다수", List.of(), 1, 39_000L));
        for (Result judged : List.of(Result.FOUND, Result.NONE, Result.AMBIGUOUS)) {
            var read = report(judged == Result.NONE ? priced(5000L) : LINE);
            assertThat(PaymentOrderMatch.accepted(AUTH, List.of(FIRST), read, judged, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(judged);
            assertThat(PaymentOrderMatch.accepted(sheet, List.of(), read, judged, null, null, SINCE.plusSeconds(120), ZONE)).as("주문서 묶음은 금액을 보지 않는다").isEqualTo(judged);
        }
    }


    @Test
    @DisplayName("결제 내역만 읽었으면 결제완료 줄은 판정에 넘기되 주문 완료나 재제출 권한으로 바꾸지 않는다")
    void paymentOnlyNeedsConfirmedMatchingAmountAndTime() {
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, SINCE.plusSeconds(5),
            "합성 상품", "가게", List.of("기본"), 1, 0, "카드", "집", 19900, 19900);
        var flow = PaymentFlow.submitting(SCOPE, attempt);
        var payment = new Line("합성 상품", 19900L, 1, SINCE, null, Source.PAYMENTS, "CONFIRMED", "one", List.of("기본"), "CHARGE");
        var report = new PaymentOrderReport(false, List.of(payment), false, true);
        assertThat(PaymentOrderMatch.settled(flow, List.of(), report)).isEmpty();
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.PAYMENT_FOUND, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.PAYMENT_FOUND);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.AMBIGUOUS);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.NONE, null, null, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.UNREADABLE);
        for (var invalid : List.of(
            new Line("합성 상품", 19800L, 1, SINCE, null, Source.PAYMENTS, "CONFIRMED", "one", List.of("기본"), "CHARGE"),
            new Line("합성 상품", 19900L, 1, SINCE.minusSeconds(60), null, Source.PAYMENTS, "CONFIRMED", "one", List.of("기본"), "CHARGE"),
            new Line("합성 상품", 19900L, 1, SINCE, null, Source.PAYMENTS, "결제 대기", "one", List.of("기본"), "CHARGE"),
            new Line("합성 상품", 19900L, 1, SINCE, null, Source.ORDERS, "CONFIRMED", "one", List.of("기본"), "CHARGE"))) {
            assertThat(PaymentOrderMatch.accepted(flow, List.of(), new PaymentOrderReport(false, List.of(invalid), false, true),
                Result.PAYMENT_FOUND, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.AMBIGUOUS);
        }
    }


    @Test
    @DisplayName("주문 합계를 모르고 보낸 시도는 금액이 다르다는 까닭으로 주문이 없다고 보지 않고, 찾은 주문의 금액이 더 커도 받는다")
    void unknownTotalDoesNotRuleOutOrders() {
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, SINCE.plusSeconds(5),
            "합성 상품", "가게", List.of(), 1, 0, null, null, 19900, 19900, false, null, true, null);
        var flow = PaymentFlow.submitting(SCOPE, attempt);
        var report = new PaymentOrderReport(true, List.of(new Line("합성 상품", 22900L, 1, SINCE.plusSeconds(60), null, Source.ORDERS, "CONFIRMED", "one", List.of(), "ORDER_TOTAL")), true, true);

        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.NONE, null, null, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.AMBIGUOUS);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.FOUND, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.FOUND);
        assertThat(PaymentOrderMatch.expected(flow, List.of(), PaymentSites.NONE, List.of(), ZONE).toString()).doesNotContain("19900");
    }


    @Test
    @DisplayName("주문 내역에서 같은 주문의 취소를 읽었다면 결제 내역의 완료 줄만으로 결제 확인을 끝내지 않는다")
    void cancelledOrderPrecedesPaymentHistory() {
        var attempt = new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, SINCE,
            "합성 상품", "가게", List.of(), 1, 0, "카드", "집", 19900, 19900);
        var flow = PaymentFlow.submitting(SCOPE, attempt);
        var paid = new Line("합성 상품", 19900L, 1, SINCE, null, Source.PAYMENTS, "CONFIRMED", "one", List.of(), "CHARGE");
        var cancelled = new Line("합성 상품", 19900L, 1, SINCE, null, Source.ORDERS, "취소", "one", List.of(), "ORDER_TOTAL");
        var report = new PaymentOrderReport(true, List.of(paid, cancelled), true, true);

        assertThat(PaymentOrderMatch.accepted(flow, List.of(), report, Result.PAYMENT_FOUND, 1, 1, SINCE.plusSeconds(120), ZONE)).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("마지막 선택: 판정 모델이 없음으로 답해도 금액이 다르거나 제출보다 분명히 앞선 줄뿐일 때만 받는다. 시간대 표시 없이 앞서 보이는 줄은 금액이 달라도, 칸이 비어 알 수 없는 줄은 출처와 상태, 금액 종류와 관계없이 애매다")
    void noneNeedsEveryLineClearlyDifferent() {
        // 값마다 "이번 결제가 아니라고 분명히 말할 수 있는가" 를 적는다. 하나라도 그러면 없음이고, 모두 아니면 애매다
        var amounts = new LinkedHashMap<Long, Boolean>();
        amounts.put(16900L, false);
        amounts.put(18900L, false);
        amounts.put(null, false);
        amounts.put(16800L, true);
        var times = new LinkedHashMap<Seen, Boolean>();
        times.put(new Seen(SINCE.plusSeconds(60), null), false);
        times.put(new Seen(SINCE.truncatedTo(ChronoUnit.MINUTES), null), false);
        times.put(new Seen(null, LocalDate.of(2026, 12, 13)), false);
        times.put(new Seen(null, null), false);
        // 시간대 표시 없는 다른 나라 시각일 수 있어 하루 앞선 줄까지는 앞뒤를 정하지 못한다
        times.put(new Seen(SINCE.minus(Duration.ofMinutes(6)), null), false);
        times.put(new Seen(SINCE.minus(Duration.ofHours(9)), null), false);
        times.put(new Seen(SINCE.minus(Duration.ofDays(1)), null), false);
        times.put(new Seen(null, LocalDate.of(2026, 12, 12)), false);
        times.put(new Seen(SINCE.minus(Duration.ofDays(1)).minusSeconds(1), null), true);
        times.put(new Seen(null, LocalDate.of(2026, 12, 11)), true);

        amounts.forEach((amount, otherAmount) -> times.forEach((seen, earlier) -> {
            boolean looksEarlier = seen.at() != null && seen.at().isBefore(SINCE);
            for (var source : Arrays.asList(Source.ORDERS, Source.PAYMENTS, null)) {
                for (var status : Arrays.asList("CONFIRMED", "배송 준비 중", "결제 취소", "", null)) {
                    for (var kind : Arrays.asList("CHARGE", "ORDER_TOTAL", null)) {
                        for (boolean zoneShown : List.of(true, false)) {
                            var line = new Line("합성 상품", amount, 1, seen.at(), seen.on(), source, status, "one", List.of(), kind, zoneShown);
                            boolean different = earlier || otherAmount && (zoneShown || !looksEarlier);
                            assertThat(none(choice(), line)).as(line.toString()).isEqualTo(different ? Result.NONE : Result.AMBIGUOUS);
                        }
                    }
                }
            }
        }));
    }


    @Test
    @DisplayName("만료된 주문서, 마지막 선택, 추가 인증 모두: 시간대 없이 9시간 앞서 보이는 같은 금액의 줄이 있으면 없음을 받지 않고, 하루를 넘겨 앞섰거나 금액이 다르면 없음을 받는다")
    void everyKindKeepsForeignTimeLineUnclear() {
        var flows = Map.of(choice(), 16900L, AUTH, 39_000L, sheet(39_000L), 39_000L);

        flows.forEach((flow, amount) -> {
            assertThat(none(flow, seen(amount, SINCE.minus(Duration.ofHours(9)), null))).as("9시간 앞 " + flow.kind()).isEqualTo(Result.AMBIGUOUS);
            assertThat(none(flow, seen(null, SINCE.minus(Duration.ofHours(9)), null))).as("금액이 보이지 않음 " + flow.kind()).isEqualTo(Result.AMBIGUOUS);
            assertThat(none(flow, seen(amount, SINCE.minus(Duration.ofHours(25)), null))).as("하루를 넘김 " + flow.kind()).isEqualTo(Result.NONE);
            assertThat(none(flow, seen(amount + 1, SINCE.minus(Duration.ofHours(9)), null))).as("다른 금액 " + flow.kind()).isEqualTo(Result.NONE);
        });
    }


    @Test
    @DisplayName("날짜만 보이는 같은 금액의 줄은 자정 앞뒤에 결제해도 결제한 한국 날짜의 전날까지 없음을 받지 않고, 그보다 앞선 날짜면 없음을 받는다")
    void dateOnlyLineKeepsPreviousDayAroundMidnight() {
        // 한국 시각 12월 13일 23:59 와 12월 14일 00:01 이다
        Map.of(Instant.parse("2026-12-13T14:59:00Z"), LocalDate.of(2026, 12, 13), Instant.parse("2026-12-13T15:01:00Z"), LocalDate.of(2026, 12, 14))
            .forEach((sent, day) -> {
                var flow = PaymentFlow.authentication(SCOPE, sent, 11L);
                assertThat(none(flow, seen(39_000L, null, day))).as("그날 " + day).isEqualTo(Result.AMBIGUOUS);
                assertThat(none(flow, seen(39_000L, null, day.minusDays(1)))).as("전날 " + day).isEqualTo(Result.AMBIGUOUS);
                assertThat(none(flow, seen(39_000L, null, day.minusDays(2)))).as("이틀 전 " + day).isEqualTo(Result.NONE);
            });
    }


    @Test
    @DisplayName("주문서에서 금액을 읽지 못했으면 하루 안쪽의 줄은 금액과 관계없이 없음을 받지 않는다")
    void sheetWithoutAmountKeepsRecentLineUnclear() {
        assertThat(none(sheet(null), seen(12_345L, SINCE.minus(Duration.ofHours(9)), null))).isEqualTo(Result.AMBIGUOUS);
        assertThat(none(sheet(null), seen(12_345L, SINCE.minus(Duration.ofHours(25)), null))).isEqualTo(Result.NONE);
    }


    private static PaymentFlow sheet(Long amount) {
        return PaymentFlow.orderSheet(SCOPE, SINCE, new PaymentSheet("가게", "삼다수", List.of(), 1, amount));
    }


    private static Line seen(Long amount, Instant at, LocalDate on) {
        return new Line("삼다수 2L 12개", amount, 1, at, on, Source.ORDERS, "주문접수");
    }


    /** 내역 줄에 보이는 시각이나 날짜다. */
    private record Seen(Instant at, LocalDate on) {
    }


    @Test
    @DisplayName("마지막 선택: 다른 주문 사이에 이번 결제일 수 있는 줄이 하나만 있어도 판정 모델의 없음을 받지 않는다")
    void oneUnclearLineAmongOthersIsEnough() {
        var other = new Line("다른 상품", 5000L, 1, SINCE, null, Source.ORDERS, "CONFIRMED", "two", List.of(), "ORDER_TOTAL");
        var unclear = new Line("합성 상품", null, 1, SINCE.plusSeconds(60), null, Source.PAYMENTS, "CONFIRMED", "one", List.of(), null);
        assertThat(none(choice(), other)).isEqualTo(Result.NONE);
        assertThat(none(choice(), other, unclear)).isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("마지막 선택: 판정 모델이 취소나 대기 상태의 주문 줄을 있음으로 골라도 완료로 받지 않는다")
    void foundNeedsConfirmedOrder() {
        for (String status : List.of("취소", "입금 대기")) {
            assertThat(foundOrder(status)).as(status).isEqualTo(Result.AMBIGUOUS);
        }
        assertThat(foundOrder("CONFIRMED")).isEqualTo(Result.FOUND);
    }


    private static Result foundOrder(String status) {
        var line = new Line("합성 상품", 18900L, 1, SINCE.plusSeconds(60), null, Source.ORDERS, status, "one", List.of(), "ORDER_TOTAL");
        return PaymentOrderMatch.accepted(choice(), List.of(), new PaymentOrderReport(true, List.of(line), true, true), Result.FOUND, 1, 1,
            SINCE.plusSeconds(120), ZONE);
    }


    private static Result none(PaymentFlow flow, Line... lines) {
        return PaymentOrderMatch.accepted(flow, List.of(FIRST), PaymentReports.read(true, List.of(lines), true, true), Result.NONE, null, null,
            SINCE.plusSeconds(120), ZONE);
    }


    /** 주문 합계 18,900원 가운데 포인트 2,000원을 쓰고 16,900원을 청구한 시도 하나다. 분 중간에 제출했다. */
    private static PaymentFlow choice() {
        return PaymentFlow.submitting(SCOPE, new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 4, SINCE.plusSeconds(5),
            "합성 상품", "가게", List.of(), 1, 2000, "카드", "집", 18900, 16900));
    }


    @Test
    @DisplayName("인증 넘기기의 있음은 고른 줄의 금액이 같은 상품의 승인액을 넘지 않을 때만 완료다. 할인은 받고, 넘거나 안 보이면 애매다")
    void foundNeedsAmountWithinApproval() {
        assertThat(found(List.of(FIRST, REPRICED), 1, 1, priced(30_000L))).as("할인").isEqualTo(Result.FOUND);
        assertThat(found(List.of(FIRST, REPRICED), 1, 2, priced(42_000L))).as("같은 상품의 다른 승인 가격까지").isEqualTo(Result.FOUND);
        assertThat(found(List.of(FIRST, REPRICED), 1, 1, priced(42_001L))).as("승인액 초과").isEqualTo(Result.AMBIGUOUS);
        assertThat(found(List.of(FIRST), 1, 1, priced(null))).as("금액이 보이지 않음").isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("금액은 모델이 고른 줄에서 읽는다. 다른 줄의 낮은 금액이나 다른 상품, 다른 수량의 높은 승인액으로 상한을 지나지 못한다")
    void amountComesFromMatchedLineAndOrder() {
        var expensive = new PaymentApproval("무선 청소기", List.of(), 1, 300_000, 300_000);
        assertThat(found(List.of(FIRST), 1, 1, priced(50_000L), priced(39_000L))).as("고른 줄은 승인액 초과").isEqualTo(Result.AMBIGUOUS);
        assertThat(found(List.of(FIRST, expensive), 1, 1, priced(50_000L))).as("다른 상품의 승인액은 보지 않는다").isEqualTo(Result.AMBIGUOUS);
        var ten = new PaymentApproval(FIRST.product(), FIRST.options(), 10, 390_000, 420_000);
        assertThat(found(List.of(ten, FIRST), 1, 2, priced(50_000L))).as("수량만 다른 승인의 높은 금액도 보지 않는다").isEqualTo(Result.AMBIGUOUS);
        assertThat(found(List.of(ten, FIRST), 1, 2, priced(39_000L))).as("고른 수량의 승인액 안이면 완료").isEqualTo(Result.FOUND);
    }


    @Test
    @DisplayName("다시 승인할 때 상품 이름의 띄어쓰기나 기호, 옵션의 순서만 달라진 승인은 같은 주문의 승인액으로 함께 본다")
    void approvalNotationDoesNotSplitCeiling() {
        var first = new PaymentApproval("무선 키보드 K-10", List.of("블랙", "적축"), 1, 39_000, 42_000);
        var again = new PaymentApproval("무선키보드 K10", List.of("적축", "블랙"), 1, 36_000, 36_000);
        var other = new PaymentApproval("무선키보드 K10", List.of("적축", "화이트"), 1, 36_000, 36_000);
        assertThat(found(List.of(first, again), 1, 2, priced(42_000L))).as("표기와 순서만 다르다").isEqualTo(Result.FOUND);
        assertThat(found(List.of(first, other), 1, 2, priced(42_000L))).as("옵션이 다르다").isEqualTo(Result.AMBIGUOUS);
    }


    @Test
    @DisplayName("모델이 고른 줄이나 주문의 번호가 없거나 범위를 벗어나면 애매다")
    void invalidNumbersAreAmbiguous() {
        for (Integer number : Arrays.asList(null, 0, -1, 2)) {
            assertThat(found(List.of(FIRST), number, 1, priced(39_000L))).as("줄 " + number).isEqualTo(Result.AMBIGUOUS);
            assertThat(found(List.of(FIRST), 1, number, priced(39_000L))).as("주문 " + number).isEqualTo(Result.AMBIGUOUS);
        }
    }


    private static Line priced(Long amount) {
        return new Line("삼다수 2L 12개", amount, 1, SINCE.plusSeconds(60), null, Source.ORDERS, "주문접수");
    }


    private static Result found(List<PaymentApproval> approvals, Integer line, Integer order, Line... lines) {
        return PaymentOrderMatch.accepted(AUTH, approvals, report(lines), Result.FOUND, line, order, SINCE.plusSeconds(120), ZONE);
    }


    @Test
    @DisplayName("인증 넘기기의 기대값은 가격이 바뀐 승인까지 승인값마다 상품, 수량, 청구액, 주문 금액을 담고 첫 제출 시각을 한국 시각으로 적는다")
    void authExpectedListsEveryApproval() {
        Map<String, Object> expected = PaymentOrderMatch.expected(AUTH, List.of(FIRST, REPRICED), PaymentSites.NONE, List.of(), ZONE);

        assertThat(expected).containsEntry("kind", "AUTH").containsEntry("since", "2026-12-13T14:00+09:00");
        assertThat((List<?>)expected.get("orders")).hasSize(2);
        assertThat(((List<?>)expected.get("orders")).getLast()).isEqualTo(Map.of("product", "제주 삼다수 2L x12", "options", List.of(), "quantity", 1,
            "order", 2, "chargeKrw", 36_000L, "orderTotalKrw", 39_000L));
    }


    @Test
    @DisplayName("주문서 넘기기의 기대값은 처음 요약과 다시 연 요약을 담고 같은 요약은 한 번만 담는다")
    void orderSheetExpectedListsSheets() {
        var first = new PaymentSheet("가게", "삼다수", List.of(), 1, 39_000L);
        var flow = PaymentFlow.orderSheet(SCOPE, SINCE, first);

        assertThat((List<?>)PaymentOrderMatch.expected(flow, List.of(), PaymentSites.NONE, List.of(), ZONE).get("orders")).hasSize(1);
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
