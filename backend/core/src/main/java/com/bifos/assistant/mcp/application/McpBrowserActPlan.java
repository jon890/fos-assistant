package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Cover;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.mcp.application.dto.BrowserActRequest;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.dto.BrowserRetryService;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffGuard;
import com.bifos.assistant.mcp.payment.application.port.PaymentPopupGrant;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActBlock;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.BrowserWindow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델이 낸 단계를 방금 읽은 화면과 맞춰 본다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 비밀번호·인증 칸에는
 * 글자를 넣지 않고, 사람만 할 단추는 마지막 단계일 때만 받아 그 앞에서 멈출 곳으로 둔다.
 */
@Slf4j
@Component
public class McpBrowserActPlan {

    private static final String ACT_BLOCKED = "act_blocked";
    private static final String ACT_UNCHECKED = "act_unchecked";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<LinkedHashMap<String, Object>> RESULT_BODY = new TypeReference<>() {
    };
    /** 확인 창이 떠 있어 하지 못했거나 멈춘 상태 값이다. */
    static final String DIALOG_OPEN = "dialog_open";
    static final String PAGE_WAITING = "page_waiting";
    /** 접속하지 못한 것이 아니라 다른 이동이나 파일 받기 때문에 이번 이동이 취소됐다. */
    static final String NAVIGATION_CANCELED = "navigation_canceled";
    /** 다른 요소가 대상을 덮어 누르지 못한 상태 값이다. */
    static final String COVERED = "covered";
    /** 조작하는 도중 사람이 카드로 브라우저를 넘겨받아 멈춘 상태 값이다. */
    private static final String TAKEN_OVER = "taken_over";
    /** 첫 단계를 시작하기 전에 사람이 가져간 상태 값이다. {@link #takenOver} 가 글만 나누고 {@link #TAKEN_OVER} 로 답한다. */
    private static final String TAKEN_BEFORE = "taken_before";
    /** {@link #withDialogs} 가 결과에 넣는 칸이다. */
    /** 결제를 이미 보내고 주문 내역으로 결과를 확인하는 중이라는 상태다. */
    public static final String CHECKING_ORDERS = "checking_orders";
    /** 마지막 승인보다 나중에 주문서를 돌려받아 그 승인으로 이어 가지 않았다. */
    public static final String PURCHASE_HANDED_OVER = "purchase_handed_over";
    /** 승인한 뒤 넘긴 화면을 아직 돌려받지 않아 누르지 않았다. */
    public static final String PURCHASE_WAITING_RETURN = "purchase_waiting_return";
    /** 구매를 맡긴 뒤 넘긴 화면을 돌려받고 주문 내역을 확인하지 않아 누르지 않았다. */
    public static final String PURCHASE_ORDERS_UNCHECKED = "purchase_orders_unchecked";
    private static final String NO_CARD = "handoff_card_unavailable";
    /** 화면을 다시 읽고 이어서 조작하라고 답하는 거절의 상태다. */
    private static final Set<String> REREAD = Set.of("page_changed", "purchase_page_changed", "purchase_recheck_unsure", "unknown_element", TAKEN_OVER,
        BrowserToolAccess.HUMAN_HELD, BrowserToolAccess.NOT_YOUR_TURN, BrowserToolAccess.GIVEN_BACK);
    private static final List<String> DIALOG_FIELDS = List.of("open_dialog", "open_dialog_notice", "closed_alerts", "closed_alerts_notice");
    private static final Map<PageReadStatus, BrowserToolText> READ_FAILURES = Map.of(
        PageReadStatus.BROWSER_STOPPED, BrowserToolText.BROWSER_STOPPED_MESSAGE,
        PageReadStatus.UNKNOWN_TAB, BrowserToolText.UNKNOWN_TAB_MESSAGE,
        PageReadStatus.NON_PUBLIC_ADDRESS, BrowserToolText.NON_PUBLIC_ADDRESS_MESSAGE,
        PageReadStatus.PAGE_CHANGED, BrowserToolText.PAGE_CHANGED_MESSAGE,
        PageReadStatus.PAGE_UNREACHABLE, BrowserToolText.PAGE_UNREACHABLE_MESSAGE,
        PageReadStatus.SECRET_VISIBLE, BrowserToolText.SECRET_VISIBLE_MESSAGE,
        PageReadStatus.TOO_LARGE, BrowserToolText.TOO_LARGE_MESSAGE,
        PageReadStatus.DIALOG_OPEN, BrowserToolText.DIALOG_OPEN_MESSAGE,
        PageReadStatus.PAGE_WAITING, BrowserToolText.PAGE_WAITING_MESSAGE);
    /** 아무 주소도 열지 않은 화면의 주소 머리다. 브라우저가 처음 띄우는 빈 화면과 새 탭 화면이다. */
    private static final List<String> BLANK_SCREENS = List.of("about:blank", "chrome://newtab", "chrome://new-tab-page");
    /** 글자를 넣을 수 있는 입력 칸 종류다. 고르기·파일 칸과 체크 칸은 누르기로 다룬다. */
    private static final Set<String> TEXT_INPUTS = Set.of("text", "search", "email", "tel", "url", "number");
    private static final Set<String> TEXT_KINDS = Set.of("textarea", "editor");
    private final McpBrowserRetries retries;

    /** 결제를 넘긴 동안 화면 조작을 거절한 상태 값이다. */
    static final String PAYMENT_HANDOFF_OPEN = "payment_handoff_open";
    /** 마지막 선택 방식의 실행이 결제 화면을 누르려 해 거절한 상태다. */
    static final String PAYMENT_SCREEN = "payment_screen";
    /** 결제 뒤 정리에서 팝업 단추가 아닌 요소를 거절한 상태 값이다. */
    static final String PAYMENT_POPUP_REFUSED = "payment_popup_refused";
    private final McpBrowserTabDefinitions resources;
    /** 결제 단추 앞에서 넘긴 카드를 결제 묶음으로 만든다. 단위 테스트의 계획 대조처럼 넘기기가 없는 쓰임에서는 null 이다. */
    private final ObjectProvider<PaymentHandoffs> payments;
    private final ObjectProvider<PaymentHandoffGuard> paymentGuard;
    private final ObjectProvider<PaymentPopupGrant> popupGrant;


    public McpBrowserActPlan(McpBrowserTabDefinitions resources) {
        this(resources, null, null, null);
    }


    McpBrowserActPlan(McpBrowserTabDefinitions resources, ObjectProvider<PaymentHandoffs> payments,
        ObjectProvider<PaymentHandoffGuard> paymentGuard, ObjectProvider<PaymentPopupGrant> popupGrant) {
        this(resources, payments, paymentGuard, popupGrant, new McpBrowserRetries());
    }


    @Autowired
    public McpBrowserActPlan(McpBrowserTabDefinitions resources, ObjectProvider<PaymentHandoffs> payments,
        ObjectProvider<PaymentHandoffGuard> paymentGuard, ObjectProvider<PaymentPopupGrant> popupGrant, McpBrowserRetries retries) {
        this.resources = resources;
        this.payments = payments;
        this.paymentGuard = paymentGuard;
        this.popupGrant = popupGrant;
        this.retries = retries;
    }


    /** 정리 중인 결제 화면이 있을 때만 주소를 열기 전의 화면을 읽는다. 없거나 읽지 못하면 빈 값이다. */
    Optional<BrowserWindow> paymentTabBefore(McpCaller caller, BrowserTabControl tabs) {
        PaymentPopupGrant grant = popupGrant == null ? null : popupGrant.getIfAvailable();
        if (grant == null || !grant.guarding(caller.originExecution())) {
            return Optional.empty();
        }
        try {
            return tabs.current(caller.browserKey());
        } catch (IllegalStateException ex) {
            return Optional.empty();
        }
    }


    /** 비서가 그 탭에 주소를 열었다고 결제 뒤 정리에 알린다. {@code before} 는 열기 전의 화면이다. */
    void paymentTabOpened(McpCaller caller, BrowserWindow before, String requested, BrowserWindow opened) {
        PaymentPopupGrant grant = popupGrant == null ? null : popupGrant.getIfAvailable();
        if (grant != null) {
            grant.opened(caller.originExecution(), opened.id(), before != null && opened.id().equals(before.id()) ? before.url() : null, requested,
                opened.url());
        }
    }


    /**
     * 결제 뒤 정리 중인 묶음의 넘긴 탭이면 팝업 거절 단추 하나만 카드 없이 누르고, 아니면 빈 값이다(결제 넘기기 설계 「확정 단추(REQ5)와 팝업(REQ6)」). 로그인 화면
     * 거절 다음, 구매 탭 허락 앞에서 부른다. 넘긴 탭이면 누르거나 거절하고 구매 탭 허락으로 내려가지 않는다.
     */
    Optional<Map<String, Object>> paymentPopup(BrowserPageActs acts, McpCaller caller, PageActScreen view, List<PageStep> steps, boolean handoff,
        boolean rebound, PageActLog actLog) {
        PaymentPopupGrant grant = popupGrant == null ? null : popupGrant.getIfAvailable();
        if (grant == null || view.seen() == null) {
            return Optional.empty();
        }
        PageRead read = view.seen().read();
        PaymentPopupGrant.Decision decision = grant.decide(caller.originExecution(), view.seen().tabId(), read,
            handoff || rebound ? List.of() : steps);
        if (decision == PaymentPopupGrant.Decision.NONE) {
            return Optional.empty();
        }
        if (rebound) {
            return Optional.of(readFailure(PageReadStatus.PAGE_CHANGED));
        }
        if (decision == PaymentPopupGrant.Decision.REFUSE) {
            return Optional.of(McpToolService.jsonFailure(
                Map.of("status", PAYMENT_POPUP_REFUSED, "message", resources.text(BrowserToolText.PAYMENT_POPUP_REFUSED_MESSAGE)),
                ToolFailureText.alternative(PAYMENT_POPUP_REFUSED, resources.text(BrowserToolText.PAYMENT_POPUP_REFUSED_NEXT))));
        }
        PageActResult result = acts.dismissPaymentPopup(caller.browserKey(), view, steps.getFirst().ref(), actLog, caller.browserTabScope());
        String status = result.status().name().toLowerCase(Locale.ROOT);
        if (result.stoppedByDialog()) {
            return Optional.of(dialogOpen(result, true));
        }
        Map<String, Object> body = withDialogs(Map.of("status", status, "done", result.done(), "grant", "payment_popup", "message",
            resources.text(result.status() == PageActStatus.DONE ? BrowserToolText.PAYMENT_POPUP_DONE_MESSAGE : BrowserToolText.ACT_RESULT_MESSAGE)),
            result.toldDialogs());
        return Optional.of(result.status() == PageActStatus.DONE ? McpToolService.success(JSON.writeValueAsString(body))
            : McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.ACT_RESULT_NEXT))));
    }


    /** 맡은 구매의 주문서에서 purchase 없이 단추를 누르려 했다. 화면이 바뀌었다고 답하면 비서가 같은 누르기를 되풀이한다. */
    static Map<String, Object> purchaseRequired() {
        return McpToolService.jsonFailure(Map.of("status", "purchase_required",
            "message", "맡은 구매의 주문서라 purchase 가 빠진 단추 누르기는 하지 않는다. 화면이 바뀐 것이 아니다. 아무것도 하지 않았다."),
            ToolFailureText.alternative("purchase_required", "결제나 주문을 확정하는 단추면 그 클릭 하나에 purchase=true 와 방금 읽은 submission 을 넣어 browser_page_act 로 제출한다. "
                + "확정하지 않는 단추면 purchase=true 만 넣어 부른다. 체크 칸과 고르기, 글자 넣기는 그 단추와 나눠 보낸다"));
    }


    /** 맡은 구매의 주문서에서 결제 단추를 다른 단계와 묶어 사람에게 넘기려 했다. 사용자가 직접 하겠다고 한 결제를 비서가 제출하지 않게, 그 말을 했는지에 따라 할 일을 나눠 알린다. */
    static Map<String, Object> handoffAlone(McpBrowserTabDefinitions resources) {
        return McpToolService.jsonFailure(Map.of("status", "handoff_alone_required",
            "message", "사용자에게 넘길 결제 단추가 다른 단계와 묶여 있어 아무것도 하지 않았다. 화면이 바뀐 것이 아니다."),
            ToolFailureText.alternative("handoff_alone_required", "체크 칸과 고르기, 글자 넣기를 handoff_required 없이 먼저 보내고 화면을 다시 읽는다. "
                + "사용자가 직접 결제하겠다고 했거나 분명하지 않으면 제출하지 않고 넘긴다. "
                + "결제까지 맡긴 구매이면 handoff_required 를 빼고 결제 단추 클릭 하나에 purchase=true 와 방금 읽은 submission 을 넣어 제출한다. "
                + "넘길 때는 " + resources.text(BrowserToolText.PAYMENT_SCREEN_HAND)));
    }


    public static Map<String, Object> verificationRequired(McpBrowserTabDefinitions resources) {
        return McpToolService.jsonFailure(Map.of("status", "payment_handoff_required", "message", "추가 인증은 사용자가 직접 한다."),
            ToolFailureText.alternative("payment_handoff_required", resources.text(BrowserToolText.PURCHASE_VERIFY_MESSAGE)));
    }


    /** 결제와 무관한 본인 인증 화면이다. 누르지 않고 사람에게 넘긴다. */
    public static Map<String, Object> identityRequired() {
        return McpToolService.jsonFailure(Map.of("status", "identity_handoff_required", "message", "본인 인증 화면은 사용자가 직접 한다."),
            ToolFailureText.alternative("identity_handoff_required", "browser_handoff 에 type 은 identity, tab 은 current 로 주어 사용자에게 넘긴다."));
    }


    /** 결제 화면으로 본 규칙을 서버 로그에 남기고 실행 기록에 적을 코드로 준다. */
    public static String paymentRule(McpCaller caller, PageRead read) {
        String rule = read.paymentRule().isEmpty() ? "unknown" : read.paymentRule();
        log.info("브라우저 결제 화면 판정 executionId={} rule={}", caller.executionId(), rule);
        return "payment_screen:" + rule;
    }


    /** 본인 인증 화면으로 본 규칙을 서버 로그에 남기고 실행 기록에 적을 코드로 준다. */
    public static String identityRule(McpCaller caller, PageRead read) {
        String rule = read.authenticationRule().isEmpty() ? "unknown" : read.authenticationRule();
        log.info("브라우저 본인 인증 화면 판정 executionId={} rule={}", caller.executionId(), rule);
        return "identity_screen:" + rule;
    }


    /** 결제 화면을 만났을 때의 다음 행동이다. 보낸 결제의 결과를 기다리는 중이면 같은 주문을 다시 넘기지 않게 주문 내역부터 보게 한다. 단계를 모르는 실행이 쓴다. */
    static String paymentNext(McpBrowserTabDefinitions resources, boolean checkingOrders) {
        return checkingOrders ? resources.text(BrowserToolText.PURCHASE_CHECKING_NOTICE) + " " + resources.text(BrowserToolText.PURCHASE_CHECKING_NEXT) + "."
            : resources.text(BrowserToolText.PAYMENT_SCREEN_NEXT) + " " + resources.text(BrowserToolText.PAYMENT_SCREEN_HAND) + ".";
    }


    /** 결제 화면을 읽은 결과에 붙이는 글이다. 모의 판매처의 읽기도 같은 글을 쓴다. */
    public static String paymentScreen(McpBrowserTabDefinitions resources, boolean checkingOrders) {
        return "결제 화면이다. " + paymentNext(resources, checkingOrders);
    }


    /**
     * 결제 화면이라 누르거나 조작하지 않은 결과다.
     *
     * @param choiceNext 마지막 선택 방식이면 지금 단계에서 할 일. 비어 있으면 단계를 모르는 실행이다
     */
    public static Map<String, Object> paymentRequired(McpBrowserTabDefinitions resources, Optional<String> choiceNext, boolean checkingOrders) {
        String status = checkingOrders ? CHECKING_ORDERS : choiceNext.isPresent() ? PAYMENT_SCREEN : "payment_handoff_required";
        return McpToolService.jsonFailure(Map.of("status", status, "message", "결제 화면은 직접 조작하지 않는다."),
            ToolFailureText.alternative(status, choiceNext.orElseGet(() -> paymentNext(resources, checkingOrders))));
    }


    /**
     * 결제를 사람에게 넘긴 동안이면 화면 조작(누르기, 조작, 열기)을 거절한다. 읽기와 새 탭 열기는 부르지 않는다
     * (docs/features/connectors/payment-handoff/design.md 의 「본인 확인 화면의 클릭 막기(REQ4, 스펙 DECISION24)」).
     */
    Optional<Map<String, Object>> paymentHeld(McpCaller caller) {
        PaymentHandoffGuard guard = paymentGuard == null ? null : paymentGuard.getIfAvailable();
        Long root = caller.originExecution().treeRootId() != null ? caller.originExecution().treeRootId() : caller.executionId();
        if (guard == null || root == null || !guard.open(root)) {
            return Optional.empty();
        }
        // 거절이지만 사람이 마치면 풀리는 상태라 실패로 돌려주지 않는다
        return Optional.of(McpToolService.waiting(
            Map.of("status", PAYMENT_HANDOFF_OPEN, "message", resources.text(BrowserToolText.PAYMENT_HANDOFF_OPEN_MESSAGE)),
            ToolFailureText.alternative(PAYMENT_HANDOFF_OPEN, resources.text(BrowserToolText.PAYMENT_HANDOFF_OPEN_NEXT))));
    }


    Optional<Map<String, Object>> noConversation(McpCaller caller) {
        if (caller.originExecution().conversationId() != null) {
            return Optional.empty();
        }
        return Optional.of(McpToolService.jsonFailure(
            Map.of("status", "no_conversation", "message", resources.text(BrowserToolText.NO_CONVERSATION_MESSAGE)),
            ToolFailureText.askUser("no_conversation")));
    }


    /** 읽기 실패와 같은 까닭(꺼짐, 없는 탭, 공개 웹이 아닌 주소 같은)의 도구 결과다. */
    Map<String, Object> readFailure(PageReadStatus read) {
        return readFailure(read, PageDialogs.NONE);
    }


    /** @param dialogs 읽거나 누르는 동안 만난 창. 닫은 알림창의 글과 남은 확인 창을 결과에 담는다 */
    Map<String, Object> readFailure(PageReadStatus read, PageDialogs dialogs) {
        if (read == PageReadStatus.DIALOG_OPEN || dialogs.open() != null) {
            return dialogOpen(dialogs, false, false);
        }
        if (read == PageReadStatus.PAGE_WAITING) {
            return pageWaiting(dialogs, false);
        }
        String status = (read == PageReadStatus.UNKNOWN_TAB ? PageReadStatus.PAGE_CHANGED : read).name().toLowerCase(Locale.ROOT);
        return McpToolService.jsonFailure(withDialogs(Map.of("status", status, "message", resources.text(READ_FAILURES.get(read))), dialogs),
            read == PageReadStatus.NON_PUBLIC_ADDRESS || read == PageReadStatus.PAGE_UNREACHABLE ? ToolFailureText.askUser(status)
                : read == PageReadStatus.SECRET_VISIBLE || read == PageReadStatus.TOO_LARGE
                    ? ToolFailureText.alternative(status, resources.text(BrowserToolText.SHOT_FAILURE_NEXT))
                    : ToolFailureText.alternative(status, resources.text(BrowserToolText.READ_FAILURE_NEXT)));
    }


    /**
     * 앞 화면이 보낸 요청에 사이트가 아직 답하지 않은 결과다. 비서가 응답이 왔는지 다시 읽게 하므로 실패로 돌려주지 않는다.
     *
     * @param act 누르기나 조작이었는가. 그 조작을 하지 않았다고 함께 알린다
     */
    Map<String, Object> pageWaiting(PageDialogs dialogs, boolean act) {
        String message = resources.text(act ? BrowserToolText.PAGE_WAITING_ACT_MESSAGE : BrowserToolText.PAGE_WAITING_MESSAGE);
        return McpToolService.waiting(withDialogs(Map.of("status", PAGE_WAITING, "message", message), dialogs),
            ToolFailureText.alternative(PAGE_WAITING, resources.text(BrowserToolText.PAGE_WAITING_NEXT)));
    }


    /**
     * 확인 창이 떠 있어 하지 못했거나 멈춘 결과다. 번호를 준 창이면 비서가 답하고 아니면 사람에게 넘기게 한다. 답하면 풀리는 상태라 실패로 돌려주지 않는다.
     *
     * @param acted 조작을 시작한 뒤 창이 떴는가. 그 누르기가 됐는지는 모른다
     * @param purchase 맡긴 구매와 이어진 화면인가. 결제 추적이 없는 화면 넘기기를 쓰지 않게 한다
     */
    Map<String, Object> dialogOpen(PageDialogs dialogs, boolean acted, boolean purchase) {
        return dialogOpen(dialogs, acted, purchase, null);
    }


    /** 조작이 만난 확인 창의 결과다. 시작했으면 끝낸 단계 수를 함께 담는다. */
    private Map<String, Object> dialogOpen(PageActResult result, boolean purchase) {
        boolean acted = result.status() != PageActStatus.SCREEN_CHANGED && result.status() != PageActStatus.PAGE_CHANGED
            && result.status() != PageActStatus.PAGE_WAITING;
        return dialogOpen(result.dialogs(), acted, purchase, acted ? result.done() : null);
    }


    private Map<String, Object> dialogOpen(PageDialogs dialogs, boolean acted, boolean purchase, Integer done) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", DIALOG_OPEN);
        if (done != null) {
            body.put("done", done);
        }
        body.put("message", resources.text(acted ? BrowserToolText.DIALOG_OPEN_ACTED_MESSAGE : BrowserToolText.DIALOG_OPEN_MESSAGE));
        return McpToolService.waiting(withDialogs(body, dialogs), ToolFailureText.alternative(DIALOG_OPEN,
            dialogNext(resources, dialogs, purchase)));
    }


    /** 떠 있는 창에 다음으로 할 일이다. 번호를 준 창과 사람만 답할 창의 안내를 섞지 않는다. */
    static String dialogNext(McpBrowserTabDefinitions resources, PageDialogs dialogs, boolean purchase) {
        return resources.text(purchase ? BrowserToolText.DIALOG_OPEN_PURCHASE_NEXT
            : numbered(dialogs) ? BrowserToolText.DIALOG_OPEN_NEXT : BrowserToolText.DIALOG_OPEN_HUMAN_NEXT);
    }


    /** 비서가 답해도 되는 창이라 도구 결과에 번호를 담는가. */
    private static boolean numbered(PageDialogs dialogs) {
        return dialogs.open() != null && dialogs.answerable() && dialogs.open().number() != null;
    }


    /** 닫은 알림창의 글과 남은 확인 창을 결과에 더한다. */
    private Map<String, Object> withDialogs(Map<String, Object> body, PageDialogs dialogs) {
        return withDialogs(resources, body, dialogs);
    }


    /**
     * 창의 글을 넣을 때는 사이트가 쓴 글이라는 안내를 항상 함께 넣는다. 만난 창이 없으면 결과를 바꾸지 않는다. 창의 번호는 비서가 답해도 된다고 확인한
     * 창({@link McpBrowserTabTools#offered})에만 담는다.
     */
    public static Map<String, Object> withDialogs(McpBrowserTabDefinitions resources, Map<String, Object> body, PageDialogs dialogs) {
        if (dialogs.open() == null && dialogs.closed().isEmpty()) {
            return body;
        }
        Map<String, Object> result = new LinkedHashMap<>(body);
        if (dialogs.open() != null) {
            Map<String, Object> open = new LinkedHashMap<>(Map.of("kind", dialogs.open().kind(), "text", dialogs.open().message()));
            if (numbered(dialogs)) {
                open.put("dialog", dialogs.open().number());
            }
            result.put("open_dialog", open);
            result.put("open_dialog_notice", resources.text(BrowserToolText.NOTICE_OPEN_DIALOG));
        }
        if (!dialogs.closed().isEmpty()) {
            List<Object> alerts = new ArrayList<>(body.get("closed_alerts") instanceof List<?> earlier ? earlier : List.of());
            dialogs.closed().stream().map(PageDialog::message).forEach(alerts::add);
            result.put("closed_alerts", alerts);
            result.put("closed_alerts_notice", resources.text(BrowserToolText.NOTICE_ALERTS));
        }
        return result;
    }


    /** 덮은 요소와 그 위의 단추를 결과에 더한다. 글은 사이트가 쓴 것이라 안내를 항상 함께 넣는다. */
    public static Map<String, Object> withCover(McpBrowserTabDefinitions resources, Map<String, Object> body, Cover cover) {
        Map<String, Object> result = new LinkedHashMap<>(body);
        result.put("status", COVERED);
        result.put("message", resources.text(BrowserToolText.COVERED_MESSAGE));
        result.put("covered_by", cover);
        result.put("covered_by_notice", resources.text(BrowserToolText.NOTICE_COVER));
        return result;
    }


    /** 다른 요소가 대상을 덮어 누르지 못한 결과다. 비서가 덮은 것을 닫고 다시 누르거나 사람에게 넘기게 한다. 읽기만 하는 범위면 넘기지 않고 그만 읽게 한다. */
    public static Map<String, Object> covered(McpBrowserTabDefinitions resources, Map<String, Object> body, Cover cover, PageDialogs dialogs,
        boolean readOnly) {
        return McpToolService.jsonFailure(withDialogs(resources, withCover(resources, body, cover), dialogs),
            ToolFailureText.alternative(COVERED, resources.text(readOnly ? BrowserToolText.COVERED_READ_ONLY_NEXT : BrowserToolText.COVERED_NEXT)));
    }


    Map<String, Object> navigationFailure(McpCaller caller, String url, BrowserNavigationException failure, boolean scoped) {
        Map<String, Object> result;
        switch (failure.code()) {
            case "navigation_retryable" -> result = retries.retry(caller, "page_unreachable", "temporary_connection",
                resources.text(BrowserToolText.PAGE_UNREACHABLE_MESSAGE), resources.text(BrowserToolText.PAGE_UNREACHABLE_NEXT), false);
            case "page_unreachable" -> result = retries.alternativeAddress(caller, url);
            case "blocked_site" -> result = readFailure(PageReadStatus.NON_PUBLIC_ADDRESS);
            case DIALOG_OPEN -> {
                // 주소의 잘못이 아니라 떠나는 화면에 뜬 창 때문이다. 그 주소를 다시 열지 못하게 막지 않는다
                return dialogOpen(failure.dialogs(), false, false);
            }
            case PAGE_WAITING -> {
                // 주소의 잘못이 아니라 앞 화면이 응답을 기다리기 때문이다. 그 주소를 다시 열지 못하게 막지 않는다
                return readFailure(PageReadStatus.PAGE_WAITING, failure.dialogs());
            }
            case NAVIGATION_CANCELED -> {
                // 주소의 잘못이 아니다. 지금 화면을 읽고 다시 열 수 있게 그 주소를 막지 않는다
                return McpToolService.waiting(withDialogs(
                    Map.of("status", NAVIGATION_CANCELED, "message", resources.text(BrowserToolText.NAVIGATION_CANCELED_MESSAGE)), failure.dialogs()),
                    ToolFailureText.alternative(NAVIGATION_CANCELED, resources.text(BrowserToolText.NAVIGATION_CANCELED_NEXT)));
            }
            case "site_refused", "site_refused_screen" -> {
                boolean canRead = !scoped && "site_refused_screen".equals(failure.code());
                ToolFailureText next = scoped ? ToolFailureText.alternative("site_refused", resources.text(BrowserToolText.SERVICE_TIME_UP_NEXT))
                    : canRead ? ToolFailureText.alternative("site_refused", resources.text(BrowserToolText.SITE_REFUSED_SCREEN_NEXT))
                        : ToolFailureText.askUser("site_refused");
                result = McpToolService.jsonFailure(Map.of("status", "site_refused", "reason", "site_refused", "remaining_attempts", 0,
                    "message", resources.text(canRead ? BrowserToolText.SITE_REFUSED_SCREEN_MESSAGE : BrowserToolText.SITE_REFUSED_MESSAGE)), next);
            }
            default -> {
                // 마감에 걸렸어도 그 전에 닫은 알림창의 글은 전한다
                return failure.dialogs().closed().isEmpty() ? unavailable() : readFailure(PageReadStatus.PAGE_CHANGED, failure.dialogs());
            }
        }
        if (Boolean.TRUE.equals(result.get("isError"))) {
            // 닫은 알림창의 글은 이번 결과에만 담는다. 같은 주소를 다시 열어 받는 거절에는 되풀이하지 않는다
            retries.stopAddress(caller, url, result);
        }
        return withClosedAlerts(resources, result, failure.dialogs());
    }


    /** 이미 만든 도구 결과의 JSON 글에 닫은 알림창의 글을 더한다. 닫은 창이 없으면 결과를 그대로 돌려준다. */
    public static Map<String, Object> withClosedAlerts(McpBrowserTabDefinitions resources, Map<String, Object> result, PageDialogs dialogs) {
        return dialogs.closed().isEmpty() ? result : rewritten(result, body -> withDialogs(resources, body, dialogs));
    }


    /** 화면을 다시 읽고 새 번호로 조작하라는 거절에, 보낸 결제의 결과를 기다리는 동안은 결제 단추를 다시 누르지 말라는 말을 더한다. */
    Map<String, Object> withoutRepay(Map<String, Object> result, BooleanSupplier awaiting) {
        if (!REREAD.contains(failedStatus(result)) || !awaiting.getAsBoolean()) {
            return result;
        }
        return rewritten(result, body -> {
            Map<String, Object> told = new LinkedHashMap<>(body);
            told.put("message", Objects.toString(body.get("message"), "") + " " + resources.text(BrowserToolText.PURCHASE_CHECKING_NOTICE));
            return told;
        });
    }


    /**
     * 조작하는 도중 사람이 넘겨받아 멈춘 결과면 안내와 다음 방법을 {@code held} 의 것으로 바꾼다. 끝낸 단계 수와 만난 창의 글은 그대로 둔다. 일반 조작, 맡긴 구매,
     * 결제 뒤 팝업이 모두 같은 상태 값으로 끝나므로 여기 한 곳에서 본다. 시작하기 전에 넘겨받았으면 하지 않았다고, 도중이었으면 됐는지 확실하지 않다고 알린다.
     */
    Map<String, Object> takenOver(Map<String, Object> result, Function<String, Map<String, Object>> held) {
        String status = failedStatus(result);
        if (!TAKEN_OVER.equals(status) && !TAKEN_BEFORE.equals(status)) {
            return result;
        }
        Map<String, Object> stopped = bodyOf(held.apply(TAKEN_BEFORE.equals(status) ? resources.text(BrowserToolText.DONE_NOT_DONE) : BrowserToolAccess.UNSURE));
        return rewritten(result, body -> {
            Map<String, Object> told = new LinkedHashMap<>(body);
            told.put("status", BrowserToolAccess.GIVEN_BACK.equals(stopped.get("status")) ? BrowserToolAccess.GIVEN_BACK : TAKEN_OVER);
            told.put("message", stopped.get("message"));
            told.put("next", stopped.get("next"));
            return told;
        });
    }


    /** 실패로 끝난 도구 결과의 상태 값이다. 실패가 아니거나 JSON 글이 아니면 빈 글이다. */
    private static String failedStatus(Map<String, Object> result) {
        String text = Boolean.TRUE.equals(result.get("isError")) && result.get("content") instanceof List<?> content && !content.isEmpty()
            && content.getFirst() instanceof Map<?, ?> first ? String.valueOf(first.get("text")) : "";
        return text.startsWith("{") ? String.valueOf(JSON.readValue(text, RESULT_BODY).get("status")) : "";
    }


    private static Map<String, Object> bodyOf(Map<String, Object> result) {
        return JSON.readValue(String.valueOf(((Map<?, ?>)((List<?>)result.get("content")).getFirst()).get("text")), RESULT_BODY);
    }


    private static Map<String, Object> rewritten(Map<String, Object> result, UnaryOperator<Map<String, Object>> change) {
        Map<String, Object> body = bodyOf(result);
        Map<String, Object> told = new LinkedHashMap<>(result);
        told.put("content", List.of(Map.of("type", "text", "text", JSON.writeValueAsString(change.apply(body)))));
        return told;
    }


    Optional<Map<String, Object>> addressStopped(McpCaller caller, String url) {
        return retries.addressStopped(caller, url);
    }


    Optional<Map<String, Object>> browserStopped(McpCaller caller) {
        return retries.browserStopped(caller);
    }


    boolean awaitRetry(McpCaller caller) {
        return retries.awaitRetry(caller);
    }


    /**
     * 지금 화면이 아직 아무 주소도 열지 않은 빈 화면이면 그 결과다. 새로 켠 브라우저의 첫 화면이 이렇다. 공개 웹이 아닌 주소로 거절하면 모델이 주소를 받고도 열지 않고
     * 멈추므로, 열기 도구로 주소를 열라고 안내한다(docs/features/browser/agent-browser/design.md 의 「빈 화면」).
     */
    Optional<Map<String, Object>> blankScreen(String url) {
        if (url != null && !url.isBlank() && BLANK_SCREENS.stream().noneMatch(url::startsWith)) {
            return Optional.empty();
        }
        // 고장이 아니라 아직 연 주소가 없는 상태라 실패로 돌려주지 않는다. 화면 활동 목록이 "실패" 로 보이지 않는다(2026-12-16 실측)
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "no_page_open");
        body.put("message", resources.text(BrowserToolText.NO_PAGE_OPEN_MESSAGE));
        body.put("next", ToolFailureText.alternative("no_page_open", resources.text(BrowserToolText.NO_PAGE_OPEN_NEXT)).endLine());
        return Optional.of(McpToolService.success(JSON.writeValueAsString(body)));
    }


    /** 누르기 단계의 링크가 OAuth 승인 요청 주소로 가면 그 결과다(in-chat-login 설계 「PR9 비서 도구 거절」 의 탭 열기). 아니면 빈 값이다. */
    Optional<Map<String, Object>> oauthLink(PageRead read, List<PageStep> steps) {
        boolean authorize = steps.stream().filter(step -> step.action() == PageStep.Action.CLICK)
            .map(step -> read.element(step.ref()).map(element -> element.get(PageRead.HREF)).orElse(null))
            .anyMatch(href -> href instanceof String url && OAuthRequests.authorize(url));
        return authorize ? Optional.of(LoginScreenGuard.oauthRefusal(resources)) : Optional.empty();
    }


    /** 단계들이 누르거나 글자를 넣으려는 요소 번호다. 조작 앞 판단이 그 요소를 화면 요약에 꼭 담는다(in-chat-login 설계 「PR9 비서 도구 거절」). */
    static List<String> refs(List<PageStep> steps) {
        return steps.stream().map(PageStep::ref).filter(ref -> ref != null && !ref.isBlank()).distinct().toList();
    }


    Optional<Map<String, Object>> refusal(PageRead read, List<PageStep> steps) {
        return refusal(read, steps, false);
    }


    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps) {
        return request(read, tabId, steps, false);
    }


    /** 카드 없이 거절할 까닭이다. 받을 수 있으면 비어 있다. */
    Optional<Map<String, Object>> refusal(PageRead read, List<PageStep> steps, boolean handoff) {
        return refusal(read, steps, handoff, false);
    }


    Optional<Map<String, Object>> refusal(PageRead read, List<PageStep> steps, boolean handoff, boolean delegated) {
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Optional<Map<String, Object>> element = read.element(step.ref());
            if (element.isEmpty()) {
                return refuse("unknown_element", resources.text(BrowserToolText.ACT_UNKNOWN_ELEMENT_MESSAGE, i + 1));
            }
            boolean humanOnly = Boolean.TRUE.equals(element.get().get("human_only")) && !(delegated && PageRead.delegatable(element.get())) || handoff && i == steps.size() - 1;
            if (step.action() != PageStep.Action.CLICK && humanOnly) {
                return refuse("human_only", resources.text(BrowserToolText.ACT_HUMAN_ONLY_MESSAGE));
            }
            if (humanOnly && i < steps.size() - 1) {
                return refuse("human_only_not_last", resources.text(BrowserToolText.ACT_HUMAN_ONLY_NOT_LAST_MESSAGE));
            }
            if (step.typing() && !typable(element.get())) {
                return refuse("invalid_step", resources.text(BrowserToolText.ACT_NOT_TYPABLE_MESSAGE, i + 1));
            }
            if (step.typing() && "input".equals(element.get().get("kind")) && step.text().matches("(?s).*[\\r\\n].*")) {
                // 한 줄 칸에 Enter 를 보내면 양식을 제출할 수 있다(profile-browser-sync 설계 DECISION12)
                return refuse("invalid_step", resources.text(BrowserToolText.ACT_NEWLINE_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.CLICK && Boolean.TRUE.equals(element.get().get("radio"))
                && Boolean.TRUE.equals(element.get().get("checked"))) {
                // 이미 고른 라디오 단추는 다시 눌러도 꺼지지 않는다
                return refuse("invalid_step", resources.text(BrowserToolText.ACT_RADIO_CHECKED_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.SELECT) {
                Optional<Map<String, Object>> invalid = selectRefusal(element.get(), step.option(), i + 1);
                if (invalid.isPresent()) {
                    return invalid;
                }
            }
        }
        return Optional.empty();
    }


    /**
     * 카드에 넣을 것이다. {@link #refusal} 이 비어 있을 때만 부른다. 마지막 단계가 사람만 할 단추면 멈출 곳으로 뺀다. 지문은 남은 단계의 대상
     * 요소로 만든다. 멈출 단추는 누르지 않으므로 넣지 않는다.
     */
    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps, boolean handoff) {
        return request(read, tabId, steps, handoff, false, null);
    }


    /**
     * @param paymentHandoff 모델이 마지막 단추를 누르는 순간 돈이 나가는 단추로 판단해 넘겼거나({@code handoff_reason} 이 {@code payment} 이거나 누르기의 결과를 결제나 송금으로 적음), 화면 읽기가 결제
     * 화면으로 본 곳에서 넘겼다. 단추 이름으로는 정하지 않는다(사용자 결정 2026-12-15)
     */
    static BrowserActRequest request(PageRead read, String tabId, List<PageStep> steps, boolean handoff, boolean paymentHandoff,
        PaymentHandoffs.Order sheet) {
        List<BrowserActRequest.Step> rows = new ArrayList<>();
        String stop = null;
        boolean payment = false;
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (Boolean.TRUE.equals(element.get("human_only")) || handoff && i == steps.size() - 1) {
                stop = label;
                // 결제 화면의 확정 단추이거나, 모델이 돈이 나가는 단추로 판단해 넘겼다
                payment = "payment".equals(element.get("reason")) || paymentHandoff && i == steps.size() - 1;
            } else {
                // 켜고 끄는 요소의 누르기는 카드에 「끄기」, 「켜기」 로 보인다(design DECISION14)
                // 라디오 단추는 끄기·켜기가 아니라 고르기라 켜짐 상태를 넘기지 않는다
                Boolean checked = step.action() == PageStep.Action.CLICK && Boolean.TRUE.equals(element.get("toggle"))
                    && !Boolean.TRUE.equals(element.get("radio")) && element.get("checked") instanceof Boolean value ? value : null;
                rows.add(new BrowserActRequest.Step(step, label, checked));
            }
        }
        String screen = read.screen(rows.stream().map(row -> row.step().ref()).toList());
        return new BrowserActRequest(tabId, screen, read.title(), read.site(), rows, stop, payment, sheet);
    }


    /**
     * 화면을 조작하고, 실제로 사람 몫에서 멈춘 경우에만 넘기기 카드를 띄운다.
     *
     * @param shown 덮은 요소의 번호를 비서가 읽은 화면에 맞추는 것({@link BrowserPurchaseGrant#shown})
     * @param offered 비서가 답할 수 있는 창인지 표시하는 것({@link McpBrowserTabTools#offered})
     */
    Map<String, Object> execute(BrowserPageActs acts, BrowserTabRequests requests, McpCaller caller, BrowserActRequest request,
        PageActLog actLog, PageActScreen view, UnaryOperator<Cover> shown, UnaryOperator<PageDialogs> offered, Runnable acted) {
        boolean stop = request.stopLabel() != null;
        if (stop) {
            // 거절할 넘기기면 앞 단계도 하지 않는다. 수량처럼 거듭하면 달라지는 단계를 비서가 다시 부르며 두 번 하지 않게 한다
            Optional<String> refusal = handOffRefusal(caller, request.tabId(), request.stopPayment(), request.sheet());
            if (refusal.isPresent()) {
                return paymentRefused(refusal.get(), 0, Map.of());
            }
        }
        PageActResult result = acts.act(caller.browserKey(), view, request.screen(),
            request.steps().stream().map(BrowserActRequest.Step::step).toList(), stop, actLog);
        if (result.done() > 0) {
            acted.run();
        }
        String status = result.status().name().toLowerCase(Locale.ROOT);
        if (result.status() == PageActStatus.HANDED_OFF) {
            return handOff(requests, caller, request.tabId(), result.done(), request.stopPayment(), request.sheet(), withDialogs(Map.of(), result.dialogs()));
        }
        result = result.with(offered.apply(result.dialogs()));
        if (result.stoppedByDialog()) {
            return dialogOpen(result, false);
        }
        if (result.status() == PageActStatus.PAGE_WAITING) {
            return pageWaiting(result.toldDialogs(), true);
        }
        if (result.status() == PageActStatus.PAGE_CHANGED) {
            return readFailure(PageReadStatus.PAGE_CHANGED, result.dialogs());
        }
        if (result.status() == PageActStatus.COVERED) {
            return covered(resources, Map.of("done", result.done(), "site", request.site()), shown.apply(result.cover()),
                result.toldDialogs(), false);
        }
        if (result.block() == PageActBlock.CHECKOUT_UNCHECKED) {
            return McpToolService.jsonFailure(withDialogs(Map.of("status", ACT_UNCHECKED, "done", 0, "site", request.site(), "message",
                resources.text(BrowserToolText.ACT_UNCHECKED_MESSAGE)), result.toldDialogs()),
                ToolFailureText.alternative(ACT_UNCHECKED, resources.text(BrowserToolText.ACT_UNCHECKED_NEXT)));
        }
        if (result.block() != null) {
            return McpToolService.jsonFailure(withDialogs(Map.of("status", ACT_BLOCKED, "reason", result.block().name().toLowerCase(Locale.ROOT), "done", 0, "site",
                request.site(), "message", resources.text(BrowserToolText.ACT_BLOCKED_MESSAGE)), result.toldDialogs()),
                ToolFailureText.alternative(ACT_BLOCKED, resources.text(BrowserToolText.ACT_BLOCKED_NEXT)));
        }
        Optional<Map<String, Object>> uploaded = uploaded(request, result, status);
        if (uploaded.isPresent()) {
            return uploaded.get();
        }
        Map<String, Object> body = withDialogs(Map.of("status", status, "done", result.done(), "site", request.site(), "message",
            resources.text(BrowserToolText.ACT_RESULT_MESSAGE)), result.toldDialogs());
        return result.status() == PageActStatus.DONE ? McpToolService.success(JSON.writeValueAsString(body))
            : McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.ACT_RESULT_NEXT)));
    }


    /** 파일을 넣었거나 화면이 받지 않은 결과다. 답에서 알릴 파일 이름과 사이트를 함께 준다. 파일 올리기가 아니거나 다른 까닭으로 멈췄으면 비어 있다. */
    private Optional<Map<String, Object>> uploaded(BrowserActRequest request, PageActResult result, String status) {
        PageStep step = request.steps().isEmpty() ? null : request.steps().getFirst().step();
        if (step == null || step.action() != PageStep.Action.UPLOAD) {
            return Optional.empty();
        }
        BrowserToolText message = switch (result.status()) {
            case DONE -> result.moved() ? BrowserToolText.UPLOAD_MOVED_MESSAGE : BrowserToolText.UPLOAD_DONE_MESSAGE;
            case FILE_TYPE_REFUSED -> BrowserToolText.UPLOAD_TYPE_MESSAGE;
            case FILE_COUNT_REFUSED -> BrowserToolText.UPLOAD_COUNT_MESSAGE;
            case NO_FILE_CHOOSER -> BrowserToolText.UPLOAD_NO_CHOOSER_MESSAGE;
            case FILE_NOT_SENT -> BrowserToolText.UPLOAD_NOT_SENT_MESSAGE;
            default -> null;
        };
        if (message == null) {
            return Optional.empty();
        }
        var body = withDialogs(Map.of("status", result.status() == PageActStatus.DONE ? "uploaded" : status, "files",
            step.files().stream().map(UploadFile::name).toList(), "site", request.site(), "message", resources.text(message)), result.toldDialogs());
        return Optional.of(switch (result.status()) {
            case DONE -> McpToolService.success(JSON.writeValueAsString(body));
            case FILE_TYPE_REFUSED -> McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.UPLOAD_TYPE_NEXT)));
            case FILE_COUNT_REFUSED -> McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.UPLOAD_COUNT_NEXT)));
            case NO_FILE_CHOOSER -> McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.UPLOAD_NO_CHOOSER_NEXT)));
            default -> McpToolService.jsonFailure(body, ToolFailureText.alternative(status, resources.text(BrowserToolText.UPLOAD_NOT_SENT_NEXT)));
        });
    }


    /** 구매 탭 조작 결과를 일반 조작과 같은 도구 응답으로 옮긴다. */
    Map<String, Object> purchaseResult(BrowserTabRequests requests, McpCaller caller, String tabId, PurchaseActOutcome outcome) {
        return purchaseResult(requests, caller, tabId, outcome, null);
    }


    /** @param sheet 결제로 넘길 때 비서가 화면에서 읽은 주문서 요약. 없으면 null */
    Map<String, Object> purchaseResult(BrowserTabRequests requests, McpCaller caller, String tabId, PurchaseActOutcome outcome,
        PaymentHandoffs.Order sheet) {
        String status = String.valueOf(outcome.body().get("status"));
        if ("handed_off".equals(status)) {
            // 구매 탭은 결제 단추를 마지막에 누를 때만 사람에게 넘긴다(BrowserPurchaseGrant)
            return handOff(requests, caller, tabId, outcome.body().get("done"), true, sheet, outcome.body());
        }
        if (!outcome.refused()) {
            return McpToolService.success(JSON.writeValueAsString(outcome.body()));
        }
        ToolFailureText next = ToolFailureText.alternative(status, resources.text(switch (status) {
            case "purchase_not_granted" -> BrowserToolText.PURCHASE_NOT_GRANTED_NEXT;
            case "purchase_split_handoff" -> BrowserToolText.PURCHASE_SPLIT_NEXT;
            case DIALOG_OPEN -> BrowserToolText.DIALOG_OPEN_PURCHASE_NEXT;
            case PAGE_WAITING -> BrowserToolText.PAGE_WAITING_NEXT;
            case COVERED -> BrowserToolText.COVERED_PURCHASE_NEXT;
            case CHECKING_ORDERS, PURCHASE_HANDED_OVER, PURCHASE_ORDERS_UNCHECKED -> BrowserToolText.PURCHASE_CHECKING_NEXT;
            case PURCHASE_WAITING_RETURN -> BrowserToolText.PURCHASE_WAITING_RETURN_NEXT;
            default -> BrowserToolText.PURCHASE_REFUSED_NEXT;
        }));
        return DIALOG_OPEN.equals(status) || PAGE_WAITING.equals(status) ? McpToolService.waiting(outcome.body(), next)
            : McpToolService.jsonFailure(outcome.body(), next);
    }


    /**
     * 맡긴 구매의 조작은 했지만 뒤 화면을 읽지 못했을 때의 결과다. 읽지 못한 까닭의 안내에 끝낸 단계 수와 앞뒤로 닫은 글을 더해, 이미 한 단계를 하지 않은 것으로
     * 알고 다시 하지 않게 한다.
     *
     * @param after 읽지 못한 화면과 그 사이 만난 창
     * @param failure 읽지 못한 까닭의 도구 결과
     */
    Map<String, Object> actedButUnread(BrowserTabRequests requests, McpCaller caller, String tabId, PurchaseActOutcome outcome, ScreenRead after,
        Map<String, Object> failure) {
        Map<String, Object> done = new LinkedHashMap<>(dialogFields(outcome.body()));
        done.put("done", outcome.body().getOrDefault("done", 0));
        if (after.dialogs().open() != null || after.read().status() == PageReadStatus.DIALOG_OPEN) {
            Map<String, Object> body = new LinkedHashMap<>(done);
            body.put("status", DIALOG_OPEN);
            body.put("message", resources.text(BrowserToolText.DIALOG_OPEN_ACTED_MESSAGE));
            return purchaseResult(requests, caller, tabId, new PurchaseActOutcome(true, withDialogs(body, after.dialogs())));
        }
        return rewritten(failure, body -> {
            Map<String, Object> told = new LinkedHashMap<>(body);
            told.keySet().removeAll(DIALOG_FIELDS);
            told.putAll(done);
            told.put("message", Objects.toString(body.get("message"), "") + " " + resources.text(BrowserToolText.ACT_UNREAD_MESSAGE));
            return withDialogs(told, after.dialogs());
        });
    }


    /** 이미 만든 결과 본문에서 창의 글과 그 안내만 꺼낸다. */
    private static Map<String, Object> dialogFields(Map<String, Object> body) {
        Map<String, Object> fields = new LinkedHashMap<>();
        DIALOG_FIELDS.stream().filter(body::containsKey).forEach(key -> fields.put(key, body.get(key)));
        return fields;
    }


    /** 구매 중 주문서나 추가 인증 화면에 닿으면 그 탭을 즉시 넘긴다. */
    Map<String, Object> unexpectedOrder(McpCaller caller, String tabId, PurchaseActOutcome outcome, boolean authentication) {
        var opened = payments.getObject().open(caller.user().id(), caller.executionId(), tabId, authentication ? PaymentHandoffs.Stage.VERIFY : PaymentHandoffs.Stage.ORDER_SHEET, null);
        if (!opened.opened()) {
            return paymentRefused(opened.message(), outcome.body().get("done"), outcome.body());
        }
        return handedOff(outcome.body().get("done"), opened.message(), outcome.body());
    }


    /**
     * 사람이 이미 마쳤거나 그만둔 구매라 결제 화면을 넘기지 않은 결과다.
     *
     * @param done 거절하기 전에 끝낸 단계 수. 있으면 그 단계를 다시 하지 않게 안내한다. 그만둔 구매는 다시 넘기지 않으므로 안내하지 않는다
     */
    private Map<String, Object> paymentRefused(String message, Object done, Map<String, Object> met) {
        boolean stopped = message.contains("사용자가 결제를 그만뒀다");
        String next = stopped ? message + " 구매를 끝내고 같은 주문서를 다시 넘기지 않는다." : message;
        int finished = done instanceof Number count ? count.intValue() : 0;
        if (finished > 0 && !stopped) {
            next += " " + resources.text(BrowserToolText.ACT_REFUSED_AFTER_STEPS_NEXT, finished);
        }
        Map<String, Object> refused = new LinkedHashMap<>(dialogFields(met));
        refused.put("status", "payment_handoff_refused");
        refused.put("message", message);
        refused.put("done", finished);
        return McpToolService.jsonFailure(refused, ToolFailureText.alternative("payment_handoff_refused", next));
    }


    /** 사람에게 넘긴 결과다. 앞 단계에서 만난 창이 있으면 그 글을 사용자에게 알리게 한다. */
    private Map<String, Object> handedOff(Object done, String message, Map<String, Object> met) {
        Map<String, Object> body = new LinkedHashMap<>(dialogFields(met));
        body.put("message", body.isEmpty() ? message : message + " " + resources.text(BrowserToolText.ACT_HANDED_OFF_ALERTS_MESSAGE));
        body.put("status", "handed_off");
        body.put("done", done);
        return McpToolService.success(JSON.writeValueAsString(body));
    }


    Map<String, Object> handOff(BrowserTabRequests requests, McpCaller caller, String tabId, Object done) {
        return handOff(requests, caller, tabId, done, false, null, Map.of());
    }


    /**
     * @param payment 결제 단추 앞에서 멈췄다. 넘긴 카드를 주문서 묶음으로 만든다(결제 넘기기 설계 「비서가 부르는 도구」)
     * @param sheet 비서가 화면에서 읽은 주문서 요약. 없으면 null
     * @param met 앞 단계의 결과 본문. 그 가운데 창의 글만 옮긴다
     */
    Map<String, Object> handOff(BrowserTabRequests requests, McpCaller caller, String tabId, Object done, boolean payment,
        PaymentHandoffs.Order sheet, Map<String, Object> met) {
        // 거절할 구매면 카드를 띄우지 않는다. 띄웠다 닫으면 사용자에게 누를 수 없는 카드의 알림이 간다
        Optional<String> refusal = handOffRefusal(caller, tabId, payment, sheet);
        if (refusal.isPresent()) {
            return paymentRefused(refusal.get(), done, met);
        }
        boolean requested = requests.handOff(caller.user(), caller.originExecution().id(), tabId);
        String message = resources.text(BrowserToolText.ACT_HANDED_OFF_MESSAGE);
        if (payment && payments != null) {
            // 그 사이에 사람이 마쳤거나 그만뒀으면 카드를 닫고 까닭을 준다
            PaymentHandoffs.HumanStep handed = payments.getObject().humanStep(caller.user().id(), caller.originExecution().id(), tabId, sheet);
            if (handed.refusal() != null) {
                return paymentRefused(handed.refusal(), done, met);
            }
            if (handed.differences() != null) {
                message += " " + handed.differences();
            }
        }
        return requested ? handedOff(done, message, met) : noCard(done, met);
    }


    /** 카드를 띄우지 않고 거절할 넘기기의 까닭이다. */
    private Optional<String> handOffRefusal(McpCaller caller, String tabId, boolean payment, PaymentHandoffs.Order sheet) {
        if (payments == null) {
            return Optional.empty();
        }
        Long execution = caller.originExecution().id();
        return payment ? payments.getObject().refusal(caller.user().id(), execution, tabId, sheet)
            : payments.getObject().undeclaredRefusal(caller.user().id(), execution, tabId);
    }


    /** 사람이 누를 카드가 없다. 넘겼다고 답하면 비서가 없는 카드를 누르라고 안내한다. */
    private Map<String, Object> noCard(Object done, Map<String, Object> met) {
        Map<String, Object> body = new LinkedHashMap<>(dialogFields(met));
        body.put("status", NO_CARD);
        body.put("message", resources.text(BrowserToolText.ACT_NO_CARD_MESSAGE));
        body.put("done", done);
        return McpToolService.jsonFailure(body, ToolFailureText.alternative(NO_CARD, resources.text(BrowserToolText.ACT_NO_CARD_NEXT)));
    }


    /** 고르기 칸이고 꺼지지 않았으며 선택지 가운데 그 이름이 정확히 하나일 때만 받는다. 이름이 맞지 않으면 그 칸의 선택지 이름을 함께 돌려준다. */
    private Optional<Map<String, Object>> selectRefusal(Map<String, Object> element, String option, int number) {
        if (!"select".equals(element.get("kind")) || Boolean.TRUE.equals(element.get("disabled"))) {
            return refuse("invalid_step", resources.text(BrowserToolText.ACT_NOT_SELECT_MESSAGE, number));
        }
        List<?> options = element.get("options") instanceof List<?> names ? names : List.of();
        if (options.stream().filter(option::equals).count() == 1) {
            return Optional.empty();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "invalid_step");
        body.put("message", resources.text(BrowserToolText.ACT_OPTION_MESSAGE, number));
        body.put("options", options);
        return Optional.of(body);
    }


    private static boolean typable(Map<String, Object> element) {
        Object kind = element.get("kind");
        if (Boolean.TRUE.equals(element.get("readonly"))) {
            return false;
        }
        return TEXT_KINDS.contains(kind) || "input".equals(kind) && TEXT_INPUTS.contains(element.getOrDefault("input_type", "text"));
    }


    private static Optional<Map<String, Object>> refuse(String status, String message) {
        return Optional.of(Map.of("status", status, "message", message));
    }


    /**
     * 도구가 CDP 예외로 끝났을 때의 결과다. 탭 렌더러가 죽었으면 {@code tab_crashed}, 아니면 {@code unavailable} 이다.
     *
     * @param repeated 탭 렌더러 종료가 연달아 났는가
     */
    Map<String, Object> cdpFailure(McpCaller caller, Throwable error, String done, boolean repeated) {
        return ScreenFailure.crashed(error) ? crashed(caller, done, false, repeated) : unavailable();
    }


    /**
     * 그 탭의 렌더러가 죽었다(메모리 한도에 걸린 종료가 흔하다). 죽은 탭은 새로 고치기 전까지 명령에 답하지 않으므로 같은 탭을 다시 부르지 않고
     * 새 탭으로 다시 연다.
     *
     * @param filling 조작 중이었는가. 조작이면 채우던 값이 사라졌다고 알린다. 읽기와 누르기는 채운 값이 없을 수 있어 단정하지 않는다
     */
    Map<String, Object> crashed(McpCaller caller, String done, boolean filling, boolean repeated) {
        if (repeated) {
            return retries.stopBrowser(caller, "tab_crashed", "repeated_crash", resources.text(BrowserToolText.TAB_CRASHED_REPEATED_MESSAGE, done));
        }
        return retries.retry(caller, "tab_crashed", "renderer_crash", resources.text(BrowserToolText.TAB_CRASHED_MESSAGE, done,
            resources.text(filling ? BrowserToolText.LOST_FILLING : BrowserToolText.LOST_UNSAVED)), resources.text(BrowserToolText.TAB_CRASHED_NEXT), true);
    }


    /** 탭 번호를 받는 도구가 다시 켠 브라우저를 만났다. 그 탭은 사라졌으므로 하지 않았다. */
    Map<String, Object> restarted() {
        return McpToolService.jsonFailure(
            Map.of("status", "browser_restarted", "message", resources.text(BrowserToolText.BROWSER_RESTARTED_MESSAGE)),
            ToolFailureText.alternative("browser_restarted", resources.text(BrowserToolText.BROWSER_RESTARTED_NEXT)));
    }


    /** 응답하지 않는 「내 브라우저」 를 자원 부족 신호가 쌓여 되살리지 않았다. */
    Map<String, Object> strained(McpCaller caller, boolean opening) {
        return retries.retry(caller, "browser_strained", "resource_shortage", resources.text(BrowserToolText.BROWSER_STRAINED_MESSAGE),
            resources.text(opening ? BrowserToolText.BROWSER_WAIT_OPEN_NEXT : BrowserToolText.BROWSER_WAIT_READ_NEXT), true);
    }


    Map<String, Object> unavailable() {
        return McpToolService.jsonFailure(
            Map.of("status", "unavailable", "message", resources.text(BrowserToolText.UNAVAILABLE_MESSAGE)),
            ToolFailureText.alternative("unavailable", resources.text(BrowserToolText.UNAVAILABLE_NEXT)));
    }


    /**
     * 로그인 카드의 로그인이 상한({@link BrowserLoginHold#SETTLE})까지 끝나지 않았다. 실패가 아니라
     * 기다리면 풀리는 상태라 다시 부르게 하고, 또 같으면 지금 상태를 그대로 알리게 한다(사용자 결정 2026-12-16).
     */
    Map<String, Object> loginInProgress() {
        return McpToolService.waiting(Map.of("status", "login_in_progress", "retry_after_seconds",
            BrowserLoginHold.SETTLE.toSeconds(), "message",
            resources.text(BrowserToolText.LOGIN_IN_PROGRESS_MESSAGE)),
            ToolFailureText.alternative("login_in_progress", LOGIN_RETRY));
    }


    /** 로그인 진행 중 거절의 다음 방법이다. */
    static final String LOGIN_RETRY = "같은 도구를 한 번 더 부른다. 서버가 로그인이 끝나기를 기다렸다가 한다. 또 같으면 사용자에게 "
        + "\"로그인 카드의 로그인이 끝나기를 기다리고 있어요\" 처럼 지금 상태를 알리고 그 카드를 마쳐 달라고 한다. 실패했다거나 잘 모르겠다고 말하지 않는다";


    Map<String, Object> readOnly() {
        return McpToolService.jsonFailure(Map.of("status", "read_only_run", "message", resources.text(BrowserToolText.READ_ONLY_RUN_MESSAGE)),
            ToolFailureText.askUser("read_only_run"));
    }


    Map<String, Object> capacity(McpCaller caller, boolean opening, String serviceId) {
        String status = serviceId != null ? BriefingBrowserScope.CAPACITY_WAIT : "browser_capacity";
        var service = serviceId == null ? null : new BrowserRetryService(serviceId, resources.text(BrowserToolText.SERVICE_TIME_UP_NEXT));
        return retries.retry(caller, status, "capacity", resources.text(BrowserToolText.BROWSER_CAPACITY_MESSAGE),
            resources.text(opening ? BrowserToolText.BROWSER_WAIT_OPEN_NEXT : BrowserToolText.BROWSER_WAIT_READ_NEXT), true, service);
    }


    Optional<Map<String, Object>> capacityStopped(McpCaller caller, String serviceId) {
        return retries.serviceStopped(caller, serviceId);
    }
}
