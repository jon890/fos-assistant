package com.bifos.assistant.mcp.tool.connector.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.RetryFailure;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.shared.util.RunRetryBudget;
import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 사용자가 외부 서비스 연결을 부탁했을 때 플러그인 목록과 연결 화면 링크를 주는 읽기 도구다(스펙 service-concepts REQ5).
 *
 * <p>목록을 읽다 실패해도 turn 을 막지 않는다. 실패 결과로 「읽지 못했다」 와 안내할 주소를 돌려준다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpConnectorListTool implements McpTool<NoArguments> {
    private static final String NOT_READ = "플러그인 목록을 읽지 못했다. 연결했다고 말하지 않는다.";
    static final ToolFailureText FAILED = ToolFailureText.alternative(
        NOT_READ, "다른 방법이 없으니 /connections 링크로 외부 서비스 연결 화면을 안내하고 잠시 뒤 다시 해 달라고 알린다");

    private final RunRetryBudget retries = new RunRetryBudget();
    private final ConnectorListing listing;


    @Override
    public McpToolName name() {
        return McpToolName.CONNECTOR_LIST;
    }


    @Override
    public int order() {
        return 270;
    }


    @Override
    public String lead() {
        return "List plugins and their connection status when the user wants to connect one.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<NoArguments> arguments() {
        return NoArguments.class;
    }


    @Override
    public McpToolResult call(McpCaller caller, NoArguments none) {
        try {
            return McpToolResult.json(listing.list(caller.user(), caller.originExecution().agentId()));
        } catch (RuntimeException ex) {
            log.warn("connector list failed executionId={} reason={}", caller.executionId(), ex.getClass().getSimpleName());
            if (RetryFailure.temporary(ex)) {
                return RetryFailure.unavailable(retries, caller, McpToolName.CONNECTOR_LIST.wire(), NOT_READ,
                    "목록을 한 번만 다시 읽고 또 실패하면 /connections 화면을 안내한다");
            }
            return McpToolResult.failed(FAILED);
        }
    }
}
