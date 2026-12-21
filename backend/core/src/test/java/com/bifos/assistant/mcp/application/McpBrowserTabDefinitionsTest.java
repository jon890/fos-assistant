package com.bifos.assistant.mcp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.bifos.assistant.mcp.domain.BrowserScreenTools;
import com.bifos.assistant.mcp.domain.BrowserScreenTools.Kind;
import com.bifos.assistant.mcp.domain.BrowserScreenTools.Rule;
import com.bifos.assistant.mcp.domain.BrowserToolText;
import java.util.HashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class McpBrowserTabDefinitionsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("정의에만 있는 도구와 승인이 필요한 도구는 공개할 목록에서 빠진다")
    void excludesToolsWithoutPermission() throws Exception {
        JsonNode resource = resource();
        ArrayNode tools = (ArrayNode)resource.path("tools");
        ObjectNode unlisted = ((ObjectNode)tools.get(0)).deepCopy();
        tools.add(unlisted.put("name", "browser_page_unlisted"));
        var rules = new HashMap<>(BrowserScreenTools.RULES);
        rules.put(BrowserScreenTools.READ, new Rule(Kind.READ, false, true));

        var definitions = new McpBrowserTabDefinitions(resource, rules);

        assertThat(definitions.all()).extracting(tool -> tool.get("name"))
            .containsExactly(BrowserScreenTools.SCREENSHOT, BrowserScreenTools.OPEN, BrowserScreenTools.CLICK, BrowserScreenTools.ACT);
        assertThat(definitions.leads()).doesNotContainKeys("browser_page_unlisted", BrowserScreenTools.READ);
    }


    @Test
    @DisplayName("새 구매 요청은 사람의 시작 단추 없이 서버가 바로 시작하는 구매 계획으로 안내한다")
    void explainsHowToStartPurchasePlan() {
        var resources = new McpBrowserTabDefinitions();

        assertThat(resources.text(BrowserToolText.NOTICE_PAGE))
            .contains("새 구매 요청은", "agent_delegate_steps", "구매 계획 카드", "서버가 바로 주문 준비를 시작한다",
                "purchase_available", "purchase_not_granted");
    }


    @Test
    @DisplayName("결과 글의 자리가 enum 과 어긋나면 기동 때 거절한다")
    void refusesWrongSlots() throws Exception {
        JsonNode resource = resource();
        ((ObjectNode)resource.path("texts")).put(BrowserToolText.HUMAN_HELD_MESSAGE.id(), "사람이 화면을 쓰는 중이다. {wrong}.");

        assertThatIllegalArgumentException().isThrownBy(() -> new McpBrowserTabDefinitions(resource, BrowserScreenTools.RULES))
            .withMessageContaining(BrowserToolText.HUMAN_HELD_MESSAGE.id());
    }


    @Test
    @DisplayName("플러그인 이름의 달러 기호, 역슬래시, 중괄호는 결과 글에 그대로 넣는다")
    void keepsLiteralArguments() {
        var resources = new McpBrowserTabDefinitions();

        assertThat(resources.text(BrowserToolText.PLUGIN_SITE_CONNECTED_NEXT, "플러그인 $1 \\{title}"))
            .startsWith("플러그인 $1 \\{title} ");
    }


    private static JsonNode resource() throws Exception {
        try (var input = new ClassPathResource("mcp/browser-tools.json").getInputStream()) {
            return JSON.readTree(input);
        }
    }
}
