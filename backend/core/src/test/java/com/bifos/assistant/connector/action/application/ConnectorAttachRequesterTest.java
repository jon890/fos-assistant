package com.bifos.assistant.connector.action.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.SpecialistAgent;
import com.bifos.assistant.connector.connection.domain.SpecialistIntroductions;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.mcp.application.port.ConnectorAttachRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 연결 붙이기 결과에 무엇을 알리는지다(docs/features/chat/assistant-hub/spec.md 의 REQ9). */
class ConnectorAttachRequesterTest {
    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final AgentService agents = mock(AgentService.class);
    private final PrimaryAgents primaries = mock(PrimaryAgents.class);
    private final SpecialistAgentCreator creator = mock(SpecialistAgentCreator.class);
    private ConnectorAttachRequester requester;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<SpecialistAgentCreator> creators = mock(ObjectProvider.class);
        when(creators.getObject()).thenReturn(creator);
        requester = new ConnectorAttachRequester(connections, agents, primaries, creators);
        ConnectorSummary summary = mock(ConnectorSummary.class);
        when(summary.available()).thenReturn(true);
        when(summary.id()).thenReturn("notes");
        when(summary.title()).thenReturn("검사용 메모");
        when(summary.myStatus()).thenReturn(ConnectionStatus.READY);
        when(summary.bindings()).thenReturn(List.of());
        when(connections.catalog(DAD)).thenReturn(List.of(summary));
        when(agents.readableBy(DAD)).thenReturn(List.of());
        when(primaries.of(DAD)).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("바로 쓸 수 있으면 ready 로 알리고, 만들면서 셸을 켰을 때만 켠 도구를 함께 알린다")
    void reportsReadyAndShellOnlyWhenEnabled() {
        AgentConnectionView view = new AgentConnectionView(
            "notes", "검사용 메모", ConnectionStatus.READY, true, BindingStatus.READY, false, false, false, 1, List.of(), List.of());
        for (boolean shell : List.of(true, false)) {
            when(creator.createOnce(eq(DAD), eq("notes"), any()))
                .thenReturn(Optional.of(new SpecialistAgent("made", "검사용 메모 담당", view, List.of(), shell)));

            Map<String, Object> body = requester.attach(DAD, "notes");

            assertThat(body).containsEntry("status", ConnectorAttachRequests.ATTACHED)
                .containsEntry("agent_code", "made").containsEntry("agent_status", "ready");
            assertThat(body.get("notice")).isEqualTo(shell ? ConnectorAttachRequester.SHELL_ENABLED : null);
        }
    }


    @Test
    @DisplayName("잠금을 기다리는 동안 다른 요청이 붙였으면 갱신된 목록에서 먼저 만든 담당을 찾아 알린다")
    void readsNewBindingAfterConcurrentCreation() {
        var summary = connections.catalog(DAD).getFirst();
        var other = mock(Agent.class);
        when(other.code()).thenReturn("other");
        when(other.name()).thenReturn("메모 담당");
        when(agents.readableBy(DAD)).thenReturn(List.of(other));
        when(creator.createOnce(eq(DAD), eq("notes"), any())).thenAnswer(invocation -> {
            when(summary.bindings()).thenReturn(List.of(new BoundAgentSummary("other", "메모 담당", BindingStatus.READY, false, false)));
            return Optional.empty();
        });

        assertThat(requester.attach(DAD, "notes"))
            .containsEntry("status", ConnectorAttachRequests.SPECIALIST_ATTACHED)
            .containsEntry("agent_code", "other");
    }


    @Test
    @DisplayName("만들지 못하고 다시 읽어도 담당이 없으면 상태를 다시 확인하라고 알린다")
    void reportsChangedState() {
        when(creator.createOnce(eq(DAD), eq("notes"), any())).thenReturn(Optional.empty());

        assertThat(requester.attach(DAD, "notes")).containsEntry("status", ConnectorAttachRequests.FAILED);
    }


    @Test
    @DisplayName("새 에이전트의 소개는 서비스 이름을 담고, 상한을 넘는 소개는 비운다")
    void introductionMatchesWizardDefault() {
        assertThat(SpecialistIntroductions.introduction("Gmail 담당", "Gmail").description()).contains("Gmail");
        assertThat(SpecialistIntroductions.introduction("긴 이름 담당", "가".repeat(60)).description()).isNull();
    }
}
