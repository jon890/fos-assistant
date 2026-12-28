package com.bifos.assistant.mcp.toollist.application.service;

import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.orchestration.trace.application.port.ToolFieldNames;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 비서가 받는 도구 목록의 입력 스키마에서 맨 바깥 칸 이름을 읽는다. */
@Component
@RequiredArgsConstructor
public class ToolFieldLookup implements ToolFieldNames {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final McpToolCatalog catalog;


    /** 목록의 도구 하나에서 읽는 칸이다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Tool(String name, Schema inputSchema) {
    }

    /** @param properties 맨 바깥 칸의 이름과 정의. 칸이 없는 도구면 null */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Schema(Map<String, JsonNode> properties) {
    }


    @Override
    public Set<String> of(String toolName) {
        if (toolName == null || !toolName.startsWith(McpToolName.RUN_PREFIX)) {
            return Set.of();
        }
        String name = toolName.substring(McpToolName.RUN_PREFIX.length());
        return catalog.tools().stream().map(tool -> JSON.convertValue(tool, Tool.class)).filter(tool -> name.equals(tool.name())).findFirst()
            .map(Tool::inputSchema).map(Schema::properties).map(Map::keySet).map(Set::copyOf).orElse(Set.of());
    }
}
