package com.bifos.assistant.mcp.payment.application;

import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 결제 넘기기 도구 {@code payment_handoff} 와 내역 보고 도구 {@code payment_orders_report} 다(docs/features/connectors/payment-handoff/design.md 의
 * 「비서가 부르는 도구」). 결제 단추를 다시 누르는 일은 비서가 아니라 서버가 경계로 한다. 두 도구는 실행 트리에 사람 없음 표시가 없는 실행에서만 받는다.
 */
@Service
@RequiredArgsConstructor
public class McpPaymentTools {

    public static final String HANDOFF = "payment_handoff";
    public static final String REPORT = "payment_orders_report";
    public static final String HANDOFF_LEAD = "Hand a payment screen to the user before paying or for an identity check.";
    public static final String REPORT_LEAD = "Report the order and payment history you read to check a payment result.";
    /** 모델이 화면에서 읽은 글의 길이 상한이다. */
    public static final int TEXT_MAX = 200;
    public static final int OPTIONS_MAX = 10;
    public static final int ORDERS_MAX = 50;
    static final String UNATTENDED = "사람이 지켜보지 않는 실행이라 결제를 넘기지 않는다. 결제하지 말고 결과에 결제가 남았다고 적는다.";

    private static final String HANDOFF_DESCRIPTION = "browser_page_read 로 방금 읽은 주문서나 본인 확인 화면을 사람에게 넘긴다. tab 은 current 로 준다. 결제 단추 앞에서는 화면 조작으로 "
        + "멈추지 말고 이 도구로 넘긴다. stage 는 결제 단추 앞이면 ORDER_SHEET, 승인 카드가 없는 결제에서 사람이 결제 단추를 누른 뒤 본인 확인 화면이 따로 남았으면 "
        + "VERIFY 다. order 에는 화면에 보이는 사이트 이름, 상품, 옵션, 수량, 결제 금액만 넣고 보이지 않는 값은 비운다. 넘긴 뒤에는 사람이 마칠 때까지 그 화면을 "
        + "누르지 않는다. 결과 글이 처음 주문서와 다른 점을 말하면 사용자에게 알린다.";
    private static final String HANDOFF_CHOICE = "사람이 마지막 선택 카드에서 구매를 맡긴 주문은 주문서에서 넘기지 않는다. 비서가 browser_page_act 의 purchase 제출로 "
        + "결제 단추를 누르고, 그 뒤 결제 비밀번호, 보안 키패드, 인증번호, 결제 앱 승인이 나올 때만 VERIFY 로 넘긴다. 주문서까지만 맡긴 주문은 결제 단추를 누르지 않고 "
        + "주문서 상태를 알린다.";
    private static final String REPORT_DESCRIPTION = "결제 결과를 확인하라는 지시를 받았을 때 그 사이트의 결제 내역이나 주문 내역에서 읽은 주문 후보를 보고한다. "
        + "지시에 lookupId 가 있으면 그대로 넣는다. 사용자가 대화에서 결제가 됐는지 다시 찾아 달라고 하면 lookupId 없이 보고한다. 각 줄에는 보이는 상품, 금액, 수량과 "
        + "주문 시각(orderedAt) 또는 날짜만 보이면 날짜(orderedOn), 읽은 곳(source: 결제 내역 PAYMENTS, 주문 내역 ORDERS), 상태 글을 넣는다. "
        + "지시한 내역 가운데 하나라도 읽지 못했으면 readable 을 false 로 둔다. 결과 글이 말하는 일 하나만 하고 결제 단추는 누르지 않는다.";

    private final McpBrowserTabTools browser;
    private final PaymentHandoffs handoffs;
    private final AgentExecutionRepository executions;


    public Map<String, Object> handoff(McpCaller caller, String tab, PaymentHandoffs.Stage stage, PaymentHandoffs.Order order) {
        if (unattended(caller)) {
            return refused(UNATTENDED);
        }
        var target = browser.paymentTab(caller, tab);
        if (!target.opened()) {
            return refused(target.refusal());
        }
        PaymentHandoffs.Opened opened = handoffs.open(caller.user().id(), caller.executionId(), target.tabId(), stage, order);
        return opened.opened() ? McpToolService.success(opened.message()) : refused(opened.message());
    }


    public Map<String, Object> report(McpCaller caller, UUID lookupId, boolean readable, List<PaymentHandoffs.Line> orders) {
        if (unattended(caller)) {
            return refused(UNATTENDED);
        }
        return McpToolService.success(handoffs.report(caller.user().id(), caller.executionId(), lookupId, readable, orders));
    }


    public Map<String, Object> report(McpCaller caller, UUID lookupId, boolean readable, List<PaymentHandoffs.Line> orders,
        boolean ordersReadable, boolean paymentsReadable) {
        if (unattended(caller)) {
            return refused(UNATTENDED);
        }
        return McpToolService.success(handoffs.report(caller.user().id(), caller.executionId(), lookupId, readable, orders, ordersReadable, paymentsReadable));
    }


    /** 예약 작업이나 브리핑처럼 사람이 지켜보지 않는 트리의 호출인가. 루트 실행의 표시도 본다. */
    private boolean unattended(McpCaller caller) {
        if (caller.originExecution().unattended()) {
            return true;
        }
        Long root = caller.originExecution().treeRootId();
        return root != null && !root.equals(caller.executionId()) && executions.findById(root).map(found -> found.unattended()).orElse(true);
    }


    private static Map<String, Object> refused(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "refused");
        body.put("message", message);
        return McpToolService.jsonFailure(body, ToolFailureText.alternative("refused", message));
    }


    /**
     * 넘기기 도구의 정의다. 마지막 선택 방식으로 접수하면 비서가 결제 단추까지 누르므로, 주문서에서 넘기는 설명 뒤에 맡긴 구매에서는 인증 화면만 넘긴다는
     * 글을 더한다(purchase-flow 스펙 REQ12). 신규 접수 전환과 같은 값으로 고른다.
     */
    public static Map<String, Object> handoffDefinition(boolean choice) {
        Map<String, Object> text = Map.of("type", "string", "maxLength", TEXT_MAX);
        Map<String, Object> order = Map.of(
            "type", "object",
            "additionalProperties", false,
            "properties", Map.of(
                "siteName", text,
                "product", text,
                "options", Map.of("type", "array", "maxItems", OPTIONS_MAX, "items", text),
                "quantity", Map.of("type", "integer", "minimum", 1),
                "amountKrw", Map.of("type", "integer", "minimum", 0)));
        return Map.of(
            "name", HANDOFF,
            "description", choice ? HANDOFF_DESCRIPTION + " " + HANDOFF_CHOICE : HANDOFF_DESCRIPTION,
            "inputSchema", Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", Map.of(
                    "tab", Map.of("type", "string", "minLength", 1, "maxLength", TEXT_MAX),
                    "stage", Map.of("type", "string", "enum", List.of("ORDER_SHEET", "VERIFY")),
                    "order", order),
                "required", List.of("tab", "stage")));
    }


    public static Map<String, Object> reportDefinition(boolean choice) {
        Map<String, Object> text = Map.of("type", "string", "maxLength", TEXT_MAX);
        var fields = new LinkedHashMap<String, Object>(Map.of(
            "product", text,
            "amountKrw", Map.of("type", "integer", "minimum", 0),
            "quantity", Map.of("type", "integer", "minimum", 1),
            "orderedAt", Map.of("type", "string", "format", "date-time"),
            "orderedOn", Map.of("type", "string", "format", "date"),
            "source", Map.of("type", "string", "enum", List.of("PAYMENTS", "ORDERS")),
            "status", text));
        if (choice) {
            fields.put("orderKey", text);
            fields.put("options", Map.of("type", "array", "items", text, "maxItems", OPTIONS_MAX));
            fields.put("amountKind", Map.of("type", "string", "enum", List.of("ORDER_TOTAL", "CHARGE")));
        }
        var line = Map.of("type", "object", "additionalProperties", false, "properties", fields, "required", List.of("source"));
        var report = new LinkedHashMap<String, Object>();
        report.put("lookupId", Map.of("type", "string", "format", "uuid"));
        report.put("readable", Map.of("type", "boolean"));
        report.put("orders", Map.of("type", "array", "maxItems", ORDERS_MAX, "items", line));
        if (choice) {
            report.put("ordersReadable", Map.of("type", "boolean"));
            report.put("paymentsReadable", Map.of("type", "boolean"));
        }
        return Map.of(
            "name", REPORT,
            "description", REPORT_DESCRIPTION,
            "inputSchema", Map.of(
                "type", "object",
                "additionalProperties", false,
                "properties", report,
                "required", List.of("readable", "orders")));
    }
}
