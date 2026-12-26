package com.bifos.assistant.mcp.tool.payment.application;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.mcp.browser.application.BrowserShownCodes;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.HandoffShownCodes;
import com.bifos.assistant.mcp.browser.application.dto.ShownCode;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.payment.application.dto.BrowserHandoff;
import com.bifos.assistant.mcp.tool.payment.application.dto.BrowserHandoffArguments;
import com.bifos.assistant.mcp.tool.payment.application.dto.HandoffType;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentOrdersReport;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentOrdersReportArguments;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentToolFailure;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentToolStatus;
import com.bifos.assistant.mcp.tool.payment.application.dto.ScreenHandedOff;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;

/**
 * 넘기기 도구 {@code browser_handoff}(결제와 비서가 진행할 수 없는 화면) 와 내역 보고 도구 {@code payment_orders_report} 다(docs/features/connectors/payment-handoff/design.md 의
 * 「비서가 부르는 도구」). 결제 단추를 다시 누르는 일은 비서가 아니라 서버가 경계로 한다. 두 도구는 실행 트리에 사람 없음 표시가 없는 실행에서만 받는다.
 */
@McpToolBean
@RequiredArgsConstructor
public class McpPaymentTools {

    public static final String HANDOFF = "browser_handoff";
    /** 옛 결제 넘기기 도구 이름이다. 도구 목록에는 없고, 부르면 {@link #HANDOFF} 를 쓰라고 거절한다(2026-12-16 하나로 합침). */
    public static final String OLD_HANDOFF = "payment_handoff";
    public static final String REPORT = "payment_orders_report";
    private static final ShownCode NO_CODE = new ShownCode(Optional.empty(), Optional.empty());
    /** 맡긴 구매의 결제 인증을 넘긴 결과 글이다. */
    private static final String CHOICE_VERIFY_HANDED = "결제 인증 화면을 사람에게 넘겼다. 사람이 인증을 마치고 '다 했어요' 를 누를 때까지 그 화면을 누르거나 입력하지 않는다. "
        + "사용자에게 대화의 결제 카드에서 화면을 열어 인증을 마쳐 달라고 한 문장으로 알린다.";
    private static final String UNATTENDED = "사람이 지켜보지 않는 실행이라 결제를 넘기지 않는다. 결제하지 말고 결과에 결제가 남았다고 적는다.";
    private static final String UNATTENDED_SCREEN = "카드를 보일 사람이 없는 실행이라 화면을 넘기지 않았다. 그 일을 멈추고 결과에 사람이 할 화면이 남았다고 적는다.";

    /** 결제수단 관리처럼 비밀번호만 다시 묻는 화면이 결제 화면으로 읽혔을 때의 방법이다. 서버는 구매로 맡은 일인지 보지 않고 넘기므로, 앞 글이 넘기지 말라고 하는 일에서도 쓴다. */
    private static final String NOT_PAYMENT_SCREEN = " 다만 지금 화면에 결제 단추가 없고 비밀번호만 다시 묻는다면, 맡은 일의 종류와 상관없이 browser_page_act 에 purchase 없이 "
        + "steps 를 비밀번호 확인 단추 ref 의 click 하나만 두고 handoff_required 를 true, handoff_reason 을 payment 로 보내 넘긴다. order 의 상품과 금액은 비운다. "
        + "이 넘기기도 거절됐을 때만 어느 화면에서 멈췄는지 사용자에게 알리고 그 일을 끝낸다.";

    private final McpBrowserTabTools browser;
    private final PaymentHandoffs handoffs;
    private final BrowserTabRequests requests;
    private final AgentExecutionRepository executions;
    private final SimpleAuthRequests simpleAuths;
    private final ServiceTimeProperties serviceTime;
    private final HandoffShownCodes shownCodes;


    /** 지금 화면을 사람에게 넘긴다. 결제 단추 앞의 주문서는 화면 조작 도구가 넘기므로 여기서는 결제 뒤의 인증 화면만 넘긴다(purchase-flow 스펙 REQ12). */
    @McpTool(name = HANDOFF, order = 112, lead = "Browser handoff of the screen to the user when stuck or before paying.", rules = McpToolRule.NOT_IN_CHECK)
    public McpToolResult handoff(McpCaller caller, BrowserHandoffArguments arguments) {
        if (RunSession.synthetic(caller.originExecution().hermesSessionId())) {
            // 격리 문항의 인증 넘기기는 제출 응답에서 시작하고, 주문서는 화면 조작 도구로 넘긴다
            throw new McpArgumentsRejected();
        }
        return switch (arguments.handoff()) {
            case BrowserHandoff.Payment payment -> payment(caller, payment);
            case BrowserHandoff.Screen screen -> screen(caller, screen);
        };
    }


    @McpTool(name = REPORT, order = 113, lead = "Report the order and payment history you read to check a payment result.", rules = McpToolRule.NOT_IN_CHECK)
    public McpToolResult report(McpCaller caller, PaymentOrdersReportArguments arguments) {
        if (unattended(caller)) {
            return refused(UNATTENDED);
        }
        PaymentOrdersReport report = arguments.report(serviceTime.zone());
        Long userId = caller.user().id();
        PaymentOrdersReport.Read read = report.read();
        return McpToolResult.text(read == null ? handoffs.report(userId, caller.executionId(), report.lookupId(), report.readable(), report.orders())
            : handoffs.report(userId, caller.executionId(), report.lookupId(), report.readable(), report.orders(), read.orders(), read.payments()));
    }


    /** 옛 결제 넘기기 이름으로 부른 호출이다. 도구를 하나로 합쳤으니 새 이름을 쓰라고 거절한다. */
    public static McpToolResult renamed() {
        return McpToolResult.failed(new PaymentToolFailure(PaymentToolStatus.RENAMED,
            "payment_handoff 는 browser_handoff 로 바뀌었다. 결제를 보낸 뒤의 본인 확인 화면은 browser_handoff 에 type 을 payment, stage 를 VERIFY 로 주어 넘긴다. 결제 단추 앞의 화면은 browser_page_act 의 handoff_required 로 넘긴다."),
            ToolFailureText.alternative("renamed", "browser_page_read 로 화면을 읽고 결과의 안내대로 넘긴다"));
    }


    private McpToolResult payment(McpCaller caller, BrowserHandoff.Payment payment) {
        if (unattended(caller)) {
            return refused(UNATTENDED);
        }
        return switch (payment.stage()) {
            case VERIFY -> {
                // 보낸 결제 뒤의 인증은 그 결제 묶음의 인증 넘기기로 넘긴다
                var verified = browser.choiceVerification(caller, payment.tab());
                if (verified.stopped() != null) {
                    yield BrowserToolAccess.typed(verified.stopped());
                }
                yield verified.opened() ? McpToolResult.text(CHOICE_VERIFY_HANDED + checkPhone(unconfirmed(caller, verified.tabId()))) : refused(verified.refusal());
            }
            case ORDER_SHEET -> {
                var sheet = browser.paymentTab(caller);
                yield sheet.stopped() != null ? BrowserToolAccess.typed(sheet.stopped()) : refused(sheet.refusal());
            }
        };
    }


    /**
     * 비서가 진행할 수 없는 화면을 사람에게 넘긴다(docs/features/browser/agent-browser/design.md 의 「사람에게 화면 넘기기」). 사람이 지켜보는 실행에서만
     * 받고, 지금 화면이 이 실행의 탭인지 읽어 확인한 뒤 대화의 넘기기 카드를 연다.
     */
    private McpToolResult screen(McpCaller caller, BrowserHandoff.Screen screen) {
        if (unattended(caller)) {
            return refused(UNATTENDED_SCREEN);
        }
        Optional<McpToolResult> readOnly = browser.screenHandoffScope(caller).map(BrowserToolAccess::typed);
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        var target = browser.screenTarget(caller, screen.tab());
        if (target.stopped() != null) {
            return BrowserToolAccess.typed(target.stopped());
        }
        if (target.refusal() != null) {
            return refused(switch (target.refusal()) {
                case NO_TAB -> "지금 화면을 확인하지 못해 넘기지 않았다. browser_page_read 로 화면을 다시 읽고 tab 을 current 로 다시 부른다.";
                case PAYMENT_HELD -> "결제 화면을 이미 사람에게 넘겼다. 다른 종류로 다시 넘기지 않는다. 사람이 결제 화면을 마칠 때까지 기다린다.";
                case PAYMENT_SCREEN -> "지금 화면은 결제 화면이라 이 도구로 넘기지 않는다. " + browser.paymentNext(caller) + NOT_PAYMENT_SCREEN;
                case PAYMENT_AUTH -> "지금 화면은 맡긴 구매의 결제 인증 화면이다. type 을 payment 로, stage 를 VERIFY 로 주어 다시 부른다.";
                case OTHER_TURN -> "다른 일이 브라우저를 쓰는 차례라 넘기지 않았다. browser_turn_wait 로 차례를 기다린 뒤 다시 부른다.";
            });
        }
        boolean userAsked = screen.type() == HandoffType.USER_ASKED;
        // 이미 넘긴 탭은 사람이 쥐고 있어 다시 읽지 않는다
        ShownCode shown = requests.handedOff(caller.user(), target.tab()) ? NO_CODE : shownCodes.before(caller, target.tab(), screen.message(), userAsked);
        if (shown.login().isPresent()) {
            return BrowserToolAccess.typed(shown.login().get());
        }
        if (screen.type().needsExplanation() && (screen.message() == null || screen.reason() == null)) {
            return refused("넘기기 전에 무엇이 막혔고 어느 조작이 실패했는지 reason 에, 사람이 해야 할 일을 message 에 각각 적는다.");
        }
        Optional<Instant> previous = unconfirmed(caller, target.tab());
        var result = requests.handOffScreen(caller.user(), caller.originExecution().id(), target.tab(), screen.type().need(), screen.message(), screen.reason(),
            userAsked);
        return switch (result) {
            case OPENED, ALREADY_OPEN -> McpToolResult.json(new ScreenHandedOff(PaymentToolStatus.HANDED_OFF, screen.type(), shown.code().orElse(null),
                "사람에게 화면을 넘겼다. " + shown.code().map(code -> BrowserShownCodes.TELL).orElse("") + "사람이 마치고 '다 했어요' 를 누르면 이어 가라는 메시지가 온다. 그 전에는 이 화면을 누르거나 다시 읽지 않는다. "
                    + "사용자에게 대화의 카드에서 화면을 열어 할 일을 마쳐 달라고 한 문장으로 알린다." + checkPhone(previous)));
            case NO_CONVERSATION -> refused(UNATTENDED_SCREEN);
            case LIMIT -> refused("같은 화면을 이미 두 번 넘겼다. 더 넘기지 않는다. 사용자에게 그 일을 멈췄다고 알린다.");
        };
    }


    /** 넘길 화면의 사이트에 앞서 보낸 간편인증 요청이 갔는지 모르면 그 요청을 보낸 때다. 맡긴 구매의 결제 인증은 확인과 넘기기가 한 번에 끝나 넘긴 뒤에 읽고, 나머지는 넘기기 전에 읽는다. */
    private Optional<Instant> unconfirmed(McpCaller caller, String tab) {
        return browser.handoffSite(caller, tab).flatMap(site -> simpleAuths.unconfirmedAt(caller.user(), site));
    }


    /** 갔는지 모르는 인증 요청을 알리는 글이다. 카드에는 서버가 같은 안내를 따로 보인다. 없으면 빈 글이다. */
    private String checkPhone(Optional<Instant> previous) {
        return previous.map(at -> " 이 사이트에 " + at.atZone(serviceTime.zone()).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS)
            + " 에 보낸 간편인증 요청이 갔는지 확인하지 못했다. 화면에서 새로 요청하면 두 번 갈 수 있으니, 휴대폰에 인증 요청이 왔는지 먼저 확인하고 "
            + "왔으면 화면에서 다시 누르지 말고 휴대폰에서 이어 가 달라고 함께 알린다.").orElse("");
    }


    /** 예약 작업이나 브리핑처럼 사람이 지켜보지 않는 트리의 호출인가. 루트 실행의 표시도 본다. */
    private boolean unattended(McpCaller caller) {
        return caller.unattended(executions::findById);
    }


    private static McpToolResult refused(String message) {
        return McpToolResult.failed(new PaymentToolFailure(PaymentToolStatus.REFUSED, message), ToolFailureText.alternative("refused", message));
    }
}
