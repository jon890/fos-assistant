package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageClick;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.browser.domain.CrashedTabException;
import com.bifos.assistant.browser.domain.OwnedSite;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserClickReplies;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeRoot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 쓰기가 아닌 누르기({@code browser_page_click}) 하나를 하는 일이다. 권한과 차례는 부르는 {@link McpBrowserTabTools} 가 먼저 확인한다
 * (docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBrowserClicks {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final BrowserTabControl tabs;
    private final BrowserPageActs acts;
    private final BrowserOwnedSites ownedSites;
    private final LoginScreenGuard loginGuard;
    private final BrowserPurchaseGrant purchase;
    private final BrowserToolSites toolSites;
    private final BrowserRunFrames runFrames;
    private final TaskKnowledgeTrail taskKnowledgeTrail;
    private final BriefingBrowserScope briefingScope;
    private final McpBrowserTabDefinitions resources;
    private final BrowserWorkPages workPages;


    /**
     * 지금 화면을 한 번 읽어 판정한 뒤 단계 하나짜리 조작을 보낸다. 지금 화면은 브라우저 서비스가 읽으면서 고른다. 읽은 결과는 판정에만 쓰고 비서에게 주지 않는다.
     *
     * @param replies 다른 화면 도구와 같은 글의 결과를 만드는 쪽
     * @param expectedTab 누르려던 탭 번호. 지금 화면이 그 탭이 아니면 누르지 않는다. 지금 화면에 그대로 누르면 null 이다
     * @param root 읽기만 하는 범위(아침 브리핑의 웹 서비스 읽기)의 루트. 범위가 없으면 null 이다. 범위가 있으면 지금 서비스의 사이트 화면에서만 누르고, 링크
     * 목적지도 그 사이트여야 하며, {@code free_click} 이 아닌 단추와 링크도 카드 없이 누른다. 그 로그인 화면의 누르기는 로그인 화면 판정이 거절한다
     */
    public Map<String, Object> click(McpCaller caller, String expectedTab, String ref, BrowserClickReplies replies, BrowserScopeRoot root) {
        Optional<List<OwnedSite>> sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return ownedSites.listUnavailable();
        }
        PageClick click;
        String tabId = expectedTab;
        AtomicBoolean oauth = new AtomicBoolean();
        AtomicBoolean outside = new AtomicBoolean();
        AtomicBoolean held = new AtomicBoolean();
        try {
            String clickRef = ref;
            // 누르기는 구매를 이어 가는 탭에 하지 않는다. 그 탭을 지킬 창으로 두고 읽는다. 비서가 떠난 만료된 결제 화면의 탭만 푼다
            ScreenRead seen = tabs.read(caller.browserKey(), caller.browserTabScope().forActs(), sites.get());
            purchase.guard(caller, seen);
            seen = seen.with(replies.offered(caller, seen.dialogs()));
            if (seen.connectorId() != null) {
                return ownedSites.refusalFor(caller, seen.connectorId());
            }
            if (seen.tabId() != null) {
                tabId = seen.tabId();
            }
            if (!seen.dialogs().closed().isEmpty()) {
                // 누를 것을 고른 비서는 방금 닫은 알림창의 글을 보지 못했다
                return replies.readFailure(PageReadStatus.PAGE_CHANGED, seen.dialogs());
            }
            String target = tabId;
            if (seen.read().status() == PageReadStatus.NON_PUBLIC_ADDRESS && expectedTab == null) {
                // 공개 웹 주소가 아니라서 읽지 못했을 때만 아직 아무 주소도 열지 않은 빈 화면인지 묻는다
                Optional<Map<String, Object>> blank = tabs.current(caller.browserKey()).flatMap(page -> replies.blankScreen(page.url()));
                if (blank.isPresent()) {
                    return blank.get();
                }
            }
            if (root != null && seen.read().status() == PageReadStatus.OK) {
                Optional<Map<String, Object>> away = briefingScope.onPage(root, caller, target, seen.read().site());
                if (away.isPresent()) {
                    return away.get();
                }
            }
            if (seen.read().status() == PageReadStatus.OK && (expectedTab == null || expectedTab.equals(seen.tabId()))) {
                // 비서가 읽을 때와 같은 읽기로 비교한다. 읽는 방식이 다르면 그대로인 화면을 바뀌었다고 답한다
                ScreenRead observed = root == null && expectedTab == null ? replies.observedView(caller, seen, sites.get()) : seen;
                if (observed != seen && !BrowserPurchaseGrant.sameScreen(observed, seen, List.of(ref))) {
                    return replies.readFailure(PageReadStatus.PAGE_CHANGED, observed.dialogs());
                }
                // 구매용으로 읽어도 결제 화면이면 승인으로 누를 수 없는 화면이라 아래의 안내를 준다
                if (observed != seen && seen.read().paymentScreen() && !observed.read().paymentScreen()) {
                    return replies.orderSheet(caller, seen, observed, List.of(PageStep.click(ref)), false, null);
                }
                if (!seen.read().paymentScreen() && !seen.read().authenticationRequired()
                    && (purchase.choiceTab(caller) || !purchase.restrictFreeClick(caller, target, seen.documentUrl()))) {
                    var found = purchase.clickRef(caller, observed, ref);
                    if (found.isEmpty()) {
                        return replies.readFailure(PageReadStatus.PAGE_CHANGED);
                    }
                    clickRef = found.get().ref();
                } else if (purchase.stale(caller, observed, List.of(ref))) {
                    return replies.readFailure(PageReadStatus.PAGE_CHANGED);
                }
                // 인증 화면은 비서가 누르지 않는다. 결제 인증이면 결제 넘기기의 인증 단계로 먼저 보낸다
                if (root == null && purchase.paymentAuthentication(caller, seen)) {
                    return McpBrowserActPlan.verificationRequired(resources);
                }
                if (seen.read().paymentScreen()) {
                    toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.paymentRule(caller, seen.read()));
                    return McpBrowserActPlan.paymentRequired(resources, purchase.paymentScreenNext(caller), purchase.checkingOrders(caller).isPresent());
                }
                // 로그인 중 2단계 인증번호 화면은 로그인 판단이 로그인 화면으로 보고 대화의 로그인 카드로 받는다(로그인 값은 카드에서 받는다)
                // 앱에 넣을 코드가 보이는 화면이면 승인 뒤의 확인을 비서가 누른다. 읽기만 하는 범위에서는 받지 않는다
                boolean codeClick = root == null && seen.read().codeClickable(List.of(clickRef));
                Optional<Map<String, Object>> login = loginGuard.refusal(caller, target, List.of(clickRef), codeClick);
                if (login.isPresent()) {
                    return login.get();
                }
                if (root == null && !codeClick && seen.read().authenticationRequired()) {
                    // 로그인도 결제도 아닌 본인 인증 화면은 일반 본인 인증 넘기기로 보낸다(화면 넘기기와 같은 판정)
                    return identityRequired(caller, seen);
                }
                // 누르기 직전의 화면을 작업 주소로 기억한다. 누른 뒤 로그인 화면으로 넘어가도 로그인이 끝나면 이 화면으로 돌아간다
                workPages.visit(caller.browserKey(), target, seen.documentUrl());
            }
            Predicate<String> blocked = LoginScreenGuard.authorizeMarking(oauth).or(ownedSites.owns(caller))
                .or(url -> purchase.restrictFreeClick(caller, target, url) && marked(held));
            click = acts.click(caller.browserKey(), new PageActScreen(expectedTab, seen, sites.get(), caller.browserTabScope().forActs()), clickRef,
                root == null ? blocked : blocked.or(briefingScope.outsideMarking(root, outside)), root != null);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.BROWSER_HUMAN_HELD) {
                log.warn("browser page click tool failed executionId={} kind={}", caller.executionId(), ex.code());
                return replies.unavailable();
            }
            return replies.humanHeld(caller, resources.text(BrowserToolText.DONE_NOT_CLICKED));
        } catch (RuntimeException ex) {
            log.warn("browser page click tool failed executionId={} kind={} {}", caller.executionId(), ex.getClass().getSimpleName(), ScreenFailure.describe(ex));
            if (ScreenFailure.crashed(ex)) {
                String crashedTab = ex instanceof CrashedTabException crashed ? crashed.tabId() : tabId;
                if (crashedTab != null) {
                    tabs.crashed(caller.browserKey(), crashedTab);
                }
            }
            return replies.cdpFailure(caller, ex, resources.text(BrowserToolText.DONE_CLICK_FAILED));
        }
        return result(caller, click, tabId, replies, root, oauth.get(), outside.get(), held.get());
    }


    /** 비서가 구매라고 적은 누르기를 이 도구로 하지 않을 까닭이다. 주소로만 열 수 있는 링크면 비어 있다. 구매를 맡은 탭은 화면 조작 도구가 맡는다. */
    public Optional<Map<String, Object>> purchaseRefusal(McpCaller caller, ScreenRead seen, String ref, BrowserClickReplies replies) {
        if (purchase.restrictFreeClick(caller, seen.tabId(), seen.documentUrl())) {
            return Optional.of(purchasePage());
        }
        if (seen.read().authenticationRequired() && !seen.read().codeClickable(List.of(ref))) {
            return Optional.of(identityRequired(caller, seen));
        }
        return seen.read().element(ref).filter(element -> !byAddress(element))
            .map(element -> result(caller, new PageClick(Boolean.TRUE.equals(element.get("human_only")) ? PageClick.Status.HUMAN_ONLY
                : PageClick.Status.WRITE_REQUIRED, ""), seen.tabId(), replies, null, false, false, false));
    }


    /**
     * 누르기 전에 다시 확인한 구매 링크를 주소로만 연다. 요소를 누르지 않으므로 페이지의 클릭 처리는 돌지 않는다. 화면과 구매 상태의 검사는 부르는 쪽이 먼저 한다.
     *
     * @param view 판단 모델이 본 것과 같은지 확인한 화면. 다시 읽지 않는다
     */
    public Map<String, Object> openPurchaseLink(McpCaller caller, PageActScreen view, String ref, BrowserClickReplies replies) {
        ScreenRead seen = view.seen();
        AtomicBoolean oauth = new AtomicBoolean();
        workPages.visit(caller.browserKey(), seen.tabId(), seen.documentUrl());
        PageClick click = acts.click(caller.browserKey(), view, ref, LoginScreenGuard.authorizeMarking(oauth).or(ownedSites.owns(caller)));
        return result(caller, click, seen.tabId(), replies, null, oauth.get(), false, false);
    }


    /** 누르지 않고 주소로만 열 수 있는 링크인가. 클릭 처리가 붙은 링크는 {@code free_click} 이어도 화면 읽기가 효과를 막음으로 준다. */
    private static boolean byAddress(Map<String, Object> element) {
        return "link".equals(element.get("kind")) && Boolean.TRUE.equals(element.get("free_click"))
            && element.get("effect") instanceof String effect && effect.startsWith("link:");
    }


    private Map<String, Object> identityRequired(McpCaller caller, ScreenRead seen) {
        toolSites.recordRule(caller.executionId(), caller.context().toolCallId(), McpBrowserActPlan.identityRule(caller, seen.read()));
        return McpBrowserActPlan.identityRequired();
    }


    /** 플러그인이 맡는 사이트가 아니라 구매를 맡은 화면이라 막았다. 연결 오류로 답하면 비서가 읽던 주문 내역까지 포기한다. */
    private Map<String, Object> purchasePage() {
        return McpToolService.jsonFailure(Map.of("status", "purchase_page", "message", resources.text(BrowserToolText.CLICK_PURCHASE_PAGE_MESSAGE)),
            ToolFailureText.alternative("purchase_page", resources.text(BrowserToolText.CLICK_PURCHASE_PAGE_NEXT)));
    }


    /** 누른 결과를 비서가 읽는 글로 바꾼다. 막은 까닭이 여럿이라 부르는 쪽이 표시한 것을 먼저 본다. */
    private Map<String, Object> result(McpCaller caller, PageClick click, String tabId, BrowserClickReplies replies, BrowserScopeRoot root, boolean oauth,
        boolean outside, boolean held) {
        if (oauth && click.status() == PageClick.Status.OWNED_SITE) {
            return LoginScreenGuard.oauthRefusal(resources);
        }
        if (outside && click.status() == PageClick.Status.OWNED_SITE) {
            return briefingScope.outsideLink();
        }
        if (held && click.status() == PageClick.Status.OWNED_SITE) {
            return purchasePage();
        }
        if (!click.site().isEmpty()) {
            toolSites.record(caller.executionId(), caller.context().toolCallId(), click.site());
            if (click.status() == PageClick.Status.CLICKED) {
                taskKnowledgeTrail.visitScreen(caller.executionId(), click.site());
            }
            // 브리핑 루트가 웹 서비스를 읽는 동안은 화면 카드에 적지 않는다
            if (tabId != null && (root == null || !root.briefing())) {
                runFrames.record(caller.browserKey(), caller.originExecution().treeRootId(), tabId, click.site());
            }
        }
        if (click.status() == PageClick.Status.CLICKED || click.acted()) {
            replies.screenActed(caller, tabId);
        }
        if (click.dialogs().open() != null && !click.status().taken()) {
            return replies.dialogOpen(replies.offered(caller, click.dialogs()), click.acted());
        }
        String status = click.status().name().toLowerCase(Locale.ROOT);
        if (root != null && click.status() == PageClick.Status.WRITE_REQUIRED) {
            return McpToolService.jsonFailure(Map.of("status", status, "message", resources.text(BrowserToolText.CLICK_WRITE_REQUIRED_READ_ONLY_MESSAGE)),
                ToolFailureText.alternative(status, resources.text(BrowserToolText.CLICK_WRITE_REQUIRED_READ_ONLY_NEXT)));
        }
        return switch (click.status()) {
            case CLICKED -> McpToolService.success(JSON.writeValueAsString(McpBrowserActPlan.withDialogs(resources, Map.of("status", "ok",
                "site", click.site(), "message", resources.text(BrowserToolText.CLICK_OK_MESSAGE)), click.dialogs())));
            case WRITE_REQUIRED -> McpToolService.jsonFailure(Map.of("status", status, "message",
                resources.text(BrowserToolText.CLICK_WRITE_REQUIRED_MESSAGE)),
                ToolFailureText.alternative(status, resources.text(BrowserToolText.CLICK_WRITE_REQUIRED_NEXT)));
            case HUMAN_ONLY -> McpToolService.jsonFailure(Map.of("status", status, "message", resources.text(BrowserToolText.CLICK_HUMAN_ONLY_MESSAGE)),
                ToolFailureText.alternative(status, resources.text(BrowserToolText.CLICK_HUMAN_ONLY_NEXT)));
            case UNKNOWN_ELEMENT, PAGE_CHANGED -> McpToolService.jsonFailure(McpBrowserActPlan.withDialogs(resources, Map.of("status", status,
                "message", resources.text(BrowserToolText.CLICK_UNKNOWN_ELEMENT_MESSAGE)), click.dialogs()),
                ToolFailureText.alternative(status, resources.text(BrowserToolText.CLICK_UNKNOWN_ELEMENT_NEXT)));
            case COVERED -> McpBrowserActPlan.covered(resources, Map.of("site", click.site()), purchase.shown(caller, click.cover()), click.dialogs(), root != null);
            case OWNED_SITE -> ownedSites.refusal(caller, "https://" + click.site() + "/").orElseGet(replies::unavailable);
            case BROWSER_STOPPED, UNKNOWN_TAB, NON_PUBLIC_ADDRESS, PAGE_UNREACHABLE ->
                replies.readFailure(PageReadStatus.valueOf(click.status().name()), click.dialogs());
            case PAGE_WAITING -> replies.clickWaiting(click.dialogs());
            case TAKEN_BEFORE, TAKEN_OVER -> McpBrowserActPlan.withClosedAlerts(resources, replies.humanHeld(caller,
                click.status() == PageClick.Status.TAKEN_BEFORE ? resources.text(BrowserToolText.DONE_NOT_CLICKED) : BrowserToolAccess.UNSURE),
                click.dialogs().closedOnly());
        };
    }


    private static boolean marked(AtomicBoolean flag) {
        flag.set(true);
        return true;
    }
}
