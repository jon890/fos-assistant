package com.bifos.assistant.admin.build;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.admin.build.application.BuildRevisionService;
import com.bifos.assistant.admin.build.presentation.BuildRevisionController;
import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BuildRevisionRouteTest {
    private static final String PATH = "/api/v1/admin/build-revision";
    private static final CurrentUser MEMBER = new CurrentUser(1L, "revision-member@example.test", "회원", 10L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(2L, "revision-admin@example.test", "관리자", 10L, UserRole.ADMIN);
    private static final String COMMIT = "ab".repeat(20);
    private final BuildRevisionService revision = mock(BuildRevisionService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new BuildRevisionController(new CurrentUserProvider(), revision))
        .setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(matchesContract("admin")).build();


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    @Test
    @DisplayName("로그인하지 않은 요청과 회원, MCP 프로필은 커밋을 읽기 전에 거절된다")
    void rejectsNonAdminBeforeRead() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.sourceCommit").doesNotExist());
        signIn(MEMBER);
        mvc.perform(get(PATH)).andExpect(status().isForbidden()).andExpect(jsonPath("$.sourceCommit").doesNotExist());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new McpPrincipal(1L, "revision-test", "0".repeat(64)), null, List.of(new SimpleGrantedAuthority("ROLE_MCP"))));
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.sourceCommit").doesNotExist());

        verifyNoInteractions(revision);
    }


    @Test
    @DisplayName("관리자에게는 커밋 값과 모르는 값만 보내고 캐시에 저장하지 않는다")
    void adminReadsOnlyRevision() throws Exception {
        signIn(ADMIN);
        when(revision.sourceCommit()).thenReturn(COMMIT).thenReturn(null);

        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.sourceCommit").value(COMMIT));
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.sourceCommit").hasJsonPath()).andExpect(jsonPath("$.sourceCommit").value(nullValue()));
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
