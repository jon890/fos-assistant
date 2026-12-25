package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import java.time.LocalDate;

/** 도구 클래스와 인자 record, 지시문 파일만으로 더한 견본 도구다. */
@McpToolBean
public class SampleOrderTool {

    @McpTool(name = "sample_order", order = 20, lead = "Take a sample order.", rules = McpToolRule.RETRYABLE)
    public McpToolResult order(McpCaller caller, SampleOrderArguments arguments) {
        return McpToolResult.json(new Taken(arguments.title(), arguments.size(), arguments.items().size(), arguments.dueDay()));
    }


    record Taken(String title, SampleOrderArguments.Size size, int items, LocalDate dueDay) {
    }
}
