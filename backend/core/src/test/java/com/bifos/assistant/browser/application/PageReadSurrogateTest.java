package com.bifos.assistant.browser.application;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import com.bifos.assistant.mcp.browser.application.service.McpBrowserDialogAnswers;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.mcp.browser.application.BrowserSiteTerms;
import com.bifos.assistant.mcp.application.McpBrowserActPlan;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.mcp.browser.application.TestBrowserScopes;
import java.util.List;
import java.util.Optional;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.browser.application.BrowserOwnedSites;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.browser.application.dto.AgentControlStatus;
import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.runcard.application.BrowserRunFrames;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.BrowserTurnRequests;
import com.bifos.assistant.proactive.check.application.BrowserStartPolicy;
import com.bifos.assistant.mcp.browser.application.LoginBoundary;
import com.bifos.assistant.mcp.browser.application.McpBrowserClicks;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.browser.application.BrowserPurchaseGrant;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.BrowserTabRequests;
import com.bifos.assistant.mcp.browser.application.BrowserReadNotices;
import com.bifos.assistant.mcp.browser.application.service.ScreenReadReceipts;
import java.time.Clock;
import com.bifos.assistant.mcp.browser.application.service.BlockedPurchaseScreens;
import com.bifos.assistant.mcp.browser.application.service.MoneyPressGate;
import com.bifos.assistant.runtime.application.BrowserToolSites;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 페이지 글을 자르는 자리에 이모지 같은 서로게이트 쌍이 걸려도 화면 읽기 도구의 답이 짝 없는 서로게이트 없이 나가는지 본다. 짝 없는 서로게이트는
 * Jackson 이 그 글자를 유니코드 이스케이프로 적고, Hermes 의 MCP 클라이언트가 그 JSON 을 해석하지 못해 도구 호출이 실패한다.
 */
class PageReadSurrogateTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** JSON 안에 이스케이프로 남은 서로게이트다. 짝이 맞는 이모지는 UTF-8 바이트로 나가므로 이스케이프가 보이면 짝 없는 것이다. */
    private static final Pattern ESCAPED_SURROGATE = Pattern.compile("\\\\u[dD][89a-fA-F][0-9a-fA-F]{2}");
    private static final String EMOJI = "😀";


    @Test
    @DisplayName("본문, 제목, 요소 이름의 상한이 이모지 가운데에 걸리면 이모지 앞에서 자른다")
    void clipsBeforeSurrogatePair() {
        String text = "가".repeat(PageReadScript.MAX_TEXT - 1) + EMOJI + "끝";
        String title = "나".repeat(299) + EMOJI;
        String label = "다".repeat(79) + EMOJI;

        PageRead read = PageReadScript.parse(answer(text, title, label), "example.com");

        assertThat(read.text()).hasSize(PageReadScript.MAX_TEXT - 1).doesNotContain("\uD83D");
        assertThat(read.textTruncated()).isTrue();
        assertThat(read.title()).hasSize(299);
        assertThat((String)read.elements().get(0).get("label")).hasSize(79);
    }


    @Test
    @DisplayName("자르는 자리에 이모지가 걸린 화면도 MCP 답 JSON 에 짝 없는 서로게이트가 없고, 페이지가 준 짝 없는 서로게이트는 U+FFFD 로 바뀐다")
    void mcpAnswerHasNoLoneSurrogate() {
        String text = "가".repeat(PageReadScript.MAX_TEXT - 1) + EMOJI;
        PageRead read = PageReadScript.parse(answer(text, "제목 \uDE00 " + EMOJI, "다".repeat(79) + EMOJI), "example.com");

        // MCP 응답 본문처럼 UTF-8 바이트로 적는다
        String wire = new String(JSON.writeValueAsBytes(tools(read).read(caller(), "A1")), StandardCharsets.UTF_8);

        assertThat(ESCAPED_SURROGATE.matcher(wire).find()).as(wire.substring(Math.max(0, wire.length() - 400))).isFalse();
        assertThat(wire).contains("제목 � " + EMOJI);
    }


    @Test
    @DisplayName("자르기는 쌍을 가르지 않고, 어디에 있든 짝 없는 서로게이트를 U+FFFD 로 바꾸며, 상한과 같은 길이는 그대로 둔다")
    void clipRules() {
        assertThat(PageReadScript.clip("\uD83D가", 5)).isEqualTo("�가");
        assertThat(PageReadScript.clip("가\uDE00", 5)).isEqualTo("가�");
        assertThat(PageReadScript.clip(EMOJI, 1)).isEmpty();
        assertThat(PageReadScript.clip(EMOJI, 2)).isEqualTo(EMOJI);
        assertThat(PageReadScript.clip("가" + EMOJI, 2)).isEqualTo("가");
        assertThat(PageReadScript.clip("가나다", 3)).isEqualTo("가나다");
        assertThat(PageReadScript.clip("가나다", 0)).isEmpty();
    }


    /** 읽기 식이 돌려준 모양의 CDP 답이다. 짝 없는 서로게이트는 Chrome 처럼 이스케이프로 적는다. */
    private static JsonNode answer(String text, String title, String label) {
        String json = "{\"result\":{\"value\":{\"url\":\"https://example.com/\",\"title\":" + quote(title) + ",\"text\":" + quote(text)
            + ","
            + "\"elements\":[{\"ref\":\"e1\",\"kind\":\"button\",\"label\":" + quote(label) + "}]}}}";
        return JSON.readTree(json);
    }


    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            out.append(Character.isSurrogate(c) ? String.format("\\u%04x", (int)c) : String.valueOf(c));
        }
        return out.append('"').toString();
    }


    private static McpBrowserTabTools tools(PageRead read) {
        BrowserAgentControl control = mock(BrowserAgentControl.class);
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        when(control.status(user())).thenReturn(AgentControlStatus.ALLOWED);
        when(tabs.read(eq(browser(7L)), any(), any())).thenReturn(new ScreenRead("A1", read, null));
        BrowserOwnedSites owned = mock(BrowserOwnedSites.class);
        when(owned.sites(any())).thenReturn(Optional.of(List.of()));
        return new McpBrowserTabTools(control, tabs, mock(BrowserTabRequests.class), new ScreenReadReceipts(Clock.systemUTC()),
            new BrowserToolSites(), mock(BrowserRunFrames.class), null, new BrowserToolAccess(mock(BrowserStartPolicy.class), null, null, grantedTurns(), TestBrowserScopes.none(), RESOURCES), mock(BrowserPurchaseGrant.class), null, mock(TaskKnowledgeTrail.class), owned, mock(LoginBoundary.class, call -> "pageText".equals(call.getMethod().getName()) ? call.<ScreenRead>getArgument(1).read().text() : RETURNS_DEFAULTS.answer(call)), TestBrowserScopes.none(), mock(McpBrowserClicks.class), RESOURCES,
            new McpBrowserActPlan(RESOURCES), mock(BrowserSiteTerms.class),
            new BrowserWorkPages(), new BrowserReadNotices(), mock(MoneyPressGate.class), mock(McpBrowserDialogAnswers.class), mock(BlockedPurchaseScreens.class), mock(McpLoginResults.class));
    }


    private static CurrentUser user() {
        return new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    }


    private static McpCaller caller() {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(31L);
        when(execution.treeRootId()).thenReturn(1L);
        when(execution.subtaskId()).thenReturn(null);
        return new McpCaller(user(), execution, new McpCallContext("fos-root", "fos-root", "call_1"));
    }


    /** 늘 이 일의 브라우저 차례인 줄이다. */
    private static BrowserTurnRequests grantedTurns() {
        BrowserTurnRequests turns = mock(BrowserTurnRequests.class);
        when(turns.request(any())).thenReturn(BrowserTurnAnswer.GRANTED);
        return turns;
    }
}
