package com.bifos.assistant.mcp.tool.payment.application.dto;

import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.ToolBody;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * {@code payment_orders_report} 의 인자다. 몇째 줄의 어느 칸이 왜 틀렸는지 알려 거절하고, 받지 않는 칸은 {@code null} 이어도 거절하므로 받은 그대로 갖는다.
 *
 * @param body {@code _fos_ctx} 를 뗀 인자 전체
 */
@ToolBody("payment_orders_report")
public record PaymentOrdersReportArguments(JsonNode body) {
    private static final int ORDERS_MAX = 50;
    private static final String ORDERS_READABLE = "ordersReadable";
    private static final String PAYMENTS_READABLE = "paymentsReadable";
    private static final Set<String> FIELDS = Set.of("lookupId", "readable", "orders", ORDERS_READABLE, PAYMENTS_READABLE);
    private static final Set<String> LINE_FIELDS = Set.of("product", "amountKrw", "quantity", "orderedAt", "orderedOn", "source", "status", "orderKey", "options", "amountKind");
    /** 조회 번호 없이 두 내역의 읽기 표시를 보냈다. 번호를 지어내지 않게 뺄 칸을 먼저 말한다. */
    private static final ToolFailureText LOOKUP_REQUIRED = ToolFailureText.alternative(
        "ordersReadable 과 paymentsReadable 은 lookupId 와 함께만 받는다. 보고를 받지 않았다.",
        "내역을 확인하라는 지시에 lookupId 가 있으면 그 번호를 넣고, 없으면 ordersReadable 과 paymentsReadable 을 빼고 readable 과 orders 로 다시 부른다. 읽어야 할 내역 가운데 하나라도 읽지 못했으면 readable 은 false 다. 번호를 지어내지 않는다.");
    private static final ToolFailureText LOOKUP_MALFORMED = ToolFailureText.alternative(
        "lookupId 가 서버가 준 번호의 모양이 아니다. 보고를 받지 않았다.",
        "지시에 적힌 lookupId 를 그대로 넣는다. 받은 번호가 없으면 lookupId, ordersReadable, paymentsReadable 을 모두 빼고 다시 부른다.");
    private static final ToolFailureText READABLE_MISMATCH = ToolFailureText.alternative(
        "두 내역의 읽기 표시가 빠졌거나 readable 과 어긋난다. 보고를 받지 않았다.",
        "지시가 ordersReadable 과 paymentsReadable 을 적어 달라고 하지 않았으면(주문 내역만 확인하라는 지시) 둘을 빼고 lookupId, readable, orders 로 다시 부른다. readable 은 지시한 내역을 읽었으면 true 다. "
            + "적어 달라고 했으면 실제로 읽은 대로 둘 다 넣고, readable 은 둘 다 읽었을 때만 true 로 둔다.");
    private static final String TIME_NEXT = "화면에 보이는 시각을 2026-12-26T04:23 모양으로 orderedAt 에 넣는다. 한국 시각이 아닌 것을 알면 그 시간대를 뒤에 붙인다. 어느 나라 시각인지 모르면 orderedAt 과 orderedOn 을 모두 뺀다. "
        + "날짜만 보이면 orderedAt 을 빼고 orderedOn 에 2026-12-26 모양으로 넣는다. 보이지 않는 시각을 지어내지 않고 나머지 칸은 그대로 다시 보고한다.";
    /** 날짜와 시각 사이의 빈칸이다. 화면은 대개 T 대신 빈칸으로 적는다. */
    private static final Pattern DATE_GAP = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})\\s+(?=\\d)");


    /** @throws McpArgumentsRejected 칸의 모양이 틀렸거나 번호, 시각, 읽기 표시를 받을 수 없을 때 */
    public PaymentOrdersReportArguments {
        // 받을 수 있는지는 시간대와 상관없다
        read(body, ZoneOffset.UTC);
    }


    /** @param zone 시간대 없이 적은 시각을 읽을 시간대 */
    public PaymentOrdersReport report(ZoneId zone) {
        return read(body, zone);
    }


    private static PaymentOrdersReport read(JsonNode body, ZoneId zone) {
        JsonNode readable = body.path("readable");
        JsonNode orders = body.path("orders");
        PaymentFields.accept(FIELDS.containsAll(body.propertyNames()) && readable.isBoolean() && orders.isArray() && orders.size() <= ORDERS_MAX);
        UUID lookupId = lookupId(body);
        List<PaymentHandoffs.Line> lines = new ArrayList<>();
        for (JsonNode item : orders) {
            lines.add(line(item, lines.size() + 1, zone));
        }
        return new PaymentOrdersReport(lookupId, readable.booleanValue(), lines, readOf(body, lookupId, readable.booleanValue()));
    }


    private static @Nullable UUID lookupId(JsonNode body) {
        if (!PaymentFields.present(body, "lookupId")) {
            return null;
        }
        JsonNode raw = body.get("lookupId");
        try {
            return UUID.fromString(raw.isString() ? raw.stringValue() : "");
        } catch (IllegalArgumentException ex) {
            throw new McpArgumentsRejected(LOOKUP_MALFORMED, "lookup_malformed");
        }
    }


    private static PaymentOrdersReport.@Nullable Read readOf(JsonNode body, @Nullable UUID lookupId, boolean readable) {
        if (!body.has(ORDERS_READABLE) && !body.has(PAYMENTS_READABLE)) {
            return null;
        }
        if (lookupId == null) {
            throw new McpArgumentsRejected(LOOKUP_REQUIRED, "lookup_required");
        }
        JsonNode orders = body.path(ORDERS_READABLE);
        JsonNode payments = body.path(PAYMENTS_READABLE);
        if (!orders.isBoolean() || !payments.isBoolean() || readable != (orders.booleanValue() && payments.booleanValue())) {
            throw new McpArgumentsRejected(READABLE_MISMATCH, "readable_mismatch");
        }
        return new PaymentOrdersReport.Read(orders.booleanValue(), payments.booleanValue());
    }


    private static PaymentHandoffs.Line line(JsonNode item, int number, ZoneId zone) {
        PaymentFields.accept(item.isObject());
        requireTimes(item, number, zone);
        PaymentFields.accept(LINE_FIELDS.containsAll(item.propertyNames()));
        String at = PaymentFields.optionalText(item, "orderedAt");
        String on = PaymentFields.optionalText(item, "orderedOn");
        return new PaymentHandoffs.Line(PaymentFields.optionalText(item, "product"), PaymentFields.amount(item), PaymentFields.quantity(item),
            at == null ? null : instantOf(at, zone).orElseThrow(), on == null ? null : dateOf(on).orElseThrow(),
            PaymentFields.constant(PaymentHandoffs.Source.class, item, "source"), PaymentFields.optionalText(item, "status"),
            PaymentFields.optionalText(item, "orderKey"), PaymentFields.options(item, false),
            item.has("amountKind") ? PaymentFields.constant(PaymentHandoffs.AmountKind.class, item, "amountKind") : null);
    }


    /** 읽을 수 없는 주문 시각이나 날짜면 몇째 줄의 어느 칸이 왜 틀렸는지 알려 거절한다. 값은 외부 화면의 글이라 되돌려 적지 않는다. 글이 아니거나 너무 긴 칸은 {@link #line} 이 거절한다. */
    private static void requireTimes(JsonNode item, int number, ZoneId zone) {
        if (!PaymentFields.shortText(item, "orderedAt") || !PaymentFields.shortText(item, "orderedOn")) {
            return;
        }
        String at = PaymentFields.optionalText(item, "orderedAt");
        String on = PaymentFields.optionalText(item, "orderedOn");
        String reason = null;
        if (at != null && instantOf(at, zone).isEmpty()) {
            reason = dateOf(at).isPresent() ? "orderedAt 에 날짜만 있고 시각이 없다" : "orderedAt 을 날짜와 시각으로 읽을 수 없다";
        } else if (on != null && dateOf(on).isEmpty()) {
            reason = "orderedOn 을 날짜로 읽을 수 없다";
        }
        if (reason != null) {
            throw new McpArgumentsRejected(ToolFailureText.alternative("orders 의 " + number + "번째 줄에서 " + reason + ". 보고를 받지 않았다.", TIME_NEXT),
                "order_time_malformed");
        }
    }


    /** 시간대가 있으면 그대로 쓰고, 없으면 준 시간대의 시각으로 읽는다. 날짜만 있으면 시각을 지어내지 않고 비운다. */
    private static Optional<Instant> instantOf(String text, ZoneId zone) {
        String value = DATE_GAP.matcher(text.strip()).replaceFirst("$1T");
        try {
            var read = DateTimeFormatter.ISO_DATE_TIME.parseBest(value, ZonedDateTime::from, LocalDateTime::from);
            return Optional.of(read instanceof ZonedDateTime zoned ? zoned.toInstant() : LocalDateTime.from(read).atZone(zone).toInstant());
        } catch (DateTimeParseException ex) {
            return Optional.empty();
        }
    }


    private static Optional<LocalDate> dateOf(String text) {
        try {
            return Optional.of(LocalDate.parse(text.strip()));
        } catch (DateTimeParseException ex) {
            return Optional.empty();
        }
    }


    /** 받은 글을 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "PaymentOrdersReportArguments[]";
    }
}
