package com.bifos.assistant.mcp.tool.payment.application;

import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentIdentityCall;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.simpleauth.application.PaymentIdentities;
import com.bifos.assistant.browser.simpleauth.application.dto.PaymentDocument;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.tool.payment.application.dto.OpenedPaymentWindow;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편결제 창에 본인 휴대폰 번호와 생년월일을 넣고 결제 앱으로 요청하는 MCP 도구다(사용자 결정 2026-12-24). 마지막 선택 카드에서 승인한 구매의 제출이 연 창에서만 쓴다. 값은
 * 인자와 결과에 없다. 그 창의 필수 약관은 비서가 고른 체크 칸만 켠다. 비밀번호, 인증번호, 앱 승인은 사람이 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpPaymentIdentityTool {
    public static final String NAME = "browser_payment_identity";
    private static final Pattern REF = Pattern.compile("^e[1-9][0-9]{0,3}$");
    private static final int MAX_FIELDS = 2;
    /** 브라우저 서비스가 한 번에 켜는 약관 칸의 상한이다. */
    private static final int MAX_TERMS = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BY_HUMAN = "제출은 그대로 이어 가고, 결제 창이 열리면 handoff=true 로 이 도구를 불러 사람에게 넘긴다.";

    private final McpBrowserTabTools browser;
    private final BrowserPurchaseGrant purchase;
    private final PaymentIdentities identities;
    private final SimpleAuthRequests requests;
    private final PaymentOpenedWindows windows;


    /** 인자를 읽는다. 빈 인자, {@code handoff=true} 만, 칸과 요청 단추(필요하면 필수 약관까지)를 함께 적은 것 가운데 하나가 아니면 빈 값이다. */
    public static Optional<PaymentIdentityCall> callOf(JsonNode arguments) {
        if (arguments == null || arguments.isNull() || arguments.isObject() && arguments.isEmpty()) {
            return Optional.of(new PaymentIdentityCall(List.of(), List.of(), null, false));
        }
        if (!arguments.isObject()) {
            return Optional.empty();
        }
        if (arguments.has("handoff")) {
            return arguments.size() == 1 && arguments.path("handoff").isBoolean() && arguments.path("handoff").booleanValue()
                ? Optional.of(new PaymentIdentityCall(List.of(), List.of(), null, true)) : Optional.empty();
        }
        JsonNode rows = arguments.path("fields");
        JsonNode terms = arguments.path("agree");
        if (arguments.has("agree") && (!terms.isArray() || terms.isEmpty() || terms.size() > MAX_TERMS || !terms.valueStream().allMatch(McpPaymentIdentityTool::ref))) {
            return Optional.empty();
        }
        if (arguments.size() != (arguments.has("agree") ? 3 : 2) || !rows.isArray() || rows.isEmpty() || rows.size() > MAX_FIELDS || !ref(arguments.path("submit"))) {
            return Optional.empty();
        }
        List<SimpleAuthRequest.Field> fields = new ArrayList<>();
        for (JsonNode row : rows) {
            if (!row.isObject() || row.size() != 2 || !ref(row.path("ref")) || !PaymentIdentities.KINDS.contains(row.path("kind").asString(""))) {
                return Optional.empty();
            }
            fields.add(new SimpleAuthRequest.Field(row.path("ref").asString(), row.path("kind").asString()));
        }
        return Optional.of(new PaymentIdentityCall(fields, terms.valueStream().map(JsonNode::asString).toList(), arguments.path("submit").asString(), false));
    }


    private static boolean ref(JsonNode node) {
        return node.isString() && REF.matcher(node.asString()).matches();
    }


    public Map<String, Object> call(McpCaller caller, PaymentIdentityCall call) {
        Optional<Map<String, Object>> readOnly = browser.screenHandoffScope(caller);
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        if (!purchase.usesChoice(caller) || !purchase.attended(caller)) {
            return refused("마지막 선택 카드로 구매를 승인받은 일에서만 쓴다.");
        }
        return call.handoff() || !call.fields().isEmpty() ? onWindow(caller, call) : prepare(caller);
    }


    /** 제출하기 전에 넣을 값이 있는지 본다. 없으면 대화의 카드로 한 번 받는다. */
    private Map<String, Object> prepare(McpCaller caller) {
        var order = purchase.assignedOrder(caller).orElse(null);
        if (order == null) {
            return refused("승인받은 주문서를 아직 읽지 않았다. browser_page_read 로 주문서를 읽고, 제출하기 전에 다시 부른다.");
        }
        String site = LoginSites.site(order.site()).orElse(order.site());
        return switch (identities.check(caller.user().id(), caller.originExecution().id(), site)) {
            case READY -> {
                purchase.identityReady(caller, site);
                yield told("ready", "결제 창에 넣을 본인 정보가 있다. 이어서 결제를 제출한다.");
            }
            case UNAVAILABLE -> unavailable();
            case MISSING -> {
                String status = requests.saveForPayment(caller.user(), caller.originExecution().id(), order.tab(), order.site());
                yield SimpleAuthRequests.REQUESTED.equals(status)
                    ? told("identity_requested", "휴대폰 번호와 생년월일을 받는 카드를 대화에 띄웠다. 결제를 제출하지 않고 여기서 멈춘다. 사용자가 카드를 채우면 이어 가라는 메시지가 온다. "
                        + "이어 갈 때 주문서를 다시 읽고 이 도구를 인자 없이 다시 부른다. 값을 대화로 묻지 않는다.")
                    : told("unavailable", "본인 정보 카드를 쓸 수 없다. " + BY_HUMAN);
            }
        };
    }


    private Map<String, Object> onWindow(McpCaller caller, PaymentIdentityCall call) {
        var window = browser.choicePaymentWindow(caller);
        if (window.stopped() != null) {
            return window.stopped();
        }
        if (!window.opened()) {
            return refused(window.refusal());
        }
        String tab = window.tabId();
        if (!call.handoff() && window.document() == null && purchase.besidePaymentTab(caller, tab)) {
            return refused("제출할 때 새 창이 열렸는데 지금은 다른 화면이라 아무 값도 넣지 않았다. 그 창으로 옮겨 다시 읽는다. 결제가 이 화면에서 이어지면 handoff=true 로 넘긴다.");
        }
        Optional<String> site = purchase.claimPaymentWindow(caller);
        if (site.isEmpty()) {
            return refused("이 결제 창은 다른 호출이 이미 요청을 보내거나 사람에게 넘기고 있다. 다시 부르지 않고 그 결과를 기다린다.");
        }
        if (call.handoff()) {
            return handed(caller, tab, "사람이 결제 창을 직접 마친다.");
        }
        if (window.document() == null) {
            return handed(caller, tab, "승인한 결제로 새로 열린 결제 창인지 확실하지 않아 아무 값도 넣지 않았다.");
        }
        var before = windows.before(caller).orElse(null);
        PaymentIdentityOutcome outcome;
        try {
            var document = new PaymentDocument(tab, window.document(), purchase.submittedSince(caller).orElse(null));
            outcome = identities.request(caller.browserKey(), caller.originExecution().id(), site.get(), document, call.fields(), call.agree(), call.submit());
        } catch (RuntimeException ex) {
            log.warn("payment identity failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            outcome = PaymentIdentityOutcome.UNSURE;
        }
        log.info("payment identity executionId={} outcome={}", caller.executionId(), outcome);
        String agreed = call.agree().isEmpty() ? "" : " agree 로 켠 약관의 이름도 함께 알린다.";
        return switch (outcome) {
            case REQUESTED -> requested(caller, tab, windows.find(caller, tab, before), agreed);
            case UNSURE -> unsure(caller, tab, before, agreed);
            case UNFIT -> handed(caller, tab, "비밀번호나 인증번호처럼 사람이 넣을 칸이 있어 아무 값도 넣지 않았다.");
            case NO_IDENTITY -> handed(caller, tab, "저장한 본인 정보를 쓸 수 없어 아무 값도 넣지 않았다.");
            case TAKEN -> {
                purchase.releasePaymentWindow(caller);
                yield browser.humanHeld(caller, "결제 창에 아무 값도 넣지 않았다");
            }
            case INVALID, UNREADABLE -> {
                purchase.releasePaymentWindow(caller);
                yield refused("적은 칸이나 약관의 체크 칸, 요청 단추를 지금 화면에서 확인하지 못해 아무 값도 넣지 않았다. browser_page_read 로 다시 읽고 한 번만 다시 부른다. "
                    + "그래도 안 되면 handoff=true 로 넘긴다.");
            }
        };
    }


    private Map<String, Object> requested(McpCaller caller, String tab, OpenedPaymentWindow opened, String agreed) {
        if (opened.tab() != null) {
            return windowOpened(caller, opened, "본인 정보를 넣고 요청 단추를 누르자", agreed);
        }
        String beside = beside(opened) + agreed;
        return hand(caller, tab, opened, true)
            ? told("approval_requested", "결제 앱으로 결제를 요청했다. 휴대폰의 결제 앱에서 승인한 뒤 카드의 단추를 눌러 달라고 알리고 멈춘다. 완료로 알리거나 다시 요청하지 않는다." + beside)
            : told("checking_orders", "결제 앱으로 결제를 요청했다. 다시 요청하지 않는다. 휴대폰에서 승인해 달라고 알리고 주문 내역으로 결과를 확인한다." + beside);
    }


    /** 결제를 이어 갈 새 창을 사람에게 넘긴다. 앱에서 승인하라고 하면 사용자가 그 창이 있는지 모른다. */
    private Map<String, Object> windowOpened(McpCaller caller, OpenedPaymentWindow opened, String when, String agreed) {
        String window = when + " 새 창(" + opened.site() + ")이 떴다. ";
        String rules = " 완료로 알리지 않는다. 그 창에 본인 정보를 넣거나 다시 요청하지 않는다." + agreed;
        return purchase.handOpenedWindow(caller, opened.tab())
            ? told("window_opened", window + "그 창을 사람에게 넘겼다. 대화의 카드에서 화면을 열어 새로 뜬 창에서 이어 가 달라고 알리고 멈춘다. 휴대폰 앱에서 승인하라고만 안내하지 않는다." + rules)
            : told("checking_orders", window + "그 창을 넘기지 못했다. 브라우저 화면의 새 창을 봐 달라고 알리고 주문 내역으로 결과를 확인한다." + rules);
    }


    /** 새 창이 떴지만 결제와 이어진 창인지 모를 때 덧붙인다. 광고일 수 있어 카드는 결제 창을 가리킨다. */
    private static String beside(OpenedPaymentWindow opened) {
        return opened.unsure() ? " 다른 창" + (opened.site().isEmpty() ? "" : "(" + opened.site() + ")")
            + "도 새로 떴지만 이 결제의 창인지 확인하지 못했다. 광고일 수 있으니 그 창에서 결제하거나 값을 넣으라고 안내하지 않는다. "
            + "다른 창이 떴고 확인하지 못했다는 것과 휴대폰의 결제 앱에 승인 요청이 갔을 수 있다는 것을 함께 알린다." : "";
    }


    /** 요청 단추를 눌렀을 수 있다. 넘길 화면이 남아 있지 않으면 다시 요청하지 않고 주문 내역으로 확인하게 한다. */
    private Map<String, Object> unsure(McpCaller caller, String tab, Map<String, CdpTarget> before, String agreed) {
        var opened = OpenedPaymentWindow.NONE;
        String held = "";
        try {
            opened = windows.find(caller, tab, before);
            // 기다리는 동안 결제 창이 닫히거나 사람이 브라우저를 가져갈 수 있어 기다린 뒤에 본다
            var now = browser.choicePaymentWindow(caller);
            boolean shown = tab.equals(now.tabId());
            // 요청했을 수 있다는 답이 먼저라 멈춘 답을 그대로 주지 않고, 멈추라는 말만 덧붙인다
            held = now.stopped() == null ? "" : " 지금은 브라우저를 쓸 수 없다. 여기서 짧게 끝내고, 이어 할 때 browser_page_read 로 화면을 먼저 읽는다.";
            if (opened.tab() != null) {
                return windowOpened(caller, opened, "결제 앱으로 요청됐는지 확인하지 못했는데", agreed);
            }
            // 확인하지 못한 새 창이 결제 창을 가렸어도 결제 창은 그대로 있다
            if (shown || opened.unsure() && opened.paymentOpen()) {
                return handed(caller, tab, opened, "결제 앱으로 요청됐는지 확인하지 못했다. 다시 요청하지 않는다." + beside(opened));
            }
        } catch (RuntimeException ex) {
            // 사람이 브라우저를 가져갔거나 브라우저를 찾지 못해 화면을 볼 수 없다. 이미 요청했을 수 있어 오류로 끝내지 않는다
            log.warn("payment window not readable executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
        }
        purchase.leavePaymentWindow(caller);
        return told("checking_orders", "결제 앱으로 요청됐는지 확인하지 못했고 결제 창도 더 볼 수 없다. 다시 요청하거나 결제 단추를 누르지 않는다. 휴대폰의 결제 앱에 승인 요청이 왔는지 봐 달라고 "
            + "알리고 주문 내역으로 결과를 확인한다." + beside(opened) + held);
    }


    /** 결제 창을 넘긴다. 확인하지 못한 다른 창이 떴으면 카드에도 그 창의 등록 도메인을 적는다. */
    private boolean hand(McpCaller caller, String tab, OpenedPaymentWindow opened, boolean requested) {
        return opened.unsure() ? purchase.handBesideWindow(caller, tab, opened.site()) : purchase.handPaymentWindow(caller, tab, requested);
    }


    private Map<String, Object> handed(McpCaller caller, String tab, String why) {
        return handed(caller, tab, OpenedPaymentWindow.NONE, why);
    }


    private Map<String, Object> handed(McpCaller caller, String tab, OpenedPaymentWindow opened, String why) {
        return hand(caller, tab, opened, false)
            ? told("handed_off", why + " 결제 창을 사람에게 넘겼다. 대화의 카드에서 화면을 열어 마쳐 달라고 알리고 멈춘다. 그 화면을 다시 읽거나 누르지 않는다.")
            : refused(why + " 결제 창을 넘기지 못했다. 사용자에게 알리고 주문 내역으로 결과를 확인한다.");
    }


    /** 합성 화면으로 도는 평가 실행의 답이다. 저장한 값을 꺼내지 않는다. */
    public static Map<String, Object> unavailable() {
        return told("unavailable", "저장한 본인 정보를 쓸 수 없다. " + BY_HUMAN);
    }


    private static Map<String, Object> told(String status, String message) {
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", status, "message", message)));
    }


    private static Map<String, Object> refused(String message) {
        return McpToolService.jsonFailure(Map.of("status", "refused", "message", message), ToolFailureText.alternative("refused", message));
    }


    public static Map<String, Object> definition() {
        Map<String, Object> ref = Map.of("type", "string", "pattern", REF.pattern());
        return Map.of("name", NAME, "description",
            "마지막 선택 카드에서 승인받은 구매를 간편결제 앱으로 결제할 때 쓴다. 결제를 제출하기 전에 인자 없이 불러 넣을 본인 정보가 있는지 확인한다. ready 면 제출하고, identity_requested 면 "
                + "카드의 답을 기다린다. 제출로 열린 창에 결제할 곳의 이름과 승인한 금액이 보이고 휴대폰 번호나 생년월일을 물으면 browser_page_read 로 읽은 요소 번호로 fields 와 submit 을 적는다. 서버가 저장한 값을 넣고 요청 단추를 "
                + "한 번 누르며, 결제 앱의 승인은 사람이 한다. 같은 창에 이 결제에 꼭 필요한 필수 약관이 있으면 그 체크 칸을 agree 에 적고, 켠 약관 이름을 사용자에게 알린다. 선택 동의, 가입, 구독, 자동 결제 등록, 금액이 늘어나는 동의는 "
                + "적지 않는다. 광고나 이벤트 응모처럼 결제 창이 아닌 화면에는 쓰지 않는다. 비밀번호, 인증번호, 카드 번호를 묻거나 결제 창인지 분명하지 않거나 그런 동의 없이는 진행할 수 없으면 값을 넣지 말고 handoff=true 만 적어 사람에게 넘긴다. "
                + "본인 정보 값을 사용자에게 묻거나 인자에 적지 않는다.",
            "inputSchema", Map.of("type", "object", "additionalProperties", false, "properties", Map.of(
                "fields", Map.of("type", "array", "minItems", 1, "maxItems", MAX_FIELDS, "description",
                    "결제 창이 묻는 칸을 빠짐없이 적는다. kind 는 phone(휴대폰 번호 전체), birth6(생년월일 여섯 자리), birth8(생년월일 여덟 자리)이다.",
                    "items", Map.of("type", "object", "additionalProperties", false, "required", List.of("ref", "kind"),
                        "properties", Map.of("ref", ref, "kind", Map.of("type", "string", "enum", PaymentIdentities.KINDS)))),
                "agree", Map.of("type", "array", "minItems", 1, "maxItems", MAX_TERMS, "items", ref, "description",
                    "결제에 꼭 필요한 필수 약관의 체크 칸 요소 번호. fields, submit 과 함께만 적는다. 필수 약관이 없으면 뺀다."),
                "submit", Map.of("type", "string", "pattern", REF.pattern(), "description", "결제 앱으로 요청하는 단추의 요소 번호."),
                "handoff", Map.of("type", "boolean", "description", "결제 창을 사람에게 넘길 때만 true 로 적고 다른 인자는 비운다."))));
    }
}
