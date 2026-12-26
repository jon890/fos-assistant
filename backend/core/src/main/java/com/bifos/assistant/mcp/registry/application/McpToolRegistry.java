package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.domain.McpArgumentsRejected;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** {@link McpTool} 을 구현한 bean 을 모두 받아 정의와 호출을 묶는다(ADR-20261225 / mcp-tool-registry). */
@Component
public class McpToolRegistry {
    private final Map<McpToolName, BoundTool<?>> tools;


    /** @throws IllegalStateException 이름이 겹치거나 정의가 맞지 않을 때. 서버가 시작하지 않는다 */
    public McpToolRegistry(List<McpTool<?>> tools) {
        Map<McpToolName, BoundTool<?>> found = new EnumMap<>(McpToolName.class);
        for (McpTool<?> tool : tools) {
            if (found.put(tool.name(), new BoundTool<>(tool)) != null) {
                throw new IllegalStateException("도구 이름이 겹친다: " + tool.name());
            }
        }
        this.tools = Map.copyOf(found);
    }


    /** 모델이 받는 순서다. */
    public List<McpToolDefinition> definitions() {
        return tools.values().stream().map(BoundTool::definition).sorted(Comparator.comparingInt(McpToolDefinition::order).thenComparing(tool -> tool.name().wire())).toList();
    }


    public Optional<McpToolDefinition> find(McpToolName name) {
        return Optional.ofNullable(tools.get(name)).map(BoundTool::definition);
    }


    /**
     * 등록한 도구를 부른다. 도구가 던진 예외는 그대로 나온다.
     *
     * @param arguments {@code _fos_ctx} 를 뗀 인자
     * @throws McpArgumentsRejected 인자를 받지 않을 때
     */
    public McpToolResult call(McpToolName name, McpCaller caller, JsonNode arguments) {
        return tools.get(name).call(caller, arguments);
    }
}
