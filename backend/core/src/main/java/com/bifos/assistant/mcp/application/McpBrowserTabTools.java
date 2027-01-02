package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.browser.application.dto.TakeoverVerdict;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.mcp.application.dto.ScreenTarget;
import com.bifos.assistant.browser.application.dto.PageOpened;
import com.bifos.assistant.browser.application.dto.DialogAnswered;
import com.bifos.assistant.mcp.browser.application.service.McpBrowserDialogAnswers;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialog;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserWindow;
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
import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.application.dto.UnreadFrames;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserClickReplies;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.port.BrowserRefusalNotices.Reason;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import com.bifos.assistant.mcp.browser.application.service.BlockedPurchaseScreens;
import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import com.bifos.assistant.mcp.browser.application.dto.SecretFillScreen;
import com.bifos.assistant.mcp.browser.domain.LoginResult;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.browser.application.dto.SubmittedOrder;
import com.bifos.assistant.mcp.browser.application.dto.BrowserStart;
import com.bifos.assistant.mcp.browser.application.dto.HandedButton;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.application.dto.PaymentTabResult;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.mcp.browser.application.service.MoneyPressGate;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPressAsk;
import com.bifos.assistant.mcp.browser.application.dto.MoneyPress;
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
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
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
    /** 창에 답하며 넣을 글의 글자 수 상한이다. 브라우저 서비스가 받는 상한과 같다. */
    public static final int MAX_DIALOG = 500;
    /** 열 주소의 글자 수 상한이다. 카드가 읽을 수 있는 길이다. */
    public static final int MAX_URL = 2000;
    /** 열기, 읽기, 누르기, 조작이 받는 선택 인자 이름이다. 무엇을 위한 조작인지 한 줄이고 작업 과정에 보인다(multi-task-card 설계 「작업 과정과 조작 수」). */
    public static final String PURPOSE = "purpose";
    /** {@link #PURPOSE} 의 글자 수 상한이다. 저장은 가린 뒤 더 짧게 자른다. */
    public static final int MAX_PURPOSE = 200;
    /** 읽을 때 찾을 요소 이름의 글자 수 상한이다. 화면의 요소 이름 상한과 같다. */
    public static final int MAX_FIND = 80;
    /** 누르면 생길 일({@link MoneyPress#effect()})의 글자 수 상한이다. */
    public static final int MAX_EFFECT = MoneyPress.MAX_EFFECT;
    /** 범위가 있는 루트가 브라우저를 켤 자리를 기다리며 다시 켜 보는 간격이다. */
    private static final Duration CAPACITY_RETRY = Duration.ofSeconds(2);
    /** 로그인은 끝났는데 탭이 작업 주소로 돌아가지 못했을 때 읽기 결과에 넣는 글이다. 브라우저 이미지의 문구와 따로 배포되므로 여기 둔다. */
    private static final String LEFT_ON_LOGIN = "사용자가 이 사이트의 로그인을 마쳤지만 원래 보던 화면으로 돌아가지 못했다. 로그인 화면이 그대로 남아 있을 수 있다. "
        + "이 화면만 보고 로그인이 필요하다고 판단하거나 browser_login_needed 를 부르지 않는다. browser_page_open 으로 하던 일의 주소를 다시 열고 browser_page_read 로 읽은 뒤 판단한다.";
    /** 다른 결제 신호 없이 결제 단추와 낼 금액만 보여 잠근 화면의 규칙 코드다. 브라우저 서비스가 정한다. */
    private static final String DUE_ONLY = "payment_submit:due";
    /** 실패가 아닌 결과로 끝나지만 주소는 열지 못한 이동의 원인 code 다. */
    private static final Set<String> NOT_OPENED = Set.of(McpBrowserActPlan.PAGE_WAITING, McpBrowserActPlan.DIALOG_OPEN,
        McpBrowserActPlan.NAVIGATION_CANCELED);
    /** 링크 누르기에는 비서가 결과를 적는 칸이 없어, 판단 모델에 하려는 일만 알린다. */
    private static final MoneyPress OPENS_LINK = new MoneyPress(MoneyPress.Kind.NONE, true, "이 링크의 주소로 옮겨 간다");
    /** 파일 올리기에도 비서가 결과를 적는 칸이 없다. 구매를 시작하는 단추가 아니므로 구매 판단을 부르지 않는다. */
    private static final MoneyPress OPENS_CHOOSER = new MoneyPress(MoneyPress.Kind.NONE, false, "파일을 고르는 칸에 파일을 넣는다");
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
    private final LoginBoundary loginBoundary;
    private final BriefingBrowserScope briefingScope;
    private final McpBrowserClicks clicks;
    private final McpBrowserTabDefinitions resources;
    private final McpBrowserActPlan actPlan;
    private final BrowserSiteTerms siteTerms;
    private final BrowserWorkPages workPages;
    private final BrowserReadNotices readNotices;
    private final MoneyPressGate moneyGate;
    private final McpBrowserDialogAnswers dialogAnswers;
    private final BlockedPurchaseScreens blockedScreens;
    private final McpLoginResults loginResults;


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
     * 비서가 결제 인증 화면이라고 한 지금 화면을, 마지막 선택으로 맡긴 구매의 결제 묶음의 인증 넘기기로 넘긴다. 서버는 화면을 판정하지 않고 보낸 결제가 결과를 기다리는지만 본다. 이 흐름은 주문서 넘기기를 받지 않지만, 보낸 결제 제출 뒤 늦게 뜨거나 다른
     * 창에 뜬 인증은 사람이 마칠 길이 있어야 한다(사용자 결정 2026-12-15, 2026-12-16). 넘겼으면 그 탭이다.
     */
    public PaymentTabResult choiceVerification(McpCaller caller, String requested) {
        if (!purchase.usesChoice(caller) || refuseWrite(caller).isPresent()) {
            return paymentTabRefused("비서가 결제를 보낸 구매가 아니라 넘기지 않았다. 화면을 다시 읽고, 결제와 무관한 본인 인증이면 browser_handoff 에 type identity 로 넘긴다.");
        }
        if (actPlan.paymentHeld(caller).isPresent()) {
            return paymentTabRefused("결제 화면을 이미 사람에게 넘겼다. 사람이 마칠 때까지 기다린다.");
        }
        return tabs.withScreenAccess(caller.browserKey(), () -> {
            Optional<Map<String, Object>> stopped = ready(caller);
            if (stopped.isPresent()) {
                return new PaymentTabResult(null, null, stopped.get());
            }
            String expected = "current".equals(requested) ? null : requested;
            ScreenRead screen = handoffRead(caller, expected);
            if (screen == null || !purchase.handChoiceVerification(caller, screen)) {
                if (purchase.awaitsVerification(caller)) {
                    return new PaymentTabResult(null, null, unknownOrderScreen(caller));
                }
                return paymentTabRefused("결과를 기다리는 보낸 결제가 없어 넘기지 않았다. 결제와 무관한 본인 인증이면 browser_handoff 에 type identity 로 넘긴다.");
            }
            return new PaymentTabResult(screen.tabId(), null);
        });
    }


    /**
     * 화면 넘기기를 막는 읽기 전용 범위의 거절이다. 브리핑의 웹 서비스 읽기와 그 [이어 하기] 읽기는 사람에게 조작을 부탁하는 흐름으로 바꾸지 않는다. 간편인증 카드와
     * 같은 판정이다. 막지 않으면 비어 있다.
     */
    public Optional<Map<String, Object>> screenHandoffScope(McpCaller caller) {
        return access.readOnlyScope(caller, "화면을 사람에게 넘기지 않았다");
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
            return paymentTabRefused("결제 화면을 이미 사람에게 넘겼다. 사람이 마칠 때까지 기다린다.");
        }
        return tabs.withScreenAccess(caller.browserKey(), () -> ready(caller).map(stopped -> new PaymentTabResult(null, null, stopped))
            .orElseGet(() -> paymentTabRefused("이 도구로는 결제 화면을 넘기지 않는다. " + paymentNext(caller))));
    }


    /** 결제 화면을 만났을 때의 다음 행동이다. 화면 읽기, 누르기와 조작의 거절, 화면 넘기기의 거절이 모두 이 글을 쓴다. 마지막 선택 방식은 지금 단계에서 할 일을 준다. */
    public String paymentNext(McpCaller caller) {
        return purchase.paymentScreenNext(caller)
            .orElseGet(() -> McpBrowserActPlan.paymentNext(resources, purchase.checkingOrders(caller).isPresent()));
    }


    /**
     * 사람에게 넘길 지금 화면의 탭이거나 넘기지 않는 까닭이다. 브라우저에는 화면이 하나뿐이라 지금 화면의 탭을 쓴다. {@code current} 가 아니면 그 탭이 지금
     * 화면일 때만 준다. 결제 넘기기가 열려 있거나, 다른 일이 차례를 쥐었거나, 지금 화면이 주문서면 넘기지 않는다. 결제 화면은 결제 추적이 있는
     * {@code type: payment} 로 넘겨야 하기 때문이다. 보낸 결제의 결과를 기다리는 동안 비서가 본인 인증이라고 한 화면도 같은 까닭으로 넘기지 않는다. 이미 넘겨 사람이 쥔 화면은 읽지 않고 같은 카드를 가리키게 탭만 준다.
     */
    public ScreenTarget screenTarget(McpCaller caller, String requested, boolean identity) {
        if (actPlan.paymentHeld(caller).isPresent()) {
            return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_HELD);
        }
        if (access.otherHoldsTurn(caller)) {
            return ScreenTarget.refused(ScreenTarget.Refusal.OTHER_TURN);
        }
        Optional<String> tab = tabs.current(caller.browserKey()).map(BrowserWindow::id).filter(id -> "current".equals(requested) || id.equals(requested));
        if (tab.isEmpty()) {
            return ScreenTarget.refused(ScreenTarget.Refusal.NO_TAB);
        }
        if (requests.handedOff(caller.user(), tab.get())) {
            // 이미 넘긴 탭이다. 사람이 쥐어 차례나 읽기가 막혀도 새 카드 없이 그 카드를 가리킨다
            return ScreenTarget.unread(tab.get());
        }
        return checkScreen(caller, tab.get(), identity);
    }


    /**
     * 일반 화면 도구처럼 차례를 청한 뒤 지금 화면을 읽어 주문서인지 본다. 차례가 아니면 넘기지 않는다. 다른 일의 화면을 자기 대화의 카드로
     * 넘겨 그 일의 읽기와 조작까지 막지 않게 하려는 것이다. 결제 경계라 확인하지 못하면 막는 쪽으로 기운다. 준비 확인이 거절되면 그 답을 그대로 주고, 읽지 못하면 넘기지 않고
     * 화면을 다시 읽으라고 한다. 이미 넘긴 탭은 부르는 쪽이 이 확인 전에 그 카드를 가리킨다.
     */
    private ScreenTarget checkScreen(McpCaller caller, String tab, boolean identity) {
        try {
            return tabs.withScreenAccess(caller.browserKey(), () -> {
                Optional<Map<String, Object>> stopped = ready(caller);
                if (stopped.isPresent()) {
                    // 차례를 청하다 멈춘 일을 적었을 수 있다. 다시 부르라고 답하지 않고 그 답을 그대로 준다
                    return new ScreenTarget(null, null, stopped.get());
                }
                ScreenRead screen = handoffRead(caller, tab);
                if (screen == null) {
                    return unreadTarget(tab, checkDialog(caller, tab));
                }
                if (screen.read().paymentScreen()) {
                    return ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_SCREEN);
                }
                // 본인 인증 화면이라는 것은 비서의 답이고, 그것이 결제 인증인지는 그 실행이 보낸 결제가 결과를 기다리는지로 정한다
                return identity && purchase.awaitsVerification(caller) ? ScreenTarget.refused(ScreenTarget.Refusal.PAYMENT_AUTH)
                    : new ScreenTarget(tab, null, null, moneyGate.blockedPage(caller, screen), false);
            });
        } catch (RuntimeException ex) {
            log.debug("넘길 화면을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return ScreenTarget.refused(ScreenTarget.Refusal.NO_TAB);
        }
    }


    /** 화면을 읽지 못한 길의 결과다. 넘길 수 있으면 읽지 못했다고 표시한다. */
    private static ScreenTarget unreadTarget(String tab, ScreenTarget.Refusal refusal) {
        return refusal == null ? ScreenTarget.unread(tab) : ScreenTarget.refused(refusal);
    }


    /**
     * 확인 창이 떠 있어 읽지 못하는 화면이면 넘긴다. 비서가 답하지 않기로 한 창은 사람이 답해야 해서 막으면 사람이 이어 갈 길이 없다. 맡긴 구매와 이어진 탭도 이 카드로
     * 넘긴다. 그 밖의 까닭으로 읽지 못했으면 넘기지 않는다.
     */
    private ScreenTarget.Refusal checkDialog(McpCaller caller, String tab) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ScreenTarget.Refusal.NO_TAB;
        }
        ScreenRead screen = tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites.get());
        purchase.guard(caller, screen);
        Optional<BrowserWindow> page = tabs.current(caller.browserKey());
        if (screen.read().status() != PageReadStatus.DIALOG_OPEN || !tab.equals(screen.tabId()) || page.isEmpty() || !tab.equals(page.get().id())) {
            return ScreenTarget.Refusal.NO_TAB;
        }
        return null;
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
        if (DUE_ONLY.equals(read.paymentRule())) {
            body.put("message", dueScreenMessage(caller));
        } else if (read.paymentScreen()) {
            Optional<String> choiceNext = purchase.paymentScreenNext(caller);
            if (choiceNext.isEmpty() && purchase.checkingOrders(caller).isEmpty()) {
                body.put("payment_handoff_required", true);
            }
            body.put("message", "결제 화면으로 읽었다. " + choiceNext.orElseGet(() -> paymentNext(caller)));
        }
        // 약관으로 AI 접속을 금지한 사이트면 안내 규칙을 넣는다(login-keep 설계 「약관 안내」)
        siteTerms.forHost(caller, read.site()).ifPresent(terms -> body.put("site_terms", terms));
        body.put("title", read.title());
        noteLeftOnLogin(caller, screen, body);
        body.put("page_text", loginBoundary.pageText(caller, screen));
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
        if (!screen.unreadFrames().isEmpty()) {
            body.put("unread_frames", screen.unreadFrames());
            body.put("unread_frames_notice", unreadNotice(screen.unreadFrames()));
        }
        purchase.remember(caller, screen);
        loginResults.viewed(caller, screen, tab -> closed(caller, tab, screen.tabId()));
        loginResults.hint(caller, screen.documentUrl(), root != null && root.briefing()).ifPresent(hint -> body.put("login", hint));
        boolean canUsePurchase = root == null && !access.writeBlocked(caller) && actPlan.paymentHeld(caller).isEmpty();
        boolean available = canUsePurchase && purchase.available(caller, screen);
        if (canUsePurchase && purchase.awaitsVerification(caller)) {
            // 보낸 결제가 결과를 기다린다는 사실만 알린다. 지금 화면이 사람 차례인지는 비서가 읽고 정한다
            body.put("message", McpBrowserActPlan.checkingNext(resources));
            available = false;
        } else if (read.paymentScreen()) {
            available = false;
        } else if (available) {
            body.put("purchase_available", true);
        }
        var readableFields = read.hasFieldValues() ? loginBoundary.readableFields(caller, screen) : Set.<String>of();
        List<String> found = find == null ? List.of() : read.refsNamed(find);
        PageLinks links = PageLinks.of(screen, read.modelElements(available, root != null, readableFields), found);
        links.putElements(body);
        body.put("elements_truncated", read.elementsTruncated());
        if (find != null) {
            body.put("found", found);
        }
        boolean received = readNotices.received(caller);
        body.put("notice", resources.text(received ? BrowserToolText.NOTICE_PAGE_AGAIN : BrowserToolText.NOTICE_PAGE));
        String result = fitted(body, links, screen);
        boolean fits = ToolResultSize.overLimit(result) <= 0;
        loginBoundary.rememberGenderChoices(caller, screen, links, fits);
        // 상한보다 긴 결과는 Hermes 가 미리보기로 바꿔 끝의 안내문이 모델에 닿지 않을 수 있다
        if (!received && fits) {
            readNotices.gave(caller);
        }
        return McpToolService.success(result);
    }


    /** 평소 화면 읽기와 같은 경계에서 현재 문서와 고른 요소를 확인한 뒤 값을 넣는다. */
    public SecretFillScreen fillSecret(McpCaller caller, List<String> refs, List<PageStep> presses, MoneyPress money,
        Function<ScreenRead, ValueFillStatus> fill) {
        AtomicReference<ValueFillStatus> filled = new AtomicReference<>();
        AtomicReference<String> opener = new AtomicReference<>();
        // 브리핑 루트는 보기만 해서 화면 조작을 받지 않는다. 로그인에 필요한 값 넣기만 누르기처럼 이번에 연 화면에서 받는다
        String rule = briefing(caller) ? CLICK : ACT;
        Map<String, Object> result = runTool(caller, rule, () -> scoped(caller, true, root -> moneyGate.secretRefusal(caller, presses, money)
            .orElseGet(() -> onScreen(caller, resources.text(BrowserToolText.DONE_NOT_DONE), () -> {
                Map<String, Object> failure = new LinkedHashMap<>();
                ScreenRead screen = readPage(caller, null, failure, false, root, Asked.NONE);
                if (screen == null) {
                    return failure;
                }
                ValueFillStatus status = fillRefusal(caller, refs, screen);
                if (status == null) {
                    var checked = moneyGate.check(new MoneyPressAsk(caller, screen, presses, false, money),
                        unread -> readPage(caller, screen.tabId(), unread, false, root, Asked.NONE));
                    if (checked.refusal() != null) {
                        return checked.refusal();
                    }
                    // 간편 로그인 창은 값을 내자마자 닫힐 수 있어 연 탭을 먼저 알아 둔다
                    opener.set(root == null ? null : openerOf(caller, screen.tabId()));
                    status = fill.apply(checked.screen());
                }
                filled.set(status);
                if (status == ValueFillStatus.SUBMITTED || status == ValueFillStatus.SUBMITTED_UNKNOWN) {
                    loginResults.filled(caller, screen, opener.get());
                }
                Map<String, Object> after = readPage(caller, null, root, Asked.NONE);
                if (status == ValueFillStatus.FILLED && root != null) {
                    // 브리핑이 단추를 직접 눌러 들어갈 수 있다. 방금 읽은 화면은 아직 내기 전이라 결과로 받지 않는다
                    loginResults.filled(caller, screen, opener.get());
                }
                return after;
            }))));
        return new SecretFillScreen(filled.get(), BrowserToolAccess.typed(loginBoundary.withoutIdentity(caller, result)));
    }


    /** 그 창을 연 탭이다. 새 창이 아니거나 확인하지 못하면 null 이다. */
    private String openerOf(McpCaller caller, String tab) {
        try {
            return tabs.windows(caller.browserKey()).stream().flatMap(found -> found.windows().stream()).filter(window -> window.id().equals(tab))
                .map(BrowserWindow::openerTabId).filter(id -> !id.isBlank()).findFirst().orElse(null);
        } catch (RuntimeException ex) {
            log.warn("login window opener check failed kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    /** 지금 화면은 열려 있고 그 탭은 닫혔는가. 확인하지 못하면 거짓이다. */
    private boolean closed(McpCaller caller, String tab, String now) {
        try {
            Set<String> open = tabs.openIds(caller.browserKey());
            return open.contains(now) && !open.contains(tab);
        } catch (RuntimeException ex) {
            log.warn("login window check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private ValueFillStatus fillRefusal(McpCaller caller, List<String> refs, ScreenRead screen) {
        if (requests.handedOff(caller.user(), screen.tabId()) || loginBoundary.heldByCard(caller, screen.tabId()).isPresent()) {
            return ValueFillStatus.HUMAN_HELD;
        }
        if (screen.read().paymentScreen() || purchase.awaitsVerification(caller)
            || purchase.purchaseRelated(caller, screen.tabId(), screen.documentUrl())) {
            return ValueFillStatus.NOT_ALLOWED_PAGE;
        }
        return purchase.stale(caller, screen, refs) ? ValueFillStatus.PAGE_CHANGED : null;
    }


    /** 아침 브리핑의 루트 실행인가. 사용자가 없을 때 저장한 로그인 값을 넣을 수 있는 유일한 실행이다. */
    public boolean briefing(McpCaller caller) {
        BrowserScopeRoot root = briefingScope.access(caller).root();
        return root != null && root.briefing();
    }


    public void reportLogin(McpCaller caller, LoginResult result) {
        loginResults.report(caller, result);
    }


    public void requestedLoginPerson(McpCaller caller, String site) {
        loginResults.requestedPerson(caller, site);
    }


    /** 주문을 준비하거나 결과를 확인 중인 화면의 로그인은 기존 구매 경로에서 다룬다. */
    public boolean purchaseLogin(McpCaller caller) {
        return tabs.current(caller.browserKey()).filter(page -> purchase.purchaseRelated(caller, page.id(), page.url())).isPresent();
    }


    /** 읽지 못한 끼워진 화면의 까닭마다 다음 할 일을 알린다. 빠진 내용을 화면에 없는 것으로 답하지 않게 한다. */
    private String unreadNotice(List<UnreadFrames> unread) {
        List<String> notices = new ArrayList<>(List.of(resources.text(BrowserToolText.UNREAD_FRAMES)));
        for (UnreadFrames each : unread) {
            notices.add(each.reason().code() + ": " + resources.text(switch (each.reason()) {
                case PROTECTED -> BrowserToolText.UNREAD_FRAMES_PROTECTED;
                case OTHER_SITE -> BrowserToolText.UNREAD_FRAMES_OTHER_SITE;
                case LOADING -> BrowserToolText.UNREAD_FRAMES_LOADING;
                case LIMIT -> BrowserToolText.UNREAD_FRAMES_LIMIT;
                case UNSUPPORTED -> BrowserToolText.UNREAD_FRAMES_UNSUPPORTED;
                case OPEN_SHADOW -> BrowserToolText.UNREAD_FRAMES_OPEN_SHADOW;
            }));
        }
        return String.join(" ", notices);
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
    private String dueScreenMessage(McpCaller caller) {
        if (purchase.checkingOrders(caller).isPresent()) {
            return paymentNext(caller);
        }
        return "결제 단추와 낼 금액이 함께 보여 이 화면은 누르지 않는다. 화면이 잠긴 것이지 실패가 아니다. " + purchase.paymentScreenNext(caller)
            .orElse("읽은 조건과 금액으로 맡은 지시의 다음 구매 단계를 이어 간다. "
                + "사용자가 결제 화면을 넘겨 달라고 했으면 notice 에 적힌 돈이 나가는 단추를 넘기는 방법을 따른다. 조회만 맡았으면 읽은 내용으로 답한다.");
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
     * @param handed 누르지 않고 사람에게 넘길 마지막 단추. 넘기지 않으면 null
     * @param sheet 결제로 넘길 때 비서가 화면에서 읽은 주문서 요약. 없으면 null
     * @param money 비서가 낸 누르기의 결과. 누르기나 고르기가 있는데 없으면 거절한다
     */
    public Map<String, Object> act(McpCaller caller, List<PageStep> steps, HandedButton handed, PaymentHandoffs.Order sheet,
        MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, handed, false, null, sheet, money)));
    }


    /** 파일 칸이나 파일을 고르는 단추에 파일을 넣는다. 화면 조작과 같은 판정을 지난다. 파일이 요청자의 것인지는 부르는 쪽이 확인한다. */
    public McpToolResult upload(McpCaller caller, String ref, List<UploadFile> files) {
        return BrowserToolAccess.typed(runTool(caller, ACT, () -> onScreen(caller,
            () -> actPage(caller, null, List.of(PageStep.upload(ref, files)), null, false, null, null, OPENS_CHOOSER))));
    }


    /** 주문 준비라고 명시한 요청이다. 인자는 권한을 만들지 않으며 서버가 실행과 탭을 대조한다. */
    public Map<String, Object> purchase(McpCaller caller, List<PageStep> steps, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, null, true, null, null, money)));
    }


    public Map<String, Object> submit(McpCaller caller, List<PageStep> steps, Order order, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> actPage(caller, null, steps, null, true, order, null, money)));
    }


    /** 한 탭에서 조작을 하고, 마지막 단계가 사람 몫이면 그 앞에서 멈춘다. */
    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, MoneyPress money) {
        return act(caller, tabId, steps, null, money);
    }


    public Map<String, Object> act(McpCaller caller, String tabId, List<PageStep> steps, HandedButton handed, MoneyPress money) {
        return runTool(caller, ACT, () -> ready(caller).orElseGet(() -> actPage(caller, tabId, steps, handed, false, null, null, money)));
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
        return actPlan.withoutRepay(stopped, () -> purchase.checkingOrders(caller).isPresent());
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


    private Map<String, Object> actPage(McpCaller caller, String expectedTab, List<PageStep> requested, HandedButton handed,
        boolean delegated, Order order, PaymentHandoffs.Order sheet, MoneyPress money) {
        return actPage(caller, expectedTab, requested, handed, delegated, order, sheet, money, false);
    }


    /**
     * @param handed 누르지 않고 사람에게 넘길 마지막 단추. 넘기지 않으면 null
     * @param addressOnly 구매 링크 하나를 누르지 않고 주소로만 여는가
     */
    private Map<String, Object> actPage(McpCaller caller, String expectedTab, List<PageStep> requested, HandedButton handed,
        boolean delegated, Order order, PaymentHandoffs.Order sheet, MoneyPress money, boolean addressOnly) {
        boolean handoff = handed != null;
        boolean paymentHandoff = handoff && handed.payment();
        Optional<Map<String, Object>> unpressable = moneyGate.refusal(caller, requested, handoff, order, money);
        if (unpressable.isPresent()) {
            return unpressable.get();
        }
        Map<String, Object> failure = new LinkedHashMap<>();
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ownedSites.listUnavailable();
        }
        ScreenRead screen = readPage(caller, sites.get(), expectedTab, failure, false, null, delegated, Asked.NONE);
        if (screen == null) {
            return failure;
        }
        // 늦은 인증을 기다리는 창에서는 화면이 바뀌어도 누르거나 입력하지 않는다.
        var waiting = purchase.waitingForWindow(caller);
        boolean keepWindow = waiting.isPresent() && waiting.map(purchase::submission).map(sent -> sent.windows().popup() != null).orElse(true);
        if (keepWindow || delegated && (order != null || !purchase.available(caller, screen))) {
            // 보낸 결제의 결과를 기다리는 동안은 화면이 바뀌었어도 새 번호로 다시 누르라고 답하지 않는다
            var checking = purchase.checkingOrders(caller);
            if (checking.isPresent()) {
                return actPlan.purchaseResult(requests, caller, screen.tabId(),
                    checking.get().with(McpBrowserActPlan.withDialogs(resources, checking.get().body(), screen.dialogs())));
            }
        }
        if (!screen.dialogs().closed().isEmpty()) {
            // 단계를 고른 비서는 방금 닫은 알림창의 글을 보지 못했다
            return actPlan.readFailure(PageReadStatus.PAGE_CHANGED, screen.dialogs());
        }
        // 비서가 읽을 때와 같은 읽기로 비교한다. purchase 를 붙였는지에 따라 읽는 방식이 다르면 그대로인 화면을 바뀌었다고 답한다
        ScreenRead observed = delegated || expectedTab != null ? screen : reading(caller, failure, () -> observedView(caller, screen, sites.get()));
        if (observed == null) {
            return failure;
        }
        if (observed != screen) {
            if (!BrowserPurchaseGrant.sameScreen(observed, screen, McpBrowserActPlan.refs(requested))) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED, observed.dialogs());
            }
            // 결제 단추 하나를 사람에게 넘기는 것은 누르지 않으므로 아래의 넘기기가 맡는다. 구매용으로 읽어도 결제 화면이면 승인으로 누를 수 없는 화면이라 아래의 안내를 준다
            if (screen.read().paymentScreen() && !observed.read().paymentScreen() && !(handoff && requested.size() == 1)) {
                return orderSheet(caller, screen, observed, requested, handoff, money);
            }
        }
        String tabId = screen.tabId();
        PageRead read = screen.read();
        if (delegated && order == null && purchase.usesChoice(caller)
            && !purchase.available(caller, screen)) {
            return McpToolService.jsonFailure(Map.of("status", "purchase_page_changed",
                "message", "구매 허락이 있는 화면이 아니다. 조건을 미리 읽는 단계에서는 purchase 없이 결제와 주문 확정이 없는 조작만 한다."),
                ToolFailureText.alternative("purchase_page_changed", "현재 화면을 다시 읽는다. purchase_available 이 참인 경우만 purchase 를 사용한다. "
                    + "조건 조회에서 purchase 를 반복하거나 사람에게 대신 주문서를 열게 하지 않는다."));
        }
        List<PageStep> steps;
        boolean rebound;
        boolean choiceTab = purchase.choiceTab(caller);
        if (!handoff && !paymentHandoff && (!delegated || choiceTab) && order == null && !read.paymentScreen()
            && requested.size() == 1 && requested.getFirst().action() == PageStep.Action.CLICK
            && (choiceTab || !purchase.restrictFreeClick(caller, tabId, screen.documentUrl()))) {
            var click = purchase.clickRef(caller, observed, requested.getFirst().ref());
            if (click.isEmpty()) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
            }
            steps = List.of(PageStep.click(click.get().ref()));
            rebound = click.get().rebound();
        } else {
            if (purchase.stale(caller, observed, McpBrowserActPlan.refs(requested))) {
                return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
            }
            steps = requested;
            rebound = false;
        }
        Optional<Map<String, Object>> invalid = delegated ? actPlan.refusal(read, steps, handoff, true) : actPlan.refusal(read, steps, handoff);
        if (invalid.isPresent()) {
            return McpToolService.jsonFailure(invalid.get(), ToolFailureText.alternative(String.valueOf(invalid.get().get("status")),
                resources.text(BrowserToolText.ACT_REFUSED_NEXT)));
        }
        try {
            Optional<Map<String, Object>> login = loginBoundary.heldByCard(caller, tabId);
            if (login.isPresent()) {
                return login.get();
            }
            // 앞선 결제가 정리되지 않았으면 구매 단추를 판단하지 않는다. 결제 화면과 제출은 아래에서 같은 기록으로 거절한다
            if (order == null && !read.paymentScreen() && MoneyPressGate.buys(steps, handoff, money)) {
                var unsettled = purchase.unsettled(caller, screen);
                if (unsettled.isPresent()) {
                    return actPlan.purchaseResult(requests, caller, tabId, unsettled.get());
                }
            }
            if (addressOnly && !read.paymentScreen()) {
                var unopened = clicks.purchaseRefusal(caller, screen, steps.getFirst().ref(), this);
                if (unopened.isPresent()) {
                    return unopened.get();
                }
            }
            var checked = moneyGate.check(new MoneyPressAsk(caller, screen, MoneyPressGate.pressed(steps, handoff), order != null, money),
                unread -> readPage(caller, sites.get(), null, unread, false, null, delegated, Asked.NONE));
            if (checked.refusal() != null) {
                // 보낸 결제의 결과를 기다리는 동안은 새 구매나 다시 누르기를 안내하지 않는다
                return purchase.checkingOrders(caller).map(checking -> actPlan.purchaseResult(requests, caller, tabId, checking)).orElse(checked.refusal());
            }
            // 방금 읽은 결과를 조작에 넘겨 다시 읽지 않게 한다. 구매 단추를 판단했으면 그 뒤에 다시 읽은 화면이다
            PageActScreen seen = PageActScreen.seen(checked.screen(), sites.get());
            // 비서가 떠난 만료된 결제 화면의 탭에서도 구매 단추는 탭 보호에 막히게 둔다
            PageActScreen view = MoneyPressGate.buys(steps, handoff, money) ? seen : seen.by(caller.browserTabScope());
            // 승인한 주문서 채우기가 비서를 기다리는 탭이면 구매 탭 허락으로 카드 없이 한다(purchase-flow 설계 「PR1 구매 탭 허락」)
            var actLog = actLog(caller);
            if (order != null) {
                var outcome = purchase.submit(caller, view, steps, actLog, order,
                    next -> readAfterAct(caller, sites.get(), next, new LinkedHashMap<>(), false), (before, after) -> moneyGate.onlyOpened(caller, before, after));
                return actPlan.purchaseResult(requests, caller, tabId, outcome);
            }
            // 결제 뒤 정리 중인 묶음의 넘긴 탭이면 팝업 거절 단추만 받는다. 결제 뒤 팝업은 주문서 주소에 남는 일이 많아 구매 탭 허락보다 앞에서 본다
            Optional<Map<String, Object>> popup = actPlan.paymentPopup(acts, caller, view, steps, handoff, rebound, actLog);
            if (popup.isPresent()) {
                return popup.get();
            }
            if (read.paymentScreen() && !(handoff && steps.size() == 1)) {
                return McpBrowserActPlan.paymentRequired(resources, purchase.paymentScreenNext(caller), purchase.checkingOrders(caller).isPresent());
            }
            if (addressOnly) {
                return clicks.openPurchaseLink(caller, view, steps.getFirst().ref(), this);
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
                    if (!purchase.usesChoice(caller) && after.read().paymentScreen()) {
                        return actPlan.unexpectedOrder(caller, after.tabId(), outcome);
                    }
                }
                return actPlan.purchaseResult(requests, caller, tabId, outcome);
            }
            List<PageStep> purchaseSteps = handoff ? steps.subList(0, steps.size() - 1) : steps;
            Optional<PurchaseActOutcome> granted = purchase.usesChoice(caller) ? Optional.empty()
                : purchase.act(caller, view, purchaseSteps, handoff, actLog, rebound);
            if (granted.isPresent()) {
                if (granted.get().body().get("done") instanceof Integer count && count > 0) {
                    screenActed(caller, tabId);
                }
                return actPlan.purchaseResult(requests, caller, tabId, granted.get(), sheet);
            }
            boolean paymentStop = handoff && (paymentHandoff || read.paymentScreen()) || MoneyPressGate.handsMoney(steps, handoff, money);
            var request = McpBrowserActPlan.request(checked.screen().read(), tabId, steps, handoff, paymentStop, sheet);
            // 비서가 넘기려 했든 서버가 사람 몫의 단추에서 멈추든 같다. 앞 단계를 하기 전에 본다. 하고 나서 거절하면 조작만 남고, 조작이 성공해 막은 기록이 지워진다
            if (request.stopLabel() != null && !read.paymentScreen()) {
                // 서버가 스스로 멈춘 단추는 누르려던 것이라, 누르기의 결과에 구매 단추인지가 있다
                var kept = moneyGate.checkHandoff(caller, checked.screen(), handoff ? handed.purchase() : money == null ? null : money.purchaseButton());
                if (kept.refusal() != null) {
                    return kept.refusal();
                }
            }
            return actPlan.execute(acts, requests, caller, request, actLog, view,
                cover -> purchase.shown(caller, cover), dialogs -> offered(caller, dialogs), () -> screenActed(caller, tabId));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_UNAVAILABLE) {
                // 조작을 보낸 뒤에도 나올 수 있어 어디까지 했는지 화면에서 확인하게 한다
                return actUnavailable();
            }
            return ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_DONE)) : unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser page act tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), ScreenFailure.describe(ex));
            boolean repeated = access.cdpFailed(caller, ex);
            if (ScreenFailure.crashed(ex)) {
                tabs.crashed(caller.browserKey(), ex instanceof CrashedTabException crashed ? crashed.tabId() : tabId);
                return actPlan.crashed(caller, resources.text(BrowserToolText.DONE_ACT_UNFINISHED), true, repeated);
            }
            return actUnavailable();
        }
    }


    /** 이 도구 호출의 작업 기록 자리다. */
    private PageActLog actLog(McpCaller caller) {
        String callKey = Sha256.hex(caller.context().sessionId() + "\n" + caller.context().toolCallId());
        return new PageActLog(runWorkLogs.of(caller.originExecution()), "browser:mcp:" + caller.executionId() + ":" + callKey);
    }


    /**
     * 사이트가 띄운 창에 비서가 고른 답을 한 번 전한다(docs/features/browser/assistant-login/design.md 의 「확인 창」). 조작과 같은 검사를 지난다.
     *
     * @param number 결과의 {@code open_dialog} 가 준 번호
     * @param text 글을 받는 창에 넣을 글. 없으면 null 이다
     * @param money 고른 답으로 생길 일. 없으면 거절한다
     */
    public Map<String, Object> answerDialog(McpCaller caller, long number, boolean accept, String text, MoneyPress money) {
        return runTool(caller, ACT, () -> onScreen(caller, () -> moneyGate.dialogRefusal(caller, money)
            .orElseGet(() -> sendAnswer(caller, number, accept, text))));
    }


    private Map<String, Object> sendAnswer(McpCaller caller, long number, boolean accept, String text) {
        try {
            DialogAnswered answered = dialogAnswers.answer(caller, number, accept, text, actLog(caller));
            return switch (answered.status()) {
                case TAKEN -> humanHeld(caller, BrowserToolAccess.UNSURE);
                case BROWSER_STOPPED -> actPlan.readFailure(PageReadStatus.BROWSER_STOPPED);
                default -> McpBrowserDialogAnswers.reply(resources, answered.with(offered(caller, answered.dialogs())));
            };
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_UNAVAILABLE) {
                return actUnavailable();
            }
            return ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_DONE)) : unavailable();
        } catch (RuntimeException ex) {
            log.warn("browser dialog answer tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), ScreenFailure.describe(ex));
            access.cdpFailed(caller, ex);
            return actUnavailable();
        }
    }


    /** 이 실행이 답할 수 있는 창에만 번호를 준다. 읽기만 하는 범위와 쓰기를 막은 실행, 결제를 넘긴 대화, 사람만 답할 창에는 주지 않는다. */
    @Override
    public PageDialogs offered(McpCaller caller, PageDialogs dialogs) {
        return dialogs.open() != null && dialogs.open().number() != null && refuseWrite(caller).isEmpty() && actPlan.paymentHeld(caller).isEmpty()
            && dialogAnswers.answerable(caller, dialogs.open()) ? dialogs.allowAnswer() : dialogs;
    }


    /** 구매 단추를 막은 화면을 사용자가 직접 하겠다고 했는가. 넘기는 까닭이 그것일 때만 묻는다. */
    public TakeoverVerdict userSpokeSinceBlock(McpCaller caller, String tabId) {
        return moneyGate.userSpokeSinceBlock(caller, tabId);
    }


    @Override
    public ScreenRead observedView(McpCaller caller, ScreenRead screen, List<OwnedSite> sites) {
        return purchase.usesChoice(caller) && purchase.available(caller, screen)
            ? assignedRead(caller, screen, sites, null) : screen;
    }


    /**
     * 맡은 구매의 주문서에서는 체크 칸과 고르기, 글자 넣기만 purchase 없이도 한다. 어느 단추가 결제를 확정하는지는 서버가 이름으로 정하지 못하므로 단추는 누르지 않고
     * 제출하는 방법을 알린다. 구매용 읽기에는 결제 요소라는 표시가 없어 일반 읽기에서 함께 보고, 비서가 구매나 결제
     * 단추라고 적은 요소도 누르지 않는다. 하는 단계도 구매 조작과 같은 검사를 지난다.
     */
    @Override
    public Map<String, Object> orderSheet(McpCaller caller, ScreenRead screen, ScreenRead observed, List<PageStep> steps, boolean handoff,
        MoneyPress money) {
        Optional<Map<String, Object>> readOnly = refuseWrite(caller);
        if (readOnly.isPresent()) {
            return readOnly.get();
        }
        if (purchase.stale(caller, observed, McpBrowserActPlan.refs(steps))) {
            return actPlan.readFailure(PageReadStatus.PAGE_CHANGED);
        }
        if (handoff) {
            return McpBrowserActPlan.handoffAlone(resources);
        }
        boolean presses = MoneyPressGate.buys(steps, false, money) || steps.stream().anyMatch(step -> step.action() == PageStep.Action.CLICK
            && !(observed.read().element(step.ref()).filter(row -> Boolean.TRUE.equals(row.get("toggle"))).isPresent()
                && screen.read().element(step.ref()).filter(row -> !"payment".equals(row.get("reason"))).isPresent()));
        if (presses) {
            return McpBrowserActPlan.purchaseRequired();
        }
        // 누르기의 결과를 적지 못하는 도구로 왔으면 결과를 적어 묶음 조작으로 보내게 한다
        return moneyGate.refusal(caller, steps, false, null, money)
            .orElseGet(() -> actPage(caller, null, steps, null, true, null, null, money));
    }


    /** 조작이 어디까지 됐는지 모르는 실패다. */
    private Map<String, Object> actUnavailable() {
        return McpToolService.jsonFailure(Map.of("status", "act_unavailable", "message", resources.text(BrowserToolText.ACT_UNAVAILABLE_MESSAGE)),
            ToolFailureText.alternative("act_unavailable", resources.text(BrowserToolText.ACT_UNAVAILABLE_NEXT)));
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
     * @return 읽지 못했으면 상태가 {@code OK} 가 아니고 {@code failure} 에 도구 결과가 있다. {@code PAGE_CHANGED} 는 화면이 넘어가는 중이라 읽지 못한 때뿐이다. 사람이 쥐었거나, 다른 탭이거나,
     * 플러그인이 맡는 사이트거나, 서비스에 닿지 못했으면 {@code UNKNOWN_TAB} 이다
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
            return ScreenRead.failed(PageReadStatus.UNKNOWN_TAB);
        }
        if (unread.read().status() != PageReadStatus.OK) {
            return ScreenRead.failed(unread.read().status()).with(unread.dialogs());
        }
        return ScreenRead.failed(PageReadStatus.UNKNOWN_TAB).with(expectedTab.equals(unread.tabId()) ? PageDialogs.NONE : unread.dialogs());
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


    /** 화면을 읽는다. 사람이 넘겨받았거나 브라우저가 고장 나 읽지 못하면 {@code failure} 에 까닭을 채우고 {@code null} 이다. */
    private ScreenRead reading(McpCaller caller, Map<String, Object> failure, Supplier<ScreenRead> reading) {
        try {
            return reading.get();
        } catch (ApiException ex) {
            log.info("browser page read tool stopped executionId={} kind={}", caller.executionId(), ex.code());
            failure.putAll(ex.code() == ErrorCode.BROWSER_HUMAN_HELD ? humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_READ)) : unavailable());
            return null;
        } catch (RuntimeException ex) {
            log.warn("browser page read tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), ScreenFailure.describe(ex));
            if (ex instanceof CrashedTabException crashed) {
                tabs.crashed(caller.browserKey(), crashed.tabId());
            }
            failure.putAll(cdpFailure(caller, ex, resources.text(BrowserToolText.DONE_UNREAD)));
            return null;
        }
    }


    /** 읽은 화면을 도구에 줄 수 있는지 판정하고 기록한다. 줄 수 없으면 {@code failure} 에 까닭을 채우고 {@code null} 이다. */
    private ScreenRead accept(McpCaller caller, List<OwnedSite> sites, String expectedTab, Map<String, Object> failure, boolean screenshot,
        BrowserScopeRoot root, Supplier<ScreenRead> reading) {
        ScreenRead seen = reading(caller, failure, reading);
        if (seen == null) {
            return null;
        }
        purchase.guard(caller, seen);
        ScreenRead screen = seen.with(offered(caller, seen.dialogs()));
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
            failure.putAll(blank.orElseGet(() -> related ? actPlan.dialogOpen(dialogs, false, true) : actPlan.readFailure(read.status(), dialogs)));
            return null;
        }
        toolSites.record(caller.executionId(), caller.context().toolCallId(), read.site());
        if (read.paymentScreen()) {
            toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.paymentRule(caller, read));
        }
        taskKnowledgeTrail.visitScreen(caller.executionId(), read.site());
        frame(caller, root, screen.tabId(), read.site());
        moneyGate.read(caller, screen);
        return screen;
    }


    /** 비서가 구매를 시작하는 링크라고 적은 누르기다. 화면 조작 도구와 같은 확인을 모두 지난 뒤 링크를 주소로만 연다. */
    public Map<String, Object> purchaseClick(McpCaller caller, String ref) {
        return runTool(caller, CLICK, () -> refuseWrite(caller).orElseGet(() -> onScreen(caller,
            () -> actPage(caller, null, List.of(PageStep.click(ref)), null, false, null, null, OPENS_LINK, true))));
    }


    @Override
    public void screenActed(McpCaller caller, String tabId) {
        blockedScreens.forget(caller, tabId);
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


    private Map<String, Object> unknownOrderScreen(McpCaller caller) {
        toolSites.forget(caller.executionId(), caller.context().toolCallId());
        return McpToolService.jsonFailure(Map.of("status", "payment_lookup_stopped", "message",
            "같은 결제의 주문 내역과 인증 창을 확인할 수 없어 멈췄다. 창을 그대로 두고 다시 제출하지 않는다. 사용자에게 결제 결과 확인을 요청한다."),
            ToolFailureText.askUser("payment_lookup_stopped"));
    }


    private Map<String, Object> readOrders(McpCaller caller, List<OwnedSite> sites, SubmittedOrder submitted, String url) {
        if (purchase.submitted(caller).filter(submitted::equals).isEmpty()) {
            return unknownOrderScreen(caller);
        }
        var orders = tabs.readOrders(caller.browserKey(), caller.browserTabScope(), sites, submitted.since(), submitted.windows(), url);
        if (orders.read().status() != PageReadStatus.OK || orders.dialogs().open() != null || orders.read().paymentScreen()
            || !url.equals(orders.documentUrl()) || !purchase.attended(caller) || purchase.submitted(caller).filter(submitted::equals).isEmpty()) {
            return unknownOrderScreen(caller);
        }
        // 원래 탭의 요소 번호를 현재 창에서 쓸 수 없도록 글만 건넨다.
        return McpToolService.success(JSON.writeValueAsString(Map.of("status", "ok", "order_history", loginBoundary.pageText(caller, orders),
            "page_text_truncated", orders.read().textTruncated(), "message",
            "원래 주문서에서 읽은 내역이다. 먼저 browser_page_read 로 남겨 둔 지금 창을 다시 읽는다. 결제 인증을 기다리면 조작하지 말고 browser_handoff 로 payment VERIFY 를 넘긴다. 다시 제출하지 않는다.")));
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
        Optional<Map<String, Object>> owned = LoginBoundary.oauth(url, resources).or(() -> ownedSites.refusal(caller, url.strip()));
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
            var waiting = purchase.waitingForWindow(caller);
            if (waiting.isPresent()) {
                var submitted = purchase.submission(waiting.get());
                if (submitted == null || !purchase.attended(caller) || tabs.screenSince(caller.browserKey()).filter(submitted.since()::equals).isEmpty()) {
                    return unknownOrderScreen(caller);
                }
                if (submitted.windows().popup() == null && tabs.current(caller.browserKey()).filter(tab -> submitted.windows().sheet().equals(tab.id())).isEmpty()) {
                    return unknownOrderScreen(caller);
                }
                if (submitted.windows().popup() != null) {
                    if (accountCheck || root != null) {
                        return unknownOrderScreen(caller);
                    }
                    return tabs.withScreenAccess(caller.browserKey(), () -> readOrders(caller, sites.get(), submitted, url.strip()));
                }
            }
            var before = actPlan.paymentTabBefore(caller, tabs);
            var page = tabs.open(caller.browserKey(), caller.browserTabScope(), url.strip(), scopedStart || access.canStart(caller), sites.get());
            if (page.isEmpty()) {
                return actPlan.readFailure(PageReadStatus.BROWSER_STOPPED);
            }
            var opened = page.map(PageOpened::tab);
            // 비서가 열려던 주소를 작업 주소로 기억한다. 로그인 화면으로 넘어가도 로그인이 끝나면 이 주소로 돌아간다
            workPages.visit(caller.browserKey(), opened.get().id(), url.strip());
            loginResults.opened(caller, url.strip());
            PageDialog shown = page.get().dialogs().open();
            // 도착한 화면이 스스로 옮겨 간 뒤 창을 띄웠을 수 있다. 그 창이 이번에 연 화면의 것이면 그 문서의 주소를 적는다
            purchase.knows(caller, opened.get().id(), shown != null && shown.arrived() && shown.pageUrl() != null ? shown.pageUrl() : opened.get().url());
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
            Optional<Map<String, Object>> blocked = LoginBoundary.oauth(arrived, resources).or(() -> ownedSites.refusal(caller, arrived));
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
            PageDialogs dialogs = offered(caller, page.get().dialogs());
            if (dialogs.open() != null) {
                // 주소는 열렸어도 사람이 답하기 전에는 읽지 못한다. 읽기 실패와 같은 다음 행동을 준다
                body.put("message", McpBrowserActPlan.dialogNext(resources, dialogs, purchase.purchaseRelated(caller, opened.get().id(), arrived)));
            }
            return McpToolService.success(JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, body, dialogs)));
        } catch (BrowserNavigationException ex) {
            if ("owned_site".equals(ex.code())) {
                return ownedSites.refusalFor(caller, ex.connectorId());
            }
            if (ex.dialogs().open() != null && ex.dialogs().open().arrived() && ex.dialogs().open().pageUrl() != null) {
                // 새 화면은 열렸고 그 화면이 띄운 창에 막혔다. 전부터 있던 화면의 창이면 비서가 연 탭으로 세지 않는다
                purchase.knows(caller, ex.dialogs().open().tabId(), ex.dialogs().open().pageUrl());
            }
            if (accountCheck && "page_unreachable".equals(ex.code())) {
                return actPlan.readFailure(PageReadStatus.PAGE_UNREACHABLE, offered(caller, ex.dialogs()));
            }
            if (NOT_OPENED.contains(ex.code())) {
                // 실패가 아닌 결과로 끝나지만 그 주소는 열지 못했다. 결제 내역 대조가 읽은 사이트로 세지 않게 지운다
                toolSites.forget(caller.executionId(), caller.context().toolCallId());
            }
            return actPlan.navigationFailure(caller, url.strip(), new BrowserNavigationException(ex.code(), ex.connectorId(), offered(caller, ex.dialogs())),
                root != null);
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
            log.warn("browser tab open tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), ScreenFailure.describe(ex));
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
