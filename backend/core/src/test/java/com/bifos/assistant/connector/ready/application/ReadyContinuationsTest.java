package com.bifos.assistant.connector.ready.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** 준비를 기다리던 연결 카드를 끝내는 판단이다. 실제 DB 로 겹침을 보는 검사는 {@code ReadyContinuationFlowTest} 가 갖는다. */
class ReadyContinuationsTest {

    private static final Instant CLOSED = Instant.parse("2026-12-03T00:01:00Z");
    private long agentId;
    private final ConnectorHandoffRepository rows = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final ConnectedPlugins plugins = mock(ConnectedPlugins.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final SubtaskExecutionRepository subtasks = mock(SubtaskExecutionRepository.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ReadyContinuations continuations = new ReadyContinuations(rows, handoffs, plugins, mock(HandoffSiteNames.class), mock(ContinuedRuns.class), continuation, subtasks, messages,
        notices, users, mock(BackgroundTasks.class));


    @BeforeEach
    void setUp() {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(7L);
        when(user.role()).thenReturn(UserRole.MEMBER);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(subtasks.findSubtaskId(any())).thenReturn(null);
        when(notices.publicIdOf(40L)).thenReturn(Optional.of(UUID.randomUUID()));
        when(handoffs.titleOf("gmail")).thenReturn("Gmail");
        when(handoffs.endWaiting(any(), any())).thenReturn(true);
        when(continuation.resume(any())).thenAnswer(call -> call.<LoginContinuationRequest>getArgument(0).close().getAsBoolean()
            ? HandoffCloseResult.RESUMED : HandoffCloseResult.ALREADY_CLOSED);
    }


    private ConnectorAction waiting(ConnectorReadiness readiness) {
        ConnectorAction action = mock(ConnectorAction.class);
        ActionHandoff handoff = ActionHandoff.open(HandoffNeed.CONNECTION, null, CLOSED.minusSeconds(60));
        handoff.close(CLOSED, HandoffOutcome.AWAITING_READY);
        when(action.userId()).thenReturn(7L);
        when(action.conversationId()).thenReturn(40L);
        when(action.originExecutionId()).thenReturn(5L);
        when(action.publicId()).thenReturn(UUID.randomUUID());
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(ServiceConnectArgs.plugin("gmail").json());
        when(action.handoff()).thenReturn(handoff);
        when(action.agentId()).thenReturn(++agentId);
        when(plugins.readinessOf(7L, "gmail", agentId)).thenReturn(readiness);
        when(rows.findAwaitingReady()).thenReturn(List.of(action));
        return action;
    }


    private void movedOn(Boolean first, Boolean... next) {
        when(messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(eq(40L), any(), eq(7L), eq(CLOSED))).thenReturn(first, next);
    }


    @Test
    @DisplayName("쓸 수 있게 됐으면 대화의 차례를 잡은 뒤 기다림을 끝내고 이어 간다")
    void usableContinues() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);

        continuations.checkAll();

        verify(continuation).resume(any());
        verify(handoffs).endWaiting(action, HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("대화의 차례를 잡는 사이에 다른 글이 왔으면 기다림을 이어 간 것으로 바꾸지 않는다")
    void messageWhileTakingTurnIsNotResumed() {
        waiting(ConnectorReadiness.USABLE);
        movedOn(false, true);

        continuations.checkAll();

        verify(handoffs, never()).endWaiting(any(), any());
    }


    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"CONVERSATION_BUSY", "SERVICE_UPDATING"})
    @DisplayName("대화가 바쁘거나 배포 중이라 열지 못하면 기다림을 그대로 둔다")
    void busyKeepsWaiting(ErrorCode code) {
        waiting(ConnectorReadiness.USABLE);
        doThrow(new ApiException(code, "later")).when(continuation).resume(any());

        continuations.checkAll();

        verify(handoffs, never()).endWaiting(any(), any());
    }


    @Test
    @DisplayName("비서를 쓸 수 없는 것처럼 기다려도 풀리지 않는 까닭이면 이어 갈 수 없음으로 끝내 되풀이하지 않는다")
    void permanentRefusalEnds() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        doThrow(new ApiException(ErrorCode.AGENT_DISABLED, "off")).when(continuation).resume(any());

        continuations.checkAll();

        verify(handoffs).endWaiting(action, HandoffOutcome.UNAVAILABLE);
    }


    @Test
    @DisplayName("준비 실패를 다른 확인이 먼저 끝냈으면 실패 알림 줄을 또 남기지 않는다")
    void failureIsToldOnce() {
        waiting(ConnectorReadiness.FAILED);
        when(handoffs.endWaiting(any(), any())).thenReturn(false);

        continuations.checkAll();

        verify(notices, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("대화를 지웠으면 준비가 끝났어도 이어 가지 않는다")
    void deletedConversationStops() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        when(notices.publicIdOf(40L)).thenReturn(Optional.empty());

        continuations.checkAll();

        verify(handoffs).endWaiting(action, HandoffOutcome.STOPPED);
        verify(continuation, never()).resume(any());
    }


    @ParameterizedTest(name = "준비 상태 {0} 이면 {1}")
    @CsvSource({"USABLE,DONE", "FAILED,UNAVAILABLE", "GONE,UNAVAILABLE"})
    @DisplayName("하위 작업의 기다림은 대화에 새 글이 와도 준비 상태로만 끝내고, 대화의 답을 이어 가는 실행은 열지 않는다")
    void subtaskEndsByReadiness(ConnectorReadiness readiness, HandoffOutcome outcome) {
        ConnectorAction action = waiting(readiness);
        when(subtasks.findSubtaskId(5L)).thenReturn(3L);
        movedOn(true);

        continuations.checkAll();

        verify(handoffs).endWaiting(action, outcome);
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("한 카드의 확인이 실패해도 다른 카드는 그대로 확인한다")
    void oneFailureDoesNotStopOthers() {
        ConnectorAction broken = waiting(ConnectorReadiness.USABLE);
        ConnectorAction fine = waiting(ConnectorReadiness.USABLE);
        when(plugins.readinessOf(7L, "gmail", 1L)).thenThrow(new IllegalStateException("db"));
        when(rows.findAwaitingReady()).thenReturn(List.of(broken, fine));

        continuations.checkAll();

        verify(handoffs).endWaiting(fine, HandoffOutcome.DONE);
        assertThat(broken.handoff().outcome()).isEqualTo(HandoffOutcome.AWAITING_READY);
    }
}
