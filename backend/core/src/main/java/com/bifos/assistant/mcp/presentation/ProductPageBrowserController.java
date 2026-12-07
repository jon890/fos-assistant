package com.bifos.assistant.mcp.presentation;

import com.bifos.assistant.browser.application.dto.BrowserHtmlResponse;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.mcp.browser.application.McpProductPageBrowser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequiredArgsConstructor
public class ProductPageBrowserController {

    private final McpProductPageBrowser pages;


    @PostMapping("/internal/hermes/product-page-browser")
    public ResponseEntity<BrowserHtmlResponse> readProductPageInBrowser(@AuthenticationPrincipal Object principal, @RequestBody JsonNode body) {
        if (!(principal instanceof McpPrincipal mcp)) {
            throw new ApiException(ErrorCode.MCP_CALL_CONTEXT_INVALID, "call context is invalid");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pages.read(mcp, body));
    }
}
