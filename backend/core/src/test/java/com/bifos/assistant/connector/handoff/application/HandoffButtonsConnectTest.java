package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.context.ApplicationEventPublisher;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ContinuedRuns;
import com.bifos.assistant.connector.site.application.dto.ConnectorReadiness;
import com.bifos.assistant.connector.site.application.ConnectedPlugins;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionAwaitingReady;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.handoff.domain.ConnectedTexts;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.approval.application.port.PaymentFlowHooks;
import com.bifos.assistant.connector.connection.application.ConnectionReadyFollowUps;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.LoginContinuationRequest;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 대화에서 부탁한 연결 카드의 닫기다(docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」). */
class HandoffButtonsConnectTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final ConnectorHandoffRepository repository = mock(ConnectorHandoffRepository.class);
    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final HandoffLoginContinuation continuation = mock(HandoffLoginContinuation.class);
    private final CardLoginFinish logins = mock(CardLoginFinish.class);
    private final ConnectorConnectionRepository connections = mock(ConnectorConnectionRepository.class);
    private final HandoffSiteNames siteNames = mock(HandoffSiteNames.class);
    private final ConnectorConnectionService connectionService = mock(ConnectorConnectionService.class);
    private final ConnectionReadyFollowUps readyFollowUps = mock(ConnectionReadyFollowUps.class);
    private final HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
    private final SubtaskExecutionRepository subtaskExecutions = mock(SubtaskExecutionRepository.class);
    private final ConnectedPlugins plugins = mock(ConnectedPlugins.class);
    private final ContinuedRuns runs = mock(ContinuedRuns.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final HandoffButtons buttons = new HandoffButtons(repository, handoffs, connections,
        mock(BrowserLeftTabs.class), conversations, continuation, logins, subtaskExecutions, mock(SubtaskScheduler.class),
        siteNames, mock(HandoffStopReplies.class), connectionService, mock(HandoffLoginJudgeRuns.class), mock(ChatMessageRepository.class), turns,
        mock(SubtaskOfferWaits.class), readyFollowUps, plugins, runs, events,
        new StaticListableBeanFactory().getBeanProvider(PaymentFlowHooks.class), cardKeys(), InstructionTestSupport.sets(), mock(ChatService.class));


    private UUID card() {
        return card(new ServiceConnectArgs("timetreeapp.com"), HandoffNeed.LOGIN, "TAB1");
    }


    private UUID card(ServiceConnectArgs args, HandoffNeed need, String tab) {
        UUID id = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(7L);
        when(action.publicId()).thenReturn(id);
        when(action.conversationId()).thenReturn(40L);
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(args.json());
        when(action.handoff()).thenReturn(ActionHandoff.open(need, tab, Instant.parse("2026-12-03T00:00:00Z")));
        when(plugins.readinessOf(any(), any(), any())).thenReturn(ConnectorReadiness.USABLE);
        when(action.loginActivityAt()).thenReturn(Instant.parse("2026-12-03T00:00:00Z"));
        when(siteNames.shown(action)).thenReturn(args.forPlugin() ? "Gmail" : LoginSites.name("timetreeapp.com"));
        when(repository.findByPublicId(id)).thenReturn(Optional.of(action));
        when(handoffs.close(eq(action), anyBoolean(), any(HandoffOutcome.class))).thenReturn(true);
        return id;
    }


    @Test
    @DisplayName("사이트 로그인 카드를 마치면 플러그인 준비를 보지 않고, 사용자가 쓴 글을 다시 읽고 할 일을 정하라는 글로 비서가 바로 이어 간다")
    void siteLoginContinuesWithFirstRequest() {
        UUID id = card();
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(runs.requests(any(), eq(7L), any(), any(), any())).thenReturn(List.of("타임트리 연결해 줘", "이번 주 일정 알려 줘"));
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);

        assertThat(resumedText(id)).contains("사용자가 쓴 글을 다시 읽고", "1. 타임트리 연결해 줘\n2. 이번 주 일정 알려 줘");

        verify(plugins, never()).readinessOf(any(), any(), any());
        verify(conversations, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("마침 단추로 닫을 때 서버가 로그인을 확인했으면 카드에 성공을 남기고, 사용자의 말만 믿었으면 남기지 않는다")
    void recordsOnlyConfirmedLogin() {
        UUID confirmed = card();
        UUID claimed = card();
        when(logins.confirmApproval(eq(browser(7L)), eq(confirmed), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(logins.confirmApproval(eq(browser(7L)), eq(claimed), any(), any(), any())).thenReturn(LoginProof.TRUSTED);
        when(turns.onCardSite(any())).thenReturn(true);

        buttons.close(OWNER, 40L, confirmed, HandoffCloseOutcome.DONE);
        buttons.close(OWNER, 40L, claimed, HandoffCloseOutcome.DONE);

        verify(turns).confirmedOnSite(repository.findByPublicId(confirmed).orElseThrow());
        verify(turns, never()).confirmedOnSite(repository.findByPublicId(claimed).orElseThrow());
    }


    @Test
    @DisplayName("로그인됐는지 확인하지 못한 채 이어서 하기를 고르면 다시 판단하지 않고 카드를 닫아 이어 가며, 연결됐다고 알리지 않고 비서에게 확인하지 못했다고 전한다")
    void continueUnconfirmedResumesWithoutConnectedNotice() {
        UUID id = card();
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE_UNCONFIRMED)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(logins).continueUnconfirmed(browser(7L), id);
        verify(logins, never()).confirmApproval(any(), any(), any(), any(), any());
        verify(conversations, never()).post(anyLong(), anyString());
        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resume(request.capture());
        assertThat(request.getValue().text()).contains(HandoffButtons.LOGIN_UNCONFIRMED).doesNotContain(HandoffNeed.LOGIN.done());
        request.getValue().close().getAsBoolean();
        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE_UNCONFIRMED));
    }


    @ParameterizedTest
    @EnumSource(value = HandoffCloseOutcome.class, names = {"DONE", "DONE_UNCONFIRMED"})
    @DisplayName("사이트가 막은 카드를 로그인 확인 없이 마치면 같은 사이트에 다시 로그인하지 말고 멈춘 까닭을 알리라는 글로 비서가 이어 간다")
    void blockedCardDoesNotAskToLoginAgain(HandoffCloseOutcome outcome) {
        UUID id = card();
        when(repository.loginDispatch(any())).thenReturn(LoginCardDispatch.BLOCKED);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);

        assertThat(buttons.close(OWNER, 40L, id, outcome)).isEqualTo(HandoffCloseResult.RESUMED);

        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resume(request.capture());
        assertThat(request.getValue().text()).contains(HandoffButtons.LOGIN_BLOCKED)
            .doesNotContain(HandoffButtons.LOGIN_UNCONFIRMED, HandoffNeed.LOGIN.done());
    }


    @Test
    @DisplayName("새로 판단한 화면이 로그인됐어도 다른 사이트의 화면이면 막힌 카드에 성공을 남기지 않고, 비서에게 막힌 사이트에 다시 로그인하지 말라고 전한다")
    void otherSiteScreenKeepsBlock() {
        UUID id = card();
        when(repository.loginDispatch(any())).thenReturn(LoginCardDispatch.BLOCKED);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.CONFIRMED);
        when(turns.onCardSite(any())).thenReturn(false);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(turns, never()).confirmedOnSite(any());
        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resume(request.capture());
        assertThat(request.getValue().text()).contains(HandoffButtons.LOGIN_BLOCKED);
    }


    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true"})
    @DisplayName("사용자의 말을 믿는 카드를 마치면 사이트가 막은 카드일 때만 지금 화면을 보고, 로그인돼 있을 때만 카드에 성공을 남긴다")
    void blockedCardIsConfirmedOnScreen(boolean blocked, boolean loggedIn) {
        UUID id = card();
        when(repository.loginDispatch(any())).thenReturn(blocked ? LoginCardDispatch.BLOCKED : null);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.TRUSTED);
        when(logins.confirmBlocked(any(), any(), any(), any())).thenReturn(loggedIn);
        when(turns.onCardSite(any())).thenReturn(true);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(logins, times(blocked ? 1 : 0)).confirmBlocked(eq(browser(7L)), eq(id), any(), any());
        verify(turns, times(blocked && loggedIn ? 1 : 0)).confirmedOnSite(any());
    }


    @Test
    @DisplayName("서버가 로그인 마침을 이미 확인해 적어 둔 카드를 닫을 때는 화면을 다시 판단하지 않는다")
    void confirmedLoginIsNotAskedAgain() {
        UUID id = card();
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resumeWhenIdle(any(), any())).thenReturn(true);

        assertThat(buttons.closeConfirmed(OWNER, repository.findByPublicId(id).orElseThrow()).result()).isEqualTo(HandoffCloseResult.RESUMED);

        verify(logins, never()).confirmApproval(any(), any(), any(), any(), any());
    }


    @ParameterizedTest
    @EnumSource(value = HandoffCloseOutcome.class, names = {"DONE_UNCONFIRMED", "DONE_AUTO"})
    @DisplayName("이어서 하기는 로그인 카드에서만 받고 다른 넘기기는 거절한다")
    void continueUnconfirmedIsOnlyForLogin(HandoffCloseOutcome outcome) {
        UUID id = card(new ServiceConnectArgs("timetreeapp.com"), HandoffNeed.CAPTCHA, "TAB1");

        assertThatThrownBy(() -> buttons.close(OWNER, 40L, id, outcome))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        verify(handoffs, never()).close(any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("작업 탭이 아직 열리지 않으면 카드를 닫거나 이어 가는 실행을 열지 않는다")
    void waitsForWorkTabBeforeClosing() {
        UUID id = card();
        doThrow(new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "login is pending")).when(logins).confirmApproval(eq(browser(7L)), eq(id), any(), any(), any());

        assertThatThrownBy(() -> buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));

        verify(continuation, never()).resume(any());
        verify(handoffs, never()).close(any(), anyBoolean(), any());
    }


    @Test
    @DisplayName("다른 요청이 먼저 닫았으면 준비를 기다린다는 알림 줄 없이 이미 닫혔다고 답한다")
    void alreadyClosedLeavesNoNotice() {
        UUID id = pluginCard(ConnectorReadiness.PREPARING);
        when(handoffs.close(any(ConnectorAction.class), anyBoolean(), any(HandoffOutcome.class))).thenReturn(false);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.ALREADY_CLOSED);

        verify(conversations, never()).post(anyLong(), anyString());
        verify(events, never()).publishEvent(any());
    }


    @Test
    @DisplayName("플러그인이 준비 중일 때 카드를 마치면 비서를 실행하지 않고 기다림으로 닫은 뒤, 준비가 끝나면 이어서 하겠다는 알림 줄을 남기고 한 번 더 확인한다")
    void preparingPluginWaits() {
        UUID id = pluginCard(ConnectorReadiness.PREPARING);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.CONNECTED);

        verify(continuation, never()).resume(any());
        InOrder order = inOrder(handoffs, conversations, events);
        order.verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.AWAITING_READY));
        order.verify(conversations).post(40L, "연결됐어요. 준비가 끝나면 이어서 할게요.");
        order.verify(events).publishEvent(new ConnectionAwaitingReady(id));
    }


    @Test
    @DisplayName("카드를 마칠 때 플러그인의 준비가 이미 실패했으면 기다리겠다고 알리지 않고 바로 실패를 확인하게 하며 비서를 실행하지 않는다")
    void failedPluginIsUnavailable() {
        UUID id = pluginCard(ConnectorReadiness.FAILED);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.UNAVAILABLE);

        verify(conversations, never()).post(anyLong(), anyString());
        verify(events).publishEvent(new ConnectionAwaitingReady(id));
        verify(continuation, never()).resume(any());
    }


    @Test
    @DisplayName("플러그인을 이미 쓸 수 있으면 기다리지 않고 사용자가 쓴 글과 함께 비서가 바로 이어 간다")
    void usablePluginContinuesAtOnce() {
        UUID id = pluginCard(ConnectorReadiness.USABLE);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(runs.requests(any(), eq(7L), any(), any(), any())).thenReturn(List.of("메일 연결하고 새 메일 정리해 줘"));

        assertThat(resumedText(id)).contains("메일 연결하고 새 메일 정리해 줘");

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.DONE));
        verify(events, never()).publishEvent(any());
    }


    @ParameterizedTest(name = "마침 {0}, 플러그인 {1}")
    @CsvSource({"DONE,USABLE,true", "DONE,GONE,false", "DONE_UNCONFIRMED,USABLE,false"})
    @DisplayName("이어 가기가 실패했을 때 남길 글은 연결을 확인했을 때만 연결은 끝났다고 알리고, 로그인을 확인하지 못했거나 연결이 끊겼으면 그렇게 알리지 않는다")
    void failedNoticeClaimsOnlyConfirmedConnection(HandoffCloseOutcome pressed, ConnectorReadiness readiness, boolean connected) {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        when(plugins.readinessOf(any(), any(), any())).thenReturn(readiness);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(handoffs.titleOf("gmail")).thenReturn("Gmail");
        if (pressed == HandoffCloseOutcome.DONE) {
            ConnectionSnapshot registered = snapshot(ConnectionStatus.READY);
            when(connectionService.register(OWNER, "gmail", Map.of())).thenReturn(registered);
        } else {
            when(connectionService.register(OWNER, "gmail", Map.of())).thenThrow(new ApiException(ErrorCode.CONNECTOR_LOGIN_REQUIRED, "login"));
        }
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);

        buttons.close(OWNER, 40L, id, pressed);

        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resume(request.capture());
        assertThat(request.getValue().failedNotice()).isEqualTo(connected ? ConnectedTexts.notContinued("Gmail") : null);
    }


    @Test
    @DisplayName("준비 중이어도 연결을 그만두면 기다림을 만들지 않는다")
    void stoppedConnectionDoesNotWait() {
        UUID id = pluginCard(ConnectorReadiness.PREPARING);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.STOP)).isEqualTo(HandoffCloseResult.STOPPED);

        verify(handoffs, never()).close(any(ConnectorAction.class), anyBoolean(), eq(HandoffOutcome.AWAITING_READY));
        verify(events, never()).publishEvent(any());
    }


    @Test
    @DisplayName("하위 작업의 연결 카드도 준비 중이면 기다림으로 닫고, 대화에는 알림 줄을 남기지 않는다")
    void subtaskWaitsQuietly() {
        UUID id = pluginCard(ConnectorReadiness.PREPARING);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(3L);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        verify(handoffs).close(any(ConnectorAction.class), eq(false), eq(HandoffOutcome.AWAITING_READY));
        verify(conversations, never()).post(anyLong(), anyString());
        verify(events).publishEvent(new ConnectionAwaitingReady(id));
    }


    private UUID pluginCard(ConnectorReadiness readiness) {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.CONNECTION, null);
        when(plugins.readinessOf(any(), any(), any())).thenReturn(readiness);
        return id;
    }


    /** 카드를 마쳐 비서가 바로 이어 가게 하고 그 글을 돌려준다. */
    private String resumedText(UUID id) {
        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        when(continuation.resume(any())).thenAnswer(call -> {
            call.<LoginContinuationRequest>getArgument(0).close().getAsBoolean();
            return HandoffCloseResult.RESUMED;
        });
        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);
        verify(continuation).resume(request.capture());
        return request.getValue().text();
    }


    @Test
    @DisplayName("칸이 없는 플러그인의 로그인을 마치면 빈 값으로 확인을 한 번 더 돌린 뒤 플러그인의 준비를 본다")
    void pluginLoginDoneVerifiesAgain() {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        when(plugins.readinessOf(any(), any(), any())).thenReturn(ConnectorReadiness.PREPARING);
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);

        ConnectionSnapshot registered = snapshot(ConnectionStatus.READY);
        when(connectionService.register(OWNER, "gmail", Map.of())).thenReturn(registered);

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.CONNECTED);

        InOrder order = inOrder(logins, connectionService, readyFollowUps, plugins);
        order.verify(logins).release(id, true);
        order.verify(connectionService).register(OWNER, "gmail", Map.of());
        // 연결 화면의 등록과 같이 붙은 곳이 없으면 전문 에이전트를 만들어 붙인다(chat-service-connection 스펙 REQ2)
        order.verify(readyFollowUps).afterReady(OWNER, "gmail");
        // 전문 에이전트에 붙인 바인딩까지 보고 준비 중인지 정한다
        order.verify(plugins).readinessOf(any(), any(), any());
        // 확인 도구가 로그인을 확인한 것도 확인한 성공이다
        verify(turns).confirmedOnSite(any());
    }


    @Test
    @DisplayName("로그인 뒤 다시 확인이 통과했어도 연결이 READY 가 아니면 전문 에이전트를 만들지 않는다")
    void pluginLoginDoneNotReadySkipsSpecialist() {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        ConnectionSnapshot registered = snapshot(ConnectionStatus.PENDING);
        when(connectionService.register(OWNER, "gmail", Map.of())).thenReturn(registered);

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE);

        verify(readyFollowUps, never()).afterReady(any(), anyString());
    }


    /** 비서가 이어 가는 글과 닫은 까닭을 본다. */
    private void assertClosed(UUID id, HandoffOutcome outcome) {
        ArgumentCaptor<LoginContinuationRequest> request = ArgumentCaptor.forClass(LoginContinuationRequest.class);
        verify(continuation).resume(request.capture());
        boolean done = outcome == HandoffOutcome.DONE;
        assertThat(request.getValue().text().contains(HandoffNeed.LOGIN.done())).as("로그인을 마쳤다는 글").isEqualTo(done);
        assertThat(request.getValue().text().contains(HandoffButtons.LOGIN_UNCONFIRMED)).as("확인하지 못했다는 글").isEqualTo(!done);
        request.getValue().close().getAsBoolean();
        verify(handoffs).close(repository.findByPublicId(id).orElseThrow(), false, outcome);
    }


    @Test
    @DisplayName("이대로 이어서 하기가 연결 확인 장애로 실패해 로그인 기록이 지워진 뒤 다시 마침을 누르면, 확인 도구가 로그인 전이라 답할 때 로그인을 마친 것으로 닫지 않는다")
    void retryAfterVerifyFailureIsNotDone() {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);
        when(connectionService.register(OWNER, "gmail", Map.of()))
            .thenThrow(new ApiException(ErrorCode.INTERNAL_ERROR, "verify failed"))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_LOGIN_REQUIRED, "login"));

        assertThatThrownBy(() -> buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE_UNCONFIRMED))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        verify(logins).release(id, true);
        verify(handoffs, never()).close(any(), anyBoolean(), any());

        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(LoginProof.UNCONFIRMED);
        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isEqualTo(HandoffCloseResult.RESUMED);

        assertClosed(id, HandoffOutcome.DONE_UNCONFIRMED);
    }


    @ParameterizedTest(name = "화면의 근거 {0}, 확인 도구의 답 {1} 이면 {2}")
    @CsvSource({"UNCONFIRMED,READY,DONE", "UNCONFIRMED,PENDING,DONE_UNCONFIRMED", "UNCONFIRMED,,DONE_UNCONFIRMED",
        "TRUSTED,READY,DONE", "TRUSTED,PENDING,DONE", "TRUSTED,,DONE_UNCONFIRMED",
        "CONFIRMED,PENDING,DONE", "CONFIRMED,,DONE_UNCONFIRMED"})
    @DisplayName("플러그인 로그인 카드는 확인 도구가 분명히 답하면 그 답으로, 아니면 화면의 근거로 닫는 까닭과 비서의 글을 정한다. 답이 비면 로그인 전이라는 답이다")
    void verifyAnswerDecidesPluginLogin(LoginProof proof, ConnectionStatus answer, HandoffOutcome outcome) {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        when(subtaskExecutions.findSubtaskId(any())).thenReturn(null);
        when(continuation.resume(any())).thenReturn(HandoffCloseResult.RESUMED);
        when(logins.confirmApproval(any(), any(), any(), any(), any())).thenReturn(proof);
        if (answer == null) {
            when(connectionService.register(OWNER, "gmail", Map.of())).thenThrow(new ApiException(ErrorCode.CONNECTOR_LOGIN_REQUIRED, "login"));
        } else {
            ConnectionSnapshot registered = snapshot(answer);
            when(connectionService.register(OWNER, "gmail", Map.of())).thenReturn(registered);
        }

        buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE);

        assertClosed(id, outcome);
    }


    private static ConnectionSnapshot snapshot(ConnectionStatus status) {
        ConnectionSnapshot snapshot = mock(ConnectionSnapshot.class);
        when(snapshot.status()).thenReturn(status);
        return snapshot;
    }


    @Test
    @DisplayName("다시 확인이 아직 통과하지 못해도 닫기는 멈추지 않고 연결 알림 줄을 남기지 않는다")
    void pluginLoginDoneStillNotConnected() {
        UUID id = card(ServiceConnectArgs.plugin("gmail"), HandoffNeed.LOGIN, "TAB1");
        when(connectionService.register(OWNER, "gmail", Map.of()))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_LOGIN_REQUIRED, "login"));
        when(connections.findByUserIdAndConnectorId(7L, "gmail")).thenReturn(Optional.empty());

        assertThat(buttons.close(OWNER, 40L, id, HandoffCloseOutcome.DONE)).isNotEqualTo(HandoffCloseResult.CONNECTED);

        verify(conversations, never()).post(anyLong(), anyString());
        verify(readyFollowUps, never()).afterReady(any(), anyString());
    }
}
