package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.mcp.domain.BrowserScreenTools.Rule;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import com.bifos.assistant.orchestration.application.port.ProactiveToolRefusals;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 이미지 원본에서 생성한 도구 정의와 결과 글을 기동할 때 읽고, 안전 표를 통과한 정의를 공개한다. */
@Slf4j
@Component
public class McpBrowserTabDefinitions implements ProactiveToolRefusals {
    private static final String RESOURCE = "mcp/browser-tools.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern SLOT = Pattern.compile("\\{([^{}]+)\\}");
    private static final Pattern BRACE = Pattern.compile("[{}]");
    private final List<Map<String, Object>> definitions;
    private final Map<String, String> leads;
    private final Map<BrowserToolText, String> texts;


    public McpBrowserTabDefinitions() {
        this(read(), BrowserScreenTools.RULES);
    }


    McpBrowserTabDefinitions(JsonNode root, Map<String, Rule> rules) {
        if (!root.path("tools").isArray() || !root.path("limits").isObject() || !root.path("texts").isObject()) {
            throw invalid("tools, limits, texts");
        }
        var names = new HashSet<String>();
        var visible = new ArrayList<Map<String, Object>>();
        var summaries = new LinkedHashMap<String, String>();
        for (JsonNode tool : root.path("tools")) {
            String name = requiredText(tool, "name");
            String lead = requiredText(tool, "lead");
            String description = requiredText(tool, "description");
            JsonNode schema = tool.path("inputSchema");
            if (!names.add(name) || !schema.isObject() || !"object".equals(schema.path("type").asString())
                || !schema.path("properties").isObject()) {
                throw invalid(name);
            }
            Rule rule = rules.get(name);
            if (rule == null || rule.requiresApproval()) {
                log.warn("안전 표에서 허락하지 않은 화면 도구를 제외했다 name={}", name);
                continue;
            }
            Map<String, Object> inputSchema = JSON.convertValue(schema, new TypeReference<Map<String, Object>>() {
            });
            visible.add(Map.of("name", name, "description", description, "inputSchema", inputSchema));
            summaries.put(name, lead);
        }
        definitions = List.copyOf(visible);
        leads = Map.copyOf(summaries);

        var messages = new EnumMap<BrowserToolText, String>(BrowserToolText.class);
        JsonNode values = root.path("texts");
        for (BrowserToolText key : BrowserToolText.values()) {
            String template = requiredText(values, key.id());
            var slots = SLOT.matcher(template).results().map(match -> match.group(1)).collect(Collectors.toSet());
            if (!slots.equals(Set.copyOf(key.slots())) || BRACE.matcher(SLOT.matcher(template).replaceAll("")).find()) {
                throw invalid(key.id());
            }
            messages.put(key, template);
        }
        if (values.size() != messages.size()) {
            throw invalid("texts");
        }
        texts = Map.copyOf(messages);
    }


    private static JsonNode read() {
        try (var input = new ClassPathResource(RESOURCE).getInputStream()) {
            return JSON.readTree(input);
        } catch (IOException ex) {
            throw new IllegalStateException(RESOURCE + " 파일을 읽지 못했다", ex);
        }
    }


    private static String requiredText(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isString() || value.asString().isBlank()) {
            throw invalid(key);
        }
        return value.asString();
    }


    private static IllegalArgumentException invalid(String key) {
        return new IllegalArgumentException(RESOURCE + " 값이 올바르지 않다: " + key);
    }


    public List<Map<String, Object>> all() {
        return definitions;
    }


    public Map<String, String> leads() {
        return leads;
    }


    @Override
    public ToolFailureText eventRefusal() {
        return ToolFailureText.alternative(text(BrowserToolText.EVENT_BLOCKED_MESSAGE), text(BrowserToolText.PROACTIVE_BLOCKED_NEXT));
    }


    @Override
    public ToolFailureText briefingRefusal() {
        return ToolFailureText.alternative(text(BrowserToolText.BRIEFING_BLOCKED_MESSAGE), text(BrowserToolText.PROACTIVE_BLOCKED_NEXT));
    }


    /** 글 번호가 정한 순서대로 자리 값을 넣는다. 값 안의 중괄호는 글의 자리로 다시 해석하지 않는다. */
    public String text(BrowserToolText key, Object... values) {
        if (key.slots().size() != values.length) {
            throw new IllegalArgumentException("글의 자리 수가 다르다: " + key.id());
        }
        String template = texts.get(key);
        if (values.length == 0) {
            return template;
        }
        return SLOT.matcher(template).replaceAll(match -> Matcher.quoteReplacement(String.valueOf(values[key.slots().indexOf(match.group(1))])));
    }
}
