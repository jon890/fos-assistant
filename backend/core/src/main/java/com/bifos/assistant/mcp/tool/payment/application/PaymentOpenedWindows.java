package com.bifos.assistant.mcp.tool.payment.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.payment.application.dto.OpenedPaymentWindow;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 결제 창의 요청 단추를 누른 뒤 새로 뜬 창을 찾는다. 요청 앞에 이미 있던 창은 세지 않는다. 열린 창을 보기만 하고 누르거나 닫지 않는다
 * (docs/features/connectors/purchase-flow/design.md 의 「요청 뒤에 새로 뜬 창」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentOpenedWindows {
    /** 요청의 답을 받은 뒤 창을 여는 결제 창이 있어 이만큼 기다린다. */
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Duration POLL = Duration.ofMillis(250);
    /** 연 창을 따라 올라가는 깊이의 상한이다. */
    private static final int MAX_DEPTH = 5;
    private static final int MAX_SITES = 3;

    private final BrowserTabControl tabs;


    /** 요청 단추를 누르기 직전에 열린 창이다. 읽지 못했으면 빈 값이고, 그러면 어느 창이 새로 떴는지 정하지 않는다. */
    public Optional<Map<String, CdpTarget>> before(McpCaller caller) {
        return windows(caller).map(PaymentOpenedWindows::byId);
    }


    /**
     * 결제와 이어진 새 창이 하나 보이면 바로, 아니면 정한 시간까지 기다렸다 답한다. 결제와 이어진 창은 결제 창에서 열렸고, 결제 창과 등록 도메인이 같은 창이다. 도메인이
     * 다르면 결제 단추나 본인 인증 칸이 보여도 고르지 않는다. 다른 상품의 결제나 번호를 묻는 광고도 그런 화면이라, 사람이 승인하지 않은 결제로 이끌 수 있다.
     */
    public OpenedPaymentWindow find(McpCaller caller, String paymentTab, Map<String, CdpTarget> before) {
        return find(caller, paymentTab, before, WAIT);
    }


    OpenedPaymentWindow find(McpCaller caller, String paymentTab, Map<String, CdpTarget> before, Duration wait) {
        if (before == null) {
            return OpenedPaymentWindow.NONE;
        }
        String paymentSite = before.containsKey(paymentTab) ? site(before.get(paymentTab)) : "";
        long deadline = System.nanoTime() + wait.toNanos();
        OpenedPaymentWindow last = OpenedPaymentWindow.NONE;
        while (true) {
            last = windows(caller).map(now -> look(paymentTab, paymentSite, before, now)).orElse(last);
            if (last.tab() != null || System.nanoTime() >= deadline || !pause()) {
                return last;
            }
        }
    }


    /** 브라우저를 찾다 난 오류도 읽지 못한 것으로 본다. 결제 창의 차례를 잡은 채 도구가 오류로 끝나면 그 창을 채우지도 사람에게 넘기지도 못한다. */
    private Optional<List<CdpTarget>> windows(McpCaller caller) {
        try {
            return tabs.windows(caller.browserKey());
        } catch (RuntimeException ex) {
            log.warn("payment windows lookup failed executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private OpenedPaymentWindow look(String paymentTab, String paymentSite, Map<String, CdpTarget> before, List<CdpTarget> now) {
        Map<String, CdpTarget> open = byId(now);
        List<CdpTarget> fresh = now.stream().filter(each -> !before.containsKey(each.id())).toList();
        boolean paymentOpen = open.containsKey(paymentTab);
        if (fresh.isEmpty()) {
            return new OpenedPaymentWindow(null, "", false, paymentOpen);
        }
        List<CdpTarget> related = fresh.stream().filter(each -> openedFrom(each, paymentTab, open))
            .filter(each -> !site(each).isEmpty() && site(each).equals(paymentSite)).toList();
        if (related.size() == 1) {
            return new OpenedPaymentWindow(related.getFirst().id(), site(related.getFirst()), false, paymentOpen);
        }
        return new OpenedPaymentWindow(null, sites(fresh), true, paymentOpen);
    }


    private static boolean openedFrom(CdpTarget tab, String root, Map<String, CdpTarget> open) {
        String opener = tab.openerTabId();
        for (int depth = 0; opener != null && !opener.isEmpty() && depth < MAX_DEPTH; depth++) {
            if (opener.equals(root)) {
                return true;
            }
            opener = open.containsKey(opener) ? open.get(opener).openerTabId() : null;
        }
        return false;
    }


    private static String site(CdpTarget tab) {
        return Optional.ofNullable(WebHosts.host(tab.url())).flatMap(LoginSites::site).orElse("");
    }


    /** 어느 창인지 사람이 알아보게 할 등록 도메인이다. 많으면 앞의 몇 개만 적는다. */
    private static String sites(List<CdpTarget> pages) {
        return pages.stream().map(PaymentOpenedWindows::site).filter(each -> !each.isEmpty()).distinct().limit(MAX_SITES).collect(Collectors.joining(", "));
    }


    private static Map<String, CdpTarget> byId(List<CdpTarget> pages) {
        return pages.stream().collect(Collectors.toMap(CdpTarget::id, Function.identity(), (one, other) -> one));
    }


    private static boolean pause() {
        try {
            Thread.sleep(POLL);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
