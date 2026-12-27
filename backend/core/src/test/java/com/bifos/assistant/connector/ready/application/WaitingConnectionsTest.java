package com.bifos.assistant.connector.ready.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
        "PREPARING,아직 준비 중이라 쓸 수 없다 (connector_id gmail)",
        "UNATTACHED,아직 준비 중이라 쓸 수 없다 (connector_id gmail)",
        "UNVERIFIED,연결 확인이 실패해 쓸 수 없다. 외부 서비스 연결에서 다시 확인해야 한다 (connector_id gmail)",
        "FAILED,준비를 마치지 못했다. 외부 서비스 연결에서 다시 확인해야 한다",
        "GONE,연결이 끊겼다"})
    @DisplayName("저절로 풀리는 준비만 준비 중이라고 알리고, 연결 확인이 실패했으면 사용자가 다시 확인해야 한다고 알린다. 준비 뒤에 이어 갈 수 있는 것에만 connector_id 를 붙인다")
    void tellsWhatTheUserMustDo(ConnectorReadiness readiness, String told) {
        cards(card());
        ready(readiness);

        assertThat(waiting.notice(OWNER, 40L).orElseThrow().text()).endsWith("\n- Gmail: " + told);
    }


    @Test
    @DisplayName("비서가 이어 가기로 정하고 답을 마치면 기다림을 한 번만 다시 건다")
    void waitsAgainOnceAfterAnswer() {
        ConnectorAction card = card();
        tell(card);

        assertThat(waiting.decide(9L, "gmail", true)).isEqualTo(ConnectionResumeStatus.WILL_RESUME);
        assertThat(waiting.decide(9L, "gmail", true)).as("되풀이해 불러도 같다").isEqualTo(ConnectionResumeStatus.WILL_RESUME);
        verify(handoffs, never()).waitAgain(any());
        waiting.finished(9L, true);
        waiting.finished(9L, true);

        verify(handoffs, times(1)).waitAgain(card);
        assertThat(waiting.decide(9L, "gmail", true)).as("끝난 답은 다시 정하지 못한다").isEqualTo(ConnectionResumeStatus.NOT_WAITING);
    }


    @Test
    @DisplayName("비서가 정하지 않았거나, 같은 답에서 거뒀거나, 답을 마치지 못했으면 기다림을 다시 걸지 않는다")
    void doesNotWaitAgain() {
        ConnectorAction card = card();
        tell(card);
        waiting.finished(9L, true);

        tell(card);
        waiting.decide(9L, "gmail", true);
        assertThat(waiting.decide(9L, "gmail", false)).isEqualTo(ConnectionResumeStatus.WILL_NOT_RESUME);
        waiting.finished(9L, true);

        tell(card);
        waiting.decide(9L, "gmail", true);
        waiting.finished(9L, false);

        verify(handoffs, never()).waitAgain(any());
    }


    @Test
    @DisplayName("안내받지 않은 실행과 서비스, 안내할 때 이미 쓸 수 있던 서비스는 이어 가기로 정하지 못한다")
    void onlyToldPreparingServiceCanBeDecided() {
        ConnectorAction card = card();
        tell(card);

        assertThat(waiting.decide(10L, "gmail", true)).isEqualTo(ConnectionResumeStatus.NOT_WAITING);
        assertThat(waiting.decide(9L, "calendar", true)).isEqualTo(ConnectionResumeStatus.NOT_WAITING);
        ready(ConnectorReadiness.USABLE);
        waiting.told(waiting.notice(OWNER, 40L).orElseThrow(), 11L);
        assertThat(waiting.decide(11L, "gmail", true)).as("이번 답에서 바로 할 일이다").isEqualTo(ConnectionResumeStatus.NOT_WAITING);
    }


    @Test
    @DisplayName("연결 확인이 실패한 서비스는 다시 기다리되, 사용자가 다시 확인해야 한다는 상태로 답한다")
    void unverifiedNeedsCheck() {
        ConnectorAction card = card();
        tell(card);
        ready(ConnectorReadiness.UNVERIFIED);

        assertThat(waiting.decide(9L, "gmail", true)).isEqualTo(ConnectionResumeStatus.WILL_RESUME_AFTER_CHECK);
        waiting.finished(9L, true);

        verify(handoffs).waitAgain(card);
    }


    @Test
    @DisplayName("답하는 사이에 준비가 실패했으면 실패로 답하고 다시 기다리지 않는다. 준비가 끝났으면 그 답 뒤에 이어 가게 받는다")
    void stateChangedWhileAnswering() {
        ConnectorAction card = card();
        tell(card);
        ready(ConnectorReadiness.FAILED);
        assertThat(waiting.decide(9L, "gmail", true)).isEqualTo(ConnectionResumeStatus.PREPARATION_FAILED);
        waiting.finished(9L, true);
        verify(handoffs, never()).waitAgain(any());

        tell(card);
        ready(ConnectorReadiness.USABLE);
        assertThat(waiting.decide(9L, "gmail", true)).isEqualTo(ConnectionResumeStatus.WILL_RESUME);
        waiting.finished(9L, true);
        verify(handoffs).waitAgain(card);
    }


    @Test
    @DisplayName("같은 서비스의 카드가 여럿이면 최근 카드 하나만 다시 기다린다")
    void onlyNewestCardOfSameService() {
        ConnectorAction older = card();
        ConnectorAction newer = card();
        tell(older, newer);

        waiting.decide(9L, "gmail", true);
        waiting.finished(9L, true);

        verify(handoffs).waitAgain(newer);
        verify(handoffs, never()).waitAgain(older);
    }


    /** 준비 중인 카드를 9번 실행이 안내받는다. */
    private void tell(ConnectorAction... cards) {
        cards(cards);
        ready(ConnectorReadiness.PREPARING);
        waiting.told(waiting.notice(OWNER, 40L).orElseThrow(), 9L);
    }


    private void ready(ConnectorReadiness readiness) {
        when(plugins.readinessOf(7L, "gmail", 1L)).thenReturn(readiness);
    }


    private void cards(ConnectorAction... cards) {
        when(rows.findAwaitingReadyIn(7L, 40L)).thenReturn(List.of(cards));
        when(handoffs.titleOf("gmail")).thenReturn("Gmail");
        when(handoffs.endWaiting(any(), eq(HandoffOutcome.MOVED_ON))).thenReturn(true);
    }


    private ConnectorAction card() {
        ConnectorAction action = mock(ConnectorAction.class);
        UUID publicId = UUID.randomUUID();
        when(action.userId()).thenReturn(7L);
        when(action.agentId()).thenReturn(1L);
        when(action.originExecutionId()).thenReturn(5L);
        when(action.publicId()).thenReturn(publicId);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(ServiceConnectArgs.plugin("gmail").json());
        when(rows.findByPublicId(publicId)).thenReturn(Optional.of(action));
        when(subtasks.findSubtaskId(5L)).thenReturn(null);
        return action;
    }
}
