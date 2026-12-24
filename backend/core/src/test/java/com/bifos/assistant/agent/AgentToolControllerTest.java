package com.bifos.assistant.agent;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.dto.AgentToolView;
import com.bifos.assistant.agent.application.dto.AgentToolsetsView;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.presentation.AgentToolController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AgentToolControllerTest {

    @Test
    @DisplayName("에이전트 도구를 읽고 저장하면 도구 목록과 활성 상태를 계약대로 돌려준다")
    void toolsetReadAndWriteMatchContract() throws Exception {
        var user = new CurrentUser(7L, "kid@example.com", "아이", 1L, UserRole.MEMBER);
        var currentUser = mock(CurrentUserProvider.class);
        var agents = mock(AgentService.class);
        var tools = mock(AgentToolService.class);
        var agent = mock(Agent.class);
        var view = new AgentToolsetsView(
            List.of(new AgentToolView("skills", "스킬", "스킬을 쓴다", "OWNER", true, true, false, false)),
            List.of("custom"), false, true);
        when(currentUser.require()).thenReturn(user);
        when(agents.requireReadable(user, "home")).thenReturn(agent);
        when(tools.read(user, agent)).thenReturn(view);
        when(tools.writeReadable(user, "home", List.of("skills"))).thenReturn(view);
        when(tools.toggleReadable(user, "home", "skills", true)).thenReturn(view);

        var mvc = MockMvcBuilders.standaloneSetup(new AgentToolController(agents, tools, currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("agent"))
            .build();

        mvc.perform(get("/api/v1/agents/{code}/tools", "home")).andExpect(status().isOk());
        mvc.perform(put("/api/v1/agents/{code}/tools", "home")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":[\"skills\"]}"))
            .andExpect(status().isOk());
        mvc.perform(put("/api/v1/agents/{code}/tools/{name}/enabled", "home", "skills")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true}"))
            .andExpect(status().isOk());
        mvc.perform(put("/api/v1/agents/{code}/tools/{name}/enabled", "home", "skills")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
            .andExpect(status().isBadRequest());
    }
}
