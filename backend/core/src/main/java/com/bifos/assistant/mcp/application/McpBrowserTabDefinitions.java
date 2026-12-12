package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.mcp.domain.BrowserScreenTools.Rule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 리소스의 도구 중 안전 표가 허락한 정의를 원본 순서대로 낸다. */
@Slf4j
@Component
public class McpBrowserTabDefinitions {
    private final List<Map<String, Object>> definitions;
    private final Map<String, String> leads;


    @Autowired
    public McpBrowserTabDefinitions(BrowserToolResources resources) {
        this(resources, BrowserScreenTools.RULES);
    }


    McpBrowserTabDefinitions(BrowserToolResources resources, Map<String, Rule> rules) {
        var allowed = new LinkedHashMap<String, BrowserToolResources.Tool>();
        for (var tool : resources.tools()) {
            Rule rule = rules.get(tool.name());
            if (rule == null || rule.requiresApproval()) {
                log.warn("안전 표에서 허락하지 않은 화면 도구를 제외했다 name={}", tool.name());
                continue;
            }
            allowed.put(tool.name(), tool);
        }
        definitions = allowed.values().stream().map(tool -> Map.<String, Object>of(
            "name", tool.name(), "description", tool.description(), "inputSchema", tool.inputSchema())).toList();
        var summaries = new LinkedHashMap<String, String>();
        allowed.forEach((name, tool) -> summaries.put(name, tool.lead()));
        leads = Map.copyOf(summaries);
    }


    public List<Map<String, Object>> all() {
        return definitions;
    }


    public Map<String, String> leads() {
        return leads;
    }
}
