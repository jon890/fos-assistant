package com.bifos.assistant.mcp.browser.application;

import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserEffects;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.browser.application.BrowserPageActs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageActLog;
import com.bifos.assistant.browser.application.dto.PageActResult;
import com.bifos.assistant.browser.application.dto.PageActScreen;
import com.bifos.assistant.browser.application.dto.PageActStatus;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants;
import com.bifos.assistant.mcp.application.port.PurchasePreparationGrants;
import com.bifos.assistant.mcp.application.port.PurchaseTabGrants.Grant;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseActOutcome;
import com.bifos.assistant.mcp.browser.application.dto.PurchaseGrantDecision;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 사용자가 읽은 탭과 현재 요소, 주문 준비 권한을 함께 확인한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserPurchaseGrant {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final PurchaseTabGrants grants;
    private final PurchasePreparationGrants preparation;
    private final BrowserTabControl tabs;
    private final BrowserPageActs acts;
    private final McpBrowserTabDefinitions resources;
    private final Map<Long, Observation> reads = new LinkedHashMap<>();


    /** 마지막으로 모델에 보여 준 화면만 기억하고 본문과 입력값은 남기지 않는다. */
    public synchronized void remember(McpCaller caller, ScreenRead screen) {
        reads.put(caller.executionId(), new Observation(caller.user().id(), screen.tabId(), screen.read().document(),
            screen.read().elements().stream().collect(Collectors.toMap(
                row -> row.get("ref").toString(), row -> Sha256.hex(JSON.writeValueAsString(row))))));
        if (reads.size() > 1024) {
            reads.remove(reads.keySet().iterator().next());
        }
    }


    public boolean attended(McpCaller caller) {
        return preparation.allows(caller.user().id(), caller.executionId(), caller.originExecution().conversationId());
    }


    /** 조작 때와 같은 상품·문서·승인 조건을 통과한 단추만 모델에게 알린다. */
    public List<Map<String, Object>> modelElements(McpCaller caller, ScreenRead screen) {
        PageRead read = screen.read();
        if (!attended(caller)) {
            return read.modelElements();
        }
        Long userId = caller.user().id();
        String url = screen.documentUrl();
        Optional<Grant> restricted = preparation.active(userId) ? preparation.find(userId, caller.originExecution().conversationId(),
            caller.originExecution().treeRootId(), screen.tabId(), url) : Optional.empty();
        Optional<Grant> grant = restricted.or(() -> grants.find(userId, caller.browserTabScope(), screen.tabId()));
        return read.shoppingModelElements(url, ref -> {
            if (grant.isEmpty()) {
                return caller.originExecution().subtaskId() != null || !script(read, ref);
            }
            var decision = judge(grant.get(), url, read, List.of(PageStep.click(ref)));
            return decision.granted() && decision.refusal() == null;
        });
    }


    private static boolean script(PageRead read, String ref) {
        return read.element(ref).filter(row -> row.get("effect") instanceof String effect && effect.startsWith("purchase-script:")).isPresent();
    }


    public synchronized boolean stale(McpCaller caller, ScreenRead screen, List<String> refs) {
        Observation seen = reads.get(caller.executionId());
        return seen == null || !seen.user().equals(caller.user().id()) || !seen.tab().equals(screen.tabId())
            || seen.document() == null || seen.document().isBlank() || !seen.document().equals(screen.read().document())
            || refs.stream().anyMatch(ref -> screen.read().element(ref)
                .filter(row -> Sha256.hex(JSON.writeValueAsString(row)).equals(seen.elements().get(ref))).isEmpty());
    }


    private record Observation(Long user, String tab, String document, Map<String, String> elements) {
    }


    /**
     * 구매 탭 허락으로 조작하고, 허락 밖이면 부르는 쪽이 일반 조작을 맡는다. 넘길 마지막 단추는 받지 않는다.
     *
     * @param view 부르는 쪽이 방금 읽은 화면. 조작이 다시 읽지 않는다
     */
    public Optional<PurchaseActOutcome> act(McpCaller caller, PageActScreen view, List<PageStep> steps, boolean handoff, PageActLog actLog) {
        String tabId = view.seen().tabId();
        PageRead read = view.seen().read();
        Long userId = caller.user().id();
        BrowserTabScope scope = caller.browserTabScope();
        // 스크립트가 화면을 바꿀 수 있으므로 뒤에 다른 조작이나 넘기기를 묶지 않는다.
        boolean scripted = steps.stream().anyMatch(step -> script(read, step.ref()));
        if (scripted && (handoff || steps.size() != 1 || steps.getFirst().action() != PageStep.Action.CLICK)) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_split_handoff")));
        }
        Optional<Grant> grant = grants.find(userId, scope, tabId);
        boolean activePreparation = preparation.active(userId);
        if (grant.isEmpty() && !activePreparation) {
            return shop(caller, view, steps, handoff, actLog);
        }
        String url;
        try {
            url = tabs.list(userId, scope).tabs().stream().filter(tab -> tab.id().equals(tabId)).map(CdpTarget::url).findFirst().orElse(null);
        } catch (RuntimeException ex) {
            log.warn("구매 탭 주소를 읽지 못했다 executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
        }
        if (url == null) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
        }
        if (activePreparation) {
            try {
                var restricted = preparation.find(userId, caller.originExecution().conversationId(),
                    caller.originExecution().treeRootId(), tabId, url);
                if (restricted.isPresent()) {
                    grant = restricted;
                }
            } catch (RuntimeException ex) {
                return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
            }
        }
        if (grant.isEmpty()) {
            // 다른 탭으로 전용 권한을 옮기지 않고, 사람이 시작한 일반 대화인지 따로 확인한다.
            return shop(caller, view, steps, handoff, actLog);
        }
        if (!attended(caller)) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
        }
        PurchaseGrantDecision decision = judge(grant.get(), url, read, steps);
        if (!decision.granted()) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
        }
        if (decision.refusal() != null) {
            return Optional.of(new PurchaseActOutcome(true, decision.refusal()));
        }
        String screen = read.screen(steps.stream().map(PageStep::ref).toList());
        if (steps.size() == 1 && steps.getFirst().action() == PageStep.Action.CLICK && read.element(steps.getFirst().ref())
            .filter(row -> row.get("effect") instanceof String effect && effect.startsWith("purchase-")).isPresent()) {
            if (handoff || !url.equals(view.seen().documentUrl())) {
                return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
            }
            return outcome(acts.shop(userId, view, screen, steps, actLog, grant.get().preparation() ? null : scope));
        }
        PageActResult result = grant.get().preparation()
            ? acts.prepareCheckout(userId, view, screen, steps, handoff, url, grant.get().checkoutPages(), actLog)
            : acts.act(userId, view, screen, steps, handoff, !handoff && decision.allowHuman(), url, actLog, scope);
        return outcome(result);
    }


    private Optional<PurchaseActOutcome> shop(McpCaller caller, PageActScreen view, List<PageStep> steps, boolean handoff, PageActLog actLog) {
        PageRead read = view.seen().read();
        if (steps.isEmpty() || !steps.stream().allMatch(step -> read.element(step.ref())
            .filter(row -> !Boolean.TRUE.equals(row.get("human_only")) && row.get("effect") instanceof String effect && BrowserEffects.shopping(effect, read.elements()))
            .isPresent())) {
            return Optional.empty();
        }
        Long userId = caller.user().id();
        if (read.paymentScreen() || !attended(caller)
            || caller.originExecution().subtaskId() == null && steps.stream().anyMatch(step -> script(read, step.ref()))) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_page_changed")));
        }
        if (handoff) {
            return Optional.of(new PurchaseActOutcome(true, Map.of("status", "purchase_split_handoff")));
        }
        return outcome(acts.shop(userId, view, read.screen(steps.stream().map(PageStep::ref).toList()), steps, actLog));
    }


    private Optional<PurchaseActOutcome> outcome(PageActResult result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", result.status().name().toLowerCase(Locale.ROOT));
        body.put("done", result.done());
        body.put("grant", "purchase");
        boolean refused = result.status() != PageActStatus.DONE && result.status() != PageActStatus.HANDED_OFF;
        body.put("message", switch (result.status()) {
            case NOT_LOGGED -> resources.text(BrowserToolText.PURCHASE_NOT_LOGGED_MESSAGE);
            case DONE, HANDED_OFF -> resources.text(BrowserToolText.PURCHASE_DONE_MESSAGE);
            default -> resources.text(BrowserToolText.PURCHASE_FAILED_MESSAGE);
        });
        return Optional.of(new PurchaseActOutcome(refused, body));
    }


    /** 읽기용 클릭이 전용 탭의 조작 제한을 우회하지 않게 한다. */
    public boolean restrictFreeClick(McpCaller caller, String tabId, String url) {
        Long userId = caller.user().id();
        return grants.find(userId, caller.browserTabScope(), tabId).isPresent()
            || preparation.active(userId) && preparation.find(userId, caller.originExecution().conversationId(),
                caller.originExecution().treeRootId(), tabId, url).isPresent();
    }


    /** 허락이 지키는 조건을 본다. 탭 주소가 주문서면 거절, 승인한 상품 주소가 아니면 허락이 없다. */
    PurchaseGrantDecision judge(Grant grant, String tabUrl, PageRead read, List<PageStep> steps) {
        if (tabUrl == null) {
            return PurchaseGrantDecision.NONE;
        }
        if (grant.checkoutPages().stream().anyMatch(tabUrl::startsWith)) {
            return refuse("purchase_checkout_page", resources.text(BrowserToolText.PURCHASE_CHECKOUT_PAGE_MESSAGE));
        }
        if (grant.preparation() && (!grant.writable() || !Objects.equals(grant.document(), read.document())
            || !bare(tabUrl).equals(bare(grant.productUrl())))) {
            return refuse("purchase_page_changed", resources.text(BrowserToolText.PURCHASE_CHECKOUT_PAGE_MESSAGE));
        }
        if (!bare(tabUrl).equals(bare(grant.productUrl()))) {
            return PurchaseGrantDecision.NONE;
        }

        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (grant.preparation() && step.action() == PageStep.Action.CLICK && !safePreparationClick(element, grant)) {
                return refuse("purchase_human_only", resources.text(BrowserToolText.PURCHASE_UNVERIFIED_MESSAGE));
            }
            if (Boolean.TRUE.equals(element.get("human_only"))) {
                return refuse("purchase_human_only", resources.text(BrowserToolText.PURCHASE_HUMAN_ONLY_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.CLICK && grant.avoidLabels().stream().anyMatch(label::contains)) {
                return refuse("purchase_avoided", resources.text(BrowserToolText.PURCHASE_AVOIDED_MESSAGE, i + 1));
            }
            if (step.action() == PageStep.Action.SELECT && grant.optionLabels().stream().noneMatch(approved -> approvedOption(step.option(), approved))) {
                return refuse("purchase_option", resources.text(BrowserToolText.PURCHASE_OPTION_MESSAGE, i + 1));
            }
            if (step.typing() && (grant.preparation() && !"number".equals(element.get("input_type"))
                || !step.text().strip().equals(String.valueOf(grant.quantity())))) {
                return refuse("purchase_quantity", resources.text(BrowserToolText.PURCHASE_QUANTITY_MESSAGE, i + 1));
            }
        }
        return new PurchaseGrantDecision(true, null, false);
    }


    private static boolean safePreparationClick(Map<String, Object> element, Grant grant) {
        if (Boolean.TRUE.equals(element.get("human_only"))) {
            return false;
        }
        String effect = String.valueOf(element.get("effect"));
        if ("button".equals(element.get("kind")) && (effect.startsWith("purchase-script:")
            || effect.startsWith("purchase-details:") || effect.startsWith("purchase-dialog:"))) {
            return true;
        }
        if ("link".equals(element.get("kind")) && (Boolean.TRUE.equals(element.get("free_click")) || effect.startsWith("purchase-link:"))) {
            Object href = element.get(PageRead.HREF);
            return href instanceof String url && BrowserEffects.checkout(url, grant.checkoutPages());
        }
        return false;
    }


    /**
     * 고를 선택지가 승인한 옵션 값인가. 이름이 같거나 그 뒤에 추가 금액 표시(「 (」 나 「(」)만 붙은 것이다. 「L」 을 승인했으면 「XL」 은 아니다.
     * 플러그인 채우기의 층 옵션 고르기와 같은 규칙이다.
     */
    static boolean approvedOption(String option, String label) {
        return option.equals(label) || option.startsWith(label + " (") || option.startsWith(label + "(");
    }


    /** 조회 글과 조각을 뗀 주소다. */
    private static String bare(String url) {
        int cut = url.length();
        for (char mark : new char[] {'?', '#'}) {
            int at = url.indexOf(mark);
            if (at >= 0 && at < cut) {
                cut = at;
            }
        }
        return url.substring(0, cut);
    }


    private static PurchaseGrantDecision refuse(String status, String message) {
        return new PurchaseGrantDecision(true, Map.of("status", status, "message", message), false);
    }
}
