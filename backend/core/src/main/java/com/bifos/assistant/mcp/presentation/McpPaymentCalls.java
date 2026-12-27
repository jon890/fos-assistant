package com.bifos.assistant.mcp.presentation;

import static com.bifos.assistant.mcp.presentation.McpRpc.INVALID_ARGUMENTS;
import static com.bifos.assistant.mcp.presentation.McpRpc.invalidParams;
import static com.bifos.assistant.mcp.presentation.McpRpc.response;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.McpPaymentTools;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 결제 넘기기 도구 둘의 인자 모양을 확인하고 {@link McpPaymentTools} 로 넘긴다. 모르는 키나 틀린 타입, 길이 초과는 JSON-RPC 인자 오류다. */
@Component
@RequiredArgsConstructor
public class McpPaymentCalls {

    private static final Set<String> HANDOFF_FIELDS = Set.of("type", "tab", "message", "reason", "stage", "order");
    private static final Set<String> ORDER_FIELDS = Set.of("siteName", "product", "options", "quantity", "amountKrw", "differentOrder");
    private static final Set<String> REPORT_FIELDS = Set.of("lookupId", "readable", "orders", "ordersReadable", "paymentsReadable", "emptyHistories", "userAnswer");
    private static final Set<String> EMPTY_FIELDS = Set.of("source", "seenText", "viewedRange");
    private static final Set<String> LINE_FIELDS = Set.of("product", "amountKrw", "quantity", "orderedAt", "orderedOn", "source", "status", "orderKey", "options", "amountKind", "timeZoneShown");
    private static final Set<String> STAGES = Set.of("ORDER_SHEET", "VERIFY");
    private static final Set<String> SOURCES = Set.of("PAYMENTS", "ORDERS");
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
    /** 줄이 하나도 없는 보고에서 읽었다고 한 내역의 근거가 빠졌다. 상태를 바꾸기 전에 돌려보내 빠뜨린 근거만 채우게 한다. */
    private static final ToolFailureText GROUND_REQUIRED = ToolFailureText.alternative(
        "읽었다고 한 내역에 줄도 없고, 비었다고 본 근거도 없다. 보고를 받지 않았다.",
        "줄이 없는 내역마다 emptyHistories 에 source, seenText, viewedRange 를 화면에 보인 대로 적고 나머지 칸은 그대로 다시 보고한다. 기억나지 않으면 그 내역을 다시 열어 본다. "
            + "열어 보지 않았거나 끝까지 불러오지 못했으면 근거를 지어내지 않고 그 내역을 읽지 못한 것으로 보고한다.");
    private static final String TIME_NEXT = "화면에 보이는 시각을 2026-12-26T04:23 모양으로 orderedAt 에 넣는다. 화면에 시간대가 적혀 있으면 뒤에 붙이고 timeZoneShown 을 true 로 둔다. 적혀 있지 않으면 짐작해서 붙이지 않는다. "
        + "날짜만 보이면 orderedAt 을 빼고 orderedOn 에 2026-12-26 모양으로 넣는다. 어느 나라 날짜인지 모르면 orderedOn 도 뺀다. 보이지 않는 시각을 지어내지 않고 나머지 칸은 그대로 다시 보고한다.";
    /** 날짜와 시각 사이의 빈칸이다. 화면은 대개 T 대신 빈칸으로 적는다. */
    private static final Pattern DATE_GAP = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})\\s+(?=\\d)");
    private final McpPaymentTools tools;
    private final ServiceTimeProperties serviceTime;


    Map<String, Object> handoff(McpCaller caller, JsonNode id, JsonNode arguments) {
        if (!HANDOFF_FIELDS.containsAll(arguments.propertyNames()) || !McpRpc.text(arguments, "type") || !McpRpc.text(arguments, "tab")
            || arguments.get("tab").asString().length() > McpPaymentTools.TEXT_MAX) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String type = arguments.get("type").asString();
        if (McpPaymentTools.SCREEN_TYPES.containsKey(type)) {
            return screen(caller, id, arguments, type);
        }
        if (!McpPaymentTools.PAYMENT.equals(type) || arguments.has("message") || arguments.has("reason") || !McpRpc.text(arguments, "stage")
            || !STAGES.contains(arguments.get("stage").asString())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        if (orderOf(arguments.get("order")).isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String tab = arguments.get("tab").asString();
        var stage = PaymentHandoffs.Stage.valueOf(arguments.get("stage").asString());
        if (RunSession.synthetic(caller.originExecution().hermesSessionId())) {
            // 격리 문항의 인증 넘기기는 제출 응답에서 시작하고, 주문서는 화면 조작 도구로 넘긴다
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        return response(id, tools.handoff(caller, tab, stage));
    }


    /** 결제가 아닌 화면 넘기기다. 결제 칸(stage, order)은 받지 않고, message 는 비었거나 길이 상한 안의 글이다. */
    private Map<String, Object> screen(McpCaller caller, JsonNode id, JsonNode arguments, String type) {
        JsonNode message = arguments.get("message");
        JsonNode reason = arguments.get("reason");
        boolean messageOk = message == null || message.isNull() || message.isString() && message.asString().length() <= McpPaymentTools.TEXT_MAX;
        boolean reasonOk = reason == null || reason.isNull() || reason.isString() && reason.asString().length() <= McpPaymentTools.TEXT_MAX;
        if (arguments.has("stage") || arguments.has("order") || !messageOk || !reasonOk || RunSession.synthetic(caller.originExecution().hermesSessionId())) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        String text = message == null || message.isNull() || message.asString().isBlank() ? null : message.asString().strip();
        String blocked = reason == null || reason.isNull() || reason.asString().isBlank() ? null : reason.asString().strip();
        return response(id, tools.screen(caller, type, arguments.get("tab").asString(), text, blocked));
    }


    /** 옛 결제 넘기기 이름으로 부른 호출이다. 도구를 하나로 합쳤으니 새 이름을 쓰라고 거절한다. */
    Map<String, Object> oldHandoff(JsonNode id) {
        return response(id, McpToolService.jsonFailure(Map.of("status", "renamed", "message",
            "payment_handoff 는 browser_handoff 로 바뀌었다. 결제를 보낸 뒤의 본인 확인 화면은 browser_handoff 에 type 을 payment, stage 를 VERIFY 로 주어 넘긴다. 결제 단추 앞의 화면은 browser_page_act 의 handoff_required 로 넘긴다."),
            ToolFailureText.alternative("renamed", "browser_page_read 로 화면을 읽고 결과의 안내대로 넘긴다")));
    }


    Map<String, Object> report(McpCaller caller, JsonNode id, JsonNode arguments) {
        JsonNode readable = arguments.get("readable");
        JsonNode orders = arguments.get("orders");
        if (!REPORT_FIELDS.containsAll(arguments.propertyNames()) || readable == null || !readable.isBoolean() || orders == null
            || !orders.isArray() || orders.size() > McpPaymentTools.ORDERS_MAX) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        JsonNode answer = arguments.get("userAnswer");
        if (answer != null && !answer.isNull()) {
            String told = answer.asString("");
            if (!Set.of(McpPaymentTools.SAME_PAYMENT, McpPaymentTools.OTHER_ORDER).contains(told) || !orders.isEmpty()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            return response(id, tools.answered(caller, McpPaymentTools.SAME_PAYMENT.equals(told)));
        }
        Optional<UUID> lookupId = Optional.empty();
        JsonNode raw = arguments.get("lookupId");
        if (raw != null && !raw.isNull()) {
            try {
                lookupId = Optional.of(UUID.fromString(raw.isString() ? raw.stringValue() : ""));
            } catch (IllegalArgumentException ex) {
                return invalidParams(id, LOOKUP_MALFORMED, "lookup_malformed");
            }
        }
        List<PaymentHandoffs.Line> lines = new ArrayList<>();
        for (JsonNode item : orders) {
            Optional<ToolFailureText> malformed = malformedTime(item, lines.size() + 1);
            if (malformed.isPresent()) {
                return invalidParams(id, malformed.get(), "order_time_malformed");
            }
            Optional<PaymentHandoffs.Line> line = lineOf(item);
            if (line.isEmpty()) {
                return invalidParams(id, INVALID_ARGUMENTS);
            }
            lines.add(line.get());
        }
        var empties = emptiesOf(arguments.get("emptyHistories"));
        if (empties.isEmpty()) {
            return invalidParams(id, INVALID_ARGUMENTS);
        }
        Boolean ordersReadable = null;
        Boolean paymentsReadable = null;
        if (arguments.has("ordersReadable") || arguments.has("paymentsReadable")) {
            var readOrders = arguments.path("ordersReadable");
            var readPayments = arguments.path("paymentsReadable");
            if (lookupId.isEmpty()) {
                return invalidParams(id, LOOKUP_REQUIRED, "lookup_required");
            }
            if (!readOrders.isBoolean() || !readPayments.isBoolean()
                || readable.booleanValue() != (readOrders.booleanValue() && readPayments.booleanValue())) {
                return invalidParams(id, READABLE_MISMATCH, "readable_mismatch");
            }
            ordersReadable = readOrders.booleanValue();
            paymentsReadable = readPayments.booleanValue();
        }
        if (ungrounded(readable.booleanValue(), ordersReadable, paymentsReadable, lines, empties.get())) {
            return invalidParams(id, GROUND_REQUIRED, "empty_ground_required");
        }
        return response(id, tools.report(caller, lookupId.orElse(null),
            new PaymentHandoffs.Report(readable.booleanValue(), lines, ordersReadable, paymentsReadable, empties.get())));
    }


    /**
     * 줄이 하나도 없는 보고에서 읽었다고 한 내역의 근거가 빠졌는가. 줄이 하나라도 있으면 돌려보내지 않는다. 다시 보고하며 이미 본 줄을 뺄 수 있기 때문이다. 읽기 표시가 없으면
     * 어느 내역을 읽으라고 했는지 여기서 모르므로 근거가 하나도 없을 때만 본다.
     */
    private static boolean ungrounded(boolean readable, Boolean ordersReadable, Boolean paymentsReadable, List<PaymentHandoffs.Line> lines,
        List<PaymentHandoffs.EmptyHistory> empties) {
        if (!lines.isEmpty()) {
            return false;
        }
        Set<String> known = empties.stream().filter(empty -> empty.seenText() != null && empty.viewedRange() != null).map(PaymentHandoffs.EmptyHistory::source)
            .collect(Collectors.toSet());
        if (ordersReadable == null) {
            return readable && known.isEmpty();
        }
        return ordersReadable && !known.contains("ORDERS") || paymentsReadable && !known.contains("PAYMENTS");
    }


    /** 줄이 없는 내역의 근거다. 칸을 뺐으면 빈 목록이고, 모양이 틀리면 바깥이 비어 있다. 비어 있는 글은 적지 않은 것으로 본다. */
    private static Optional<List<PaymentHandoffs.EmptyHistory>> emptiesOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return Optional.of(List.of());
        }
        if (!node.isArray() || node.size() > McpPaymentTools.EMPTIES_MAX) {
            return Optional.empty();
        }
        List<PaymentHandoffs.EmptyHistory> empties = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isObject() || !EMPTY_FIELDS.containsAll(item.propertyNames()) || !McpRpc.text(item, "source")
                || !SOURCES.contains(item.get("source").asString()) || !shortText(item, "seenText") || !shortText(item, "viewedRange")) {
                return Optional.empty();
            }
            empties.add(new PaymentHandoffs.EmptyHistory(item.get("source").asString(), textOrNull(item, "seenText"), textOrNull(item, "viewedRange")));
        }
        return Optional.of(empties);
    }


    /** 주문서 요약이다. 없으면 안이 비고, 틀린 모양이면 바깥이 비어 있다. */
    static Optional<Optional<PaymentHandoffs.Order>> orderOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return Optional.of(Optional.empty());
        }
        if (!node.isObject() || !ORDER_FIELDS.containsAll(node.propertyNames()) || !shortText(node, "siteName") || !shortText(node, "product")
            || !count(node, "quantity", 1) || !count(node, "amountKrw", 0)
            || node.has("differentOrder") && !node.get("differentOrder").isBoolean()) {
            return Optional.empty();
        }
        JsonNode options = node.get("options");
        // 빠졌거나 null 이면 보이지 않은 옵션이다. 빈 배열(옵션 없음)로 바꾸지 않는다
        List<String> values = null;
        if (options != null && !options.isNull()) {
            if (!options.isArray() || options.size() > McpPaymentTools.OPTIONS_MAX) {
                return Optional.empty();
            }
            values = new ArrayList<>();
            for (JsonNode option : options) {
                if (!option.isString() || option.stringValue().length() > McpPaymentTools.TEXT_MAX) {
                    return Optional.empty();
                }
                values.add(option.stringValue());
            }
        }
        return Optional.of(Optional.of(new PaymentHandoffs.Order(textOrNull(node, "siteName"), textOrNull(node, "product"), values,
            intOrNull(node, "quantity"), longOrNull(node, "amountKrw"), node.path("differentOrder").asBoolean(false))));
    }


    /** 읽을 수 없는 주문 시각이나 날짜면 몇째 줄의 어느 칸이 왜 틀렸는지다. 값은 외부 화면의 글이라 되돌려 적지 않는다. 글이 아니거나 너무 길면 {@link #lineOf} 가 거절한다. */
    private Optional<ToolFailureText> malformedTime(JsonNode item, int number) {
        if (!item.isObject() || !shortText(item, "orderedAt") || !shortText(item, "orderedOn")) {
            return Optional.empty();
        }
        String at = textOrNull(item, "orderedAt");
        String on = textOrNull(item, "orderedOn");
        String reason = null;
        if (at != null && timeOf(at).isEmpty()) {
            reason = dateOf(at).isPresent() ? "orderedAt 에 날짜만 있고 시각이 없다" : "orderedAt 을 날짜와 시각으로 읽을 수 없다";
        } else if (on != null && dateOf(on).isEmpty()) {
            reason = "orderedOn 을 날짜로 읽을 수 없다";
        }
        return Optional.ofNullable(reason).map(text -> ToolFailureText.alternative("orders 의 " + number + "번째 줄에서 " + text + ". 보고를 받지 않았다.", TIME_NEXT));
    }


    /** 시간대를 붙였으면 {@code ZonedDateTime}, 없으면 {@code LocalDateTime} 이다. 날짜만 있으면 시각을 지어내지 않고 비운다. */
    private static Optional<TemporalAccessor> timeOf(String text) {
        String value = DATE_GAP.matcher(text.strip()).replaceFirst("$1T");
        try {
            return Optional.of(DateTimeFormatter.ISO_DATE_TIME.parseBest(value, ZonedDateTime::from, LocalDateTime::from));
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


    private Optional<PaymentHandoffs.Line> lineOf(JsonNode item) {
        if (!item.isObject() || !LINE_FIELDS.containsAll(item.propertyNames()) || !McpRpc.text(item, "source")
            || !SOURCES.contains(item.get("source").asString()) || !shortText(item, "product") || !shortText(item, "status")
            || !count(item, "quantity", 1) || !count(item, "amountKrw", 0) || !shortText(item, "orderedAt") || !shortText(item, "orderedOn")) {
            return Optional.empty();
        }
        JsonNode shown = item.get("timeZoneShown");
        if (shown != null && !shown.isNull() && !shown.isBoolean()) {
            return Optional.empty();
        }
        if (!shortText(item, "orderKey") || item.has("amountKind") && !Set.of("ORDER_TOTAL", "CHARGE").contains(item.path("amountKind").asString(""))) {
            return Optional.empty();
        }
        List<String> options = null;
        // null 은 칸을 뺀 것과 같이 보이지 않은 옵션이다. 빈 배열은 옵션이 없다는 뜻이라 구분한다
        if (item.hasNonNull("options")) {
            var raw = item.path("options");
            if (!raw.isArray() || raw.size() > McpPaymentTools.OPTIONS_MAX) {
                return Optional.empty();
            }
            options = new ArrayList<>();
            for (var option : raw) {
                if (!option.isString() || option.stringValue().isBlank() || option.stringValue().length() > McpPaymentTools.TEXT_MAX) {
                    return Optional.empty();
                }
                options.add(option.stringValue());
            }
        }
        String at = textOrNull(item, "orderedAt");
        String on = textOrNull(item, "orderedOn");
        TemporalAccessor time = at == null ? null : timeOf(at).orElseThrow();
        // 화면에 없던 시간대는 비서의 짐작이다. 떼어 내고 화면에 적힌 시각을 서비스 시간대로 읽는다
        boolean zoned = time instanceof ZonedDateTime && shown != null && shown.asBoolean(false);
        Instant orderedAt = time == null ? null : zoned ? Instant.from(time) : LocalDateTime.from(time).atZone(serviceTime.zone()).toInstant();
        return Optional.of(new PaymentHandoffs.Line(textOrNull(item, "product"), longOrNull(item, "amountKrw"), intOrNull(item, "quantity"),
            orderedAt, on == null ? null : dateOf(on).orElseThrow(), item.get("source").asString(),
            textOrNull(item, "status"), textOrNull(item, "orderKey"), options, textOrNull(item, "amountKind"), zoned));
    }


    private static boolean shortText(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || value.isString() && value.stringValue().length() <= McpPaymentTools.TEXT_MAX;
    }


    private static boolean count(JsonNode node, String name, long minimum) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= minimum
            && value.longValue() <= Integer.MAX_VALUE * 1000L;
    }


    private static String textOrNull(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || value.stringValue().isBlank() ? null : value.stringValue();
    }


    private static Integer intOrNull(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() || !value.canConvertToInt() ? null : value.intValue();
    }


    private static Long longOrNull(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.longValue();
    }
}
