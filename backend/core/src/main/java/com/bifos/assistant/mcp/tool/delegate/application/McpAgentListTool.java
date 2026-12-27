package com.bifos.assistant.mcp.tool.delegate.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentListArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentSummary;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;

/** 요청자가 일을 맡길 수 있는 에이전트를 읽는 도구 {@code agent_list} 다. */
@McpToolBean
@RequiredArgsConstructor
public class McpAgentListTool {

    private final AgentDelegationService delegations;
    private final AgentCapabilitiesReader capabilities;


    /** 플러그인이 없어진 에이전트는 맡겨도 할 수 있는 일이 없으므로 뺀다(docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」). */
    @McpToolMethod(name = McpToolName.AGENT_LIST, order = 30, lead = "List agents the user can delegate work to, with their connectors and skills.", rules = McpToolRule.RETRYABLE)
    public McpToolResult list(McpCaller caller, AgentListArguments arguments) {
        List<Agent> listable = delegations.list(caller.user());
        Map<Long, AgentCapabilities> read = capabilities.read(listable);
        return McpToolResult.json(listable.stream()
            .filter(agent -> !read.getOrDefault(agent.id(), AgentCapabilities.NONE).connectorRemoved())
            .map(agent -> summary(agent, read.getOrDefault(agent.id(), AgentCapabilities.NONE)))
            .toList());
    }


    private static AgentSummary summary(Agent agent, AgentCapabilities capabilities) {
        return new AgentSummary(agent.code(), agent.name(), agent.description(), capabilities.connectors(), capabilities.skills(), capabilities.detachedConnectors(),
            capabilities.preparingConnectors().stream().map(preparing -> new AgentSummary.Preparing(preparing.name(), preparing.readyInMinutes())).toList());
    }
}
