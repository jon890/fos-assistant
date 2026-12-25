package com.bifos.assistant.mcp.payment.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.payment.application.dto.OpenedPaymentWindow;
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

    private final BrowserTabControl tabs;


    /** 요청 단추를 누르기 직전에 열린 창이다. 읽지 못했으면 빈 값이고, 그러면 어느 창이 새로 떴는지 정하지 않는다. */
    public Optional<Map<String, CdpTarget>> before(McpCaller caller) {
        return tabs.windows(caller.browserKey()).map(PaymentOpenedWindows::byId);
    }


    /**
     * 결제와 이어진 새 창이 하나 보이면 바로, 아니면 정한 시간까지 기다렸다 답한다. 결제와 이어진 창은 결제 창에서 열렸고, 결제 창과 등록 도메인이 같거나 결제나 인증 화면으로 읽힌
     * 창이다. 광고도 결제 창이 열 수 있어 열린 관계만으로는 정하지 않는다.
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
            last = tabs.windows(caller.browserKey()).map(now -> look(caller, paymentTab, paymentSite, before, now)).orElse(last);
            if (last.tab() != null || System.nanoTime() >= deadline || !pause()) {
                return last;
            }
        }
    }


    private OpenedPaymentWindow look(McpCaller caller, String paymentTab, String paymentSite, Map<String, CdpTarget> before, List<CdpTarget> now) {
        Map<String, CdpTarget> open = byId(now);
        List<CdpTarget> fresh = now.stream().filter(each -> !before.containsKey(each.id())).toList();
        boolean paymentOpen = open.containsKey(paymentTab);
        if (fresh.isEmpty()) {
            return new OpenedPaymentWindow(null, "", false, paymentOpen);
        }
        List<CdpTarget> related = fresh.stream().filter(each -> openedFrom(each, paymentTab, open))
            .filter(each -> !site(each).isEmpty() && (site(each).equals(paymentSite) || paymentRead(caller, each.id()))).toList();
        if (related.size() == 1) {
            return new OpenedPaymentWindow(related.getFirst().id(), site(related.getFirst()), false, paymentOpen);
        }
        return new OpenedPaymentWindow(null, fresh.size() == 1 ? site(fresh.getFirst()) : "", true, paymentOpen);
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


    /** 결제 창과 등록 도메인이 다른 창이 지금 화면이고, 결제나 본인 인증 화면으로 읽히는가. 사람이 브라우저를 가져갔거나 읽지 못하면 아니라고 본다. */
    private boolean paymentRead(McpCaller caller, String tab) {
        try {
            ScreenRead screen = tabs.withScreenAccess(caller.browserKey(),
                () -> tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), List.of()));
            return tab.equals(screen.tabId()) && (screen.read().authenticationRequired() || screen.read().paymentScreen());
        } catch (RuntimeException ex) {
            log.info("opened payment window not readable executionId={} kind={}", caller.executionId(), ex.getClass().getSimpleName());
            return false;
        }
    }


    private static String site(CdpTarget tab) {
        return Optional.ofNullable(WebHosts.host(tab.url())).flatMap(LoginSites::site).orElse("");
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
