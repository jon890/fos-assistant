package com.bifos.assistant.mcp.browser.application;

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

/**
 * 구매 탭 허락 안의 화면 조작을 카드 없이 한다(docs/features/connectors/purchase-flow/design.md 의 「PR1 구매 탭 허락」, 「PR1 구매 탭 허락」).
 * {@code McpBrowserTabTools#act} 가 {@code McpBrowserActPlan#refusal} 을 지난 뒤 부른다. 도구 결과의 꼴은 부르는 쪽이 만든다.
 *
 * <p>허락이 지키는 조건만 본다. 탭 주소가 승인한 상품 주소여야 하고, 주문서 주소에서는 어떤 조작도 거절한다. 고르기 칸은 승인한 옵션 글을 품은
 * 선택지만, 글자 넣기는 승인한 수량 글만 받는다. 피할 이름의 단추와 결제가 아닌 사람 몫 단추는 거절한다. 그 밖의 탭과 주소는 일반 화면 조작의 규칙을 따른다. 서비스 이름을 모른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserPurchaseGrant {
    static final String CHECKOUT_PAGE = "주문서에서는 아무것도 누르지 않는다. 주문서에 닿았으면 approval_resume 을 부른다.";
    private final PurchaseTabGrants grants;
    private final PurchasePreparationGrants preparation;
    private final BrowserTabControl tabs;
    private final BrowserPageActs acts;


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
        Optional<Grant> grant = grants.find(userId, scope, tabId);
        boolean activePreparation = preparation.active(userId);
        if (grant.isEmpty() && !activePreparation) {
            return Optional.empty();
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
            return Optional.empty();
        }
        PurchaseGrantDecision decision = judge(grant.get(), url, read, steps);
        if (!decision.granted()) {
            return Optional.empty();
        }
        if (decision.refusal() != null) {
            return Optional.of(new PurchaseActOutcome(true, decision.refusal()));
        }
        String screen = read.screen(steps.stream().map(PageStep::ref).toList());
        PageActResult result = grant.get().preparation()
            ? acts.prepareCheckout(userId, view, screen, steps, handoff, url, grant.get().checkoutPages(), actLog)
            : acts.act(userId, view, screen, steps, handoff, !handoff && decision.allowHuman(), url, actLog, scope);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", result.status().name().toLowerCase(Locale.ROOT));
        body.put("done", result.done());
        body.put("grant", "purchase");
        boolean refused = result.status() != PageActStatus.DONE && result.status() != PageActStatus.HANDED_OFF;
        body.put("message", switch (result.status()) {
            case NOT_LOGGED -> "작업 기록을 남기지 못해 그 단계부터 멈췄다. 화면에서 완료한 단계를 확인한다.";
            case DONE, HANDED_OFF -> "구매 탭 허락으로 승인 카드 없이 했다. 바뀐 화면은 browser_page_read 로 다시 읽는다.";
            default -> "구매 탭 조작을 끝내지 못했다. 화면에서 완료한 단계와 현재 상태를 확인한다.";
        });
        return Optional.of(new PurchaseActOutcome(refused, body));
    }


    /** 읽기용 클릭이 전용 탭의 조작 제한을 우회하지 않게 한다. */
    public boolean restrictFreeClick(McpCaller caller, String tabId, String url) {
        Long userId = caller.user().id();
        return preparation.active(userId) && preparation.find(userId, caller.originExecution().conversationId(),
            caller.originExecution().treeRootId(), tabId, url).isPresent();
    }


    /** 허락이 지키는 조건을 본다. 탭 주소가 주문서면 거절, 승인한 상품 주소가 아니면 허락이 없다. */
    public static PurchaseGrantDecision judge(Grant grant, String tabUrl, PageRead read, List<PageStep> steps) {
        if (tabUrl == null) {
            return PurchaseGrantDecision.NONE;
        }
        if (grant.checkoutPages().stream().anyMatch(tabUrl::startsWith)) {
            return refuse("purchase_checkout_page", CHECKOUT_PAGE);
        }
        if (grant.preparation() && (!grant.writable() || !Objects.equals(grant.document(), read.document())
            || !bare(tabUrl).equals(bare(grant.productUrl())))) {
            return refuse("purchase_page_changed", CHECKOUT_PAGE);
        }
        if (!bare(tabUrl).equals(bare(grant.productUrl()))) {
            return PurchaseGrantDecision.NONE;
        }
        boolean allowHuman = false;
        for (int i = 0; i < steps.size(); i++) {
            PageStep step = steps.get(i);
            Map<String, Object> element = read.element(step.ref()).orElseThrow();
            String label = String.valueOf(element.getOrDefault("label", ""));
            if (grant.preparation() && step.action() == PageStep.Action.CLICK && !safePreparationClick(element, grant)) {
                return refuse("purchase_human_only", "이 조작이 주문서만 여는지 확인할 수 없어 직접 확인이 필요해요.");
            }
            if (Boolean.TRUE.equals(element.get("human_only"))) {
                // 사람 몫 요소는 결제 단추를 마지막에 누를 때만 받는다. 「구매하기」, 「바로구매」 가 여기 든다
                if (step.action() != PageStep.Action.CLICK || i < steps.size() - 1 || !"payment".equals(element.get("reason"))) {
                    return refuse("purchase_human_only", (i + 1) + "번째 단계는 사람이 할 요소다. 구매 탭 허락에서도 누르지 않는다.");
                }
                allowHuman = true;
            }
            if (step.action() == PageStep.Action.CLICK && grant.avoidLabels().stream().anyMatch(label::contains)) {
                return refuse("purchase_avoided", (i + 1) + "번째 단계는 구매에서 누르지 않는 단추다(예: 장바구니).");
            }
            if (step.action() == PageStep.Action.SELECT && grant.optionLabels().stream().noneMatch(approved -> approvedOption(step.option(), approved))) {
                return refuse("purchase_option", (i + 1) + "번째 단계는 승인한 옵션이 아니다.");
            }
            if (step.typing() && (grant.preparation() && !"number".equals(element.get("input_type"))
                || !step.text().strip().equals(String.valueOf(grant.quantity())))) {
                return refuse("purchase_quantity", (i + 1) + "번째 단계는 승인한 수량이 아니다. 글자는 승인한 수량만 넣는다.");
            }
        }
        return new PurchaseGrantDecision(true, null, allowHuman);
    }


    private static boolean safePreparationClick(Map<String, Object> element, Grant grant) {
        if (Boolean.TRUE.equals(element.get("human_only")) || !Boolean.TRUE.equals(element.get("free_click"))) {
            return false;
        }
        if ("link".equals(element.get("kind"))) {
            Object href = element.get(PageRead.HREF);
            return href instanceof String url && grant.checkoutPages().stream().anyMatch(url::startsWith);
        }
        return "button".equals(element.get("kind"));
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
