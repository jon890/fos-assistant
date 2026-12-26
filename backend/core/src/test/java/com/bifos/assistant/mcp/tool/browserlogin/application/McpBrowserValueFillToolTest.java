package com.bifos.assistant.mcp.tool.browserlogin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SavedValueFills;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.ValueFilled;
import com.bifos.assistant.mcp.tool.browserlogin.application.dto.BrowserValueFillArguments;
import com.bifos.assistant.mcp.browser.application.port.LoginProgress;
import com.bifos.assistant.mcp.browser.application.McpLoginResults;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

        String answer = JSON.writeValueAsString(tool.fill(mock(McpCaller.class, RETURNS_DEEP_STUBS), mock(BrowserValueFillArguments.class)));

        verify(screens, times(1)).fill(any(), any(), any(), any());
        assertThat(answer).contains("submitted_unknown", "읽지 않은 알림: 모두 3건", "로그인됐는지 먼저 판단한다", "화면을 보기 전에 다시 넣지 않는다").doesNotContain("\"isError\":true");
    }
}
