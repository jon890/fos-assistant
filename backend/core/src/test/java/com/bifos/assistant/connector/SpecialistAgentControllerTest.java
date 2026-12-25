package com.bifos.assistant.connector;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.SpecialistAgent;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.presentation.SpecialistAgentController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SpecialistAgentControllerTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final String DEMO = "demo-notes";
    private static final String BODY = "{\"name\":\"메모 담당\",\"description\":\"메모를 맡는다\",\"icon\":null,\"color\":\"TEAL\",\"detach\":%s}";
    private static final AgentConnectionView CONNECTION = new AgentConnectionView(DEMO, "메모", ConnectionStatus.READY, true,
        BindingStatus.PENDING, true, false, false, 3, List.of("memo-skill"), List.of(new SkippedSkill("memo-shell", List.of("terminal_off"))), false, true);

    private final SpecialistAgentCreator creator = mock(SpecialistAgentCreator.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new SpecialistAgentController(creator, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(ConnectorsContract.matches())
        .build();


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
    }


    @Test
    @DisplayName("전문 에이전트를 만들고 연결을 다른 에이전트에서 떼면 뗀 에이전트 목록과 새 에이전트의 연결을 201 로 낸다")
    void createWithDetachListsDetachedAgents() throws Exception {
        when(creator.create(eq(MEMBER), eq(DEMO), any(), eq(true))).thenReturn(new SpecialistAgent("a-new", "메모 담당", CONNECTION,
            List.of(new BoundAgentSummary("a-old", "비서", BindingStatus.READY, false, false))));

        mvc.perform(post("/api/v1/connections/{connectorId}/specialist", DEMO)
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY.formatted(true)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.agentCode").value("a-new"))
            .andExpect(jsonPath("$.connection.skippedSkills[0].name").value("memo-shell"))
            .andExpect(jsonPath("$.detachedFrom[0].agentCode").value("a-old"));
    }


    @Test
    @DisplayName("떼지 않고 만들면 뗀 에이전트 목록이 빈 목록이다")
    void createWithoutDetachHasEmptyDetachedList() throws Exception {
        when(creator.create(eq(MEMBER), eq(DEMO), any(), eq(false))).thenReturn(new SpecialistAgent("a-new", "메모 담당", CONNECTION,
            List.of()));

        mvc.perform(post("/api/v1/connections/{connectorId}/specialist", DEMO)
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY.formatted(false)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.detachedFrom").isEmpty());
    }
}
