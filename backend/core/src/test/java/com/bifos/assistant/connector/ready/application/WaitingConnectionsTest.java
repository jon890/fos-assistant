package com.bifos.assistant.connector.ready.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 연결 준비를 기다리는 동안 온 글에 답하는 비서에게 준비 상태를 어떻게 알리는가를 본다. */
class WaitingConnectionsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private final ConnectorHandoffRepository rows = mock(ConnectorHandoffRepository.class);
    private final SubtaskExecutionRepository subtasks = mock(SubtaskExecutionRepository.class);
    private final ConnectedPlugins plugins = mock(ConnectedPlugins.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final WaitingConnections waiting = new WaitingConnections(rows, subtasks, plugins, handoffs, mock(ConversationNotices.class));


    @ParameterizedTest(name = "준비 상태 {0}")
    @CsvSource({
        "USABLE,준비가 끝나 쓸 수 있다",
        "PREPARING,아직 준비 중이라 쓸 수 없다",
        "UNATTACHED,아직 준비 중이라 쓸 수 없다",
        "UNVERIFIED,연결 확인이 실패해 쓸 수 없다. 외부 서비스 연결에서 다시 확인해야 한다",
        "FAILED,준비를 마치지 못했다. 외부 서비스 연결에서 다시 확인해야 한다",
        "GONE,연결이 끊겼다"})
    @DisplayName("저절로 풀리는 준비만 준비 중이라고 알리고, 연결 확인이 실패했으면 사용자가 다시 확인해야 한다고 알린다")
    void tellsWhatTheUserMustDo(ConnectorReadiness readiness, String told) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(7L);
        when(action.agentId()).thenReturn(1L);
        when(action.originExecutionId()).thenReturn(5L);
        when(action.publicId()).thenReturn(UUID.randomUUID());
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(ServiceConnectArgs.plugin("gmail").json());
        when(rows.findAwaitingReadyIn(7L, 40L)).thenReturn(List.of(action));
        when(subtasks.findSubtaskId(5L)).thenReturn(null);
        when(handoffs.titleOf("gmail")).thenReturn("Gmail");
        when(plugins.readinessOf(7L, "gmail", 1L)).thenReturn(readiness);

        assertThat(waiting.notice(OWNER, 40L).orElseThrow().text()).endsWith("\n- Gmail: " + told);
    }
}
