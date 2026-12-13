package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.ToolDetailPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 도구의 {@code detail} 을 누구에게 싣는지 본다. */
class ToolDetailPolicyTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);


    @Test
    @DisplayName("ADMIN 역할은 공개하지 않는 도구도 본다")
    void adminSeesEvenNonPublicTools() {
        assertThat(ToolDetailPolicy.visibleTo(ADMIN, "terminal", true)).isTrue();
    }


    @ParameterizedTest
    @DisplayName("MEMBER 역할은 공개한 도구가 아니면 보지 못한다")
    @NullSource
    @ValueSource(
        strings = {
            "terminal",
            "mcp__fos_assistant__browser_simple_auth_request",
            "read_file",
            "mcp__fos_assistant__artifact_write",
            // 다른 서버가 붙인 같은 이름은 공개한 도구가 아니다.
            "mcp__other__web_search"
        })
    void memberCannotSeeNonPublicTools(String toolName) {
        assertThat(ToolDetailPolicy.visibleTo(MEMBER, toolName, true))
            .as("MEMBER 역할에게 %s 의 detail 을 실으면 안 된다", toolName)
            .isFalse();
    }


    @ParameterizedTest
    @DisplayName("MEMBER 역할도 공개한 도구는 본다")
    // 브라우저 도구의 detail 은 사건 스트림이 버리고 서버가 적은 사이트 이름만 남는다(agent-browser 「PR4 도구 줄의 사이트 이름」)
    @ValueSource(strings = {"web_search", "vision_analyze", "browser_page_read", "mcp__fos_assistant__browser_page_screenshot"})
    void memberSeesPublicTools(String toolName) {
        assertThat(ToolDetailPolicy.visibleTo(MEMBER, toolName, true))
            .as("MEMBER 역할에게 %s 의 detail 을 실어야 한다", toolName)
            .isTrue();
    }
}
