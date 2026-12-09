package com.bifos.assistant.connector;

import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.connector.connection.application.dto.AutoSpecialistResult;
import com.bifos.assistant.connector.oauth.application.ConnectorOAuthFlows;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthCompletion;
import com.bifos.assistant.connector.oauth.application.dto.ConnectorOAuthCompletion.Outcome;
import com.bifos.assistant.connector.oauth.presentation.ConnectorOAuthController;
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

/** 단추 연결의 돌아오기가 연결을 만들었을 때만 전문 에이전트를 저절로 붙이는지 본다(docs/features/connectors/connector/flow.md 의 「연결 뒤 전문 에이전트에 붙이기」). */
class ConnectorOAuthCompleteAutoSpecialistTest {
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final String BODY = "{\"state\":\"s\",\"code\":\"c\",\"error\":null,\"setupAction\":null}";

    private final ConnectorOAuthFlows flows = mock(ConnectorOAuthFlows.class);
    private final SpecialistAgentCreator specialists = mock(SpecialistAgentCreator.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ConnectionLifecycleListener lifecycle = mock(ConnectionLifecycleListener.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ConnectorOAuthController(
        flows, new ConnectionReadyFollowUps(specialists, List.of(lifecycle)), currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(ConnectorsContract.matches())
        .build();


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
    }


    @Test
    @DisplayName("연결을 만들었으면 그 플러그인으로 붙이고, 붙이지 못해도 결과는 연결 완료 그대로다")
    void attachesAfterConnectedAndKeepsOutcome() throws Exception {
        when(flows.complete(MEMBER, "s", "c", null, null)).thenReturn(ConnectorOAuthCompletion.of(Outcome.CONNECTED, "demo-notes"));
        when(specialists.createIfUnbound(MEMBER, "demo-notes")).thenReturn(AutoSpecialistResult.failed("AGENT_LIMIT_REACHED"));

        mvc.perform(post("/api/v1/connections/oauth/complete").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("CONNECTED"))
            .andExpect(jsonPath("$.connectorId").value("demo-notes"))
            .andExpect(jsonPath("$.autoSpecialist").doesNotExist());

        verify(specialists).createIfUnbound(MEMBER, "demo-notes");
        // 붙이기 다음에 연결 준비를 알려 그 플러그인의 정기 작업을 만든다(ADR-20261130 / plugin-routines)
        verify(lifecycle).ready(MEMBER, "demo-notes");
    }


    @Test
    @DisplayName("연결을 만들지 않은 돌아오기는 에이전트를 만들지 않는다")
    void skipsWhenNotConnected() throws Exception {
        when(flows.complete(MEMBER, "s", "c", null, null)).thenReturn(ConnectorOAuthCompletion.of(Outcome.DENIED, "demo-notes"));

        mvc.perform(post("/api/v1/connections/oauth/complete").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("DENIED"));

        verify(specialists, never()).createIfUnbound(any(), any());
        verify(lifecycle, never()).ready(any(), any());
    }
}
