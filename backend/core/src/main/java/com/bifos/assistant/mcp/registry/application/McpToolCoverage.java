package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 이름만 더하고 구현을 빠뜨린 도구가 있으면 서버를 시작하지 않는다. */
@Component
public class McpToolCoverage {
    /** 등록부로 아직 옮기지 않았거나 등록부를 거치지 않는 도구다. 옮기면 여기서 뺀다. */
    private static final Set<McpToolName> OUTSIDE_REGISTRY = EnumSet.of(
        McpToolName.ASK_USER, McpToolName.APPROVAL_RESUME,
        McpToolName.TASK_LIST, McpToolName.TASK_READ, McpToolName.TASK_CREATE, McpToolName.TASK_UPDATE, McpToolName.TASK_SET_STATE, McpToolName.TASK_DELETE,
        McpToolName.SERVICE_CONNECT, McpToolName.BROWSER_PAGE_OPEN, McpToolName.BROWSER_PAGE_READ, McpToolName.BROWSER_PAGE_SCREENSHOT,
        McpToolName.BROWSER_PAGE_CLICK, McpToolName.BROWSER_PAGE_ACT, McpToolName.BROWSER_TURN_WAIT, McpToolName.BROWSER_LOGIN_NEEDED,
        McpToolName.BROWSER_SIMPLE_AUTH_REQUEST, McpToolName.BROWSER_HANDOFF, McpToolName.PAYMENT_HANDOFF, McpToolName.PAYMENT_ORDERS_REPORT,
        McpToolName.PURCHASE_CANDIDATES, McpToolName.PURCHASE_PREVIEW_REPORT, McpToolName.PRODUCT_PAGE_READ,
        McpToolName.ATTACHMENT_INSPECT, McpToolName.IMAGE_GENERATE, McpToolName.FOUND_LINKS);


    /** @throws IllegalStateException 구현이 없는 이름이 있거나, 옮긴 도구를 예외 목록에 남겨 두었을 때 */
    public McpToolCoverage(McpToolRegistry registry) {
        Set<McpToolName> missing = EnumSet.complementOf(EnumSet.copyOf(OUTSIDE_REGISTRY));
        missing.removeIf(name -> registry.find(name).isPresent());
        if (!missing.isEmpty()) {
            throw new IllegalStateException("구현이 없는 도구 이름이다: " + missing);
        }
        Set<McpToolName> moved = EnumSet.copyOf(OUTSIDE_REGISTRY);
        moved.removeIf(name -> registry.find(name).isEmpty());
        if (!moved.isEmpty()) {
            throw new IllegalStateException("등록부로 옮긴 도구를 예외 목록에서 빼지 않았다: " + moved);
        }
    }
}
