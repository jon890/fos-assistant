package com.bifos.assistant.mcp.tool.delegate.application.service;

import com.bifos.assistant.agent.application.AgentCapabilitiesReader;
import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentListArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentSummary;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 요청자가 일을 맡길 수 있는 에이전트를 읽는 도구 {@code agent_list} 다. */
@Component
@RequiredArgsConstructor
public class McpAgentListTool implements McpTool<AgentListArguments> {

    private final AgentDelegationService delegations;
    private final AgentCapabilitiesReader capabilities;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_LIST;
    }


    @Override
    public int order() {
        return 30;
    }


    @Override
    public String lead() {
        return "List agents the user can delegate work to, with their connectors and skills.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.RETRYABLE);
    }


    @Override
    public Class<AgentListArguments> arguments() {
        return AgentListArguments.class;
    }


    /** 플러그인이 없어진 에이전트는 맡겨도 할 수 있는 일이 없으므로 뺀다(docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」). */
    @Override
    public McpToolResult call(McpCaller caller, AgentListArguments arguments) {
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
