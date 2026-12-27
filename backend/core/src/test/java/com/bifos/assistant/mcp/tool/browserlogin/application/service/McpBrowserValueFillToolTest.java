package com.bifos.assistant.mcp.tool.browserlogin.application.service;

import com.bifos.assistant.mcp.browser.application.service.McpLoginResults;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.ValueFilled;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFillArguments;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("저장한 값 넣기 도구의 답")
class McpBrowserValueFillToolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("값을 냈는지 모르면 서버가 다시 넣지 않고, 새로 읽은 화면과 함께 로그인됐는지 먼저 보라고 알리며 다시 부르라는 실패로 답하지 않는다")
    void showsScreenBeforeAnotherFill() {
        McpBrowserTabTools screens = mock(McpBrowserTabTools.class);
        JsonNode after = JSON.createObjectNode().put("text", "읽지 않은 알림: 모두 3건");
        when(screens.fill(any(), any(), any(), any())).thenReturn(Optional.of(new ValueFilled(ValueFillStatus.SUBMITTED_UNKNOWN, after)));
        var tool = new McpBrowserValueFillTool(screens, mock(SavedValueFills.class), mock(LoginProgress.class), mock(McpLoginResults.class));

        String answer = JSON.writeValueAsString(tool.call(mock(McpCaller.class, RETURNS_DEEP_STUBS), mock(BrowserValueFillArguments.class)));

        verify(screens, times(1)).fill(any(), any(), any(), any());
        assertThat(answer).contains("submitted_unknown", "읽지 않은 알림: 모두 3건", "로그인됐는지 먼저 판단한다", "화면을 보기 전에 다시 넣지 않는다").doesNotContain("\"isError\":true");
    }


    @Test
    @DisplayName("앞 로그인의 결과를 함께 알리면 새 값을 넣기 전에 먼저 적어, 앞 결과가 새로 넣은 값의 것이 되지 않는다")
    void reportsBeforeFilling() {
        McpBrowserTabTools screens = mock(McpBrowserTabTools.class);
        McpLoginResults results = mock(McpLoginResults.class);
        when(screens.fill(any(), any(), any(), any())).thenReturn(Optional.of(new ValueFilled(ValueFillStatus.SUBMITTED, JSON.createObjectNode())));
        BrowserValueFillArguments arguments = mock(BrowserValueFillArguments.class);
        when(arguments.loginResult()).thenReturn("rejected");
        McpCaller caller = mock(McpCaller.class, RETURNS_DEEP_STUBS);

        new McpBrowserValueFillTool(screens, mock(SavedValueFills.class), mock(LoginProgress.class), results).call(caller, arguments);

        var order = inOrder(results, screens);
        order.verify(results).report(caller, "rejected");
        order.verify(screens).fill(any(), any(), any(), any());
    }


    @Test
    @DisplayName("같은 사이트의 기록을 다른 요청과 동시에 고쳐 저장이 거절돼도 도구가 오류로 끝나지 않고, 냈는지 모른다고 답해 화면을 먼저 보게 한다")
    void conflictIsUnknown() {
        McpBrowserTabTools screens = mock(McpBrowserTabTools.class);
        SavedValueFills fills = mock(SavedValueFills.class);
        when(fills.fill(any())).thenThrow(new OptimisticLockingFailureException("겹침"));
        when(screens.fill(any(), any(), any(), any())).thenAnswer(call -> {
            BiFunction<ScreenRead, BooleanSupplier, ValueFillStatus> fill = call.getArgument(2);
            return Optional.of(new ValueFilled(fill.apply(mock(ScreenRead.class), () -> false), JSON.createObjectNode()));
        });

        String answer = JSON.writeValueAsString(new McpBrowserValueFillTool(screens, fills, mock(LoginProgress.class), mock(McpLoginResults.class))
            .call(mock(McpCaller.class, RETURNS_DEEP_STUBS), mock(BrowserValueFillArguments.class)));

        assertThat(answer).contains("submitted_unknown").doesNotContain("\"isError\":true");
    }
}
