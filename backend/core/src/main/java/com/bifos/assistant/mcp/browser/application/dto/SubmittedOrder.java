package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.OrderLookup;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions.Claim;
import java.time.Instant;

/** 제출 시도의 주문서와 새 창이다. 같은 탭에서 이어 갔으면 새 창은 없다. */
public record SubmittedOrder(Claim claim, Instant since, OrderLookup windows) {
}
