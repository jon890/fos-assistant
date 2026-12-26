package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.browser.domain.BrowserEffects;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.BrowserHtmlRead;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.mcp.application.McpCallerResolver;
import com.bifos.assistant.mcp.application.McpCurrentCallerGuard;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** 상품 페이지 도구의 서명된 실행 사용자만 그 브라우저를 읽을 수 있게 한다. */
@Service
@RequiredArgsConstructor
public class McpProductPageBrowser {

    private final McpCallerResolver callers;
    private final McpCurrentCallerGuard guard;
    private final BrowserAgentControl control;
    private final BrowserTabControl tabs;
    private final BrowserTurnRequests turns;
    private final BrowserOwnedSites ownedSites;
    private final BrowserHtmlRead html;


    public BrowserHtmlResponse read(McpPrincipal principal, JsonNode body) {
        McpCaller caller = callers.resolve(principal, McpToolName.PRODUCT_PAGE_READ, body == null ? null : body.get("_fos_ctx"));
        guard.requireCurrent(caller);
        if (!control.status(caller.user()).allowed() || tabs.running(caller.browserKey()).isEmpty()) {
            return BrowserHtmlResponse.unavailable();
        }
        String url = body.path("url").asString("");
        if (url.isBlank() || url.length() > 2048 || !BrowserEffects.productReadable(url) || ownedSites.owns(caller).test(url)) {
            return BrowserHtmlResponse.blocked();
        }
        if (turns.refusal(caller.originExecution()).isPresent()) {
            return BrowserHtmlResponse.unavailable();
        }
        var sites = ownedSites.sites(caller);
        if (sites.isEmpty()) {
            return BrowserHtmlResponse.unavailable();
        }
        BrowserHtmlResponse response = html.read(caller.browserKey(), url, sites.get());
        guard.requireCurrent(caller);
        return control.status(caller.user()).allowed() ? response : BrowserHtmlResponse.unavailable();
    }
}
