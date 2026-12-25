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
    @DisplayName("새 구매 계획은 자동 시작하고 마지막 선택으로 승인한 구매만 제출 계약을 따르도록 안내한다")
    void explainsHowToStartPurchasePlan() {
        var resources = new McpBrowserTabDefinitions();

        assertThat(resources.text(BrowserToolText.NOTICE_PAGE))
            .contains("새 구매 요청은", "agent_delegate_steps", "구매 계획 카드", "서버가 바로 주문 준비를 시작한다",
                "purchase_available", "purchase_not_granted", "마지막 선택 방식으로 구매를 승인받은 주문은",
                "주문서 준비만 맡겼으면 제출하지 않는다")
            .as("받지 않는 주문서 넘기기를 권하지 않는다").doesNotContain("기존 구매 방식", "type 을 payment");
    }


    @Test
    @DisplayName("화면 변경으로 같은 조작이 계속 거절되면 다른 읽기 경로를 찾도록 안내한다")
    void guidesAwayFromRepeatedPageChanges() {
        var resources = new McpBrowserTabDefinitions();

        assertThat(resources.text(BrowserToolText.PAGE_CHANGED_MESSAGE))
            .contains("같은 요소의 조작이 계속 거절되면 반복하지 않고", "공개 링크", "확인하지 못한 정보");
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


    @Test
    @DisplayName("화면 조작의 주문서 옵션은 null 을 받고, 보이지 않은 옵션과 옵션 없음을 나눠 적게 한다")
    void sheetOptionsAcceptNull() throws Exception {
        var options = resource().findValues("order").stream().map(order -> order.path("properties").path("options")).filter(JsonNode::isObject).toList();

        assertThat(options).singleElement().satisfies(option -> {
            assertThat(option.path("type").toString()).isEqualTo("[\"array\",\"null\"]");
            assertThat(option.path("description").stringValue()).contains("보이지 않으면", "null", "빈 배열");
        });
    }


    private static JsonNode resource() throws Exception {
        try (var input = new ClassPathResource("mcp/browser-tools.json").getInputStream()) {
            return JSON.readTree(input);
        }
    }
}
