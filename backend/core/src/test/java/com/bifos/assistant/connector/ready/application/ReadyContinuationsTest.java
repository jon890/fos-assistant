package com.bifos.assistant.connector.ready.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.handoff.application.HandoffSiteNames;
import com.bifos.assistant.connector.handoff.application.HandoffLoginContinuation;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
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
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.time.Clock;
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
    private final ContinuedRuns runs = mock(ContinuedRuns.class);
    private final ChatService chat = mock(ChatService.class);
    private final Clock clock = mock(Clock.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final ReadyContinuations continuations = new ReadyContinuations(rows, handoffs, plugins, mock(HandoffSiteNames.class), runs, chat, continuation, subtasks,
        notices, users, mock(BackgroundTasks.class), clock);


    @BeforeEach
    void setUp() {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(7L);
        when(user.role()).thenReturn(UserRole.MEMBER);
        when(users.findById(7L)).thenReturn(Optional.of(user));
        when(clock.instant()).thenReturn(CLOSED.plusSeconds(60));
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


    @Test
    @DisplayName("쓸 수 있게 됐으면 대화의 차례를 잡은 뒤 기다림을 끝내고 이어 간다")
    void usableContinues() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);

        continuations.checkAll();

        verify(continuation).resume(any());
        verify(handoffs).endWaiting(action, HandoffOutcome.DONE);
    }


    @Test
    @DisplayName("차례를 기다리는 대기 글이 있으면 기다림을 그대로 두고 이어 가지 않는다")
    void pendingMessageKeepsWaiting() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        when(chat.hasPendingMessages(40L)).thenReturn(true);

        continuations.checkAll();

        verify(handoffs, never()).endWaiting(any(), any());
        verify(notices, never()).post(any(), any());
        assertThat(action.handoff().outcome()).isEqualTo(HandoffOutcome.AWAITING_READY);
    }


    @Test
    @DisplayName("이어 가기로 정한 답 뒤에 중지로 판단된 글이 있으면 알림 줄 없이 기다림을 끝내고 이어 가지 않는다")
    void lateStopEndsWaiting() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        when(runs.stoppedLate(7L, 40L, CLOSED)).thenReturn(true);

        continuations.checkAll();

        verify(handoffs).endWaiting(action, HandoffOutcome.MOVED_ON);
        verify(handoffs, never()).endWaiting(action, HandoffOutcome.DONE);
        verify(notices, never()).post(any(), any());
    }


    @Test
    @DisplayName("이어 간 실행이 실패하면 로그인이 아니라 그 서비스의 연결 뒤 일을 이어 가지 못했다고 알리게 한다")
    void failureNoticeNamesConnection() {
        waiting(ConnectorReadiness.USABLE);

        continuations.checkAll();

        verify(continuation).resume(argThat(request -> "Gmail 연결은 끝났지만 앞서 부탁한 일을 이어 가지 못했어요. 다시 말씀해 주세요.".equals(request.failedNotice())));
    }


    @Test
    @DisplayName("부탁한 글은 카드를 다시 펼친 시각이 아니라 처음 만든 때부터 모으고, 닫은 뒤에 온 글도 넣는다")
    void collectsRequestsSinceCardWasCreated() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        when(action.createdAt()).thenReturn(CLOSED.minusSeconds(900));

        continuations.checkAll();

        verify(runs).requestsAfterWaiting(5L, 7L, 40L, CLOSED.minusSeconds(900), CLOSED);
    }


    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"CONVERSATION_BUSY", "USER_BUSY", "SERVICE_UPDATING"})
    @DisplayName("대화가 바쁘거나 동시 실행 자리가 찼거나 배포 중이라 열지 못하면 기다림을 그대로 둔다")
    void busyKeepsWaiting(ErrorCode code) {
        waiting(ConnectorReadiness.USABLE);
        doThrow(new ApiException(code, "later")).when(continuation).resume(any());

        continuations.checkAll();

        verify(handoffs, never()).endWaiting(any(), any());
    }


    @Test
    @DisplayName("비서를 쓸 수 없는 것처럼 기다려도 풀리지 않는 까닭이면 끝내고, 이어 가지 못했다고 대화에 한 번 알린다")
    void permanentRefusalEnds() {
        ConnectorAction action = waiting(ConnectorReadiness.USABLE);
        doThrow(new ApiException(ErrorCode.AGENT_DISABLED, "off")).when(continuation).resume(any());

        continuations.checkAll();

        verify(handoffs).endWaiting(action, HandoffOutcome.UNAVAILABLE);
        verify(notices).post(40L, "Gmail 연결은 끝났지만 앞서 부탁한 일을 이어 가지 못했어요. 다시 말씀해 주세요.");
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


    @ParameterizedTest(name = "준비 상태 {0}")
    @EnumSource(value = ConnectorReadiness.class, names = {"UNATTACHED", "UNVERIFIED"})
    @DisplayName("붙은 곳이 없거나 연결 확인이 실패했으면 이어 가지 않고 기다리다가, 한도가 지나도 그대로면 실패를 알린다")
    void unattachedOrUnverifiedWaitsThenFails(ConnectorReadiness readiness) {
        ConnectorAction action = waiting(readiness);

        continuations.checkAll();
        verify(handoffs, never()).endWaiting(any(), any());

        when(clock.instant()).thenReturn(CLOSED.plus(ReadyContinuations.WAIT_LIMIT).plusSeconds(1));
        continuations.checkAll();
        verify(handoffs).endWaiting(action, HandoffOutcome.UNAVAILABLE);
        verify(continuation, never()).resume(any());
        verify(notices).post(40L, "Gmail 연결은 끝났지만 쓸 준비를 마치지 못했어요. 외부 서비스 연결에서 다시 확인한 뒤 말씀해 주세요.");
    }


    @ParameterizedTest(name = "준비 상태 {0} 이면 {1}")
    @CsvSource({"USABLE,DONE", "FAILED,UNAVAILABLE", "GONE,UNAVAILABLE"})
    @DisplayName("하위 작업의 기다림은 준비 상태로만 끝내고, 대화의 답을 이어 가거나 실패 알림 줄을 남기지 않는다")
    void subtaskEndsByReadiness(ConnectorReadiness readiness, HandoffOutcome outcome) {
        ConnectorAction action = waiting(readiness);
        when(subtasks.findSubtaskId(5L)).thenReturn(3L);

        continuations.checkAll();

        verify(handoffs).endWaiting(action, outcome);
        verify(continuation, never()).resume(any());
        verify(notices, never()).post(anyLong(), anyString());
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
