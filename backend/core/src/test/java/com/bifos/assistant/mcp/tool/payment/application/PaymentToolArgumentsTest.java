package com.bifos.assistant.mcp.tool.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.bifos.assistant.connector.payment.domain.ChoicePayment;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch;
import com.bifos.assistant.connector.payment.domain.PaymentOrderReport;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.tool.payment.application.dto.BrowserHandoff;
import com.bifos.assistant.mcp.tool.payment.application.dto.BrowserHandoffArguments;
import com.bifos.assistant.mcp.tool.payment.application.dto.HandoffType;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentFields;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentOrdersReport;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentOrdersReportArguments;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 결제 도구의 인자 record 가 받은 JSON 을 타입이 있는 값으로 읽고, 받을 수 없으면 고칠 방법을 담아 거절하는지 본다. */
class PaymentToolArgumentsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");


    @ParameterizedTest
    @CsvSource({"2026-12-26 04:23,2026-12-25T19:23:00Z", "2026-12-26T04:23,2026-12-25T19:23:00Z", "2026-12-26 04:23:11,2026-12-25T19:23:11Z",
        "2026-12-26T04:23:11Z,2026-12-26T04:23:11Z", "2026-12-26T04:23:11+09:00,2026-12-25T19:23:11Z", "2026-12-26 04:23-05:00,2026-12-26T09:23:00Z"})
    @DisplayName("주문 시각에 시간대가 없으면 서비스 시간대로 읽고, 있으면 그 시간대를 그대로 쓴다")
    void readsOrderTimeWithoutZone(String seen, Instant expected) {
        var request = JSON.createObjectNode().put("readable", true);
        request.putArray("orders").addObject().put("source", "ORDERS").put("orderedAt", seen);

        var line = report(request).orders().getFirst();

        assertThat(line.orderedAt()).isEqualTo(expected);
        assertThat(line.orderedOn()).isNull();
    }


    @ParameterizedTest
    @CsvSource({"orderedAt,2026-12-26,orderedAt 에 날짜만 있고 시각이 없다", "orderedAt,어제 오후,orderedAt 을 날짜와 시각으로 읽을 수 없다",
        "orderedAt,2026-02-30 04:23,orderedAt 을 날짜와 시각으로 읽을 수 없다", "orderedOn,12월 26일,orderedOn 을 날짜로 읽을 수 없다"})
    @DisplayName("읽을 수 없는 주문 시각이나 날짜는 몇째 줄의 어느 칸이 왜 틀렸는지 말하고, 날짜만 있는 시각을 자정으로 지어내지 않는다")
    void tellsWhichOrderTimeIsMalformed(String field, String seen, String told) {
        var request = JSON.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("orderedOn", "2026-12-26");
        orders.addObject().put("source", "ORDERS").put(field, seen);

        assertThat(rejected(request)).contains("order_time_malformed", "2번째 줄", told, "날짜만 보이면 orderedAt 을 빼고 orderedOn 에", "한국 시각이 아닌 것을 알면",
            "모르면 orderedAt 과 orderedOn 을 모두 뺀다").doesNotContain("어제 오후", "12월 26일");
    }


    @Test
    @DisplayName("UTC 로 보이는 내역에 시간대를 붙이면 이번 결제로 읽고, 시각과 날짜를 모두 빼면 판정 모델이 없다고 해도 없음으로 받지 않는다")
    void readsForeignOrderAsThisPayment() {
        Instant sent = Instant.parse("2026-12-26T04:23:00Z");
        PaymentFlow flow = PaymentFlow.submitting(new PaymentFlow.Scope(null, 7L), new ChoicePayment.Attempt(UUID.randomUUID(), UUID.randomUUID(), 1, sent,
            "컵", "가게", List.of(), 1, 0, "카드", "집", 18900, 18900));

        PaymentOrderReport zoned = reported("2026-12-26 04:23Z");
        assertThat(zoned.orders().getFirst().orderedAt()).isEqualTo(sent);
        assertThat(PaymentOrderMatch.accepted(flow, List.of(), zoned, PaymentOrderMatch.Result.PAYMENT_FOUND, 1, 1, sent.plusSeconds(120), SEOUL))
            .isEqualTo(PaymentOrderMatch.Result.PAYMENT_FOUND);
        for (PaymentOrderReport report : List.of(zoned, reported(null))) {
            assertThat(PaymentOrderMatch.accepted(flow, List.of(), new PaymentOrderReport(true, report.orders(), true, true), PaymentOrderMatch.Result.NONE,
                null, null, sent.plusSeconds(120), SEOUL)).isEqualTo(PaymentOrderMatch.Result.AMBIGUOUS);
        }
    }


    /** 결제 내역만 읽은 보고를 도구 인자에서 판정이 받는 모양으로 바꾼다. */
    private static PaymentOrderReport reported(String seen) {
        var request = JSON.createObjectNode().put("readable", true);
        var line = request.putArray("orders").addObject().put("source", "PAYMENTS").put("amountKrw", 18900).put("status", "CONFIRMED").put("amountKind", "CHARGE");
        if (seen != null) {
            line.put("orderedAt", seen);
        }
        var read = report(request).orders().getFirst();
        assertThat(read.source()).isEqualTo(PaymentHandoffs.Source.PAYMENTS);
        assertThat(read.amountKind()).isEqualTo(PaymentHandoffs.AmountKind.CHARGE);
        return new PaymentOrderReport(false, List.of(new PaymentOrderReport.Line("컵", read.amountKrw(), 1, read.orderedAt(), read.orderedOn(),
            PaymentOrderReport.Source.PAYMENTS, read.status(), null, null, PaymentOrderReport.AmountKind.CHARGE)), false, true);
    }


    @Test
    @DisplayName("두 내역 중 한쪽의 읽기 표시가 빠지거나 전체 표시와 모순되면 보고를 넘기지 않는다")
    void validatesReadSources() {
        var request = JSON.createObjectNode().put("lookupId", UUID.randomUUID().toString()).put("readable", true).put("ordersReadable", true);
        request.putArray("orders");

        assertThat(rejected(request)).contains("readable_mismatch");
        assertThat(rejected(request.put("paymentsReadable", false))).contains("readable_mismatch");
        assertThat(report(request.put("paymentsReadable", true)).read()).isEqualTo(new PaymentOrdersReport.Read(true, true));
    }


    @Test
    @DisplayName("옵션 칸을 뺀 줄과 null 인 줄은 보이지 않은 옵션으로 같게 받고, 빈 배열은 옵션 없음으로 구분한다")
    void hiddenOptionsAreNull() {
        var request = JSON.createObjectNode().put("readable", true);
        var orders = request.putArray("orders");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").putNull("options");
        orders.addObject().put("source", "ORDERS").put("product", "구름 보리차").putArray("options");

        assertThat(report(request).orders()).extracting(PaymentHandoffs.Line::options).containsExactly(null, null, List.of());
    }


    @Test
    @DisplayName("주문서 요약에서 빠졌거나 null 인 옵션은 보이지 않은 것으로 두고, 빈 배열은 옵션 없음으로 구분한다")
    void hiddenSheetOptionsAreNull() {
        var missing = JSON.createObjectNode().put("product", "구름 보리차");
        var empty = JSON.createObjectNode().put("product", "구름 보리차");
        empty.putArray("options");

        assertThat(PaymentFields.order(missing).options()).isNull();
        assertThat(PaymentFields.order(missing.deepCopy().putNull("options")).options()).isNull();
        assertThat(PaymentFields.order(empty).options()).isEmpty();
        assertThat(PaymentFields.order(null)).isNull();
    }


    @Test
    @DisplayName("조회 번호 없이 두 내역의 읽기 표시를 보내면 여전히 받지 않고, 무엇을 빼거나 넣을지 답한다. 표시를 뺀 호출은 번호 없는 보고로 넘긴다")
    void tellsHowToFixReportWithoutLookup() {
        var request = JSON.createObjectNode().put("readable", true).put("ordersReadable", true).put("paymentsReadable", true);
        request.putArray("orders").addObject().put("source", "ORDERS").put("orderKey", "A-1");

        assertThat(rejected(request)).contains("lookup_required", "ordersReadable 과 paymentsReadable 을 빼고", "하나라도 읽지 못했으면 readable 은 false", "지어내지 않는다");
        assertThat(rejected(request.deepCopy().put("lookupId", "none"))).contains("lookup_malformed", "모두 빼고");
        assertThat(rejected(request.deepCopy().put("lookupId", UUID.randomUUID().toString()).put("readable", false)))
            .contains("readable_mismatch", "둘 다 읽었을 때만 true");

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        var report = report(request);
        assertThat(report.lookupId()).isNull();
        assertThat(report.read()).isNull();
        assertThat(report.orders()).extracting(PaymentHandoffs.Line::orderKey).containsExactly("A-1");
    }


    @Test
    @DisplayName("주문 내역만 확인하라는 지시에 두 읽기 표시를 넣으면 둘을 빼라고 답하고, 뺀 호출은 찾은 주문을 읽은 것으로 넘긴다")
    void keepsFoundOrderWhenOnlyOrdersWereAsked() {
        UUID lookup = UUID.randomUUID();
        var request = JSON.createObjectNode().put("lookupId", lookup.toString()).put("readable", true).put("ordersReadable", true).put("paymentsReadable", false);
        request.putArray("orders").addObject().put("source", "ORDERS").put("product", "두유");

        assertThat(rejected(request)).contains("readable_mismatch", "주문 내역만 확인하라는 지시", "둘을 빼고 lookupId, readable, orders", "지시한 내역을 읽었으면 true");

        request.remove(List.of("ordersReadable", "paymentsReadable"));
        var report = report(request);
        assertThat(report.lookupId()).isEqualTo(lookup);
        assertThat(report.readable()).isTrue();
        assertThat(report.orders()).extracting(PaymentHandoffs.Line::product).containsExactly("두유");
    }


    @Test
    @DisplayName("결제가 아닌 type 은 결제 칸 없이 tab 과 비서 글만 다듬어 받고, 결제 칸을 섞거나 모르는 type 이면 인자 오류다")
    void readsScreenTypes() {
        var given = JSON.createObjectNode().put("type", "human_check").put("tab", "current").put("message", " 사람 확인을 풀어 주세요 ").put("reason", " ");

        assertThat(new BrowserHandoffArguments(given).handoff())
            .isEqualTo(new BrowserHandoff.Screen(HandoffType.HUMAN_CHECK, "current", "사람 확인을 풀어 주세요", null));
        for (JsonNode mixed : List.of(given.deepCopy().put("stage", "VERIFY"), given.deepCopy().putNull("order"), given.deepCopy().put("type", "anything"))) {
            assertThat(catchThrowableOfType(McpArgumentsRejected.class, () -> new BrowserHandoffArguments(mixed))).isNotNull();
        }
    }


    @Test
    @DisplayName("결제 type 은 stage 를 꼭 받고, 비서 글을 섞으면 인자 오류다")
    void readsPaymentStage() {
        var given = JSON.createObjectNode().put("type", "payment").put("tab", "current").put("stage", "VERIFY");

        assertThat(new BrowserHandoffArguments(given).handoff()).isEqualTo(new BrowserHandoff.Payment("current", PaymentHandoffs.Stage.VERIFY));
        for (JsonNode wrong : List.of(given.deepCopy().putNull("message"), given.deepCopy().put("stage", "verify"), given.deepCopy().putNull("stage"))) {
            assertThat(catchThrowableOfType(McpArgumentsRejected.class, () -> new BrowserHandoffArguments(wrong))).isNotNull();
        }
    }


    private static PaymentOrdersReport report(JsonNode given) {
        return new PaymentOrdersReportArguments(given).report(SEOUL);
    }


    /** 거절한 사유 코드와 비서가 받는 글이다. */
    private static String rejected(JsonNode given) {
        var refusal = catchThrowableOfType(McpArgumentsRejected.class, () -> new PaymentOrdersReportArguments(given));
        assertThat(refusal).isNotNull();
        return refusal.reason() + " " + refusal.guide().text();
    }
}
