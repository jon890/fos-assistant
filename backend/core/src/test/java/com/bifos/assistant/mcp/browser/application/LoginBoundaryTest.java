package com.bifos.assistant.mcp.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.simpleauth.application.HeldIdentities;
import com.bifos.assistant.mcp.application.McpToolService;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("비서에게 주는 화면 도구 결과의 경계")
class LoginBoundaryTest {

    private final HeldIdentities identities = mock(HeldIdentities.class);
    private final LoginBoundary boundary = new LoginBoundary(identities);
    private final McpCaller caller = mock(McpCaller.class);


    @BeforeEach
    void setUp() {
        when(caller.user()).thenReturn(new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER));
    }


    @Test
    @DisplayName("넣은 본인 정보와 같은 글은 화면 읽기 결과의 JSON 안에서만 가리고 JSON 모양과 다른 글은 그대로 둔다")
    void masksIdentityInsideJson() {
        Map<String, Object> result = McpToolService.success("앞 글 {\"page_text\":\"가짜이름 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"가짜이름\"}]} 끝");
        when(identities.mask(7L)).thenReturn(Optional.empty());
        assertThat(boundary.withoutIdentity(caller, result)).isSameAs(result);

        when(identities.mask(7L)).thenReturn(Optional.of(text -> text.replace("가짜이름", "[입력한 값]")));
        assertThat(boundary.withoutIdentity(caller, result).toString())
            .contains("앞 글 {\"page_text\":\"[입력한 값] 님\",\"elements\":[{\"ref\":\"e1\",\"label\":\"[입력한 값]\"}]} 끝", "isError=false").doesNotContain("가짜이름");
    }
}
