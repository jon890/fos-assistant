package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.application.dto.ScreenTarget;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.domain.BrowserEffects;
import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.mcp.domain.ToolResultSize;
import com.bifos.assistant.browser.domain.BrowserNavigationException;
import com.bifos.assistant.browser.domain.CrashedTabException;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageLinks;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserClickReplies;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.browser.domain.WriteClickNames;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.mcp.tool.payment.application.dto.PaymentStep;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.LoginScreenGuard;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.browser.application.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressAsk;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.shared.util.ToolFailureText;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Order;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 요청자의 「내 브라우저」 탭을 보고 읽고 열고 닫으며, 쓰기가 아닌 누르기를 하고, 화면을 조작하는 MCP 도구다
 * (docs/features/browser/agent-browser/design.md 의 「PR1 도구」, 「PR2 페이지 읽기」, 「PR4 화면 사진」, docs/features/browser/profile-browser-sync/design.md
 * 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 *
 * <p>브라우저는 늘 요청자({@link McpCaller#user()})의 것이고 인자로 사용자나 브라우저를 받지 않는다. 사용자와 관리자의 스위치가 모두 켜져야
 * 쓴다. 탭 열기와 닫기, 화면 안의 조작은 바로 하고, 결제와 증권 주문 단추는 사람에게 넘긴다. 먼저 살펴보기 트리에서는 꺼진 브라우저를
 * 켜지 않는다. 실패 글에 탭 제목과 주소를 넣지 않는다.
 *
 * <p>아침 브리핑 트리와 [이어 하기] 읽기 turn, 사건 살펴보기 트리의 호출은 {@link BriefingBrowserScope} 가 먼저 판정한다. 범위가 있는 루트는 그 웹 서비스의
 * 사이트만 열고 읽고, 범위가 없는 트리는 모두 거절한다(briefing-personalization 설계 「브리핑 트리의 브라우저 경계」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserTabTools implements BrowserClickReplies {
    /** 맡긴 구매의 누르기가 결제나 주문을 확정하는지 모델이 적는 인자다. */
    public static final String CONFIRMS_PAYMENT = "confirms_payment";
    static final String CONFIRMS_RULE = "이 누르기로 결제나 주문이 확정되면 true, 다음 화면으로 가거나 고르기만 하면 false, 모르면 true.";
    public static final String OPEN = BrowserScreenTools.OPEN;
    public static final String READ = BrowserScreenTools.READ;
    public static final String ACT = BrowserScreenTools.ACT;
    public static final String CLICK = BrowserScreenTools.CLICK;
    public static final String SCREENSHOT = BrowserScreenTools.SCREENSHOT;
    /** 한 번에 묶을 단계 수의 상한이다. */
    public static final int MAX_STEPS = 20;
    /** 고를 선택지 이름의 글자 수 상한이다. 읽기 결과의 선택지 이름 상한과 같다. */
    public static final int MAX_OPTION = 80;
    /** 한 단계에 넣을 글의 글자 수 상한이다. 글 초안 한 편이 들어가는 길이다. */
    public static final int MAX_TEXT = 5000;
    /** 열 주소의 글자 수 상한이다. 카드가 읽을 수 있는 길이다. */
    public static final int MAX_URL = 2000;
    /** 열기, 읽기, 누르기, 조작이 받는 선택 인자 이름이다. 무엇을 위한 조작인지 한 줄이고 작업 과정에 보인다(multi-task-card 설계 「작업 과정과 조작 수」). */
    public static final String PURPOSE = "purpose";
    /** {@link #PURPOSE} 의 글자 수 상한이다. 저장은 가린 뒤 더 짧게 자른다. */
    public static final int MAX_PURPOSE = 200;
    /** 읽을 때 찾을 요소 이름의 글자 수 상한이다. 화면의 요소 이름 상한과 같다. */
    public static final int MAX_FIND = 80;
    /** 누르면 생길 일({@link MoneyPress#effect()})의 글자 수 상한이다. */
    public static final int MAX_EFFECT = 200;
    /** 범위가 있는 루트가 브라우저를 켤 자리를 기다리며 다시 켜 보는 간격이다. */
    private static final Duration CAPACITY_RETRY = Duration.ofSeconds(2);
    private static final String HELD_NEXT = "결제 화면을 이미 사람에게 넘겼다. 화면을 누르거나 옮기지 않고 사람이 마칠 때까지 기다린다.";
    /** 로그인은 끝났는데 탭이 작업 주소로 돌아가지 못했을 때 읽기 결과에 넣는 글이다. 브라우저 이미지의 문구와 따로 배포되므로 여기 둔다. */
    private static final String LEFT_ON_LOGIN = "사용자가 이 사이트의 로그인을 마쳤지만 원래 보던 화면으로 돌아가지 못했다. 로그인 화면이 그대로 남아 있을 수 있다. "
        + "이 화면만 보고 로그인이 필요하다고 판단하거나 browser_login_needed 를 부르지 않는다. browser_page_open 으로 하던 일의 주소를 다시 열고 browser_page_read 로 읽은 뒤 판단한다.";
    /** 다른 결제 신호 없이 결제 단추와 낼 금액만 보여 잠근 화면의 규칙 코드다. 브라우저 서비스가 정한다. */
    private static final String DUE_ONLY = "payment_submit:due";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final BrowserAgentControl control;
    private final BrowserTabControl tabs;
    private final BrowserTabRequests requests;
    private final BrowserToolSites toolSites;
    private final BrowserRunFrames runFrames;
    private final BrowserPageActs acts;
    private final BrowserToolAccess access;
    private final BrowserPurchaseGrant purchase;
    private final RunWorkLogs runWorkLogs;
    private final TaskKnowledgeTrail taskKnowledgeTrail;
    private final BrowserOwnedSites ownedSites;
    private final LoginScreenGuard loginGuard;
    private final BriefingBrowserScope briefingScope;
    private final McpBrowserClicks clicks;
    private final McpBrowserTabDefinitions resources;
    private final McpBrowserActPlan actPlan;
    private final BrowserSiteTerms siteTerms;
    private final BrowserWorkPages workPages;
    private final BrowserReadNotices readNotices;
    private final MoneyPressGate moneyGate;


    /**
     * 권한과 차례를 먼저 확인한 뒤 지금 화면을 읽는 도구를 돌린다. 지금 화면은 브라우저 서비스가 읽으면서 고르므로 탭을 먼저 찾지 않는다. 거절하면 서비스에
     * 아무것도 보내지 않는다.
     */
    private Map<String, Object> onScreen(McpCaller caller, Supplier<Map<String, Object>> action) {
        return onScreen(caller, resources.text(BrowserToolText.DONE_SCREEN_UNREAD), action);
    }


    private Map<String, Object> onScreen(McpCaller caller, String failed, Supplier<Map<String, Object>> action) {
        try {
            try {
                return tabs.withScreenAccess(caller.browserKey(), () -> ready(caller).orElseGet(action));
            } catch (ApiException ex) {
                // 로그인 카드가 끝나며 잠금을 놓는 사이에 겹쳤다. 화면 작업 잠금 밖에서 풀리기를 기다려 한 번 더 한다
                if (ex.code() != ErrorCode.BROWSER_LOGIN_BUSY || !tabs.awaitLoginReleased(caller.browserKey())) {
                    throw ex;
                }
                return tabs.withScreenAccess(caller.browserKey(), () -> ready(caller).orElseGet(action));
            }
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                return actPlan.loginInProgress();
            }
            if (ex.code() == ErrorCode.BROWSER_UNAVAILABLE) {
                return unavailable();
            }
            throw ex;
        } catch (RuntimeException ex) {
            return cdpFailure(caller, ex, failed);
        }
    }


    /** 지금 화면의 보이는 글과 누를 수 있는 요소를 읽는다. 화면을 바꾸지 않고 카드를 띄우지 않는다. */
    public Map<String, Object> read(McpCaller caller) {
        return read(caller, null, Asked.NONE);
    }


    /** @param find 요소가 많아 목록에서 빠진 것도 담을 이름. 찾지 않으면 null 이다 */
    public Map<String, Object> find(McpCaller caller, String find) {
        return read(caller, null, new Asked(find, null));
    }


    /** @param textFrom 잘린 앞 읽기가 {@code page_text_next} 로 준 위치. 그 자리부터 이어 읽는다 */
    public Map<String, Object> readOn(McpCaller caller, String textFrom) {
        return read(caller, null, new Asked(null, textFrom));
    }


    /** 화면을 읽을 때 비서가 함께 준 것이다. 둘 다 없거나 하나만 있다. */
    private record Asked(String find, String textFrom) {
        private static final Asked NONE = new Asked(null, null);
    }


    private Map<String, Object> read(McpCaller caller, String tabId, Asked asked) {
        return runTool(caller, READ, () -> scoped(caller, true, root -> onScreen(caller, () -> readPage(caller, tabId, root, asked))));
    }


    /**
     * 마지막 선택으로 맡긴 구매의 결제 인증 화면을 그 결제 묶음의 인증 넘기기로 넘긴다. 이 흐름은 주문서 넘기기를 받지 않지만, 보낸 결제 제출 뒤 늦게 뜨거나 다른
     * 창에 뜬 인증은 사람이 마칠 길이 있어야 한다(사용자 결정 2026-12-15, 2026-12-16). 넘겼으면 그 탭이다.
     */
    public PaymentTabResult choiceVerification(McpCaller caller, String requested) {
        if (!purchase.usesChoice(caller) || refuseWrite(caller).isPresent()) {
            return paymentTabRefused("맡긴 구매의 결제 인증 화면이 아니다. 사람이 연 대화에서 화면을 다시 읽고 확인한다.");
        }
        if (actPlan.paymentHeld(caller).isPresent()) {
            return paymentTabRefused(HELD_NEXT);
        }
        return tabs.withScreenAccess(caller.browserKey(), () -> {
            Optional<Map<String, Object>> stopped = ready(caller);
            if (stopped.isPresent()) {
                return new PaymentTabResult(null, null, stopped.get());
            }
            String expected = "current".equals(requested) ? null : requested;
            ScreenRead screen = handoffRead(caller, expected);
            Optional<String> dialog = screen == null ? handPaymentDialog(caller, expected) : Optional.empty();
            if (dialog.isPresent()) {
                return new PaymentTabResult(dialog.get(), null);
            }
            if (screen != null && !screen.read().authenticationRequired() && purchase.paymentStep(caller, screen) == PaymentStep.IDENTITY) {
                return paymentTabRefused(resources.text(BrowserToolText.PURCHASE_WINDOW_READ));
            }
            Optional<String> unsure = screen == null ? unsureDialog(caller) : Optional.empty();
            if (unsure.isPresent()) {
                return paymentTabRefused(unsure.get());
            }
            if (screen == null || !purchase.handChoiceVerification(caller, screen)) {
                return paymentTabRefused("보낸 결제 뒤의 결제 인증 화면이 아니라 넘기지 않았다. 결제와 무관한 본인 인증이면 browser_handoff 에 type identity 로 넘긴다.");
            }
            return new PaymentTabResult(screen.tabId(), null);
        });
    }


    /**
     * 맡긴 구매의 화면을 막은 확인 창을 방금 다시 읽어 넘겨준다. 만난 창이 없거나 이 실행이 다룰 화면이 아니면 빈 값이다. 답해도 되는 탭인지는 {@code answer} 가 본다.
     * 글을 비서에게 전하는 읽기라 알림창은 닫는다. 닫지 않는 읽기에는 서비스가 창의 글을 주지 않는다. 닫은 알림창만 있으면 남은 창 없이 넘긴다.
     *
     * @param stopped 차례가 아니거나 사람이 가져가 멈춘 도구 결과를 답으로 옮긴다. 멈춘 일을 이미 적었을 수 있어 버리지 않는다
     * @param answer 창을 본 화면과 지금 플러그인이 맡는 사이트로 답을 정하고 보낸다. 화면 작업 안에서 돈다
     */
    public <T> Optional<T> onPurchaseDialog(McpCaller caller, Function<Map<String, Object>, T> stopped, BiFunction<ScreenRead, List<OwnedSite>, T> answer) {
        if (!purchase.usesChoice(caller) || !purchase.attended(caller) || refuseWrite(caller).isPresent() || actPlan.paymentHeld(caller).isPresent()) {
            return Optional.empty();
        }
        try {
            return tabs.withScreenAccess(caller.browserKey(), () -> {
                Optional<Map<String, Object>> refused = access.turn(caller).or(() -> ready(caller));
                if (refused.isPresent()) {
                    return refused.map(stopped);
                }
                Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
                if (sites.isEmpty()) {
                    return Optional.empty();
                }
                ScreenRead read = tabs.read(caller.browserKey(), caller.browserTabScope(), sites.get());
                ScreenRead screen = blockedNow(caller, read) ? read : read.with(read.dialogs().closedOnly());
                return PageDialogs.NONE.equals(screen.dialogs()) ? Optional.empty() : Optional.of(answer.apply(screen, sites.get()));
            });
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                throw ex;
            }
            // 사람이 쥐었다는 거절은 읽기와 답하기 모두 창에 답을 보내기 전에만 나온다
            return Optional.of(stopped.apply(humanHeld(caller, "확인 창에 답하지 않았다")));
        }
    }


    /** 확인 창에 막혀 읽지 못하는 지금 화면이다. 창에 막힌 것이 아니거나 그 사이 화면이 바뀌었으면 null 이다. */
    private ScreenRead dialogScreen(McpCaller caller, List<OwnedSite> sites) {
        ScreenRead screen = tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites);
        return blockedNow(caller, screen) ? screen : null;
    }


    private boolean blockedNow(McpCaller caller, ScreenRead screen) {
        return screen.read().status() == PageReadStatus.DIALOG_OPEN && screen.tabId() != null
            && tabs.current(caller.browserKey()).filter(page -> page.id().equals(screen.tabId())).isPresent();
    }


    /** 결제를 보낸 뒤 확인 창에 막힌 지금 화면의 탭이다. 그런 화면이 아니면 빈 값이다. */
    private Optional<String> paymentDialog(McpCaller caller) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        ScreenRead screen = sites.isEmpty() || !purchase.awaitingPayment(caller) ? null : dialogScreen(caller, sites.get());
        return Optional.ofNullable(screen).map(ScreenRead::tabId).filter(tab -> purchase.dialogStep(caller, tab) == PaymentStep.VERIFY);
    }


    /** 결제를 보낸 뒤 확인 창에 막혔는데 이 결제의 화면인지 알 수 없으면 할 일이다. 수락하거나 사람에게 넘기면 새 결제가 될 수 있다. 그런 화면이 아니면 빈 값이다. */
    private Optional<String> unsureDialog(McpCaller caller) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        ScreenRead screen = sites.isEmpty() || !purchase.awaitingPayment(caller) ? null : dialogScreen(caller, sites.get());
        return Optional.ofNullable(screen).filter(each -> purchase.dialogStep(caller, each.tabId()) == PaymentStep.ORDERS)
            .map(each -> resources.text(BrowserToolText.PURCHASE_DIALOG_UNSURE_NEXT) + ".");
    }


    /** 보낸 결제 뒤에 뜬 확인 창에 비서가 답하지 못하면 그 화면을 결제 묶음의 넘기기로 넘긴다. 넘긴 탭이고, 그런 화면이 아니면 빈 값이다. */
    private Optional<String> handPaymentDialog(McpCaller caller, String expected) {
        return paymentDialog(caller).filter(tab -> expected == null || expected.equals(tab)).filter(tab -> purchase.handPaymentWindow(caller, tab, false));
    }


    /** 승인한 제출의 화면을 지금 보고 있으면 그 탭이고, 그 제출로 새로 생긴 결제 문서면 문서도 준다. 본인 정보를 넣거나 사람에게 넘기기 직전에 다시 읽어 확인한다. */
    public PaymentTabResult choicePaymentWindow(McpCaller caller) {
        if (!purchase.usesChoice(caller) || refuseWrite(caller).isPresent()) {
            return paymentTabRefused("맡긴 구매의 결제 창이 아니다. 사람이 연 대화의 구매에서만 쓴다.");
        }
        if (actPlan.paymentHeld(caller).isPresent()) {
            return paymentTabRefused(HELD_NEXT);
        }
        return tabs.withScreenAccess(caller.browserKey(), () -> {
            Optional<Map<String, Object>> stopped = ready(caller);
            if (stopped.isPresent()) {
                return new PaymentTabResult(null, null, stopped.get());
            }
            ScreenRead screen = handoffRead(caller, null);
            Optional<String> unsure = screen == null ? unsureDialog(caller) : Optional.empty();
            if (unsure.isPresent()) {
                return paymentTabRefused(unsure.get());
            }
            // 창에 막힌 화면은 여기서 받지 못하고 결제 넘기기의 인증 단계가 받는다
            PaymentStep step = screen != null ? purchase.paymentStep(caller, screen) : paymentDialog(caller).isPresent() ? PaymentStep.VERIFY : PaymentStep.NONE;
            if (step != PaymentStep.IDENTITY) {
                return paymentTabRefused("지금 화면은 승인한 결제가 연 창으로 확인되지 않아 본인 정보를 넣지 않았다. " + (step == PaymentStep.VERIFY
                    ? resources.text(BrowserToolText.PURCHASE_VERIFY_MESSAGE)
                    : step == PaymentStep.SHEET ? resources.text(BrowserToolText.PURCHASE_SHEET_NEXT) + "."
                        : "browser_page_read 로 화면을 다시 확인하고, 결제 창이 아니면 주문 내역으로 결과를 확인한다."));
            }
            return new PaymentTabResult(screen.tabId(), null, purchase.paymentDocument(caller, screen).isPresent() ? screen.documentOpened() : null);
        });
    }


    /**
     * 화면 넘기기를 막는 읽기 전용 범위의 거절이다. 브리핑의 웹 서비스 읽기와 그 [이어 하기] 읽기는 사람에게 조작을 부탁하는 흐름으로 바꾸지 않는다. 간편인증 카드와
     * 같은 판정이다. 막지 않으면 비어 있다.
     */
    public Optional<Map<String, Object>> screenHandoffScope(McpCaller caller) {
        return access.readOnlyScope(caller, "화면을 사람에게 넘기지 않았다");
    }


    /** 그 실행이 마지막 선택으로 구매를 맡긴 흐름인가. */
    public boolean usesChoice(McpCaller caller) {
        return purchase.usesChoice(caller);
    }


    /** 승인한 결제를 보낸 뒤의 화면을 다른 방법으로 넘기려 할 때 대신 할 일이다. 넘기지 않는 까닭이 그런 화면이 아니면 빈 값이다. */
    public Optional<String> afterSubmitNext(ScreenTarget.Refusal refusal) {
        return Optional.ofNullable(refusal).map(each -> switch (each) {
            case PAYMENT_WINDOW -> resources.text(BrowserToolText.PURCHASE_WINDOW_READ);
            case PAYMENT_AUTH -> resources.text(BrowserToolText.PURCHASE_VERIFY_MESSAGE);
            case PAYMENT_CHECKING -> ordersMessage(PaymentStep.ORDERS);
            case PAYMENT_SHEET -> ordersMessage(PaymentStep.SHEET);
            case PAYMENT_DIALOG_UNSURE -> resources.text(BrowserToolText.PURCHASE_DIALOG_UNSURE_NEXT) + ".";
            default -> null;
        });
    }


    /** 마지막 선택 방식의 실행이 결제 화면에서 할 일이다. 사람에게 넘긴 동안에는 화면을 옮기면 사람이 하던 결제가 끊기므로 기다리게 한다. 이전 방식이면 비어 있다. */
    public Optional<String> paymentScreenNext(McpCaller caller) {
        if (purchase.usesChoice(caller) && actPlan.paymentHeld(caller).isPresent()) {
            return Optional.of(HELD_NEXT);
        }
        return purchase.paymentScreenNext(caller);
    }


    /**
     * 결제 단추 앞의 화면은 {@code browser_page_act} 의 {@code handoff_required} 로만 넘긴다. 넘기기 도구로 부르면 넘기지 않고 그 방법을 알려 준다. 넘길 수 없는
     * 실행이거나 이미 넘겼으면 그 까닭을 먼저 준다.
     */
    public PaymentTabResult paymentTab(McpCaller caller) {
        if (screenHandoffScope(caller).isPresent()) {
            // 읽기만 하는 범위는 화면 넘기기와 같은 안내로 거절한다
            return paymentTabRefused("브리핑의 웹 서비스를 읽기만 하는 일이라 화면을 사람에게 넘기지 않았다. 이 서비스는 그만 읽고 읽지 못했다고 알린다.");
        }
        Optional<Map<String, Object>> blocked = refuseWrite(caller);
        if (blocked.isPresent()) {
            return new PaymentTabResult(null, null, blocked.get());
        }
        if (actPlan.paymentHeld(caller).isPresent()) {
            return paymentTabRefused(HELD_NEXT);
        }
        return tabs.withScreenAccess(caller.browserKey(), () -> ready(caller).map(stopped -> new PaymentTabResult(null, null, stopped))
            .orElseGet(() -> paymentTabRefused("이 도구로는 결제 화면을 넘기지 않는다. " + paymentNext(caller))));
    }


    /** 결제 화면을 만났을 때의 다음 행동이다. 화면 읽기, 누르기와 조작의 거절, 화면 넘기기의 거절이 모두 이 글을 쓴다. 마지막 선택 방식은 지금 단계에서 할 일을 준다. */
    public String paymentNext(McpCaller caller) {
        return paymentScreenNext(caller).orElseGet(() -> McpBrowserActPlan.paymentNext(resources, purchase.awaitingResult(caller)));
    }


    /**
     * 사람에게 넘길 지금 화면의 탭이거나 넘기지 않는 까닭이다. 브라우저에는 화면이 하나뿐이라 지금 화면의 탭을 쓴다. {@code current} 가 아니면 그 탭이 지금
     * 화면일 때만 준다. 결제 넘기기가 열려 있거나, 다른 일이 차례를 쥐었거나, 지금 화면이 주문서나 결제 인증 화면이면 넘기지 않는다. 결제 화면은 결제 추적이 있는
     * {@code type: payment} 로 넘겨야 하기 때문이다. 이미 넘겨 사람이 쥔 화면은 읽지 않고 같은 카드를 가리키게 탭만 준다.
     */
    public ScreenTarget screenTarget(McpCaller caller, String requested) {
        if (actPlan.paymentHeld(caller).isPresent()) {
            return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_HELD);
        }
        if (access.otherHoldsTurn(caller)) {
            return ScreenTarget.refused(ScreenTarget.Refusal.OTHER_TURN);
        }
        Optional<String> tab = tabs.current(caller.browserKey()).map(CdpTarget::id).filter(id -> "current".equals(requested) || id.equals(requested));
        if (tab.isEmpty()) {
            return ScreenTarget.refused(ScreenTarget.Refusal.NO_TAB);
        }
        if (requests.handedOff(caller.user(), tab.get())) {
            // 이미 넘긴 탭이다. 사람이 쥐어 차례나 읽기가 막혀도 새 카드 없이 그 카드를 가리킨다
            return new ScreenTarget(tab.get(), null);
        }
        return checkScreen(caller, tab.get());
    }


    /**
     * 일반 화면 도구처럼 차례를 청한 뒤 지금 화면을 읽어 주문서나 결제 인증 화면인지 본다. 인증 화면은 구매를 맡긴 탭일 때만 결제 인증으로 본다. 차례가 아니면 넘기지 않는다. 다른 일의 화면을 자기 대화의 카드로
     * 넘겨 그 일의 읽기와 조작까지 막지 않게 하려는 것이다. 결제 경계라 확인하지 못하면 막는 쪽으로 기운다. 준비 확인이 거절되면 그 답을 그대로 주고, 읽지 못하면 넘기지 않고
     * 화면을 다시 읽으라고 한다. 이미 넘긴 탭은 부르는 쪽이 이 확인 전에 그 카드를 가리킨다.
     */
    private ScreenTarget checkScreen(McpCaller caller, String tab) {
        try {
            return tabs.withScreenAccess(caller.browserKey(), () -> {
                Optional<Map<String, Object>> stopped = ready(caller);
                if (stopped.isPresent()) {
                    // 차례를 청하다 멈춘 일을 적었을 수 있다. 다시 부르라고 답하지 않고 그 답을 그대로 준다
                    return new ScreenTarget(null, null, stopped.get());
                }
                ScreenRead screen = handoffRead(caller, tab);
                if (screen == null) {
                    return target(tab, checkDialog(caller, tab));
                }
                PaymentStep step = purchase.shownStep(caller, screen);
                if (step == PaymentStep.IDENTITY) {
                    return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_WINDOW);
                }
                if (step == PaymentStep.VERIFY) {
                    return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_AUTH);
                }
                if (step == PaymentStep.SHEET) {
                    return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_SHEET);
                }
                if (screen.read().paymentScreen()) {
                    return ScreenTarget.refused(step == PaymentStep.ORDERS ? ScreenTarget.Refusal.PAYMENT_CHECKING : ScreenTarget.Refusal.PAYMENT_SCREEN);
                }
                // 인증 칸은 결제와 무관한 본인 확인에도 뜬다. 누르기 경로와 같은 판정으로 그 실행의 구매 상태가 결제 인증이라 할 때만 막는다
                return target(tab, purchase.paymentAuthentication(caller, screen) ? ScreenTarget.Refusal.PAYMENT_AUTH : null);
            });
        } catch (RuntimeException ex) {
            log.debug("넘길 화면을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return ScreenTarget.refused(ScreenTarget.Refusal.NO_TAB);
        }
    }


    private static ScreenTarget target(String tab, ScreenTarget.Refusal refusal) {
        return refusal == null ? new ScreenTarget(tab, null) : ScreenTarget.refused(refusal);
    }


    /**
     * 확인 창이 떠 있어 읽지 못하는 화면이면 넘긴다. 창에 답하는 것이 사람의 일이라 막으면 사람이 이어 갈 길이 없다. 맡긴 구매와 이어진 탭도 이 카드로
     * 넘긴다. 마지막 선택으로 맡긴 구매의 결제를 보낸 뒤면 결제 추적이 없는 이 카드 대신 결제 넘기기로 넘기게 한다. 그 밖의 까닭으로 읽지 못했으면 넘기지 않는다.
     */
    private ScreenTarget.Refusal checkDialog(McpCaller caller, String tab) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ScreenTarget.Refusal.NO_TAB;
        }
        ScreenRead screen = tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites.get());
        Optional<CdpTarget> page = tabs.current(caller.browserKey());
        if (screen.read().status() != PageReadStatus.DIALOG_OPEN || !tab.equals(screen.tabId()) || page.isEmpty() || !tab.equals(page.get().id())) {
            return ScreenTarget.Refusal.NO_TAB;
        }
        if (!purchase.usesChoice(caller) || !purchase.awaitingPayment(caller) || !purchase.purchaseRelated(caller, tab, page.get().url())) {
            return null;
        }
        return purchase.dialogStep(caller, tab) == PaymentStep.ORDERS ? ScreenTarget.Refusal.PAYMENT_DIALOG_UNSURE : ScreenTarget.Refusal.PAYMENT_AUTH;
    }


    /** 사람에게 넘길 탭의 사이트(등록 도메인)다. 그 탭이 지금 화면이 아니거나 읽지 못하면 비어 있다. 넘기기를 막는 데 쓰지 않는다. */
    public Optional<String> handoffSite(McpCaller caller, String tab) {
        try {
            return tabs.current(caller.browserKey()).filter(page -> tab.equals(page.id())).flatMap(page -> LoginSites.urlSite(page.url()));
        } catch (RuntimeException ex) {
            log.warn("넘길 화면의 사이트를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private static PaymentTabResult paymentTabRefused(String refusal) {
        return new PaymentTabResult(null, refusal);
    }


    public Map<String, Object> read(McpCaller caller, String tabId) {
        return scoped(caller, true, root -> ready(caller).orElseGet(() -> readPage(caller, tabId, root, Asked.NONE)));
    }


    /**
     * 범위 판정을 먼저 지난 뒤 도구를 돌린다. 범위가 없는 트리면 거절하고, 범위가 있는 루트가 지금 화면을 다루는 도구({@code screen})를 부르면 이 루트가 연
     * 화면인지와 마감을 본다. 판정하지 않는 실행은 {@code root} 가 null 이다.
     */
    private Map<String, Object> scoped(McpCaller caller, boolean screen, Function<BrowserScopeRoot, Map<String, Object>> action) {
        BrowserScopeAccess judged = briefingScope.access(caller);
        if (judged.refusal() != null) {
            return judged.refusal();
        }
        if (judged.scoped() && screen) {
            Optional<Map<String, Object>> refused = briefingScope.beforeScreen(judged.root(), caller.browserKey());
            if (refused.isPresent()) {
                return refused.get();
            }
        }
        return action.apply(judged.root());
    }


    private Map<String, Object> readPage(McpCaller caller, String tabId, BrowserScopeRoot root, Asked asked) {
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead screen = readPage(caller, tabId, failure, false, root, asked);
        if (screen == null) {
            return failure;
        }
        String find = asked.find();
        PageRead read = screen.read();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("site", read.site());
        PageLinks.putScreen(body, screen);
        boolean canUsePurchase = root == null && !access.writeBlocked(caller) && actPlan.paymentHeld(caller).isEmpty();
        // 승인한 제출이 연 결제 창은 비서가 본인 정보를 넣거나 그 창을 넘겨 마친다. 주문 내역이나 일반 넘기기를 안내하면 그 단계를 건너뛴다
        PaymentStep step = canUsePurchase ? purchase.shownStep(caller, screen) : PaymentStep.NONE;
        boolean window = step == PaymentStep.IDENTITY;
        if (window) {
            body.put("message", (purchase.paymentDocument(caller, screen).isPresent() ? BrowserPurchaseGrant.WINDOW_READ : BrowserPurchaseGrant.WINDOW_UNSURE)
                + purchase.confirmationNext(caller, screen).orElse(""));
        } else if (DUE_ONLY.equals(read.paymentRule())) {
            body.put("message", dueScreenMessage(caller, screen, step));
        } else if (step == PaymentStep.ORDERS || step == PaymentStep.SHEET) {
            body.put("message", ordersMessage(step) + purchase.confirmationNext(caller, screen).orElse(""));
        } else if (read.paymentScreen()) {
            Optional<String> choiceNext = paymentScreenNext(caller);
            if (choiceNext.isEmpty()) {
                body.put("payment_handoff_required", true);
            }
            body.put("message", "결제 화면이다. " + choiceNext.orElseGet(() -> paymentNext(caller)));
        }
        // 약관으로 AI 접속을 금지한 사이트면 안내 규칙을 넣는다(login-keep 설계 「약관 안내」)
        siteTerms.forHost(caller, read.site()).ifPresent(terms -> body.put("site_terms", terms));
        body.put("title", read.title());
        noteLeftOnLogin(caller, screen, body);
        body.put("page_text", read.text());
        body.put("page_text_truncated", read.textTruncated());
        ScreenRead.TextRest rest = screen.textRest();
        if (!rest.next().isEmpty()) {
            body.put("page_text_next", rest.next());
        }
        List<String> notices = new ArrayList<>();
        if (rest.restarted()) {
            body.put("page_text_restarted", true);
            notices.add(resources.text(BrowserToolText.PAGE_TEXT_RESTARTED));
        }
        if (rest.changed()) {
            body.put("page_text_changed", true);
            notices.add(resources.text(BrowserToolText.PAGE_TEXT_CHANGED));
        }
        if (read.textTruncated() && rest.next().isEmpty()) {
            notices.add(resources.text(BrowserToolText.PAGE_TEXT_UNREAD));
        }
        if (!notices.isEmpty()) {
            body.put("page_text_notice", String.join(" ", notices));
        }
        purchase.remember(caller, screen);
        boolean available = canUsePurchase && purchase.available(caller, screen);
        if (window) {
            available = false;
        } else if (step == PaymentStep.VERIFY || canUsePurchase && purchase.paymentAuthentication(caller, screen)) {
            body.put("payment_handoff_required", true);
            body.put("message", resources.text(BrowserToolText.PURCHASE_VERIFY_MESSAGE) + purchase.confirmationNext(caller, screen).orElse(""));
            available = false;
        } else if (available && read.authenticationRequired() && !read.paymentScreen()) {
            toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.identityRule(caller, read));
            return McpBrowserActPlan.identityRequired();
        } else if (read.paymentScreen()) {
            available = false;
        } else if (available) {
            body.put("purchase_available", true);
        }
        var readableFields = read.hasFieldValues() ? loginGuard.readableFields(caller, screen) : Set.<String>of();
        List<String> found = find == null ? List.of() : read.refsNamed(find);
        PageLinks links = PageLinks.of(screen, read.modelElements(available, root == null ? null : WriteClickNames::write, readableFields), found);
        links.putElements(body);
        body.put("elements_truncated", read.elementsTruncated());
        if (find != null) {
            body.put("found", found);
        }
        boolean received = readNotices.received(caller);
        body.put("notice", resources.text(received ? BrowserToolText.NOTICE_PAGE_AGAIN : BrowserToolText.NOTICE_PAGE));
        String result = fitted(body, links, screen);
        // 상한보다 긴 결과는 Hermes 가 미리보기로 바꿔 끝의 안내문이 모델에 닿지 않을 수 있다
        if (!received && ToolResultSize.overLimit(result) <= 0) {
            readNotices.gave(caller);
        }
        return McpToolService.success(result);
    }


    /** 읽기 결과를 글로 만든다. Hermes 가 미리보기로 바꿀 만큼 길면 주소부터 뺀다. */
    private String fitted(Map<String, Object> body, PageLinks links, ScreenRead screen) {
        String result = JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, body, screen.dialogs()));
        int over = ToolResultSize.overLimit(result);
        if (over <= 0) {
            return result;
        }
        links.shortened(over).putElements(body);
        return JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, body, screen.dialogs()));
    }


    /** 로그인을 마쳤지만 작업 주소로 돌아가지 못하고 남은 화면이면 그 사실과 다음 행동을 결과에 적는다. 로그인됐는지는 새로 연 화면을 보고 비서가 정한다. */
    private void noteLeftOnLogin(McpCaller caller, ScreenRead screen, Map<String, Object> body) {
        if (workPages.leftOnLogin(caller.browserKey(), screen.tabId(), screen.documentUrl())) {
            body.put("login_notice", LEFT_ON_LOGIN);
        }
    }


    /**
     * 결제 단추와 낼 금액만 보여 잠근 화면의 안내다. 예매는 고르는 화면에 둘이 함께 있다. 마지막 선택 흐름은 결제 화면과 같은 다음 할 일을 준다.
     */
    private String dueScreenMessage(McpCaller caller, ScreenRead screen, PaymentStep step) {
        if (purchase.awaitingResult(caller) && actPlan.paymentHeld(caller).isEmpty()) {
            return ordersMessage(step) + purchase.confirmationNext(caller, screen).orElse("");
        }
        return "결제 단추와 낼 금액이 함께 보여 이 화면은 누르지 않는다. 화면이 잠긴 것이지 실패가 아니다. " + paymentScreenNext(caller)
            .orElse("읽은 조건과 금액으로 맡은 지시의 다음 구매 단계를 이어 간다. "
                + "사용자가 결제 화면을 넘겨 달라고 했으면 notice 에 적힌 돈이 나가는 단추를 넘기는 방법을 따른다. 조회만 맡았으면 읽은 내용으로 답한다.");
    }


    private String ordersMessage(PaymentStep step) {
        return resources.text(BrowserToolText.PURCHASE_CHECKING_NOTICE) + " "
            + resources.text(step == PaymentStep.SHEET ? BrowserToolText.PURCHASE_SHEET_NEXT : BrowserToolText.PURCHASE_CHECKING_NEXT) + ".";
    }


    /** 그 탭의 보이는 영역을 찍어 그림 조각으로 돌려준다(「PR4 화면 사진」). 카드를 띄우지 않는다. 사진은 저장하지 않는다. */
    public Map<String, Object> screenshot(McpCaller caller) {
        return runTool(caller, SCREENSHOT, () -> scoped(caller, true, root -> onScreen(caller, () -> screenshotPage(caller, null, root))));
    }


    public Map<String, Object> screenshot(McpCaller caller, String tabId) {
        return scoped(caller, true, root -> ready(caller).orElseGet(() -> screenshotPage(caller, tabId, root)));
    }


    private Map<String, Object> screenshotPage(McpCaller caller, String tabId, BrowserScopeRoot root) {
        Map<String, Object> failure = new LinkedHashMap<>();
        ScreenRead screen = readPage(caller, tabId, failure, true, root, Asked.NONE);
        if (screen == null) {
            return failure;
        }
        PageRead shot = screen.read();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("site", shot.site());
        noteLeftOnLogin(caller, screen, body);
        body.put("notice", resources.text(BrowserToolText.NOTICE_SHOT));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text",
            JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, body, screen.dialogs()))),
            Map.of("type", "image", "mimeType", "image/jpeg", "data", shot.image())));
        result.put("isError", false);
        return result;
    }


    /**
     * @param paymentHandoff 모델이 마지막 단추를 누르는 순간 돈이 나가는 단추로 판단해 넘겼다. 넘긴 카드를 결제 묶음으로 만든다
     * @param confirms 이 누르기로 결제나 주문이 확정되는지 모델이 적은 값. 보낸 결제의 결과를 기다리는 동안만 꼭 적는다. 적지 않았으면 null 이다
     * @param sheet 결제로 넘길 때 비서가 화면에서 읽은 주문서 요약. 없으면 null
     * @param money 비서가 낸 누르기의 결과. 누르기나 고르기가 있는데 없으면 거절한다
     */
    public Map<String, Object> act(McpCaller caller, List<PageStep> steps, boolean handoff, boolean paymentHandoff, Boolean confirms,
        PaymentHandoffs.Order sheet, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, handoff, paymentHandoff, false, null, confirms, sheet, money)));
    }


    /**
     * 주문 준비라고 명시한 요청이다. 인자는 권한을 만들지 않으며 서버가 실행과 탭을 대조한다.
     *
     * @param confirms 이 누르기로 결제나 주문이 확정되는지 모델이 적은 값. 적지 않았으면 null 이다
     */
    public Map<String, Object> purchase(McpCaller caller, List<PageStep> steps, Boolean confirms, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, false, false, true, null, confirms, null, money)));
    }


    public Map<String, Object> submit(McpCaller caller, List<PageStep> steps, Order order, Boolean confirms, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, false, false, true, order, confirms, null, money)));
    }


    /**
     * 마지막 선택으로 맡긴 구매의 누르기가 결제나 주문을 확정하는지에 맞게 왔는지 본다. 어느 누르기가 확정하는지는 모델이 화면을 보고 정하고, 서버는 확정한다고 적은
     * 누르기를 승인한 제출이나 그 제출 뒤의 확인 한 번으로만 받는다. 이전 방식의 구매는 보지 않는다.
     */
    public Optional<Map<String, Object>> confirmationRefusal(McpCaller caller, List<PageStep> steps, Boolean confirms, boolean submitting) {
        if (!purchase.usesChoice(caller)) {
            return Optional.empty();
        }
        if (confirms == null) {
            return Optional.of(confirmationRefused("confirms_payment_required", "purchase=true 에 confirms_payment 가 빠져 아무것도 하지 않았다.",
                "같은 steps 에 confirms_payment 를 더해 다시 부른다. " + CONFIRMS_RULE));
        }
        if (!confirms) {
            return submitting ? Optional.of(confirmationRefused("confirms_payment_mismatch", "submission 이 있는데 confirms_payment 가 false 라 아무것도 하지 않았다.",
                "결제나 주문을 확정하는 누르기면 confirms_payment=true 로, 아니면 submission 을 빼고 다시 부른다.")) : Optional.empty();
        }
        if (!submitting && !purchase.awaitingPayment(caller)) {
            return Optional.of(confirmationRefused("submission_required", "결제나 주문을 확정하는 누르기는 submission 이 있어야 한다. 아무것도 하지 않았다.",
                "주문서를 browser_page_read 로 다시 읽고 마지막 선택과 비교한 뒤 클릭 하나와 confirms_payment=true, submission 으로 제출한다. 앞 단계를 같이 보냈으면 그 단계만 먼저 한다."));
        }
        if (steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK) {
            return Optional.of(confirmationRefused("confirm_alone", "결제나 주문을 확정하는 누르기는 클릭 하나로만 받는다. 아무것도 하지 않았다.",
                "다른 단계는 빼고 확정하는 클릭 하나만 다시 보낸다."));
        }
        return Optional.empty();
    }


    /**
     * 구매 조작이 아닌 누르기가 결제나 주문을 확정하는지 본다. 보낸 결제의 결과를 기다리는 동안은 사이트의 주문 단추를 서버가 알아보지 못할 수 있어 모델이 적게 하고,
     * 확정한다고 적으면 누르지도 넘기지도 않는다. 기다리는 결제가 없으면 적지 않은 누르기를 그대로 둔다.
     *
     * @param presses 이동만 하는 링크가 아닌 것을 누르거나 넘기는가
     * @param money 누르기의 결과. 돈이 나간다고 함께 적었으면 확정하는 누르기의 안내는 {@link MoneyPressGate} 가 맡는다
     * @param checking 결과를 기다리는 중이면 그 안내다. 필요할 때만 찾는다
     */
    public static Optional<Map<String, Object>> pressRefusal(boolean presses, Boolean confirms, boolean handoff, MoneyPress money,
        Supplier<Optional<Map<String, Object>>> checking) {
        if (!presses || Boolean.FALSE.equals(confirms)) {
            return Optional.empty();
        }
        var waiting = checking.get();
        if (confirms == null) {
            return waiting.map(ignored -> confirmationRefused("confirms_payment_required",
                "결제를 이미 보내고 결과를 기다리는 중이라 confirms_payment 가 빠진 누르기는 하지 않는다. 아무것도 하지 않았다.",
                "같은 steps 에 confirms_payment 를 더해 다시 부른다. " + CONFIRMS_RULE));
        }
        return waiting.isPresent() || handoff || money != null && money.kind() == MoneyPress.Kind.PAYMENT ? waiting : Optional.of(confirmationRefused("submission_required",
            "결제나 주문을 확정하는 누르기는 purchase=true 와 submission 이 있어야 한다. 아무것도 하지 않았다.",
            "맡긴 구매면 purchase=true, confirms_payment=true 와 submission 으로 제출한다. 맡긴 구매가 아니면 handoff_required=true, handoff_reason=payment 로 넘긴다. 확정하지 않는 단추면 false 로 적는다."));
    }


    private static Map<String, Object> confirmationRefused(String status, String message, String next) {
        return McpToolService.jsonFailure(Map.of("status", status, "message", message), ToolFailureText.alternative(status, next));
    }


    /** 한 탭에서 조작을 하고, 마지막 단계가 사람 몫이면 그 앞에서 멈춘다. */
    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, MoneyPress money) {
        return act(caller, tabId, steps, false, money);
    }


    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, boolean handoff, MoneyPress money) {
        return runTool(caller, ACT, () -> ready(caller).orElseGet(() -> actPage(caller, tabId, steps, handoff, false, false, null, null, null, money)));
    }


    private Map<String, Object> runTool(McpCaller caller, String name, Supplier<Map<String, Object>> action) {
        if (BrowserScreenTools.RULES.get(name).kind() == BrowserScreenTools.Kind.CHANGE) {
            Optional<Map<String, Object>> paymentHeld = actPlan.paymentHeld(caller);
            if (paymentHeld.isPresent()) {
                return paymentHeld.get();
            }
        }
        Map<String, Object> result = BrowserScreenTools.RULES.get(name).requiresWrite()
            ? refuseWrite(caller).orElseGet(() -> afterRetryWait(caller, action)) : afterRetryWait(caller, action);
        if (!ACT.equals(name) && !CLICK.equals(name)) {
            return result;
        }
        Map<String, Object> stopped = actPlan.takenOver(result, done -> humanHeld(caller, done));
        return actPlan.withoutRepay(stopped, () -> purchase.awaitingResult(caller));
    }


    private Map<String, Object> afterRetryWait(McpCaller caller, Supplier<Map<String, Object>> action) {
        return actPlan.awaitRetry(caller) ? actPlan.browserStopped(caller).orElseGet(action) : unavailable();
    }


    private Optional<Map<String, Object>> refuseWrite(McpCaller caller) {
        BrowserScopeAccess judged = briefingScope.access(caller);
        if (judged.refusal() != null) {
            return Optional.of(judged.refusal());
        }
        // 범위가 있는 루트([이어 하기] 읽기 turn 포함)는 읽기 전용이라 글 넣기와 조작을 늘 거절한다
        if (judged.scoped() || access.writeBlocked(caller)) {
            return Optional.of(actPlan.readOnly());
        }
        return actPlan.noConversation(caller);
    }


    private Map<String, Object> actPage(McpCaller caller, String expectedTab, List<PageStep> requested, boolean handoff, boolean paymentHandoff,
        boolean delegated, Order order, Boolean confirms, PaymentHandoffs.Order sheet, MoneyPress money) {
        Optional<Map<String, Object>> unpressable = moneyGate.refusal(caller, requested, handoff, delegated, money);
        if (unpressable.isPresent()) {
            return unpressable.get();
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ownedSites.listUnavailable();
        }
        ScreenRead screen = readPage(caller, sites.get(), expectedTab, failure, false, null, delegated, Asked.NONE);
        long readAt = System.nanoTime();
        if (screen == null) {
            return failure;
        }
        boolean paying = delegated && purchase.usesChoice(caller) && !purchase.paymentAuthentication(caller, screen);
        // 승인한 제출 뒤 페이지 안에서 결제를 한 번 더 묻는 확인이다. 제출하면 맡긴 주문서가 닫히므로 그 제출이 연 화면에서만 따로 받는다
        boolean confirming = paying && order == null && Boolean.TRUE.equals(confirms) && purchase.awaitingPayment(caller)
            && purchase.confirmScreen(caller, screen);
        if (delegated && !confirming && !purchase.paymentAuthentication(caller, screen) && (order != null || !purchase.available(caller, screen))) {
            // 보낸 결제의 결과를 기다리는 동안은 화면이 바뀌었어도 새 번호로 다시 누르라고 답하지 않는다. 인증 화면은 아래에서 사람에게 넘긴다
            var checking = purchase.checkingOrders(caller, screen);
            if (checking.isPresent()) {
                return actPlan.purchaseResult(requests, caller, screen.tabId(),
                    checking.get().with(McpBrowserActPlan.withDialogs(resources, checking.get().body(), screen.dialogs())));
            }
        }
        if (!delegated && !purchase.paymentAuthentication(caller, screen)) {
            ScreenRead shown = screen;
            boolean presses = requested.stream().anyMatch(step -> step.action() == PageStep.Action.CLICK
                && !shown.read().element(step.ref()).filter(element -> Boolean.TRUE.equals(element.get("free_click"))).isPresent());
            var refused = pressRefusal(presses, confirms, handoff || paymentHandoff, money, () -> purchase.checkingOrders(caller, shown).map(checking -> actPlan.purchaseResult(requests, caller, shown.tabId(), checking.with(McpBrowserActPlan.withDialogs(resources, checking.body(), shown.dialogs())))));
            if (refused.isPresent()) {
                return refused.get();
            }
        }
        if (!screen.dialogs().closed().isEmpty()) {
            // 단계를 고른 비서는 방금 닫은 알림창의 글을 보지 못했다
            return actPlan.readFailure(PageReadStatus.PAGE_CHANGED, screen.dialogs());
        }
        // 비서가 읽을 때와 같은 읽기로 견준다. purchase 를 붙였는지에 따라 읽는 방식이 다르면 그대로인 화면을 바뀌었다고 답한다
        ScreenRead observed = delegated || expectedTab != null ? screen : observedView(caller, screen, sites.get());
        if (observed != screen) {
            if (observed.read().status() != PageReadStatus.OK || !observed.dialogs().closed().isEmpty()
                || !BrowserPurchaseGrant.sameTargets(observed.read(), screen.read(), McpBrowserActPlan.refs(requested))) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED, observed.dialogs());
            }
            // 결제 단추 하나를 사람에게 넘기는 것은 누르지 않으므로 아래의 넘기기가 맡는다
            if (screen.read().paymentScreen() && !(handoff && requested.size() == 1)) {
                return orderSheet(caller, observed, requested, handoff);
            }
        }
        if (paying && order == null && !confirming && !purchase.available(caller, screen)) {
            return McpToolService.jsonFailure(Map.of("status", "purchase_page_changed",
                "message", "구매 허락이 있는 화면이 아니다. 조건을 미리 읽는 단계에서는 purchase 없이 결제와 주문 확정이 없는 조작만 한다."),
                ToolFailureText.alternative("purchase_page_changed", "현재 화면을 다시 읽는다. purchase_available 이 참인 경우만 purchase 를 사용한다. "
                    + "조건 조회에서 purchase 를 반복하거나 사람에게 대신 주문서를 열게 하지 않는다."));
        }
        if (paying) {
            Optional<Map<String, Object>> refused = confirmationRefusal(caller, requested, confirms, order != null);
            if (refused.isPresent()) {
                return refused.get();
            }
        }
        ScreenRead plain = screen;
        if (confirming) {
            screen = purchase.confirmationRead(caller, screen, sites.get(), McpBrowserActPlan.refs(requested));
            if (screen.read().status() != PageReadStatus.OK || !screen.dialogs().closed().isEmpty()) {
                // 누르기 직전에 다시 읽으며 닫은 알림창의 글도 비서가 아직 보지 못했다
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED, screen.dialogs());
            }
        }
        String tabId = screen.tabId();
        PageRead read = screen.read();
        List<PageStep> steps;
        boolean rebound;
        boolean choiceTab = purchase.choiceTab(caller);
        if (!confirming && !handoff && !paymentHandoff && (!delegated || choiceTab) && order == null && !read.paymentScreen() && !read.authenticationRequired()
            && requested.size() == 1 && requested.getFirst().action() == PageStep.Action.CLICK
            && (choiceTab || !purchase.restrictFreeClick(caller, tabId, screen.documentUrl()))) {
            var click = purchase.clickRef(caller, observed, requested.getFirst().ref());
            if (click.isEmpty()) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
            }
            steps = List.of(PageStep.click(click.get().ref()));
            rebound = click.get().rebound();
        } else {
            if (!confirming && purchase.stale(caller, observed, McpBrowserActPlan.refs(requested))) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
            }
            steps = requested;
            rebound = false;
        }
        PaymentStep step = read.paymentScreen() || read.authenticationRequired() || read.showsCode() || paymentHandoff ? purchase.paymentStep(caller, screen) : PaymentStep.NONE;
        // 결제를 한 번 더 묻는 확인은 마치지 않은 결제 창 안에서도 누른다
        if (!confirming && step == PaymentStep.IDENTITY) {
            return McpBrowserActPlan.windowToFinish(resources);
        }
        if (!confirming && step == PaymentStep.VERIFY || purchase.paymentAuthentication(caller, screen)) {
            return McpBrowserActPlan.verificationRequired(resources);
        }
        Optional<Map<String, Object>> invalid = delegated ? actPlan.refusal(read, steps, handoff, true) : actPlan.refusal(read, steps, handoff);
        if (invalid.isPresent()) {
            return McpToolService.jsonFailure(invalid.get(), ToolFailureText.alternative(String.valueOf(invalid.get().get("status")),
                resources.text(BrowserToolText.ACT_REFUSED_NEXT)));
        }
        try {
            // 로그인 화면이면 누르거나 넣지 않는다. 승인 카드 없이 도는 길이라 구매 탭 허락보다 먼저 본다(in-chat-login 설계 「PR9 비서 도구 거절」)
            Optional<Map<String, Object>> login = actPlan.oauthLink(read, steps).or(() -> loginGuard.refusal(caller, tabId, McpBrowserActPlan.refs(steps),
                withoutLoginCheck(read, steps, handoff)));
            if (login.isPresent()) {
                return login.get();
            }
            if (read.authenticationRequired() && !read.paymentScreen() && purchase.available(caller, screen)) {
                toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.identityRule(caller, read));
                return McpBrowserActPlan.identityRequired();
            }
            // 앞선 결제가 정리되지 않았으면 구매 단추를 판단하지 않는다. 결제 화면과 제출은 아래에서 같은 기록으로 거절한다
            // 보낸 결제를 한 번 더 묻는 확인은 구매용으로 다시 읽어 결제 화면으로 보이지 않는다. 그 결제의 확인인지는 아래의 확인 경로가 대조한다
            if (order == null && !confirming && !read.paymentScreen() && MoneyPressGate.buys(steps, handoff, money)) {
                var unsettled = purchase.unsettled(caller, screen);
                if (unsettled.isPresent()) {
                    return actPlan.purchaseResult(requests, caller, tabId, unsettled.get());
                }
            }
            // 보낸 결제를 한 번 더 묻는 확인도 제출의 일부다
            var checked = moneyGate.check(new MoneyPressAsk(caller, screen, readAt, MoneyPressGate.pressed(steps, handoff), order != null || confirming, money),
                unread -> readPage(caller, sites.get(), null, unread, false, null, delegated, Asked.NONE));
            if (checked.refusal() != null) {
                // 보낸 결제의 결과를 기다리는 동안은 새 구매나 다시 누르기를 안내하지 않는다
                return purchase.checkingOrders(caller, plain).map(checking -> actPlan.purchaseResult(requests, caller, tabId, checking)).orElse(checked.refusal());
            }
            // 방금 읽은 결과를 조작에 넘겨 다시 읽지 않게 한다. 구매 단추를 판단했으면 그 뒤에 다시 읽은 화면이다
            PageActScreen view = PageActScreen.seen(checked.screen(), sites.get());
            // 승인한 주문서 채우기가 비서를 기다리는 탭이면 구매 탭 허락으로 카드 없이 한다(purchase-flow 설계 「PR1 구매 탭 허락」)
            String callKey = Sha256.hex(caller.context().sessionId() + "\n" + caller.context().toolCallId());
            var actLog = new PageActLog(runWorkLogs.of(caller.originExecution()), "browser:mcp:" + caller.executionId() + ":" + callKey);
            if (order != null) {
                var outcome = purchase.submit(caller, view, steps, actLog, order,
                    next -> readAfterAct(caller, sites.get(), next, new LinkedHashMap<>(), false));
                return actPlan.purchaseResult(requests, caller, tabId, outcome);
            }
            if (confirming) {
                return actPlan.purchaseResult(requests, caller, tabId, purchase.confirm(caller, view, plain, steps, actLog));
            }
            // 결제 뒤 정리 중인 묶음의 넘긴 탭이면 팝업 거절 단추만 받는다. 결제 뒤 팝업은 주문서 주소에 남는 일이 많아 구매 탭 허락보다 앞에서 본다
            Optional<Map<String, Object>> popup = actPlan.paymentPopup(acts, caller, view, steps, handoff, rebound, actLog);
            if (popup.isPresent()) {
                return popup.get();
            }
            if (step == PaymentStep.ORDERS || step == PaymentStep.SHEET) {
                // 이미 보낸 결제의 주문서는 결제 단추 앞에서 멈춰 넘기는 길로도 사람에게 넘기지 않는다
                return McpBrowserActPlan.ordersToCheck(resources, step);
            }
            if (read.paymentScreen() && !(handoff && steps.size() == 1)) {
                return McpBrowserActPlan.paymentRequired(resources, purchase.paymentScreenNext(caller), purchase.awaitingResult(caller));
            }
            if (delegated) {
                var outcome = purchase.delegated(caller, view, requested, actLog);
                // 확인 창에서 멈췄으면 읽어도 같은 창에 막힌다. 끝낸 단계 수가 있는 조작의 결과를 그대로 돌려준다
                if (outcome.nextTab() != null && !McpBrowserActPlan.DIALOG_OPEN.equals(outcome.body().get("status"))) {
                    Map<String, Object> afterFailure = new LinkedHashMap<>();
                    ScreenRead after = readAfterAct(caller, sites.get(), outcome.nextTab(), afterFailure, true);
                    if (after.read().status() != PageReadStatus.OK) {
                        return actPlan.actedButUnread(requests, caller, tabId, outcome, after, afterFailure);
                    }
                    outcome = outcome.with(McpBrowserActPlan.withDialogs(resources, outcome.body(), after.dialogs()));
                    if (!purchase.usesChoice(caller) && (after.read().paymentScreen() || after.read().authenticationRequired())) {
                        return actPlan.unexpectedOrder(caller, after.tabId(), outcome, after.read().authenticationRequired());
                    }
                }
                return actPlan.purchaseResult(requests, caller, tabId, outcome);
            }
            List<PageStep> purchaseSteps = handoff ? steps.subList(0, steps.size() - 1) : steps;
            Optional<PurchaseActOutcome> granted = purchase.usesChoice(caller) ? Optional.empty()
                : purchase.act(caller, view, purchaseSteps, handoff, actLog, rebound);
            if (granted.isPresent()) {
                return actPlan.purchaseResult(requests, caller, tabId, granted.get(), sheet);
            }
            return actPlan.execute(acts, requests, caller, McpBrowserActPlan.request(checked.screen().read(), tabId, steps, handoff, handoff && (paymentHandoff || read.paymentScreen()), sheet), actLog, view,
                cover -> purchase.shown(caller, cover));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_UNAVAILABLE) {
                // 조작을 보낸 뒤에도 나올 수 있어 어디까지 했는지 화면에서 확인하게 한다
                return actUnavailable();
            }
            return ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_DONE)) : unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser page act tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            boolean repeated = access.cdpFailed(caller, ex);
            if (CdpFailure.crashed(ex)) {
                tabs.crashed(caller.browserKey(), ex instanceof CrashedTabException crashed ? crashed.tabId() : tabId);
                return actPlan.crashed(caller, resources.text(BrowserToolText.DONE_ACT_UNFINISHED), true, repeated);
            }
            return actUnavailable();
        }
    }


    /** 조작이 어디까지 됐는지 모르는 실패다. */
    private Map<String, Object> actUnavailable() {
        return McpToolService.jsonFailure(Map.of("status", "act_unavailable", "message", resources.text(BrowserToolText.ACT_UNAVAILABLE_MESSAGE)),
            ToolFailureText.alternative("act_unavailable", resources.text(BrowserToolText.ACT_UNAVAILABLE_NEXT)));
    }


    /**
     * 로그인 화면이어도 받는 조작인가. 앱에 넣을 코드가 보이는 화면의 누르기와, 결제 화면에서 아무것도 누르지 않고 사람에게 넘기기만 하는 조작이다. 가게가 비밀번호를 다시 묻는 화면은
     * 로그인 화면으로도 결제 화면으로도 읽힌다. 넘기기까지 막으면 어느 도구로도 사람에게 넘기지 못한다. 결제 화면이 아니면 로그인 카드로 가야 하므로 받지 않는다.
     */
    private static boolean withoutLoginCheck(PageRead read, List<PageStep> steps, boolean handoff) {
        boolean onlyHands = handoff && steps.size() == 1 && read.paymentScreen();
        return onlyHands || read.codeClickable(McpBrowserActPlan.refs(steps)) && steps.stream().allMatch(step -> step.action() == PageStep.Action.CLICK);
    }


    @Override
    public ScreenRead observedView(McpCaller caller, ScreenRead screen, List<OwnedSite> sites) {
        return !screen.read().authenticationRequired() && purchase.usesChoice(caller) && purchase.available(caller, screen)
            ? assignedRead(caller, screen, sites, null) : screen;
    }


    /**
     * 맡은 구매의 주문서에서는 체크 칸과 고르기, 글자 넣기만 purchase 없이도 한다. 어느 단추가 결제를 확정하는지는 서버가 이름으로 정하지 못하므로, 단추는 누르지
     * 않고 결제를 확정하는지 적어 다시 부르게 한다. 하는 단계도 구매 조작과 같은 검사를 지난다.
     */
    @Override
    public Map<String, Object> orderSheet(McpCaller caller, ScreenRead observed, List<PageStep> steps, boolean handoff) {
        Optional<Map<String, Object>> readOnly = refuseWrite(caller);
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        if (purchase.stale(caller, observed, McpBrowserActPlan.refs(steps))) {
            return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
        }
        boolean settles = handoff || steps.stream().anyMatch(step -> step.action() == PageStep.Action.CLICK
            && observed.read().element(step.ref()).filter(row -> Boolean.TRUE.equals(row.get("toggle"))).isEmpty());
        if (settles) {
            return confirmationRefused("purchase_required", "맡은 구매의 주문서라 purchase 가 빠진 단추 누르기는 하지 않는다. 화면이 바뀐 것이 아니다. 아무것도 하지 않았다.",
                "결제나 주문을 확정하는 단추면 그 클릭 하나에 purchase=true, confirms_payment=true 와 submission 을 넣어 browser_page_act 로 제출한다. 확정하지 않는 단추면 purchase=true, "
                    + "confirms_payment=false 를 넣어 부른다. 체크 칸과 고르기, 글자 넣기는 그 단추와 나눠 보낸다. " + CONFIRMS_RULE);
        }
        return actPage(caller, null, steps, false, false, true, null, false, null, null);
    }


    /**
     * 지금 화면을 읽거나 찍는다. 읽지 못하면 {@code failure} 에 도구 결과를 채우고 {@code null} 이다. 읽으면 그 사이트를 도구 줄에 적는다.
     *
     * @param expectedTab 읽으려던 탭 번호. 지금 화면이 그 탭이 아니면 화면이 바뀐 것으로 본다. 지금 화면을 그대로 읽으면 null 이다
     */
    private ScreenRead readPage(McpCaller caller, String expectedTab, Map<String, Object> failure, boolean screenshot, BrowserScopeRoot root,
        Asked asked) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            failure.putAll(ownedSites.listUnavailable());
            return null;
        }
        return readPage(caller, sites.get(), expectedTab, failure, screenshot, root, !screenshot && root == null && expectedTab == null, asked);
    }


    private ScreenRead readPage(McpCaller caller, List<OwnedSite> sites, String expectedTab, Map<String, Object> failure, boolean screenshot,
        BrowserScopeRoot root) {
        return readPage(caller, sites, expectedTab, failure, screenshot, root, false, Asked.NONE);
    }


    /**
     * 조작한 뒤의 화면을 읽는다. 읽지 못해도 그 사이 만난 창은 담아 돌려준다. 결제가 안 된 까닭이 그 글에만 있을 수 있다. 플러그인이 맡는 사이트의 화면이면 창의
     * 글도 버린다.
     *
     * @param told {@code failure} 를 도구의 답으로 돌려주는가. 버리면 사람이 가져간 때 멈춘 일을 적지 않는다({@link #unlessTaken})
     * @return 읽지 못했으면 상태가 {@code OK} 가 아니고 {@code failure} 에 도구 결과가 있다
     */
    private ScreenRead readAfterAct(McpCaller caller, List<OwnedSite> sites, String expectedTab, Map<String, Object> failure, boolean told) {
        AtomicReference<ScreenRead> met = new AtomicReference<>();
        Supplier<ScreenRead> reading = () -> {
            met.set(tabs.read(caller.browserKey(), caller.browserTabScope(), sites));
            return met.get();
        };
        ScreenRead screen = accept(caller, sites, expectedTab, failure, false, null, told ? reading : () -> unlessTaken(reading));
        if (screen != null) {
            return screen;
        }
        ScreenRead unread = met.get();
        if (unread == null || unread.connectorId() != null) {
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        if (unread.read().status() != PageReadStatus.OK) {
            return ScreenRead.failed(unread.read().status()).with(unread.dialogs());
        }
        return ScreenRead.failed(PageReadStatus.PAGE_CHANGED).with(expectedTab.equals(unread.tabId()) ? PageDialogs.NONE : unread.dialogs());
    }


    /** 사람에게 넘기기 전에 지금 화면을 확인한다. 떠 있는 알림창은 닫지 않고 사람이 보게 남긴다. 그때는 읽지 못해 {@code null} 이다. */
    private ScreenRead handoffRead(McpCaller caller, String expectedTab) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        return sites.isEmpty() ? null : accept(caller, sites.get(), expectedTab, new LinkedHashMap<>(), false, null, () -> unlessTaken(() -> {
            ScreenRead screen = tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites.get());
            return expectedTab == null ? assignedRead(caller, screen, sites.get(), null) : screen;
        }));
    }


    /**
     * 실패를 도구의 답으로 돌려주지 않는 읽기다. 읽는 도중 사람이 카드로 넘겨받았으면 읽지 못한 화면으로만 보고 차례를 다시 청하지 않는다. 비서가 멈추라는 답을 받지 못해 계속
     * 도는데 카드가 있으면 돌려줄 때 이어 가는 답이 하나 더 열린다. 아직 돌려주지 않았으면 비서의 다음 도구가 차례를 청하며 적는다.
     */
    private static ScreenRead unlessTaken(Supplier<ScreenRead> reading) {
        try {
            return reading.get();
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                throw ex;
            }
            return ScreenRead.failed(PageReadStatus.PAGE_CHANGED);
        }
    }


    private ScreenRead assignedRead(McpCaller caller, ScreenRead screen, List<OwnedSite> sites, String textFrom) {
        return purchase.usesChoice(caller) && !access.writeBlocked(caller) && actPlan.paymentHeld(caller).isEmpty()
            ? purchase.assignedRead(caller, screen, sites, textFrom) : screen;
    }


    private ScreenRead readPage(McpCaller caller, List<OwnedSite> sites, String expectedTab, Map<String, Object> failure, boolean screenshot,
        BrowserScopeRoot root, boolean assigned, Asked asked) {
        BrowserTabScope scope = caller.browserTabScope();
        return accept(caller, sites, expectedTab, failure, screenshot, root, () -> {
            ScreenRead screen = screenshot ? tabs.screenshot(caller.browserKey(), scope, sites)
                : asked.find() != null ? tabs.find(caller.browserKey(), scope, sites, asked.find())
                    : asked.textFrom() != null ? tabs.readOn(caller.browserKey(), scope, sites, asked.textFrom())
                        : tabs.read(caller.browserKey(), scope, sites);
            return assigned ? assignedRead(caller, screen, sites, asked.textFrom()) : screen;
        });
    }


    /** 읽은 화면을 도구에 줄 수 있는지 판정하고 기록한다. 줄 수 없으면 {@code failure} 에 까닭을 채우고 {@code null} 이다. */
    private ScreenRead accept(McpCaller caller, List<OwnedSite> sites, String expectedTab, Map<String, Object> failure, boolean screenshot,
        BrowserScopeRoot root, Supplier<ScreenRead> reading) {
        ScreenRead screen;
        try {
            screen = reading.get();
        } catch (ApiException ex) {
            log.info("browser page read tool stopped executionId={} kind={}", caller.executionId(), ex.code());
            failure.putAll(ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_READ)) : unavailable());
            return null;
        } catch (RuntimeException ex) {
            log.warn("browser page read tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            if (ex instanceof CrashedTabException crashed) {
                tabs.crashed(caller.browserKey(), crashed.tabId());
            }
            failure.putAll(cdpFailure(caller, ex, resources.text(BrowserToolText.DONE_UNREAD)));
            return null;
        }
        if (screen.connectorId() != null) {
            failure.putAll(ownedSites.refusalFor(caller, screen.connectorId()));
            return null;
        }
        PageRead read = screen.read();
        if (read.status() == PageReadStatus.OK && expectedTab != null && !expectedTab.equals(screen.tabId())) {
            log.info("브라우저 화면 비교 거절 executionId={} stage=read fields=tab", caller.executionId());
            failure.putAll(actPlan.readFailure(PageReadStatus.PAGE_CHANGED, screen.dialogs()));
            return null;
        }
        if (read.status() == PageReadStatus.OK && ownedSites.refuseRead(caller, read, failure)) { // 읽은 문서의 사이트로 다시 판정한다. 맞거나 알 수 없으면 내용을 버린다
            return null;
        }
        if (read.status() == PageReadStatus.OK && root != null) {
            // 범위가 있는 루트는 지금 서비스의 사이트와 그 로그인 화면만 읽는다. 밖이면 읽은 내용을 버린다
            Optional<Map<String, Object>> outside = briefingScope.onPage(root, caller, screen.tabId(), read.site());
            if (outside.isPresent()) {
                failure.putAll(outside.get());
                return null;
            }
            if (!screenshot) {
                briefingScope.read(root, caller, screen.tabId(), read.site());
            }
        }
        if (read.status() != PageReadStatus.OK) {
            // 공개 웹 주소가 아니라서 읽지 못했을 때만 아직 아무 주소도 열지 않은 빈 화면인지 묻는다. 읽기가 성공하는 길에서는 묻지 않는다
            Optional<Map<String, Object>> blank = read.status() != PageReadStatus.NON_PUBLIC_ADDRESS ? Optional.empty()
                : tabs.current(caller.browserKey()).flatMap(page -> actPlan.blankScreen(page.url()));
            PageDialogs dialogs = screen.dialogs();
            boolean related = read.status() == PageReadStatus.DIALOG_OPEN && purchase.purchaseRelated(caller, screen.tabId(), "");
            boolean unsure = read.status() == PageReadStatus.DIALOG_OPEN && purchase.dialogStep(caller, screen.tabId()) == PaymentStep.ORDERS;
            failure.putAll(blank.orElseGet(() -> unsure ? actPlan.dialogUnsure(dialogs) : related ? actPlan.dialogOpen(dialogs, false, true) : actPlan.readFailure(read.status(), dialogs)));
            return null;
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), read.site());
        if (read.paymentScreen()) {
            toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.paymentRule(caller, read));
        }
        taskKnowledgeTrail.visitScreen(caller.executionId(), read.site());
        frame(caller, root, screen.tabId(), read.site());
        return screen;
    }


    /** 읽기용 링크와 펼치기 단추만 카드 없이 조작한다. 쓰기가 필요하면 화면 조작 도구를 안내한다. */
    public Map<String, Object> click(McpCaller caller, String ref) {
        return runTool(caller, CLICK, () -> scoped(caller, true, root -> onScreen(caller, resources.text(BrowserToolText.DONE_SCREEN_UNFOUND), () -> clicks.click(caller, null, ref, this, root))));
    }


    public Map<String, Object> click(McpCaller caller, String tabId, String ref) {
        Optional<Map<String, Object>> paymentHeld = actPlan.paymentHeld(caller);
        if (paymentHeld.isPresent()) {
            return paymentHeld.get();
        }
        return scoped(caller, true, root -> ready(caller).orElseGet(() -> clicks.click(caller, tabId, ref, this, root)));
    }


    /** 그 주소를 지금 화면에 연다. 공개 웹 주소가 아니면 열지 않는다. 먼저 살펴보기 트리에서는 꺼진 브라우저를 켜지 않는다. */
    public Map<String, Object> open(McpCaller caller, String url) {
        return runTool(caller, OPEN, () -> openPage(caller, url, false));
    }


    /** 계정 확인에 실패하면 로그인 주소를 여는 경로가 이미 있어 별도 대안 안내를 쓰지 않는다. */
    public Map<String, Object> openAccount(McpCaller caller, String url) {
        return runTool(caller, OPEN, () -> openPage(caller, url, true));
    }


    private Map<String, Object> openPage(McpCaller caller, String url, boolean accountCheck) {
        try {
            BrowserTabControl.requireWebAddress(url);
            if (!BrowserEffects.readable(url)) {
                throw new IllegalArgumentException("읽기 전용 이동이 아닙니다.");
            }
        } catch (IllegalArgumentException ex) {
            return McpToolService.jsonFailure(
                Map.of("status", "invalid_url", "message", resources.text(BrowserToolText.INVALID_URL_MESSAGE)),
                ToolFailureText.askUser("invalid_url"));
        }
        Optional<Map<String, Object>> stopped = actPlan.addressStopped(caller, url.strip());
        if (stopped.isPresent()) {
            return stopped.get();
        }
        BrowserScopeAccess judged = briefingScope.access(caller);
        if (judged.refusal() != null) {
            return judged.refusal();
        }
        BrowserScopeRoot root = judged.root();
        String serviceId = null;
        if (root != null) {
            synchronized (root) {
                Optional<Map<String, Object>> outside = briefingScope.beforeOpen(root, url.strip());
                if (outside.isPresent()) {
                    return outside.get();
                }
                serviceId = briefingScope.current(root).map(service -> service.id()).orElse(null);
            }
            Optional<Map<String, Object>> exhausted = serviceId == null ? Optional.empty() : actPlan.capacityStopped(caller, serviceId);
            if (exhausted.isPresent()) {
                return exhausted.get();
            }
        }
        Optional<Map<String, Object>> off = off(caller);
        if (off.isPresent()) {
            return off.get();
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), WebHosts.host(url));
        Optional<Map<String, Object>> owned = LoginScreenGuard.oauth(url, resources).or(() -> ownedSites.refusal(caller, url.strip()));
        if (owned.isPresent()) {
            return owned.get();
        }
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ownedSites.listUnavailable();
        }
        // 웹 서비스를 읽는 브리핑 루트의 열기는 살펴보기 트리여도 꺼진 브라우저를 켜고, 자리가 없으면 잠시 기다린다
        boolean scopedStart = root != null && root.briefing();
        BrowserStart started = startWaiting(caller, root, scopedStart);
        if (started.strained()) {
            return actPlan.strained(caller, true);
        }
        if (started.failed().isPresent()) {
            return startFailure(caller, started.failed().get(), true, serviceId);
        }
        try {
            var before = actPlan.paymentTabBefore(caller, tabs);
            var page = tabs.open(caller.browserKey(), caller.browserTabScope(), url.strip(), scopedStart || access.canStart(caller), sites.get());
            if (page.isEmpty()) {
                return actPlan.readFailure(PageReadStatus.BROWSER_STOPPED);
            }
            var opened = page.map(PageOpened::tab);
            // 비서가 열려던 주소를 작업 주소로 기억한다. 로그인 화면으로 넘어가도 로그인이 끝나면 이 주소로 돌아간다
            workPages.visit(caller.browserKey(), opened.get().id(), url.strip());
            actPlan.paymentTabOpened(caller, before.orElse(null), url.strip(), opened.get());
            String arrived = opened.get().url();
            try {
                BrowserTabControl.requireWebAddress(arrived);
                if (!BrowserEffects.readable(arrived)) {
                    throw new IllegalArgumentException("이동한 주소가 읽기 범위를 벗어났습니다.");
                }
            } catch (IllegalArgumentException ex) {
                return actPlan.readFailure(PageReadStatus.NON_PUBLIC_ADDRESS);
            }
            Optional<Map<String, Object>> blocked = LoginScreenGuard.oauth(arrived, resources).or(() -> ownedSites.refusal(caller, arrived));
            if (blocked.isPresent()) {
                return blocked.get();
            }
            String arrivedSite = WebHosts.host(arrived);
            if (root != null) {
                // 도착한 화면이 지금 서비스의 사이트나 그 로그인 화면이어야 이 루트가 연 화면이 된다
                Optional<Map<String, Object>> outside = briefingScope.afterOpen(root, caller, opened.get().id(), arrived);
                if (outside.isPresent()) {
                    return outside.get();
                }
            }
            taskKnowledgeTrail.visitScreen(caller.executionId(), arrivedSite);
            purchase.visited(caller, opened.get().id(), arrivedSite);
            frame(caller, root, opened.get().id(), arrivedSite);
            Map<String, Object> body = new LinkedHashMap<>(Map.of("status", "ok", "site", arrivedSite));
            PageLinks.putAddress(body, arrived);
            siteTerms.forHost(caller, arrivedSite).ifPresent(terms -> body.put("site_terms", terms));
            if (started.restarted()) {
                body.put("browser_restarted", resources.text(BrowserToolText.NOTICE_RESTARTED));
            }
            PageDialogs dialogs = page.get().dialogs();
            if (dialogs.open() != null) {
                // 주소는 열렸어도 사람이 답하기 전에는 읽지 못한다. 읽기 실패와 같은 다음 행동을 준다
                body.put("message", resources.text(purchase.purchaseRelated(caller, opened.get().id(), arrived)
                    ? BrowserToolText.DIALOG_OPEN_PURCHASE_NEXT : BrowserToolText.DIALOG_OPEN_NEXT));
            }
            return McpToolService.success(JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, body, dialogs)));
        } catch (BrowserNavigationException ex) {
            if ("owned_site".equals(ex.code())) {
                return ownedSites.refusalFor(caller, ex.connectorId());
            }
            if (accountCheck && "page_unreachable".equals(ex.code())) {
                return actPlan.readFailure(PageReadStatus.PAGE_UNREACHABLE, ex.dialogs());
            }
            if (McpBrowserActPlan.PAGE_WAITING.equals(ex.code()) || McpBrowserActPlan.DIALOG_OPEN.equals(ex.code())) {
                // 실패가 아닌 결과로 끝나지만 그 주소는 열지 못했다. 결제 내역 대조가 읽은 사이트로 세지 않게 지운다
                toolSites.forget(caller.executionId(), caller.context().toolCallId());
            }
            return actPlan.navigationFailure(caller, url.strip(), ex, root != null);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                toolSites.forget(caller.executionId(), caller.context().toolCallId());
                return actPlan.loginInProgress();
            }
            if (ex.code() == ErrorCode.BROWSER_CAPACITY) {
                return startFailure(caller, ex.code(), true, serviceId);
            }
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                return humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_OPENED));
            }
            log.warn("browser tab open tool failed executionId={} kind={}", caller.executionId(), ex.code());
            return unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser tab open tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), CdpFailure.describe(ex));
            if (ex instanceof CrashedTabException crashed) {
                tabs.crashed(caller.browserKey(), crashed.tabId());
                return cdpFailure(caller, ex, resources.text(BrowserToolText.DONE_NOT_OPENED));
            }
            return unavailable();
        }
    }


    /**
     * 브라우저를 켜 둔다. 범위가 있는 루트는 동시 실행 상한에 걸리면 자리를 잠시 기다리며 다시 켜 본다(briefing-personalization 설계 「브라우저 켜기와 자리
     * 기다림」). 그래도 차 있으면 상한 실패를 그대로 돌려주고, 부르는 쪽이 같은 호출을 다시 하라고 답한다.
     */
    private BrowserStart startWaiting(McpCaller caller, BrowserScopeRoot root, boolean scopedStart) {
        BrowserStart started = access.start(caller, scopedStart);
        if (root == null) {
            return started;
        }
        long until = System.nanoTime() + briefingScope.capacityWait(root).toNanos();
        while (started.failed().filter(code -> code == ErrorCode.BROWSER_CAPACITY).isPresent() && System.nanoTime() < until) {
            try {
                Thread.sleep(Math.min(CAPACITY_RETRY.toMillis(), Math.max(1, Duration.ofNanos(until - System.nanoTime()).toMillis())));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return started;
            }
            started = access.start(caller, scopedStart);
        }
        return started;
    }


    /** 브라우저 카드에 그 화면을 적는다. 브리핑 루트가 웹 서비스를 읽는 동안은 적지 않아 브리핑 답에 화면 카드가 붙지 않는다. */
    private void frame(McpCaller caller, BrowserScopeRoot root, String tabId, String site) {
        if (root == null || !root.briefing()) {
            runFrames.record(caller.browserKey(), caller.originExecution().treeRootId(), tabId, site);
        }
    }


    public List<Map<String, Object>> definitions() {
        return resources.all();
    }


    private Optional<Map<String, Object>> off(McpCaller caller) {
        AgentControlStatus status = control.status(caller.user());
        if (status.allowed()) {
            if (tabs.loginInProgress(caller.browserKey()) && !tabs.awaitLoginReleased(caller.browserKey())) {
                return Optional.of(actPlan.loginInProgress());
            }
            return access.turn(caller); // 쓸 수 있으면 사용자마다 한 건씩 쓰는 차례를 청한다(multi-task-card 「브라우저 차례(PR3)」)
        }
        return Optional.of(McpToolService.jsonFailure(access.refusal(caller, status), ToolFailureText.askUser(status.name().toLowerCase(Locale.ROOT))));
    }


    private Optional<Map<String, Object>> ready(McpCaller caller) {
        return off(caller).or(() -> start(caller));
    }


    /** 탭 번호를 받는 도구의 준비다. 다시 켠 브라우저에는 그 탭이 없으므로 하지 않고 다시 켰다고 알린다. */
    private Optional<Map<String, Object>> start(McpCaller caller) {
        BrowserStart started = access.start(caller);
        if (started.strained()) {
            return Optional.of(actPlan.strained(caller, false));
        }
        if (started.restarted()) {
            return Optional.of(actPlan.restarted());
        }
        return started.failed().map(code -> startFailure(caller, code, false, null));
    }


    private Map<String, Object> startFailure(McpCaller caller, ErrorCode code, boolean opening, String serviceId) {
        if (code != ErrorCode.BROWSER_CAPACITY) {
            return unavailable();
        }
        Map<String, Object> result = actPlan.capacity(caller, opening, serviceId);
        if (serviceId == null && Boolean.TRUE.equals(result.get("isError"))) {
            access.post(caller, Reason.BROWSER_CAPACITY);
        }
        return result;
    }


    /** CDP 실패를 자원 부족 신호로 센 뒤 도구 결과로 바꾼다. 탭 종료가 연달아 났으면 멈추라고 안내한다. */
    @Override
    public Map<String, Object> cdpFailure(McpCaller caller, RuntimeException ex, String done) {
        return actPlan.cdpFailure(caller, ex, done, access.cdpFailed(caller, ex));
    }


    @Override
    public Map<String, Object> humanHeld(McpCaller caller, String done) {
        return access.humanHeld(caller, done);
    }


    @Override
    public Map<String, Object> unavailable() {
        return actPlan.unavailable();
    }


    @Override
    public Map<String, Object> readFailure(PageReadStatus read) {
        return actPlan.readFailure(read);
    }


    @Override
    public Map<String, Object> readFailure(PageReadStatus read, PageDialogs dialogs) {
        return actPlan.readFailure(read, dialogs);
    }


    @Override
    public Map<String, Object> clickWaiting(PageDialogs dialogs) {
        return actPlan.pageWaiting(dialogs, true);
    }


    @Override
    public Map<String, Object> dialogOpen(PageDialogs dialogs, boolean acted) {
        return actPlan.dialogOpen(dialogs, acted, false);
    }


    @Override
    public Optional<Map<String, Object>> blankScreen(String url) {
        return actPlan.blankScreen(url);
    }
}
