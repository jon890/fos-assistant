package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.simpleauth.application.service.ModelScreenText;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("비서에게 주는 화면 도구 결과의 경계")
class LoginBoundaryTest {

    @Test
    @DisplayName("글만 가린 글로 바꾸고 사진과 실패 표시는 그대로 둔다")
    void masksOnlyText() {
        ModelScreenText screens = mock(ModelScreenText.class);
        McpCaller caller = mock(McpCaller.class);
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
        when(screens.result(7L, "가짜이름 님")).thenReturn("[입력한 값] 님");
        Map<String, Object> image = Map.of("type", "image", "data", "aGk=");

        assertThat(new LoginBoundary(screens).withoutIdentity(caller, Map.of("content", List.of(Map.of("type", "text", "text", "가짜이름 님"), image), "isError", true)))
            .isEqualTo(Map.of("content", List.of(Map.of("type", "text", "text", "[입력한 값] 님"), image), "isError", true));
    }


    @Test
    @DisplayName("화면의 글은 나눈 자리의 앞뒤 글과 함께 가린다")
    void masksPageTextWithEdges() {
        ModelScreenText screens = mock(ModelScreenText.class);
        McpCaller caller = mock(McpCaller.class);
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
        when(screens.part(7L, "앞", "가운데", "뒤")).thenReturn("가림");
        ScreenRead screen = new ScreenRead("T1", new PageRead(PageReadStatus.OK, "example.com", "", "가운데", true, List.of(), false, "문서"), null, "", "", null,
            PageDialogs.NONE, new ScreenRead.TextRest("", false, false, "앞", "뒤"), List.of());

        assertThat(new LoginBoundary(screens).pageText(caller, screen)).isEqualTo("가림");
        assertThat(screen.toString()).as("앞뒤 글은 화면 글이라 내지 않는다").doesNotContain("앞", "뒤");
    }
}
