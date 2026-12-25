package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.SimpleAuthRefusal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 간편인증 카드를 띄우기 전에 결제 화면을 거른다. 본인 정보는 결제 화면에 넣지 않는다(docs/features/browser/assistant-login/spec.md 의 REQ11). 화면 누르기와 같은
 * 판정을 쓰고, 화면을 읽지 못했으면 결제 화면이 아닌지 모르므로 넣지 않는 쪽으로 끝난다. 그 밖의 양식이 본인 확인인지는 비서가 판단한다.
 */
@Service
@RequiredArgsConstructor
public class SimpleAuthPaymentCheck {

    private final BrowserTabControl tabs;
    private final BrowserOwnedSites ownedSites;
    private final BrowserPurchaseGrant purchase;


    /** 그 탭에 간편인증 카드를 띄우지 못할 까닭이다. 띄워도 되면 빈 값이다. */
    public Optional<SimpleAuthRefusal> refusal(McpCaller caller, String tabId) {
        Optional<ScreenRead> screen = ownedSites.sites(caller).map(sites -> tabs.readLeavingAlerts(caller.browserKey(), caller.browserTabScope(), sites))
            .filter(seen -> tabId.equals(seen.tabId()) && seen.read().status() == PageReadStatus.OK);
        if (screen.isEmpty()) {
            return Optional.of(SimpleAuthRefusal.UNREADABLE);
        }
        return screen.filter(seen -> seen.read().paymentScreen() || purchase.paymentAuthentication(caller, seen)).map(seen -> SimpleAuthRefusal.PAYMENT);
    }
}
